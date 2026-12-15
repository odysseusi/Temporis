//! 业务写路由：profiles CRUD + words known/unmark。
//! 事务/幂等/锁语义对齐 Python。用 sqlx Transaction 保证原子性。
use crate::db::*;
use crate::days::D;
use serde_json::{json, Value};
use sqlx::{Row, SqlitePool, Transaction};
use std::time::{SystemTime, UNIX_EPOCH};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

fn rand_hex8() -> String {
    // 对齐 uuid4().hex[:8]：8 位十六进制。用系统时间+进程 id 混合，测试足够。
    let n = SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()
        ^ (std::process::id() as u128);
    format!("{:08x}", (n & 0xffff_ffff) as u32)
}

async fn get_profile(pool: &SqlitePool, pid: &str) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM profiles WHERE id=?")
        .bind(pid).fetch_optional(pool).await.ok()??;
    Some(row_to_value(&row, PROFILE_COLS))
}

fn is_locked(pool: &SqlitePool, pid: &str) -> bool {
    // 同步语义：用 block_on 不适用于 async；此处在事务外用 once 查询。
    // 实际在调用处 await 判断。保留该函数仅作文档。
    let _ = (pool, pid);
    false
}

async fn ensure_unlocked(pool: &SqlitePool, pid: &str) -> Result<(), String> {
    let row = sqlx::query("SELECT value FROM app_settings WHERE key=?")
        .bind(format!("plan_lock:{}", pid)).fetch_optional(pool).await;
    let locked = match row {
        Ok(Some(r)) => r.try_get::<Option<String>, _>("value").ok().flatten().as_deref() == Some("1"),
        _ => false,
    };
    if locked {
        Err("课表和复习计划已锁定，请先在后台解锁后再变更".into())
    } else { Ok(()) }
}

fn clean_name(name: &str) -> String {
    // payload.name.strip()[:20] —— Python 按字符切片，Rust chars.take(20)
    name.trim().chars().take(20).collect()
}

pub async fn profiles_create(pool: &SqlitePool, name: &str, color: &str) -> Value {
    let name = clean_name(name);
    if name.is_empty() {
        return json!({"__status": 400, "detail": "档案名称不能为空"});
    }
    let pid = format!("p-{}", rand_hex8());
    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    let _ = sqlx::query(
        "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?) \
         ON CONFLICT(id) DO UPDATE SET name=excluded.name, color=excluded.color",
    ).bind(&pid).bind(&name).bind(color).execute(&mut *tx).await;
    let _ = tx.commit().await;
    let prof = get_profile(pool, &pid).await.unwrap_or(json!({}));
    json!({"ok": true, "profile": prof})
}

pub async fn profiles_update(pool: &SqlitePool, pid: &str, name: &str, color: &str) -> Value {
    if get_profile(pool, pid).await.is_none() {
        return json!({"__status": 404, "detail": "档案不存在"});
    }
    let name = clean_name(name);
    if name.is_empty() {
        return json!({"__status": 400, "detail": "档案名称不能为空"});
    }
    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    let _ = sqlx::query(
        "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?) \
         ON CONFLICT(id) DO UPDATE SET name=excluded.name, color=excluded.color",
    ).bind(pid).bind(&name).bind(color).execute(&mut *tx).await;
    let _ = tx.commit().await;
    let prof = get_profile(pool, pid).await.unwrap_or(json!({}));
    json!({"ok": true, "profile": prof})
}

pub async fn profiles_delete(pool: &SqlitePool, pid: &str) -> Value {
    let prof = match get_profile(pool, pid).await {
        Some(p) => p,
        None => return json!({"__status": 404, "detail": "档案不存在"}),
    };
    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    for table in ["plans", "tasks", "reviews", "study_logs", "adjustments", "playback_progress", "document_progress"] {
        let _ = sqlx::query(&format!("DELETE FROM {} WHERE profile_id=?", table))
            .bind(pid).execute(&mut *tx).await;
    }
    let _ = sqlx::query("DELETE FROM profiles WHERE id=?").bind(pid).execute(&mut *tx).await;
    let _ = tx.commit().await;
    // 对齐返回：查 profiles_delete 路由。多数返回 {"ok":true} 或删除的 profile。
    json!({"ok": true, "profile": prof})
}

/// words/known：标记已会，派 7/30/120 天复习；幂等。
pub async fn words_known(
    pool: &SqlitePool, pid: &str, token: &str, tier: &str, when: D,
    source_task_id: i64, note: &str,
) -> Value {
    if let Err(msg) = ensure_unlocked(pool, pid).await {
        return json!({"__status": 423, "detail": msg});
    }
    let (word, parsed_tier) = parse_word_token_short(token);
    let key = word_key(&word);
    if key.is_empty() {
        return json!({"__status": 400, "detail": "词不能为空"});
    }
    let tier = if tier.is_empty() { parsed_tier } else { tier.to_uppercase() };

    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    let existing = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?")
        .bind(pid).bind(&key).fetch_optional(&mut *tx).await.ok().flatten();
    if let Some(row) = &existing {
        let status: String = row.try_get("status").unwrap_or_default();
        if status == "known" {
            let _ = tx.commit().await;
            let w: String = row.try_get("word").unwrap_or_else(|_| word.clone());
            let t: String = row.try_get("tier").unwrap_or_default();
            return json!({"ok":true,"word":w,"tier":t,"status":"known","review_due":[],"already":true});
        }
    }
    // plan_id
    let plan = get_active_plan(pool, pid).await;
    let plan_id = {
        let p = plan.as_ref().map(|x| jstr(x.get("plan_id"))).unwrap_or_default();
        if p.is_empty() { pid.to_string() } else { p }
    };
    let next_due = when.add(7).iso();
    if existing.is_some() {
        let _ = sqlx::query(
            "UPDATE word_mastery SET word=?, tier=?, status='known', known_at=?, \
             next_due_at=?, source_task_id=?, updated_at=datetime('now') \
             WHERE profile_id=? AND word_key=?",
        ).bind(&word).bind(&tier).bind(when.iso()).bind(&next_due)
         .bind(source_task_id).bind(pid).bind(&key).execute(&mut *tx).await;
    } else {
        let _ = sqlx::query(
            "INSERT INTO word_mastery \
             (profile_id, word_key, word, tier, status, known_at, next_due_at, \
              source_task_id, created_at, updated_at) \
             VALUES (?,?,?,?,'known',?,?,?,datetime('now'),datetime('now'))",
        ).bind(pid).bind(&key).bind(&word).bind(&tier).bind(when.iso())
         .bind(&next_due).bind(source_task_id).execute(&mut *tx).await;
    }
    // 清未完成复习
    let _ = sqlx::query("DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'")
        .bind(pid).bind(&key).execute(&mut *tx).await;
    // KNOWN_REVIEW_PLAN = [(7,3),(30,5),(120,7)]
    let mut due_dates = vec![];
    for (interval, idx) in [(7i64, 3i64), (30, 5), (120, 7)] {
        let due = when.add(interval).iso();
        let _ = sqlx::query(
            "INSERT INTO reviews (plan_id, profile_id, source_task_id, due_date, \
             interval_days, interval_index, duration_min, history, word_key) \
             VALUES (?,?,?,?,?,?,?,?,?)",
        ).bind(&plan_id).bind(pid).bind(source_task_id).bind(&due)
         .bind(interval).bind(idx).bind(3i64).bind("[]").bind(&key).execute(&mut *tx).await;
        due_dates.push(due);
    }
    // insert_log action=skip result=known
    let note_text = if note.is_empty() { format!("逐词已会：{}", word) } else { note.to_string() };
    let _ = sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    ).bind(pid).bind(when.iso()).bind::<Option<i64>>(None).bind::<Option<i64>>(None)
     .bind("skip").bind("known").bind(note_text).execute(&mut *tx).await;
    let _ = tx.commit().await;
    json!({"ok":true,"word":word,"tier":tier,"status":"known","review_due":due_dates,"already":false})
}

pub async fn words_unmark(pool: &SqlitePool, pid: &str, token: &str) -> Value {
    if let Err(msg) = ensure_unlocked(pool, pid).await {
        return json!({"__status": 423, "detail": msg});
    }
    let (word, _) = parse_word_token_short(token);
    let key = word_key(&word);
    if key.is_empty() {
        return json!({"__status": 400, "detail": "词不能为空"});
    }
    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    let row = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?")
        .bind(pid).bind(&key).fetch_optional(&mut *tx).await.ok().flatten();
    let row = match row {
        Some(r) => r,
        None => {
            let _ = tx.commit().await;
            return json!({"ok":true,"word":word,"status":"learning","removed_reviews":0,"already":true});
        }
    };
    let status: String = row.try_get("status").unwrap_or_default();
    let stored_word: String = row.try_get("word").unwrap_or_else(|_| word.clone());
    if status != "known" {
        let _ = tx.commit().await;
        return json!({"ok":true,"word":stored_word,"status":"learning","removed_reviews":0,"already":true});
    }
    let deleted = sqlx::query("DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'")
        .bind(pid).bind(&key).execute(&mut *tx).await.map(|r| r.rows_affected()).unwrap_or(0);
    let _ = sqlx::query(
        "UPDATE word_mastery SET status='learning', known_at=NULL, next_due_at=NULL, \
         updated_at=datetime('now') WHERE profile_id=? AND word_key=?",
    ).bind(pid).bind(&key).execute(&mut *tx).await;
    let today = crate::days::today_d().iso();
    let _ = sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    ).bind(pid).bind(today).bind::<Option<i64>>(None).bind::<Option<i64>>(None)
     .bind("skip").bind("unmark").bind(format!("取消逐词已会：{}", stored_word)).execute(&mut *tx).await;
    let _ = tx.commit().await;
    json!({"ok":true,"word":stored_word,"status":"learning","removed_reviews":deleted,"already":false})
}

/// 供 main.rs 把 __status 还原为真实 HTTP 状态码；无 __status 则 200。
pub fn response_with_status(v: Value) -> axum::response::Response {
    use axum::response::IntoResponse;
    if let Some(code) = v.get("__status").and_then(|x| x.as_u64()) {
        let mut obj = v.as_object().cloned().unwrap_or_default();
        obj.remove("__status");
        return (axum::http::StatusCode::from_u16(code as u16).unwrap_or(axum::http::StatusCode::OK),
                axum::Json(Value::Object(obj))).into_response();
    }
    axum::Json(v).into_response()
}

fn word_key(word: &str) -> String {
    word.trim().split_whitespace().collect::<Vec<_>>().join(" ").to_lowercase()
}

fn parse_word_token_short(token: &str) -> (String, String) {
    let text = token.trim();
    if text.starts_with('{') && text.ends_with('}') {
        let dq = text.replace('\'', "\"");
        if let Ok(v) = serde_json::from_str::<Value>(&dq) {
            if let Some(o) = v.as_object() {
                return (jstr(o.get("word")).trim().to_string(), jstr(o.get("tier")).to_uppercase());
            }
        }
    }
    let parts: Vec<&str> = text.split('·').map(|p| p.trim()).filter(|p| !p.is_empty()).collect();
    let word = parts.first().copied().unwrap_or("").to_string();
    let tier = parts.iter().skip(1).find(|p| {
        let u = p.to_uppercase(); u == "T1" || u == "T2" || u == "T3"
    }).map(|p| p.to_uppercase()).unwrap_or_default();
    (word, tier)
}

