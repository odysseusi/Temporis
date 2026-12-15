//! 业务写路由：profiles CRUD + words known/unmark。
//! 事务/幂等/锁语义对齐 Python。用 sqlx Transaction 保证原子性。
use crate::days::D;
use crate::db::*;
use serde_json::{json, Value};
use sqlx::{Row, SqlitePool, Transaction};
use std::env;
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

fn rand_hex8() -> String {
    // 对齐 uuid4().hex[:8]：8 位十六进制。用系统时间+进程 id 混合，测试足够。
    let n = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_nanos()
        ^ (std::process::id() as u128);
    format!("{:08x}", (n & 0xffff_ffff) as u32)
}

async fn get_profile(pool: &SqlitePool, pid: &str) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM profiles WHERE id=?")
        .bind(pid)
        .fetch_optional(pool)
        .await
        .ok()??;
    Some(row_to_value(&row, PROFILE_COLS))
}

fn is_locked(pool: &SqlitePool, pid: &str) -> bool {
    // 同步语义：用 block_on 不适用于 async；此处在事务外用 once 查询。
    // 实际在调用处 await 判断。保留该函数仅作文档。
    let _ = (pool, pid);
    false
}

pub(crate) async fn ensure_unlocked(pool: &SqlitePool, pid: &str) -> Result<(), String> {
    let row = sqlx::query("SELECT value FROM app_settings WHERE key=?")
        .bind(format!("plan_lock:{}", pid))
        .fetch_optional(pool)
        .await;
    let locked = match row {
        Ok(Some(r)) => {
            r.try_get::<Option<String>, _>("value")
                .ok()
                .flatten()
                .as_deref()
                == Some("1")
        }
        _ => false,
    };
    if locked {
        Err("课表和复习计划已锁定，请先在后台解锁后再变更".into())
    } else {
        Ok(())
    }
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
    )
    .bind(&pid)
    .bind(&name)
    .bind(color)
    .execute(&mut *tx)
    .await;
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
    )
    .bind(pid)
    .bind(&name)
    .bind(color)
    .execute(&mut *tx)
    .await;
    let _ = tx.commit().await;
    let prof = get_profile(pool, pid).await.unwrap_or(json!({}));
    json!({"ok": true, "profile": prof})
}

/// 本地时间戳 YYYYMMDD_HHMMSS，对齐 Python time.strftime。
/// 容器固定 Asia/Shanghai（UTC+8），不引 chrono 依赖以避免重新拉 crate。
fn local_stamp() -> String {
    let secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_secs() as i64
        + 8 * 3600;
    let days = secs.div_euclid(86_400);
    let sod = secs.rem_euclid(86_400);
    // civil_from_days（Howard Hinnant 算法）
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = mp + if mp < 10 { 3 } else { -9 };
    let year = y + if m <= 2 { 1 } else { 0 };
    format!(
        "{:04}{:02}{:02}_{:02}{:02}{:02}",
        year,
        m,
        d,
        sod / 3600,
        (sod % 3600) / 60,
        sod % 60
    )
}

/// 删除档案前的 SQLite 一致性快照，对齐 Python admin._snapshot_db()。
/// Python 用 sqlite3.Connection.backup()；Rust 用等价的 VACUUM INTO。
/// 路径约定：TEMPORIS_BACKUP_DIR 或 <DB 目录>/backups/learning_<时间戳>.db
pub(crate) async fn snapshot_backup(pool: &SqlitePool) -> Result<String, String> {
    let db = env::var("TEMPORIS_DB_PATH").unwrap_or_else(|_| "../data/learning.db".to_string());
    let out_dir = env::var("TEMPORIS_BACKUP_DIR").unwrap_or_else(|_| {
        Path::new(&db)
            .parent()
            .unwrap_or(Path::new("."))
            .join("backups")
            .to_string_lossy()
            .into_owned()
    });
    std::fs::create_dir_all(&out_dir).map_err(|e| format!("备份失败：{}", e))?;
    let dest = format!(
        "{}/learning_{}.db",
        out_dir.trim_end_matches('/'),
        local_stamp()
    );
    // VACUUM INTO 要求目标不存在；Python 的 sqlite3.backup 会覆盖，先删以对齐。
    if Path::new(&dest).exists() {
        std::fs::remove_file(&dest).map_err(|e| format!("备份失败：{}", e))?;
    }
    let sql = format!("VACUUM INTO '{}'", dest.replace('\'', "''"));
    sqlx::query(&sql)
        .execute(pool)
        .await
        .map_err(|e| format!("备份失败：{}", e))?;
    // 对齐 admin_backup() 的保留份数清理（TEMPORIS_BACKUP_KEEP，默认 14）。
    let keep: usize = env::var("TEMPORIS_BACKUP_KEEP")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(14);
    if keep > 0 {
        if let Ok(rd) = std::fs::read_dir(&out_dir) {
            let mut snaps: Vec<_> = rd
                .filter_map(|e| e.ok())
                .map(|e| e.path())
                .filter(|p| {
                    p.file_name()
                        .and_then(|n| n.to_str())
                        .map(|n| n.starts_with("learning_") && n.ends_with(".db"))
                        .unwrap_or(false)
                })
                .collect();
            snaps.sort();
            if snaps.len() > keep {
                for old in &snaps[..snaps.len() - keep] {
                    let _ = std::fs::remove_file(old);
                }
            }
        }
    }
    Ok(dest)
}

pub async fn profiles_delete(pool: &SqlitePool, pid: &str, confirm: &str) -> Value {
    let prof = match get_profile(pool, pid).await {
        Some(p) => p,
        None => return json!({"__status": 404, "detail": "档案不存在"}),
    };
    // 对齐 Python：至少保留一个档案 → confirm 必须是档案名 → 计划未锁定 → 备份成功后才删。
    let count: i64 = sqlx::query_scalar("SELECT COUNT(*) FROM profiles")
        .fetch_one(pool)
        .await
        .unwrap_or(1);
    if count <= 1 {
        return json!({"__status": 400, "detail": "至少保留一个档案"});
    }
    let name = jstr(prof.get("name"));
    if confirm != name {
        return json!({"__status": 400,
            "detail": format!("删除确认失败：请加 confirm={}（档案名）后再删", name)});
    }
    if let Err(msg) = ensure_unlocked(pool, pid).await {
        return json!({"__status": 423, "detail": msg});
    }
    let backup = match snapshot_backup(pool).await {
        Ok(p) => p,
        Err(e) => {
            return json!({"__status": 500,
            "detail": format!("删除前备份失败，已中止删除：{}", e)})
        }
    };
    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    for table in [
        "plans",
        "tasks",
        "reviews",
        "study_logs",
        "adjustments",
        "playback_progress",
        "document_progress",
    ] {
        let _ = sqlx::query(&format!("DELETE FROM {} WHERE profile_id=?", table))
            .bind(pid)
            .execute(&mut *tx)
            .await;
    }
    let _ = sqlx::query("DELETE FROM profiles WHERE id=?")
        .bind(pid)
        .execute(&mut *tx)
        .await;
    let _ = tx.commit().await;
    json!({"ok": true, "backup": backup})
}

/// words/known：标记已会，派 7/30/120 天复习；幂等。
pub async fn words_known(
    pool: &SqlitePool,
    pid: &str,
    token: &str,
    tier: &str,
    when: D,
    source_task_id: i64,
    note: &str,
) -> Value {
    if let Err(msg) = ensure_unlocked(pool, pid).await {
        return json!({"__status": 423, "detail": msg});
    }
    let (word, parsed_tier) = parse_word_token_short(token);
    let key = word_key(&word);
    if key.is_empty() {
        return json!({"__status": 400, "detail": "词不能为空"});
    }
    let tier = if tier.is_empty() {
        parsed_tier
    } else {
        tier.to_uppercase()
    };

    let mut tx: Tx<'_> = pool.begin().await.unwrap();
    let existing = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?")
        .bind(pid)
        .bind(&key)
        .fetch_optional(&mut *tx)
        .await
        .ok()
        .flatten();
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
        let p = plan
            .as_ref()
            .map(|x| jstr(x.get("plan_id")))
            .unwrap_or_default();
        if p.is_empty() {
            pid.to_string()
        } else {
            p
        }
    };
    let next_due = when.add(7).iso();
    if existing.is_some() {
        let _ = sqlx::query(
            "UPDATE word_mastery SET word=?, tier=?, status='known', known_at=?, \
             next_due_at=?, source_task_id=?, updated_at=datetime('now') \
             WHERE profile_id=? AND word_key=?",
        )
        .bind(&word)
        .bind(&tier)
        .bind(when.iso())
        .bind(&next_due)
        .bind(source_task_id)
        .bind(pid)
        .bind(&key)
        .execute(&mut *tx)
        .await;
    } else {
        let _ = sqlx::query(
            "INSERT INTO word_mastery \
             (profile_id, word_key, word, tier, status, known_at, next_due_at, \
              source_task_id, created_at, updated_at) \
             VALUES (?,?,?,?,'known',?,?,?,datetime('now'),datetime('now'))",
        )
        .bind(pid)
        .bind(&key)
        .bind(&word)
        .bind(&tier)
        .bind(when.iso())
        .bind(&next_due)
        .bind(source_task_id)
        .execute(&mut *tx)
        .await;
    }
    // 清未完成复习
    let _ =
        sqlx::query("DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'")
            .bind(pid)
            .bind(&key)
            .execute(&mut *tx)
            .await;
    // KNOWN_REVIEW_PLAN = [(7,3),(30,5),(120,7)]
    let mut due_dates = vec![];
    for (interval, idx) in [(7i64, 3i64), (30, 5), (120, 7)] {
        let due = when.add(interval).iso();
        let _ = sqlx::query(
            "INSERT INTO reviews (plan_id, profile_id, source_task_id, due_date, \
             interval_days, interval_index, duration_min, history, word_key) \
             VALUES (?,?,?,?,?,?,?,?,?)",
        )
        .bind(&plan_id)
        .bind(pid)
        .bind(source_task_id)
        .bind(&due)
        .bind(interval)
        .bind(idx)
        .bind(3i64)
        .bind("[]")
        .bind(&key)
        .execute(&mut *tx)
        .await;
        due_dates.push(due);
    }
    // insert_log action=skip result=known
    let note_text = if note.is_empty() {
        format!("逐词已会：{}", word)
    } else {
        note.to_string()
    };
    let _ = sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(pid)
    .bind(when.iso())
    .bind::<Option<i64>>(None)
    .bind::<Option<i64>>(None)
    .bind("skip")
    .bind("known")
    .bind(note_text)
    .execute(&mut *tx)
    .await;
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
        .bind(pid)
        .bind(&key)
        .fetch_optional(&mut *tx)
        .await
        .ok()
        .flatten();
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
    let deleted =
        sqlx::query("DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'")
            .bind(pid)
            .bind(&key)
            .execute(&mut *tx)
            .await
            .map(|r| r.rows_affected())
            .unwrap_or(0);
    let _ = sqlx::query(
        "UPDATE word_mastery SET status='learning', known_at=NULL, next_due_at=NULL, \
         updated_at=datetime('now') WHERE profile_id=? AND word_key=?",
    )
    .bind(pid)
    .bind(&key)
    .execute(&mut *tx)
    .await;
    let today = crate::days::today_d().iso();
    let _ = sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(pid)
    .bind(today)
    .bind::<Option<i64>>(None)
    .bind::<Option<i64>>(None)
    .bind("skip")
    .bind("unmark")
    .bind(format!("取消逐词已会：{}", stored_word))
    .execute(&mut *tx)
    .await;
    let _ = tx.commit().await;
    json!({"ok":true,"word":stored_word,"status":"learning","removed_reviews":deleted,"already":false})
}

/// 复习顺延：对齐 scheduler.defer_review + routes/plan.py::defer_review_route。
/// review_id 不存在 → 404；锁定 → 423；成功把 due_date 顺延一天，保留
/// interval_days/interval_index/history，status 统一置 pending，插一条 L1 调整记录。
/// history 字符串原样回写——Python 侧是 json.loads→json.dumps(ensure_ascii=False)，
/// 对已规范化的存量值是恒等的；原样透传可保证逐字节一致，避免 serde 压缩空格。
pub async fn review_defer(pool: &SqlitePool, review_id: i64, from: D) -> Value {
    // 路由层先查存在性；defer_review 内部在事务里再查一次（防竞态），此处两步对齐。
    let row = sqlx::query(
        "SELECT profile_id, interval_days, interval_index, history \
         FROM reviews WHERE id=?",
    )
    .bind(review_id)
    .fetch_optional(pool)
    .await;
    let row = match row {
        Ok(Some(r)) => r,
        _ => return json!({"__status": 404, "detail": "复习不存在"}),
    };
    let pid: String = row.try_get("profile_id").unwrap_or_default();
    if let Err(msg) = ensure_unlocked(pool, &pid).await {
        return json!({"__status": 423, "detail": msg});
    }

    let target = from.add(1).iso();
    let interval_days: i64 = row.try_get("interval_days").unwrap_or(1);
    let interval_index: i64 = row.try_get("interval_index").unwrap_or(0);
    let history: String = row.try_get("history").unwrap_or_else(|_| "[]".into());

    let mut tx: Tx<'_> = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return json!({"__status": 500, "detail": "数据库繁忙"}),
    };
    let _ = sqlx::query(
        "UPDATE reviews SET due_date=?, interval_days=?, interval_index=?, \
         history=?, status='pending' WHERE id=?",
    )
    .bind(&target)
    .bind(interval_days)
    .bind(interval_index)
    .bind(&history)
    .bind(review_id)
    .execute(&mut *tx)
    .await;
    let _ = sqlx::query(
        "INSERT INTO adjustments \
         (profile_id, task_id, review_id, reason, level, from_date, to_date) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(&pid)
    .bind::<Option<i64>>(None)
    .bind(review_id)
    .bind("复习超出独立复习池，顺延次日")
    .bind("L1")
    .bind(from.iso())
    .bind(&target)
    .execute(&mut *tx)
    .await;
    let _ = tx.commit().await;
    json!({"ok": true, "review_id": review_id, "status": "deferred", "new_date": target})
}

/// 供 main.rs 把 __status 还原为真实 HTTP 状态码；无 __status 则 200。
pub fn response_with_status(v: Value) -> axum::response::Response {
    use axum::response::IntoResponse;
    if let Some(code) = v.get("__status").and_then(|x| x.as_u64()) {
        let mut obj = v.as_object().cloned().unwrap_or_default();
        obj.remove("__status");
        return (
            axum::http::StatusCode::from_u16(code as u16).unwrap_or(axum::http::StatusCode::OK),
            axum::Json(Value::Object(obj)),
        )
            .into_response();
    }
    axum::Json(v).into_response()
}

fn word_key(word: &str) -> String {
    word.trim()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase()
}

fn parse_word_token_short(token: &str) -> (String, String) {
    let text = token.trim();
    if text.starts_with('{') && text.ends_with('}') {
        let dq = text.replace('\'', "\"");
        if let Ok(v) = serde_json::from_str::<Value>(&dq) {
            if let Some(o) = v.as_object() {
                return (
                    jstr(o.get("word")).trim().to_string(),
                    jstr(o.get("tier")).to_uppercase(),
                );
            }
        }
    }
    let parts: Vec<&str> = text
        .split('·')
        .map(|p| p.trim())
        .filter(|p| !p.is_empty())
        .collect();
    let word = parts.first().copied().unwrap_or("").to_string();
    let tier = parts
        .iter()
        .skip(1)
        .find(|p| {
            let u = p.to_uppercase();
            u == "T1" || u == "T2" || u == "T3"
        })
        .map(|p| p.to_uppercase())
        .unwrap_or_default();
    (word, tier)
}

#[cfg(test)]
mod write_tests {
    use super::*;

    #[test]
    fn clean_name_trims_and_truncates_by_char() {
        assert_eq!(clean_name("  hello  "), "hello");
        // 按字符（非字节）截断：20 个中文字符占 60 字节，不能被截成半个字。
        let cn = "一二三四五六七八九十一二三四五六七八九十";
        assert_eq!(clean_name(cn).chars().count(), 20);
        let long = "abcdefghijklmnopqrstuvwxyz";
        assert_eq!(clean_name(long), "abcdefghijklmnopqrst");
    }

    #[test]
    fn rand_hex8_is_8_hex_digits() {
        let id = rand_hex8();
        assert_eq!(id.len(), 8);
        assert!(
            id.chars().all(|c| c.is_ascii_hexdigit()),
            "非十六进制: {id}"
        );
    }

    #[test]
    fn local_stamp_format() {
        let s = local_stamp();
        // YYYYMMDD_HHMMSS
        assert_eq!(s.len(), 15, "时间戳长度不符: {s}");
        assert_eq!(s.as_bytes()[8], b'_');
        assert!(s[..8].chars().all(|c| c.is_ascii_digit()));
        assert!(s[9..].chars().all(|c| c.is_ascii_digit()));
    }

    #[test]
    fn word_key_normalizes_whitespace_and_case() {
        assert_eq!(word_key("  Hello   World  "), "hello world");
        assert_eq!(word_key("A\tB  C"), "a b c");
        assert_eq!(word_key(""), "");
    }

    #[test]
    fn parse_word_token_short_formats() {
        // 短格式 word·tier
        assert_eq!(
            parse_word_token_short("苹果·T2"),
            ("苹果".into(), "T2".into())
        );
        assert_eq!(
            parse_word_token_short("  香蕉 · t1  "),
            ("香蕉".into(), "T1".into())
        );
        // 无 tier
        assert_eq!(parse_word_token_short("橘子"), ("橘子".into(), "".into()));
        // JSON 对象（双引号）
        assert_eq!(
            parse_word_token_short(r#"{"word":"梨","tier":"t3"}"#),
            ("梨".into(), "T3".into())
        );
        // Python dict 字符串（单引号）
        assert_eq!(
            parse_word_token_short("{'word': '桃', 'tier': 'T1'}"),
            ("桃".into(), "T1".into())
        );
    }

    #[tokio::test]
    async fn response_with_status_strips_marker_and_sets_code() {
        // 404：去掉 __status，状态码 = 404，body 只剩 detail（对拍已确认的契约）。
        let resp = response_with_status(json!({"__status": 404, "detail": "档案不存在"}));
        assert_eq!(resp.status(), axum::http::StatusCode::NOT_FOUND);
        let body = axum::body::to_bytes(resp.into_body(), 1024).await.unwrap();
        let v: Value = serde_json::from_slice(&body).unwrap();
        assert!(v.get("__status").is_none(), "__status 必须被剥离");
        assert_eq!(v.get("detail").and_then(|x| x.as_str()), Some("档案不存在"));

        // 423 计划锁
        let resp = response_with_status(json!({"__status": 423, "detail": "计划已锁定"}));
        assert_eq!(resp.status(), axum::http::StatusCode::LOCKED);

        // 无 __status：200 且 body 原样
        let resp = response_with_status(json!({"ok": true, "backup": "x.db"}));
        assert_eq!(resp.status(), axum::http::StatusCode::OK);
        let body = axum::body::to_bytes(resp.into_body(), 1024).await.unwrap();
        let v: Value = serde_json::from_slice(&body).unwrap();
        assert_eq!(v.get("ok").and_then(|x| x.as_bool()), Some(true));
    }
}
