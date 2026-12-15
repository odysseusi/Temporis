//! 第 4 批状态机：defer_task / defer_review / mark_known / on_video_ended / recalculate。
//! 对齐 Python scheduler.py 同名函数，事务边界一一对应：
//! - defer_task / defer_review / mark_known：单事务（独立路由自开，recalculate 传 tx）；
//! - on_video_ended：计数事务 + complete_task 完成事务（两段，避免嵌套）；
//! - recalculate：全程单事务，内部调用 *_tx 版本，不各自提交。
use crate::days::D;
use crate::db::{jint, jstr, parse_json_object, row_to_value, TASK_COLS};
use crate::study_log_routes::complete_task;
use serde_json::{json, Value};
use sqlx::{Row, SqlitePool, Transaction};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

const KNOWN_REVIEW_PLAN: [(i64, i64); 3] = [(7, 3), (30, 5), (120, 7)];
const REVIEW_DURATION_MIN: i64 = 3;
const REVIEW_POOL_MIN: i64 = 15;
const REVIEW_MERGE_WINDOW_DAYS: i64 = 3;
const LISTEN_VIDEO_VIEWS_TARGET: i64 = 2;

fn err(status: u16, detail: impl Into<String>) -> Value {
    json!({"__status": status, "detail": detail.into()})
}

/// 对齐 scheduler._rest_set：plan.rest_dates 解析为字符串集合（非法回空）。
fn rest_set(plan: &Value) -> Vec<String> {
    let raw = jstr(plan.get("rest_dates"));
    match serde_json::from_str::<Value>(&raw) {
        Ok(Value::Array(a)) => a
            .iter()
            .filter_map(|v| v.as_str().map(|s| s.to_string()))
            .collect(),
        _ => vec![],
    }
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
    Some(row_to_value(&row, crate::db::REVIEW_COLS))
}

/// 对齐 db.get_tasks(conn, pid, date, ('pending','in_progress'), plan_id, version) 的时长合计。
async fn load_on_date_tx(
    tx: &mut Tx<'_>,
    pid: &str,
    date: &str,
    plan_id: &str,
    version: i64,
) -> i64 {
    let rows = sqlx::query(
        "SELECT duration_min FROM tasks WHERE profile_id=? AND task_date=? \
         AND status IN ('pending','in_progress') AND plan_id=? AND version=?",
    )
    .bind(pid)
    .bind(date)
    .bind(plan_id)
    .bind(version)
    .fetch_all(&mut **tx)
    .await;
    match rows {
        Ok(rs) => rs
            .iter()
            .map(|r| {
                r.try_get::<Option<i64>, _>("duration_min")
                    .ok()
                    .flatten()
                    .unwrap_or(0)
            })
            .sum(),
        Err(_) => 0,
    }
}

/// 对齐 scheduler._deps_not_before：目标日不得早于任何依赖任务的日期。
async fn deps_not_before_tx(tx: &mut Tx<'_>, task: &Value, target: D) -> D {
    let deps = parse_json_object(&jstr(task.get("depends_on")));
    let keys: Vec<String> = match deps {
        Value::Array(a) => a
            .iter()
            .filter_map(|v| v.as_str().map(|s| s.to_string()))
            .collect(),
        _ => vec![],
    };
    if keys.is_empty() {
        return target;
    }
    let pid = jstr(task.get("profile_id"));
    let ph = vec!["?"; keys.len()].join(",");
    let sql = format!(
        "SELECT task_date FROM tasks WHERE profile_id=? AND task_key IN ({})",
        ph
    );
    let mut q = sqlx::query(&sql).bind(pid);
    for k in &keys {
        q = q.bind(k);
    }
    let rows = q.fetch_all(&mut **tx).await;
    let mut result = target;
    if let Ok(rs) = rows {
        for r in rs {
            if let Ok(Some(d)) = r.try_get::<Option<String>, _>("task_date") {
                let dep_date = D::parse(&d);
                if dep_date > result {
                    result = dep_date;
                }
            }
        }
    }
    result
}

/// 对齐 scheduler._cascade_dependents：后继任务日期不得早于被顺延任务的新日期。
async fn cascade_dependents_tx(
    tx: &mut Tx<'_>,
    _task_id: i64,
    new_date: &str,
    task_key: &str,
    pid: &str,
) {
    let rows = sqlx::query(
        "SELECT id, task_date, depends_on FROM tasks \
         WHERE profile_id=? AND status IN ('pending','in_progress')",
    )
    .bind(pid)
    .fetch_all(&mut **tx)
    .await;
    if let Ok(rs) = rows {
        for r in rs {
            let deps_raw = r
                .try_get::<Option<String>, _>("depends_on")
                .ok()
                .flatten()
                .unwrap_or_default();
            let deps = parse_json_object(&deps_raw);
            let keys: Vec<String> = match deps {
                Value::Array(a) => a
                    .iter()
                    .filter_map(|v| v.as_str().map(|s| s.to_string()))
                    .collect(),
                _ => vec![],
            };
            let rdate = r
                .try_get::<Option<String>, _>("task_date")
                .ok()
                .flatten()
                .unwrap_or_default();
            if keys.iter().any(|k| k == task_key) && !rdate.is_empty() && rdate.as_str() < new_date
            {
                let rid: i64 = r.try_get("id").unwrap_or(0);
                let _ = sqlx::query("UPDATE tasks SET task_date=? WHERE id=?")
                    .bind(new_date)
                    .bind(rid)
                    .execute(&mut **tx)
                    .await;
                let _ = insert_adjustment_tx(
                    tx,
                    pid,
                    Some(rid),
                    None,
                    "依赖任务顺延联动",
                    "L2",
                    &rdate,
                    new_date,
                )
                .await;
            }
        }
    }
}

/// 对齐 db.insert_adjustment 的 7 字段一一对应，不为凑 lint 改签名。
#[allow(clippy::too_many_arguments)]
async fn insert_adjustment_tx(
    tx: &mut Tx<'_>,
    pid: &str,
    task_id: Option<i64>,
    review_id: Option<i64>,
    reason: &str,
    level: &str,
    from: &str,
    to: &str,
) -> Result<(), String> {
    sqlx::query(
        "INSERT INTO adjustments \
         (profile_id, task_id, review_id, reason, level, from_date, to_date) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(pid)
    .bind(task_id)
    .bind(review_id)
    .bind(reason)
    .bind(level)
    .bind(from)
    .bind(to)
    .execute(&mut **tx)
    .await
    .map_err(|e| e.to_string())?;
    Ok(())
}

async fn update_task_date_tx(tx: &mut Tx<'_>, task_id: i64, new_date: &str) -> Result<(), String> {
    sqlx::query("UPDATE tasks SET task_date=? WHERE id=?")
        .bind(new_date)
        .bind(task_id)
        .execute(&mut **tx)
        .await
        .map_err(|e| e.to_string())?;
    Ok(())
}

/// 对齐 scheduler.defer_task(task, from, conn) 的事务内核：返回新日期 ISO。
/// task 由调用方在事务内查出并传入（独立路由/recalculate 都能用）。
pub(crate) async fn defer_task_tx(
    tx: &mut Tx<'_>,
    task: &Value,
    task_id: i64,
    from: D,
) -> Result<String, String> {
    let pid = jstr(task.get("profile_id"));
    let plan_id = jstr(task.get("plan_id"));
    let version = jint(task.get("version"));
    let plan = crate::db::get_plan_by_key_tx(tx, &plan_id, version, &pid)
        .await
        .ok_or_else(|| "课表不存在".to_string())?;
    let rest = rest_set(&plan);
    let duration = jint(task.get("duration_min"));
    let new_cap = (jint(plan.get("daily_budget_min")) as f64 * 0.7) as i64;
    let from_iso = from.iso();

    // L1：1~7 天，日预算 70%。
    for i in 1..=7 {
        let mut target = from.add(i);
        let tiso = target.iso();
        if rest.iter().any(|r| r == &tiso) {
            continue;
        }
        target = deps_not_before_tx(tx, task, target).await;
        let tiso = target.iso();
        let load = load_on_date_tx(tx, &pid, &tiso, &plan_id, version).await;
        if load + duration <= new_cap {
            update_task_date_tx(tx, task_id, &tiso).await?;
            insert_adjustment_tx(
                tx,
                &pid,
                Some(task_id),
                None,
                "L1 容量顺延",
                "L1",
                &from_iso,
                &tiso,
            )
            .await?;
            cascade_dependents_tx(tx, task_id, &tiso, &jstr(task.get("task_key")), &pid).await;
            return Ok(tiso);
        }
    }

    // L2：buffer_days 天，从 from+8 起，弹性容量 = max_budget*0.7（max 缺省回 daily）。
    let buffer_days = jint(plan.get("buffer_days")).max(0);
    let max_budget = {
        let m = jint(plan.get("max_budget_min"));
        if m != 0 {
            m
        } else {
            jint(plan.get("daily_budget_min"))
        }
    };
    let l2_cap = (max_budget as f64 * 0.7) as i64;
    for i in 1..=buffer_days {
        let mut target = from.add(7 + i);
        let mut tiso = target.iso();
        while rest.iter().any(|r| r == &tiso) {
            target = target.add(1);
            tiso = target.iso();
        }
        target = deps_not_before_tx(tx, task, target).await;
        tiso = target.iso();
        let load = load_on_date_tx(tx, &pid, &tiso, &plan_id, version).await;
        if load + duration <= l2_cap {
            update_task_date_tx(tx, task_id, &tiso).await?;
            insert_adjustment_tx(
                tx,
                &pid,
                Some(task_id),
                None,
                "L2 机动日/弹性容量",
                "L2",
                &from_iso,
                &tiso,
            )
            .await?;
            cascade_dependents_tx(tx, task_id, &tiso, &jstr(task.get("task_key")), &pid).await;
            return Ok(tiso);
        }
    }

    // L3：end_date+1 起，最多 365 天按容量填充，不改课表末日。
    let mut target = D::parse(&jstr(plan.get("end_date"))).add(1);
    let mut tiso = target.iso();
    for _ in 0..365 {
        while rest.iter().any(|r| r == &tiso) {
            target = target.add(1);
            tiso = target.iso();
        }
        target = deps_not_before_tx(tx, task, target).await;
        tiso = target.iso();
        let load = load_on_date_tx(tx, &pid, &tiso, &plan_id, version).await;
        if load + duration <= max_budget {
            break;
        }
        target = target.add(1);
        tiso = target.iso();
    }
    update_task_date_tx(tx, task_id, &tiso).await?;
    insert_adjustment_tx(
        tx,
        &pid,
        Some(task_id),
        None,
        "L3 自动延期（按容量填充）",
        "L3",
        &from_iso,
        &tiso,
    )
    .await?;
    cascade_dependents_tx(tx, task_id, &tiso, &jstr(task.get("task_key")), &pid).await;
    Ok(tiso)
}

/// 对齐 scheduler.defer_task 的 pool 包装（独立路由自开事务）。
pub(crate) async fn defer_task(pool: &SqlitePool, task_id: i64, from: D) -> Result<String, String> {
    let mut tx = pool.begin().await.map_err(|_| "数据库繁忙".to_string())?;
    let task = get_task_tx(&mut tx, task_id)
        .await
        .ok_or_else(|| format!("任务不存在：{}", task_id))?;
    let result = defer_task_tx(&mut tx, &task, task_id, from).await;
    match result {
        Ok(v) => {
            tx.commit().await.map_err(|e| e.to_string())?;
            Ok(v)
        }
        Err(e) => {
            let _ = tx.rollback().await;
            Err(e)
        }
    }
}

/// 对齐 scheduler.defer_review(review, from, conn) 的事务内核。
pub(crate) async fn defer_review_tx(
    tx: &mut Tx<'_>,
    review: &Value,
    review_id: i64,
    from: D,
) -> Result<String, String> {
    let pid = jstr(review.get("profile_id"));
    let target = from.add(1).iso();
    let history = jstr(review.get("history"));
    let history = if history.is_empty() {
        "[]".to_string()
    } else {
        history
    };
    sqlx::query(
        "UPDATE reviews SET due_date=?, interval_days=?, interval_index=?, \
         history=?, status='pending' WHERE id=?",
    )
    .bind(&target)
    .bind(jint(review.get("interval_days")))
    .bind(jint(review.get("interval_index")))
    .bind(&history)
    .bind(review_id)
    .execute(&mut **tx)
    .await
    .map_err(|e| e.to_string())?;
    insert_adjustment_tx(
        tx,
        &pid,
        None,
        Some(review_id),
        "复习超出独立复习池，顺延次日",
        "L1",
        &from.iso(),
        &target,
    )
    .await?;
    Ok(target)
}

/// 对齐 scheduler.defer_review 的 pool 包装（单条顺延路由）。
pub(crate) async fn defer_review(
    pool: &SqlitePool,
    review_id: i64,
    from: D,
) -> Result<Option<String>, String> {
    let mut tx = pool.begin().await.map_err(|_| "数据库繁忙".to_string())?;
    let review = match get_review_tx(&mut tx, review_id).await {
        Some(r) => r,
        None => {
            let _ = tx.rollback().await;
            return Ok(None);
        }
    };
    match defer_review_tx(&mut tx, &review, review_id, from).await {
        Ok(v) => {
            tx.commit().await.map_err(|e| e.to_string())?;
            Ok(Some(v))
        }
        Err(e) => {
            let _ = tx.rollback().await;
            Err(e)
        }
    }
}

/// 对齐 scheduler._mark_words_known：词包整组标已会 + 7/30/120 三条复习。
async fn mark_words_known_tx(tx: &mut Tx<'_>, task: &Value, when: D) -> Vec<String> {
    let meta = parse_json_object(&jstr(task.get("meta")));
    let mut tokens: Vec<Value> = Vec::new();
    if let Value::Array(a) = meta.get("words").unwrap_or(&Value::Null) {
        tokens.extend(a.iter().cloned());
    }
    if let Value::Array(a) = meta.get("review_words").unwrap_or(&Value::Null) {
        tokens.extend(a.iter().cloned());
    }
    let pid = jstr(task.get("profile_id"));
    let plan_id = jstr(task.get("plan_id"));
    let task_id = jint(task.get("id"));

    let mut seen: Vec<String> = Vec::new();
    let mut due_dates: Vec<String> = Vec::new();
    for token in &tokens {
        let (word, tier) = crate::misc_routes::parse_word_token(token);
        let key = crate::misc_routes::word_key(&word);
        if key.is_empty() || seen.contains(&key) {
            continue;
        }
        seen.push(key.clone());
        // 已 known 词跳过（对齐 db.get_word_mastery + status=='known'）。
        let known =
            sqlx::query("SELECT status FROM word_mastery WHERE profile_id=? AND word_key=?")
                .bind(&pid)
                .bind(&key)
                .fetch_optional(&mut **tx)
                .await
                .ok()
                .flatten()
                .and_then(|r| r.try_get::<Option<String>, _>("status").ok().flatten())
                .unwrap_or_default()
                == "known";
        if known {
            continue;
        }
        // 先删同词 pending 复习。
        let _ = sqlx::query(
            "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
        )
        .bind(&pid)
        .bind(&key)
        .execute(&mut **tx)
        .await;
        // upsert word_mastery known，next_due_at = when+7。
        let known_at = when.iso();
        let next_due = when.add(KNOWN_REVIEW_PLAN[0].0).iso();
        let _ = sqlx::query(
            "INSERT INTO word_mastery \
             (profile_id, word_key, word, tier, status, known_at, next_due_at, \
              source_task_id, created_at, updated_at) \
             VALUES (?,?,?,?, 'known', ?, ?, ?, datetime('now'), datetime('now')) \
             ON CONFLICT(profile_id, word_key) DO UPDATE SET \
               word=excluded.word, tier=excluded.tier, status='known', \
               known_at=excluded.known_at, next_due_at=excluded.next_due_at, \
               source_task_id=excluded.source_task_id, updated_at=datetime('now')",
        )
        .bind(&pid)
        .bind(&key)
        .bind(&word)
        .bind(&tier)
        .bind(&known_at)
        .bind(&next_due)
        .bind(task_id)
        .execute(&mut **tx)
        .await;
        for (interval, idx) in KNOWN_REVIEW_PLAN {
            let due = when.add(interval).iso();
            let _ = sqlx::query(
                "INSERT INTO reviews (plan_id, profile_id, source_task_id, due_date, \
                 interval_days, interval_index, duration_min, history, word_key) \
                 VALUES (?,?,?,?,?,?,?,?,?)",
            )
            .bind(&plan_id)
            .bind(&pid)
            .bind(task_id)
            .bind(&due)
            .bind(interval)
            .bind(idx)
            .bind(REVIEW_DURATION_MIN)
            .bind("[]")
            .bind(&key)
            .execute(&mut **tx)
            .await;
            due_dates.push(due);
        }
    }
    due_dates
}

/// 对齐 scheduler.mark_known 的事务内核。
pub(crate) async fn mark_known_tx(
    tx: &mut Tx<'_>,
    task: &Value,
    task_id: i64,
    when: D,
    note: &str,
) -> Result<Value, String> {
    let status0 = jstr(task.get("status"));
    if status0 == "skipped" || status0 == "done" {
        return Ok(json!({
            "ok": true, "task_id": task_id, "status": status0,
            "review_due": [], "moved_task_ids": [], "already": true,
        }));
    }
    let pid = jstr(task.get("profile_id"));
    sqlx::query("UPDATE tasks SET status='skipped' WHERE id=?")
        .bind(task_id)
        .execute(&mut **tx)
        .await
        .map_err(|e| e.to_string())?;
    let due_dates = mark_words_known_tx(tx, task, when).await;
    let log_note = if note.is_empty() {
        jstr(task.get("resource_ref"))
    } else {
        note.to_string()
    };
    crate::study_log_routes::insert_log_tx_pub(
        tx,
        &pid,
        &when.iso(),
        Some(task_id),
        None,
        "skip",
        Some("known"),
        &log_note,
    )
    .await
    .map_err(|e| e.to_string())?;
    let review_due: Vec<Value> = due_dates.iter().map(|d| Value::String(d.clone())).collect();
    Ok(json!({
        "ok": true, "task_id": task_id, "status": "skipped",
        "review_due": review_due, "moved_task_ids": [],
    }))
}

/// 对齐 scheduler.mark_known 的 pool 包装。
pub(crate) async fn mark_known(
    pool: &SqlitePool,
    task_id: i64,
    when: D,
    note: &str,
) -> Result<Value, Value> {
    let mut tx = pool.begin().await.map_err(|_| err(500, "数据库繁忙"))?;
    let task = match get_task_tx(&mut tx, task_id).await {
        Some(t) => t,
        None => return Err(err(400, format!("任务不存在：{}", task_id))),
    };
    match mark_known_tx(&mut tx, &task, task_id, when, note).await {
        Ok(v) => {
            tx.commit().await.map_err(|e| err(500, e.to_string()))?;
            Ok(v)
        }
        Err(e) => {
            let _ = tx.rollback().await;
            Err(err(500, e))
        }
    }
}

/// 对齐 scheduler.on_video_ended：计数事务 + complete_task（事务外，避免嵌套）。
pub(crate) async fn on_video_ended(pool: &SqlitePool, video_task_id: i64, when: D) -> Value {
    let listening_task_id: Option<i64>;
    let views: i64;
    let completed: bool;
    {
        let mut tx = match pool.begin().await {
            Ok(t) => t,
            Err(_) => return err(500, "数据库繁忙"),
        };
        // find_listening_task_for_video：kind='audio' AND status!='archived' ORDER BY id，
        // meta.listen_video_task == video_task_id（整型语义）。
        let rows = sqlx::query(
            "SELECT id, profile_id, status, meta FROM tasks \
             WHERE kind='audio' AND status!='archived' ORDER BY id",
        )
        .fetch_all(&mut *tx)
        .await;
        let mut found: Option<(i64, String, String, String)> = None;
        if let Ok(rs) = rows {
            for r in rs {
                let meta_raw = r
                    .try_get::<Option<String>, _>("meta")
                    .ok()
                    .flatten()
                    .unwrap_or_default();
                let meta = parse_json_object(&meta_raw);
                let bound = meta
                    .get("listen_video_task")
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0);
                if bound == video_task_id {
                    found = Some((
                        r.try_get("id").unwrap_or(0),
                        r.try_get("profile_id").unwrap_or_default(),
                        r.try_get("status").unwrap_or_default(),
                        meta_raw,
                    ));
                    break;
                }
            }
        }
        let mut lid = None;
        let mut v = 0i64;
        let mut done = false;
        if let Some((id, lpid, lstatus, _)) = found {
            lid = Some(id);
            let date = when.iso();
            // add_listen_video_view：30 秒窗口去重（julianday('now') - created_at < 30/86400）。
            let dup = sqlx::query(
                "SELECT 1 FROM listen_video_views WHERE profile_id=? AND video_task_id=? \
                 AND listening_task_id=? \
                 AND julianday('now') - julianday(created_at) < 30.0/86400.0 LIMIT 1",
            )
            .bind(&lpid)
            .bind(video_task_id)
            .bind(id)
            .fetch_optional(&mut *tx)
            .await
            .ok()
            .flatten()
            .is_some();
            if !dup {
                let _ = sqlx::query(
                    "INSERT INTO listen_video_views \
                     (profile_id, video_task_id, listening_task_id, view_date) VALUES (?,?,?,?)",
                )
                .bind(&lpid)
                .bind(video_task_id)
                .bind(id)
                .bind(&date)
                .execute(&mut *tx)
                .await;
            }
            v = sqlx::query_scalar::<_, i64>(
                "SELECT COUNT(*) FROM listen_video_views WHERE profile_id=? AND listening_task_id=?",
            )
            .bind(&lpid)
            .bind(id)
            .fetch_one(&mut *tx)
            .await
            .unwrap_or(0);
            if v >= LISTEN_VIDEO_VIEWS_TARGET && lstatus != "done" {
                done = true;
            }
        }
        if let Err(e) = tx.commit().await {
            return err(500, e.to_string());
        }
        listening_task_id = lid;
        views = v;
        completed = done;
    }
    if completed {
        let _ = complete_task(pool, listening_task_id.unwrap_or(0), when, None).await;
    }
    json!({
        "ok": true,
        "video_task_id": video_task_id,
        "listening_task_id": listening_task_id,
        "video_views": views,
        "video_target": LISTEN_VIDEO_VIEWS_TARGET,
        "listening_completed": completed,
    })
}

/// 对齐 scheduler._merge_same_source：同源同词键、到期相距<=3天的 pending 复习合并（展示层）。
/// 返回 (主复习, 被吸收列表) 的有序列表，保持输入顺序（due_date 升序）。
fn merge_same_source(reviews: &[Value]) -> Vec<(Value, Vec<Value>)> {
    use std::collections::{HashMap, HashSet};
    let mut groups: HashMap<(i64, String), Vec<usize>> = HashMap::new();
    for (i, r) in reviews.iter().enumerate() {
        let key = (jint(r.get("source_task_id")), jstr(r.get("word_key")));
        groups.entry(key).or_default().push(i);
    }
    let mut merged: HashSet<usize> = HashSet::new();
    let mut result: Vec<(Value, Vec<Value>)> = Vec::new();
    for (i, r) in reviews.iter().enumerate() {
        if merged.contains(&i) {
            continue;
        }
        let key = (jint(r.get("source_task_id")), jstr(r.get("word_key")));
        let bucket = groups.get(&key).cloned().unwrap_or_default();
        let base = D::parse(&jstr(r.get("due_date")));
        let mut absorbed: Vec<Value> = Vec::new();
        for j in bucket {
            if j == i || merged.contains(&j) {
                continue;
            }
            let other = &reviews[j];
            let delta = D::parse(&jstr(other.get("due_date"))).0 - base.0;
            if (0..=REVIEW_MERGE_WINDOW_DAYS).contains(&delta) {
                absorbed.push(other.clone());
                merged.insert(j);
            }
        }
        result.push((r.clone(), absorbed));
    }
    result
}

/// 对齐 scheduler.recalculate：单事务重排逾期/超容量任务与复习池。
pub(crate) async fn recalculate(pool: &SqlitePool, profile_id: &str, when: D) -> Value {
    let mut tx = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return err(500, "数据库繁忙"),
    };
    let plan = match crate::db::get_active_plan_tx(&mut tx, profile_id).await {
        Some(p) => p,
        None => {
            let _ = tx.rollback().await;
            return json!({
                "date": when.iso(), "deferred": [], "adjustment_count": 0,
                "error": "尚未导入课表",
            });
        }
    };
    let plan_id = jstr(plan.get("plan_id"));
    let version = jint(plan.get("version"));
    let new_cap = (jint(plan.get("daily_budget_min")) as f64 * 0.7) as i64;
    let when_iso = when.iso();
    let mut deferred: Vec<Value> = Vec::new();

    // 第一步：逾期任务，从 when-1 起算。
    let overdue =
        crate::db::get_overdue_tasks_tx(&mut tx, profile_id, &when_iso, &plan_id, version).await;
    for t in overdue {
        let tid = jint(t.get("id"));
        match defer_task_tx(&mut tx, &t, tid, when.add(-1)).await {
            Ok(nd) => deferred.push(json!({
                "task_id": tid, "new_date": nd, "reason": "overdue",
            })),
            Err(e) => {
                let _ = tx.rollback().await;
                return err(500, e);
            }
        }
    }

    // 第二步：当天任务仅在累计超容量时顺延超出部分。
    let today_rows = sqlx::query(
        "SELECT * FROM tasks WHERE profile_id=? AND task_date=? \
         AND status IN ('pending','in_progress') AND plan_id=? AND version=? \
         ORDER BY task_date, id",
    )
    .bind(profile_id)
    .bind(&when_iso)
    .bind(&plan_id)
    .bind(version)
    .fetch_all(&mut *tx)
    .await;
    let today: Vec<Value> = match today_rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, TASK_COLS)).collect(),
        Err(_) => vec![],
    };
    let mut task_load = 0i64;
    for t in today {
        let dur = jint(t.get("duration_min"));
        if task_load + dur <= new_cap {
            task_load += dur;
            continue;
        }
        let tid = jint(t.get("id"));
        match defer_task_tx(&mut tx, &t, tid, when).await {
            Ok(nd) => deferred.push(json!({
                "task_id": tid, "new_date": nd, "reason": "over_capacity",
            })),
            Err(e) => {
                let _ = tx.rollback().await;
                return err(500, e);
            }
        }
    }

    // 第三步：复习池。due_before=when，排除同日已有反馈的复习。
    let due = crate::db::get_reviews_due_tx(&mut tx, profile_id, &when_iso).await;
    let due: Vec<Value> = due
        .into_iter()
        .filter(|r| {
            let raw = jstr(r.get("history"));
            let hist: Vec<Value> = serde_json::from_str(&raw).unwrap_or_default();
            !hist
                .last()
                .map(|h| jstr(h.get("date")) == when_iso)
                .unwrap_or(false)
        })
        .collect();
    let pool_row = sqlx::query("SELECT value FROM app_settings WHERE key='review_pool_min'")
        .fetch_optional(&mut *tx)
        .await
        .ok()
        .flatten();
    let review_cap = crate::db::setting_int_tx(
        pool_row
            .as_ref()
            .map(|r| r.try_get::<Option<String>, _>("value").ok().flatten())
            .map(|s| Value::String(s.unwrap_or_default()))
            .as_ref(),
        REVIEW_POOL_MIN,
    );
    let mut review_load = 0i64;
    let mut handled: std::collections::HashSet<i64> = std::collections::HashSet::new();
    for (main, absorbed) in merge_same_source(&due) {
        let mid = jint(main.get("id"));
        handled.insert(mid);
        for a in &absorbed {
            handled.insert(jint(a.get("id")));
        }
        let dur = jint(main.get("duration_min"));
        if review_load + dur <= review_cap {
            review_load += dur;
        } else {
            match defer_review_tx(&mut tx, &main, mid, when).await {
                Ok(nd) => deferred.push(json!({
                    "review_id": mid, "new_date": nd,
                    "merged_review_ids": absorbed.iter().map(|a| json!(jint(a.get("id")))).collect::<Vec<_>>(),
                })),
                Err(e) => {
                    let _ = tx.rollback().await;
                    return err(500, e);
                }
            }
        }
    }
    // 合并循环外未被处理的（防御，正常都在 handled 里）。
    for r in &due {
        let rid = jint(r.get("id"));
        if !handled.contains(&rid) {
            handled.insert(rid);
            let dur = jint(r.get("duration_min"));
            if review_load + dur <= review_cap {
                review_load += dur;
            } else if let Ok(nd) = defer_review_tx(&mut tx, r, rid, when).await {
                deferred.push(json!({"review_id": rid, "new_date": nd}));
            }
        }
    }

    let adjustment_count = crate::db::count_adjustments_tx(&mut tx, profile_id).await;
    if let Err(e) = tx.commit().await {
        return err(500, e.to_string());
    }
    json!({
        "date": when_iso, "deferred": deferred, "adjustment_count": adjustment_count,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_review_plan_matches_python() {
        assert_eq!(KNOWN_REVIEW_PLAN, [(7, 3), (30, 5), (120, 7)]);
    }

    #[test]
    fn rest_set_parses_array() {
        let plan = json!({"rest_dates": "[\"2026-12-20\", \"2026-12-21\"]"});
        assert_eq!(rest_set(&plan), vec!["2026-12-20", "2026-12-21"]);
    }

    #[test]
    fn merge_groups_by_source_and_word() {
        let mk = |id, src, word, due| {
            json!({
                "id": id, "source_task_id": src, "word_key": word,
                "due_date": due, "duration_min": 3,
            })
        };
        let reviews = vec![
            mk(1, 10, "apple", "2026-12-14"),
            mk(2, 10, "apple", "2026-12-15"),
            mk(3, 10, "banana", "2026-12-15"),
            mk(4, 11, "apple", "2026-12-15"),
        ];
        let merged = merge_same_source(&reviews);
        assert_eq!(merged.len(), 3);
        assert_eq!(merged[0].1.len(), 1); // review 2 被 review 1 吸收（同源同词，差1天）
        assert_eq!(jint(merged[0].1[0].get("id")), 2);
    }
}
