//! 第 3 批：POST /api/study/log 的 Rust 实现。
//! 对齐 Python routes/plan.py::study_log 与 scheduler.py 的
//! complete_task / _seed_word_reviews / review_done 状态机。
//!
//! 关键约束：
//! - 四分支优先级照搬 Python：task_id && complete/partial → review_id && review → generic log；
//! - complete / partial / review 各自单事务（BEGIN IMMEDIATE 语义），generic 单条写；
//! - history 用 Python json.dumps(ensure_ascii=False) 默认空格风格落库，逐字节可比；
//! - 幂等：review 已 done / 同日同结果不改库、返回附加标记。
use crate::days::D;
use crate::db::{row_to_value, MASTERY_COLS, REVIEW_COLS, TASK_COLS};
use crate::misc_routes::{parse_word_token, word_key};
use crate::write_routes::ensure_unlocked;
use serde_json::{json, Map, Value};
use sqlx::{SqlitePool, Transaction};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

const INTERVALS: [i64; 8] = [1, 2, 4, 7, 15, 30, 60, 120];
const REVIEW_DURATION_MIN: i64 = 3;
const REVIEW_HISTORY_KEEP: usize = 8;

/// Python json.dumps(value, ensure_ascii=False) 的默认风格：", " / ": " 分隔。
/// 仅用于落库字符串（history）的逐字节对齐；响应走 serde 由对拍脚本归一化比对。
pub(crate) fn py_json(v: &Value) -> String {
    match v {
        Value::Null => "null".to_string(),
        Value::Bool(b) => b.to_string(),
        Value::Number(n) => n.to_string(),
        Value::String(s) => {
            let mut out = String::with_capacity(s.len() + 2);
            out.push('"');
            for c in s.chars() {
                match c {
                    '"' => out.push_str("\\\""),
                    '\\' => out.push_str("\\\\"),
                    '\n' => out.push_str("\\n"),
                    '\r' => out.push_str("\\r"),
                    '\t' => out.push_str("\\t"),
                    '\u{08}' => out.push_str("\\b"),
                    '\u{0c}' => out.push_str("\\f"),
                    c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
                    c => out.push(c),
                }
            }
            out.push('"');
            out
        }
        Value::Array(a) => {
            let parts: Vec<String> = a.iter().map(py_json).collect();
            format!("[{}]", parts.join(", "))
        }
        Value::Object(m) => {
            let parts: Vec<String> = m
                .iter()
                .map(|(k, v)| format!("{}: {}", py_json(&Value::String(k.clone())), py_json(v)))
                .collect();
            format!("{{{}}}", parts.join(", "))
        }
    }
}

fn err(status: u16, detail: impl Into<String>) -> Value {
    json!({"__status": status, "detail": detail.into()})
}

async fn get_task_tx(tx: &mut Tx<'_>, task_id: i64) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM tasks WHERE id=?")
        .bind(task_id)
        .fetch_optional(&mut **tx)
        .await
        .ok()??;
    Some(row_to_value(&row, TASK_COLS))
}

async fn get_review_tx(tx: &mut Tx<'_>, review_id: i64) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM reviews WHERE id=?")
        .bind(review_id)
        .fetch_optional(&mut **tx)
        .await
        .ok()??;
    Some(row_to_value(&row, REVIEW_COLS))
}

async fn get_word_mastery_tx(tx: &mut Tx<'_>, pid: &str, key: &str) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?")
        .bind(pid)
        .bind(key)
        .fetch_optional(&mut **tx)
        .await
        .ok()??;
    Some(row_to_value(&row, MASTERY_COLS))
}

async fn word_has_pending_review_tx(tx: &mut Tx<'_>, pid: &str, key: &str) -> bool {
    sqlx::query(
        "SELECT 1 FROM reviews WHERE profile_id=? AND word_key=? AND status='pending' LIMIT 1",
    )
    .bind(pid)
    .bind(key)
    .fetch_optional(&mut **tx)
    .await
    .ok()
    .flatten()
    .is_some()
}

pub(crate) fn is_demo(task: &Value) -> bool {
    let meta = crate::db::parse_json_object(&crate::db::jstr(task.get("meta")));
    meta.get("demo")
        .map(|v| match v {
            Value::Bool(b) => *b,
            Value::Number(n) => n.as_i64().unwrap_or(0) != 0,
            Value::String(s) => !s.is_empty() && s != "false" && s != "0",
            _ => false,
        })
        .unwrap_or(false)
}

/// 对齐 scheduler._seed_word_reviews：返回本次派生的词键列表。
async fn seed_word_reviews(tx: &mut Tx<'_>, task: &Value, when: D) -> Result<Vec<String>, String> {
    let meta = crate::db::parse_json_object(&crate::db::jstr(task.get("meta")));
    let mut tokens: Vec<Value> = Vec::new();
    if let Some(arr) = meta.get("words").and_then(|v| v.as_array()) {
        tokens.extend(arr.iter().cloned());
    }
    if let Some(arr) = meta.get("review_words").and_then(|v| v.as_array()) {
        tokens.extend(arr.iter().cloned());
    }
    let pid = crate::db::jstr(task.get("profile_id"));
    let plan_id = crate::db::jstr(task.get("plan_id"));
    let task_id = crate::db::jint(task.get("id"));
    let due = when.add(INTERVALS[0]).iso();

    let mut seen: Vec<String> = Vec::new();
    let mut seeded: Vec<String> = Vec::new();
    for token in &tokens {
        let (word, tier) = parse_word_token(token);
        let key = word_key(&word);
        if key.is_empty() || seen.contains(&key) {
            continue;
        }
        seen.push(key.clone());
        if let Some(row) = get_word_mastery_tx(tx, &pid, &key).await {
            if crate::db::jstr(row.get("status")) == "known" {
                continue;
            }
        }
        if word_has_pending_review_tx(tx, &pid, &key).await {
            continue;
        }
        sqlx::query(
            "INSERT INTO reviews (plan_id, profile_id, source_task_id, due_date, \
             interval_days, interval_index, duration_min, history, word_key) \
             VALUES (?,?,?,?,?,?,?,?,?)",
        )
        .bind(&plan_id)
        .bind(&pid)
        .bind(task_id)
        .bind(&due)
        .bind(INTERVALS[0])
        .bind(0i64)
        .bind(REVIEW_DURATION_MIN)
        .bind("[]")
        .bind(&key)
        .execute(&mut **tx)
        .await
        .map_err(|e| e.to_string())?;
        // 对齐 db.upsert_learning_word：known 保持，其它字段按 excluded 覆盖规则更新。
        sqlx::query(
            "INSERT INTO word_mastery \
             (profile_id, word_key, word, tier, status, next_due_at, source_task_id, \
              created_at, updated_at) \
             VALUES (?,?,?,?, 'learning', ?, ?, datetime('now'), datetime('now')) \
             ON CONFLICT(profile_id, word_key) DO UPDATE SET \
               word=excluded.word, \
               tier=CASE WHEN excluded.tier<>'' THEN excluded.tier \
                         ELSE word_mastery.tier END, \
               next_due_at=excluded.next_due_at, \
               source_task_id=CASE WHEN excluded.source_task_id>0 \
                                   THEN excluded.source_task_id \
                                   ELSE word_mastery.source_task_id END, \
               updated_at=datetime('now') \
             WHERE word_mastery.status<>'known'",
        )
        .bind(&pid)
        .bind(&key)
        .bind(&word)
        .bind(&tier)
        .bind(&due)
        .bind(task_id)
        .execute(&mut **tx)
        .await
        .map_err(|e| e.to_string())?;
        seeded.push(key);
    }
    Ok(seeded)
}

// 参数个数与 Python db.insert_log 的 8 字段一一对应，不为凑 lint 改签名。
#[allow(clippy::too_many_arguments)]
async fn insert_log_tx(
    tx: &mut Tx<'_>,
    pid: &str,
    date: &str,
    task_id: Option<i64>,
    review_id: Option<i64>,
    action: &str,
    result: Option<&str>,
    note: &str,
) -> Result<(), String> {
    sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(pid)
    .bind(date)
    .bind(task_id)
    .bind(review_id)
    .bind(action)
    .bind(result)
    .bind(note)
    .execute(&mut **tx)
    .await
    .map_err(|e| e.to_string())?;
    Ok(())
}

/// insert_log_tx 的 pub(crate) 别名，供 scheduler_state（mark_known）复用。
/// 参数与 Python db.insert_log 的 8 字段一一对应。
#[allow(clippy::too_many_arguments)]
pub(crate) async fn insert_log_tx_pub(
    tx: &mut Tx<'_>,
    pid: &str,
    date: &str,
    task_id: Option<i64>,
    review_id: Option<i64>,
    action: &str,
    result: Option<&str>,
    note: &str,
) -> Result<(), String> {
    insert_log_tx(tx, pid, date, task_id, review_id, action, result, note).await
}

/// 对齐 scheduler.complete_task：状态、词级复习、日志在单事务内完成。
/// pub(crate)：第 4 批 slot/recalculate/progress 的完成判定复用同一状态机。
pub(crate) async fn complete_task(
    pool: &SqlitePool,
    task_id: i64,
    when: D,
    mastery: Option<&str>,
) -> Result<Value, Value> {
    let mut tx = pool.begin().await.map_err(|_| err(500, "数据库繁忙"))?;
    let task = match get_task_tx(&mut tx, task_id).await {
        Some(t) => t,
        None => return Err(err(400, format!("任务不存在：{}", task_id))),
    };
    let mut seeded: Vec<String> = Vec::new();
    if crate::db::jstr(task.get("status")) != "done" {
        sqlx::query("UPDATE tasks SET status='done' WHERE id=?")
            .bind(task_id)
            .execute(&mut *tx)
            .await
            .map_err(|e| err(500, e.to_string()))?;
        seeded = seed_word_reviews(&mut tx, &task, when)
            .await
            .map_err(|e| err(500, e))?;
        let pid = crate::db::jstr(task.get("profile_id"));
        let note = crate::db::jstr(task.get("resource_ref"));
        insert_log_tx(
            &mut tx,
            &pid,
            &when.iso(),
            Some(task_id),
            None,
            "complete",
            mastery,
            &note,
        )
        .await
        .map_err(|e| err(500, e))?;
    }
    tx.commit().await.map_err(|e| err(500, e.to_string()))?;
    Ok(json!({
        "ok": true,
        "task_id": task_id,
        "review_due": if seeded.is_empty() { Value::Null } else { Value::String(when.add(INTERVALS[0]).iso()) },
        "word_reviews": seeded,
    }))
}

/// 对齐 scheduler.review_done：三档反馈推进 + 幂等 + 词级计数。
async fn review_done(
    pool: &SqlitePool,
    review_id: i64,
    result: &str,
    when: D,
) -> Result<Value, Value> {
    let mut tx = pool.begin().await.map_err(|_| err(500, "数据库繁忙"))?;
    let review = match get_review_tx(&mut tx, review_id).await {
        Some(r) => r,
        None => return Err(err(400, format!("复习项不存在：{}", review_id))),
    };
    let status0 = crate::db::jstr(review.get("status"));
    let due0 = crate::db::jstr(review.get("due_date"));
    let interval0 = crate::db::jint(review.get("interval_days"));
    let idx0 = crate::db::jint(review.get("interval_index"));

    if status0 == "done" {
        tx.commit().await.map_err(|e| err(500, e.to_string()))?;
        return Ok(json!({
            "ok": true, "review_id": review_id, "status": "done",
            "graduated": true, "already_graduated": true,
            "next_due": due0, "interval_days": interval0, "interval_index": idx0,
        }));
    }

    let mut history: Vec<Value> = {
        let raw = crate::db::jstr(review.get("history"));
        serde_json::from_str(&raw).unwrap_or_else(|_| Vec::new())
    };
    let today = when.iso();
    if let Some(last) = history.last() {
        if crate::db::jstr(last.get("date")) == today
            && crate::db::jstr(last.get("result")) == result
        {
            tx.commit().await.map_err(|e| err(500, e.to_string()))?;
            return Ok(json!({
                "ok": true, "review_id": review_id, "status": status0,
                "graduated": false, "duplicate": true,
                "next_due": due0, "interval_days": interval0, "interval_index": idx0,
            }));
        }
    }

    let mut entry = Map::new();
    entry.insert("date".to_string(), Value::String(today.clone()));
    entry.insert("result".to_string(), Value::String(result.to_string()));
    history.push(Value::Object(entry));
    if history.len() > REVIEW_HISTORY_KEEP {
        let start = history.len() - REVIEW_HISTORY_KEEP;
        history = history[start..].to_vec();
    }

    let bucket = if result == "remember" || result == "fuzzy" {
        result
    } else {
        "forgot"
    };
    let (mut rc, mut fc, mut gc) = (
        crate::db::jint(review.get("remember_cnt")),
        crate::db::jint(review.get("fuzzy_cnt")),
        crate::db::jint(review.get("forgot_cnt")),
    );
    match bucket {
        "remember" => rc += 1,
        "fuzzy" => fc += 1,
        _ => gc += 1,
    }

    let mut idx = idx0;
    let mut status = "pending".to_string();
    let interval: i64;
    if result == "remember" {
        let recent: Vec<String> = history
            .iter()
            .rev()
            .take(2)
            .map(|h| crate::db::jstr(h.get("result")))
            .collect();
        let consecutive = recent.len() == 2 && recent.iter().all(|x| x == "remember");
        if (idx >= 5 && consecutive) || idx >= (INTERVALS.len() as i64) - 1 {
            status = "done".to_string();
            interval = INTERVALS[idx as usize];
        } else {
            idx += 1;
            interval = INTERVALS[idx as usize];
        }
    } else if result == "fuzzy" {
        idx = (idx - 1).max(0);
        interval = INTERVALS[idx as usize];
    } else {
        idx = 0;
        interval = 1;
    }
    let due = when.add(interval).iso();
    let history_raw = py_json(&Value::Array(history));

    sqlx::query(
        "UPDATE reviews SET due_date=?, interval_days=?, interval_index=?, \
         history=?, status=?, remember_cnt=?, fuzzy_cnt=?, forgot_cnt=? WHERE id=?",
    )
    .bind(&due)
    .bind(interval)
    .bind(idx)
    .bind(&history_raw)
    .bind(&status)
    .bind(rc)
    .bind(fc)
    .bind(gc)
    .bind(review_id)
    .execute(&mut *tx)
    .await
    .map_err(|e| err(500, e.to_string()))?;

    let pid = crate::db::jstr(review.get("profile_id"));
    insert_log_tx(
        &mut tx,
        &pid,
        &today,
        None,
        Some(review_id),
        "review",
        Some(result),
        "",
    )
    .await
    .map_err(|e| err(500, e))?;

    let word_key = crate::db::jstr(review.get("word_key")).trim().to_string();
    if !word_key.is_empty() {
        let next_due: Option<String> = if status == "done" {
            None
        } else {
            Some(due.clone())
        };
        sqlx::query(
            "UPDATE word_mastery SET review_count=review_count+1, last_review_at=?, \
             next_due_at=?, updated_at=datetime('now') \
             WHERE profile_id=? AND word_key=?",
        )
        .bind(&today)
        .bind(next_due)
        .bind(&pid)
        .bind(&word_key)
        .execute(&mut *tx)
        .await
        .map_err(|e| err(500, e.to_string()))?;
    }
    tx.commit().await.map_err(|e| err(500, e.to_string()))?;
    Ok(json!({
        "ok": true, "review_id": review_id, "next_due": due,
        "interval_days": interval, "interval_index": idx, "status": status,
        "graduated": status == "done",
    }))
}

/// 对齐 routes/plan.py::study_log 四分支调度。
pub async fn study_log(pool: &SqlitePool, body: &Value) -> Value {
    let action = crate::db::jstr(body.get("action"));
    let task_id = body.get("task_id").and_then(|v| v.as_i64()).unwrap_or(0);
    let review_id = body.get("review_id").and_then(|v| v.as_i64()).unwrap_or(0);
    let date_raw = crate::db::jstr(body.get("date"));
    if date_raw.is_empty() {
        return err(422, "date 必填");
    }
    let when = D::parse(&date_raw);
    let pid = match body
        .get("profile_id")
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty())
    {
        Some(s) => s.to_string(),
        None => crate::db::default_profile_id(pool).await,
    };
    let note = crate::db::jstr(body.get("note"));
    let result = body
        .get("result")
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty());
    let mastery = body
        .get("mastery")
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty());

    // 分支 1：task_id && action∈{complete,partial}
    if task_id != 0 && (action == "complete" || action == "partial") {
        let t0 = crate::db::get_task(pool, task_id).await;
        if let Some(t) = &t0 {
            if let Err(msg) = ensure_unlocked(pool, &crate::db::jstr(t.get("profile_id"))).await {
                return err(423, msg);
            }
            if is_demo(t) {
                return err(400, "演示任务不可完成");
            }
        }
        if action == "complete" {
            return match complete_task(pool, task_id, when, mastery).await {
                Ok(v) => v,
                Err(e) => e,
            };
        }
        let mut tx = match pool.begin().await {
            Ok(t) => t,
            Err(_) => return err(500, "数据库繁忙"),
        };
        let tpid = t0
            .as_ref()
            .map(|t| crate::db::jstr(t.get("profile_id")))
            .unwrap_or_else(|| pid.clone());
        if let Err(e) = insert_log_tx(
            &mut tx,
            &tpid,
            &when.iso(),
            Some(task_id),
            None,
            "partial",
            None,
            &note,
        )
        .await
        {
            return err(500, e);
        }
        if let Err(e) = sqlx::query("UPDATE tasks SET status='partial' WHERE id=?")
            .bind(task_id)
            .execute(&mut *tx)
            .await
        {
            return err(500, e.to_string());
        }
        if let Err(e) = tx.commit().await {
            return err(500, e.to_string());
        }
        return json!({"ok": true, "task_id": task_id, "status": "partial"});
    }

    // 分支 2：review_id && action=="review"
    if review_id != 0 && action == "review" {
        let r0 = sqlx::query("SELECT * FROM reviews WHERE id=?")
            .bind(review_id)
            .fetch_optional(pool)
            .await
            .ok()
            .flatten();
        let mut demo = false;
        if let Some(row) = &r0 {
            let r = row_to_value(row, REVIEW_COLS);
            let rpid = crate::db::jstr(r.get("profile_id"));
            if let Err(msg) = ensure_unlocked(pool, &rpid).await {
                return err(423, msg);
            }
            let src_id = crate::db::jint(r.get("source_task_id"));
            if let Some(s) = crate::db::get_task(pool, src_id).await {
                demo = is_demo(&s);
            }
        }
        if demo {
            return err(400, "演示复习不可反馈");
        }
        return match review_done(pool, review_id, result.unwrap_or("remember"), when).await {
            Ok(v) => v,
            Err(e) => e,
        };
    }

    // 分支 3：generic log（含 action=skip 的普通记录）
    let mut tx = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return err(500, "数据库繁忙"),
    };
    let tid = if task_id == 0 { None } else { Some(task_id) };
    let rid = if review_id == 0 {
        None
    } else {
        Some(review_id)
    };
    if let Err(e) =
        insert_log_tx(&mut tx, &pid, &when.iso(), tid, rid, &action, result, &note).await
    {
        return err(500, e);
    }
    if let Err(e) = tx.commit().await {
        return err(500, e.to_string());
    }
    json!({"ok": true})
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn py_json_matches_python_default_style() {
        let v = json!([{"date": "2026-01-01", "result": "remember"}, {"date": "2026-01-02", "result": "fuzzy"}]);
        assert_eq!(
            py_json(&v),
            r#"[{"date": "2026-01-01", "result": "remember"}, {"date": "2026-01-02", "result": "fuzzy"}]"#
        );
    }

    #[test]
    fn py_json_escapes_and_unicode() {
        assert_eq!(py_json(&json!("a\"b\\c\n词")), r#""a\"b\\c\n词""#);
        assert_eq!(
            py_json(&json!({"x": 1, "y": null})),
            r#"{"x": 1, "y": null}"#
        );
    }

    #[test]
    fn interval_index_bounds() {
        assert_eq!(INTERVALS[0], 1);
        assert_eq!(INTERVALS[7], 120);
        assert_eq!(INTERVALS[INTERVALS.len() - 1], 120);
    }
}
