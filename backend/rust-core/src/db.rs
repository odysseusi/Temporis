//! SQLite 数据访问辅助：把 sqlx::Row 转成 serde_json::Value（对齐 Python 的 dict(row)）。
//! 所有业务计算用 Value 承载，保证字段顺序/类型/nullable 与 Python 一致。
use serde_json::{json, Map, Value};
use sqlx::sqlite::SqliteRow;
use sqlx::{Row, SqlitePool};

/// 从一行里按列名取值。整数→i64，实数→f64，文本→String，NULL→Null，BLOB→Null。
/// 列名清单由调用方给出（对齐 PRAGMA table_info 的顺序，Python dict 保序）。
pub fn row_to_value(row: &SqliteRow, cols: &[&str]) -> Value {
    let mut m = Map::new();
    for c in cols {
        let v: Value = match row.try_get::<Option<String>, _>(*c) {
            Ok(Some(s)) => Value::String(s),
            Ok(None) => {
                // NULL：先用 i64/f64 尝试（sqlx 对 SQLite 数值列存的是 INTEGER/REAL）
                if let Ok(Some(n)) = row.try_get::<Option<i64>, _>(*c) {
                    json!(n)
                } else if let Ok(Some(f)) = row.try_get::<Option<f64>, _>(*c) {
                    json!(f)
                } else {
                    Value::Null
                }
            }
            Err(_) => {
                if let Ok(n) = row.try_get::<i64, _>(*c) {
                    json!(n)
                } else if let Ok(f) = row.try_get::<f64, _>(*c) {
                    json!(f)
                } else {
                    Value::Null
                }
            }
        };
        m.insert((*c).to_string(), v);
    }
    Value::Object(m)
}

pub const PLAN_COLS: &[&str] = &[
    "plan_id",
    "version",
    "profile_id",
    "start_date",
    "end_date",
    "daily_budget_min",
    "max_budget_min",
    "buffer_days",
    "hard_deadline",
    "rest_dates",
    "raw_json",
    "created_at",
    "relative_schedule",
];
pub const TASK_COLS: &[&str] = &[
    "id",
    "plan_id",
    "version",
    "profile_id",
    "task_key",
    "task_date",
    "kind",
    "title",
    "resource_ref",
    "duration_min",
    "sequence_group",
    "depends_on",
    "meta",
    "status",
];
pub const REVIEW_COLS: &[&str] = &[
    "id",
    "plan_id",
    "profile_id",
    "source_task_id",
    "due_date",
    "interval_days",
    "interval_index",
    "duration_min",
    "status",
    "history",
    "remember_cnt",
    "fuzzy_cnt",
    "forgot_cnt",
    "created_at",
    "word_key",
];
pub const LOG_COLS: &[&str] = &[
    "id",
    "profile_id",
    "date",
    "task_id",
    "review_id",
    "action",
    "result",
    "note",
    "created_at",
];
pub const ADJ_COLS: &[&str] = &[
    "id",
    "profile_id",
    "task_id",
    "review_id",
    "reason",
    "level",
    "from_date",
    "to_date",
    "created_at",
];
pub const PROFILE_COLS: &[&str] = &["id", "name", "color", "avatar", "created_at"];
pub const MASTERY_COLS: &[&str] = &[
    "id",
    "profile_id",
    "word_key",
    "word",
    "tier",
    "status",
    "known_at",
    "review_count",
    "next_due_at",
    "last_review_at",
    "source_task_id",
    "created_at",
    "updated_at",
];
pub const PROGRESS_COLS: &[&str] = &[
    "id",
    "profile_id",
    "task_id",
    "position_sec",
    "duration_sec",
    "effective_sec",
    "playback_rate",
    "created_at",
];

fn sval(v: &Value) -> String {
    match v {
        Value::String(s) => s.clone(),
        _ => String::new(),
    }
}
fn ival(v: &Value) -> i64 {
    match v {
        Value::Number(n) => n.as_i64().unwrap_or(0),
        Value::String(s) => s.parse().unwrap_or(0),
        _ => 0,
    }
}

pub async fn default_profile_id(pool: &SqlitePool) -> String {
    if let Ok(Some(row)) =
        sqlx::query("SELECT value FROM app_settings WHERE key = 'default_profile'")
            .fetch_optional(pool)
            .await
    {
        if let Ok(Some(v)) = row.try_get::<Option<String>, _>("value") {
            if !v.is_empty() {
                return v;
            }
        }
    }
    if let Ok(Some(row)) = sqlx::query("SELECT id FROM profiles ORDER BY created_at, id LIMIT 1")
        .fetch_optional(pool)
        .await
    {
        if let Ok(id) = row.try_get::<String, _>("id") {
            return id;
        }
    }
    "p-kids".to_string()
}

pub async fn get_active_plan(pool: &SqlitePool, profile_id: &str) -> Option<Value> {
    let row = sqlx::query(
        "SELECT * FROM plans WHERE profile_id=? ORDER BY created_at DESC, version DESC LIMIT 1",
    )
    .bind(profile_id)
    .fetch_optional(pool)
    .await
    .ok()??;
    Some(row_to_value(&row, PLAN_COLS))
}

/// 对齐 db.get_tasks：默认排除 archived，可选按日期/状态/plan_id/version 过滤，ORDER BY task_date,id。
pub async fn get_tasks(
    pool: &SqlitePool,
    profile_id: &str,
    task_date: Option<&str>,
    statuses: &[&str],
    plan_id: Option<&str>,
    version: Option<i64>,
    include_archived: bool,
) -> Vec<Value> {
    let mut sql = String::from("SELECT * FROM tasks WHERE profile_id=?");
    if !include_archived && !statuses.iter().any(|s| *s == "archived") {
        sql.push_str(" AND status!='archived'");
    }
    if task_date.is_some() {
        sql.push_str(" AND task_date=?");
    }
    if !statuses.is_empty() {
        sql.push_str(&format!(
            " AND status IN ({})",
            vec!["?"; statuses.len()].join(",")
        ));
    }
    if plan_id.is_some() {
        sql.push_str(" AND plan_id=?");
    }
    if version.is_some() {
        sql.push_str(" AND version=?");
    }
    sql.push_str(" ORDER BY task_date, id");

    let mut q = sqlx::query(&sql).bind(profile_id);
    if let Some(d) = task_date {
        q = q.bind(d);
    }
    for st in statuses {
        q = q.bind(*st);
    }
    if let Some(p) = plan_id {
        q = q.bind(p);
    }
    if let Some(v) = version {
        q = q.bind(v);
    }
    match q.fetch_all(pool).await {
        Ok(rows) => rows.iter().map(|r| row_to_value(r, TASK_COLS)).collect(),
        Err(_) => vec![],
    }
}

pub async fn get_reviews(pool: &SqlitePool, profile_id: &str, statuses: &[&str]) -> Vec<Value> {
    let mut sql = String::from("SELECT * FROM reviews WHERE profile_id=?");
    if !statuses.is_empty() {
        sql.push_str(&format!(
            " AND status IN ({})",
            vec!["?"; statuses.len()].join(",")
        ));
    }
    sql.push_str(" ORDER BY due_date ASC, id ASC");
    let mut q = sqlx::query(&sql).bind(profile_id);
    for st in statuses {
        q = q.bind(*st);
    }
    match q.fetch_all(pool).await {
        Ok(rows) => rows.iter().map(|r| row_to_value(r, REVIEW_COLS)).collect(),
        Err(_) => vec![],
    }
}

/// 对齐 db.get_overdue_tasks：task_date < before_date 且 pending/in_progress，ORDER BY task_date,id。
pub async fn get_overdue_tasks_tx(
    tx: &mut sqlx::Transaction<'_, sqlx::Sqlite>,
    profile_id: &str,
    before_date: &str,
    plan_id: &str,
    version: i64,
) -> Vec<Value> {
    let rows = sqlx::query(
        "SELECT * FROM tasks WHERE profile_id=? AND task_date<? \
         AND status IN ('pending','in_progress') AND plan_id=? AND version=? \
         ORDER BY task_date, id",
    )
    .bind(profile_id)
    .bind(before_date)
    .bind(plan_id)
    .bind(version)
    .fetch_all(&mut **tx)
    .await;
    match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, TASK_COLS)).collect(),
        Err(_) => vec![],
    }
}

/// 对齐 db.get_reviews(due_before=..., statuses)：due_date<=before，ORDER BY due_date,id。
pub async fn get_reviews_due_tx(
    tx: &mut sqlx::Transaction<'_, sqlx::Sqlite>,
    profile_id: &str,
    due_before: &str,
) -> Vec<Value> {
    let rows = sqlx::query(
        "SELECT * FROM reviews WHERE profile_id=? AND due_date<=? AND status='pending' \
         ORDER BY due_date ASC, id ASC",
    )
    .bind(profile_id)
    .bind(due_before)
    .fetch_all(&mut **tx)
    .await;
    match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, REVIEW_COLS)).collect(),
        Err(_) => vec![],
    }
}

/// 对齐 db.get_adjustments 的条数（recalculate 的 adjustment_count）。
pub async fn count_adjustments_tx(
    tx: &mut sqlx::Transaction<'_, sqlx::Sqlite>,
    profile_id: &str,
) -> usize {
    sqlx::query_scalar::<_, i64>("SELECT COUNT(*) FROM adjustments WHERE profile_id=?")
        .bind(profile_id)
        .fetch_one(&mut **tx)
        .await
        .unwrap_or(0) as usize
}

/// 对齐 db.get_active_plan 的事务版（recalculate 单事务内取活动课表）。
pub async fn get_active_plan_tx(
    tx: &mut sqlx::Transaction<'_, sqlx::Sqlite>,
    profile_id: &str,
) -> Option<Value> {
    let row = sqlx::query(
        "SELECT * FROM plans WHERE profile_id=? ORDER BY created_at DESC, version DESC LIMIT 1",
    )
    .bind(profile_id)
    .fetch_optional(&mut **tx)
    .await
    .ok()??;
    Some(row_to_value(&row, PLAN_COLS))
}

/// 对齐 db._setting_int(conn, key, default, 0, 240)：事务内读整数设置。
pub fn setting_int_tx(tx_value: Option<&Value>, default: i64) -> i64 {
    match tx_value {
        Some(Value::String(s)) => s.parse::<i64>().unwrap_or(default).max(0).min(240),
        Some(Value::Number(n)) => n.as_i64().unwrap_or(default).max(0).min(240),
        _ => default,
    }
}

/// 对齐 db.get_plan(conn, plan_id, version, profile_id)：按计划键取指定档案的课表。
pub async fn get_plan_by_key_tx(
    tx: &mut sqlx::Transaction<'_, sqlx::Sqlite>,
    plan_id: &str,
    version: i64,
    profile_id: &str,
) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM plans WHERE plan_id=? AND version=? AND profile_id=?")
        .bind(plan_id)
        .bind(version)
        .bind(profile_id)
        .fetch_optional(&mut **tx)
        .await
        .ok()??;
    Some(row_to_value(&row, PLAN_COLS))
}

pub fn jstr(v: Option<&Value>) -> String {
    v.map(sval).unwrap_or_default()
}
pub fn jint(v: Option<&Value>) -> i64 {
    v.map(ival).unwrap_or(0)
}
pub fn jf64(v: Option<&Value>) -> f64 {
    match v {
        Some(Value::Number(n)) => n.as_f64().unwrap_or(0.0),
        Some(Value::String(s)) => s.parse().unwrap_or(0.0),
        _ => 0.0,
    }
}

/// Python json.loads(task["meta"] or "{}")，失败回空对象。
pub fn parse_json_object(raw: &str) -> Value {
    serde_json::from_str(raw).unwrap_or_else(|_| json!({}))
}
pub async fn get_task(pool: &SqlitePool, task_id: i64) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM tasks WHERE id=?")
        .bind(task_id)
        .fetch_optional(pool)
        .await
        .ok()??;
    Some(row_to_value(&row, TASK_COLS))
}

pub async fn get_logs_date(pool: &SqlitePool, pid: &str, date_str: &str) -> Vec<Value> {
    let rows =
        sqlx::query("SELECT * FROM study_logs WHERE profile_id=? AND date=? ORDER BY id DESC")
            .bind(pid)
            .bind(date_str)
            .fetch_all(pool)
            .await;
    match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, LOG_COLS)).collect(),
        Err(_) => vec![],
    }
}

pub async fn get_word_mastery(pool: &SqlitePool, pid: &str, key: &str) -> Option<Value> {
    let row = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?")
        .bind(pid)
        .bind(key)
        .fetch_optional(pool)
        .await
        .ok()??;
    Some(row_to_value(&row, MASTERY_COLS))
}

/// 对齐 db.latest_progress_map：每个 task_id 最新一条进度（MAX(id)）。
pub async fn latest_progress_map(
    pool: &SqlitePool,
    task_ids: &[i64],
) -> std::collections::BTreeMap<i64, Value> {
    let mut out = std::collections::BTreeMap::new();
    if task_ids.is_empty() {
        return out;
    }
    let ph = vec!["?"; task_ids.len()].join(",");
    let sql = format!(
        "SELECT p.* FROM playback_progress p JOIN \
         (SELECT task_id, MAX(id) AS mid FROM playback_progress WHERE task_id IN ({}) GROUP BY task_id) m \
         ON p.id=m.mid", ph);
    let mut q = sqlx::query(&sql);
    for id in task_ids {
        q = q.bind(*id);
    }
    if let Ok(rows) = q.fetch_all(pool).await {
        for r in &rows {
            let v = row_to_value(r, PROGRESS_COLS);
            let tid = jint(v.get("task_id"));
            out.insert(tid, v);
        }
    }
    out
}

async fn count_query(pool: &SqlitePool, sql: &str, pid: &str, tid: i64) -> i64 {
    sqlx::query_scalar::<_, i64>(sql)
        .bind(pid)
        .bind(tid)
        .fetch_one(pool)
        .await
        .unwrap_or(0)
}

pub async fn listening_status(pool: &SqlitePool, task: &Value) -> Value {
    let meta = parse_json_object(&jstr(task.get("meta")));
    let pid = jstr(task.get("profile_id"));
    let tid = jint(task.get("id"));
    let bound = meta
        .get("listen_video_task")
        .and_then(|v| {
            if v.is_null() {
                None
            } else {
                Some(jint(Some(v)))
            }
        })
        .unwrap_or(0);
    let video_views = if bound != 0 {
        count_query(
            pool,
            "SELECT COUNT(*) FROM listen_video_views WHERE profile_id=? AND listening_task_id=?",
            &pid,
            tid,
        )
        .await
    } else {
        0
    };
    let speaker_plays = count_query(
        pool,
        "SELECT COUNT(*) FROM listen_speaker_plays WHERE profile_id=? AND listening_task_id=?",
        &pid,
        tid,
    )
    .await;
    json!({
        "mode": if bound != 0 { "video_or_speaker" } else { "play" },
        "video_task_id": bound,
        "video_views": video_views,
        "video_target": if bound != 0 { 2 } else { 0 },
        "speaker_plays": speaker_plays,
        "speaker_target": 1,
    })
}

pub async fn get_setting_int(pool: &SqlitePool, key: &str, default: i64) -> i64 {
    let row = sqlx::query("SELECT value FROM app_settings WHERE key=?")
        .bind(key)
        .fetch_optional(pool)
        .await;
    if let Ok(Some(r)) = row {
        if let Ok(Some(s)) = r.try_get::<Option<String>, _>("value") {
            if let Ok(n) = s.parse::<i64>() {
                return n.max(0).min(240);
            }
        }
    }
    default
}

#[cfg(test)]
mod value_tests {
    use super::*;

    #[test]
    fn jstr_handles_null_and_types() {
        assert_eq!(jstr(None), ""); // NULL → 空串（spike 踩坑点）
        assert_eq!(jstr(Some(&json!("hi"))), "hi");
        assert_eq!(jstr(Some(&json!(123))), ""); // 非字符串 → 空串
        assert_eq!(jstr(Some(&Value::Null)), "");
    }

    #[test]
    fn jint_handles_null_string_and_float() {
        assert_eq!(jint(None), 0);
        assert_eq!(jint(Some(&json!(42))), 42);
        assert_eq!(jint(Some(&json!("17"))), 17);
        assert_eq!(jint(Some(&json!("abc"))), 0);
        assert_eq!(jint(Some(&json!(4.7))), 0); // 浮点非 i64 → 0
    }

    #[test]
    fn jf64_parses_number_and_string() {
        assert_eq!(jf64(None), 0.0);
        assert_eq!(jf64(Some(&json!(3.5))), 3.5);
        assert_eq!(jf64(Some(&json!("2.25"))), 2.25);
        assert_eq!(jf64(Some(&json!("x"))), 0.0);
    }

    #[test]
    fn parse_json_object_invalid_falls_back_empty() {
        assert_eq!(parse_json_object(""), json!({}));
        assert_eq!(parse_json_object("not json"), json!({}));
        assert_eq!(parse_json_object("null"), Value::Null); // 合法 JSON null 原样返回
        assert_eq!(parse_json_object(r#"{"a":1}"#), json!({"a": 1}));
    }
}
