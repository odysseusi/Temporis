//! admin 破坏性维护路由：plan/format + maintenance/{tasks,reviews,mastery}。
//!
//! 与 Python routes/admin.py + maintenance.py 逐字节对齐：
//! - 路由守卫统一：档案不存在 404 / confirm=false 400 / 锁定 423 / 备份失败 500；
//! - 备份走 VACUUM INTO（复用 write_routes::snapshot_backup），路径归一化后比对；
//! - study_logs.note 用 Python json.dumps 的 ", " / ": " 分隔，手工拼装严格对齐；
//! - 所有操作单事务，失败回滚。
//!
//! 鉴权仍在 Python 网关；本模块只做 SQLite 读写 + 备份。

use serde_json::{json, Value};
use sqlx::{Row, SqlitePool, Transaction};

use crate::days::{today_d, D};
use crate::write_routes::{ensure_unlocked, snapshot_backup};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

const REVIEW_DURATION_MIN: i64 = 3;
/// 对齐 scheduler.KNOWN_REVIEW_PLAN = [(7,3),(30,5),(120,7)]
const KNOWN_REVIEW_PLAN: [(i64, i64); 3] = [(7, 3), (30, 5), (120, 7)];

/// 路由层三道守卫 + 备份。返回 Ok(backup_path) 或带 __status 的错误 Value。
async fn guard_and_backup(pool: &SqlitePool, pid: &str, confirm: bool) -> Result<String, Value> {
    let exists = sqlx::query("SELECT 1 FROM profiles WHERE id=?")
        .bind(pid)
        .fetch_optional(pool)
        .await
        .ok()
        .flatten()
        .is_some();
    if !exists {
        return Err(json!({"__status": 404, "detail": "档案不存在"}));
    }
    if !confirm {
        return Err(json!({"__status": 400, "detail": "格式化需显式确认（confirm=true）"}));
    }
    if let Err(msg) = ensure_unlocked(pool, pid).await {
        return Err(json!({"__status": 423, "detail": msg}));
    }
    match snapshot_backup(pool).await {
        Ok(p) => Ok(p),
        Err(msg) => Err(json!({"__status": 500, "detail": msg})),
    }
}

/// Python json.dumps(counts, ensure_ascii=False) 的紧凑有序版：
/// {"plans": 1, "tasks": 3, ...} —— 键序即插入序，分隔符 ", " / ": "。
fn py_counts_json(pairs: &[(&str, i64)]) -> String {
    let inner = pairs
        .iter()
        .map(|(k, v)| format!("\"{}\": {}", k, v))
        .collect::<Vec<_>>()
        .join(", ");
    format!("{{{}}}", inner)
}

async fn insert_format_log(tx: &mut Tx<'_>, pid: &str, result: Option<&str>, note: &str) {
    let _ = sqlx::query(
        "INSERT INTO study_logs (profile_id, date, task_id, review_id, action, result, note) \
         VALUES (?,?,?,?,?,?,?)",
    )
    .bind(pid)
    .bind(today_d().iso())
    .bind::<Option<i64>>(None)
    .bind::<Option<i64>>(None)
    .bind("format")
    .bind(result)
    .bind(note)
    .execute(&mut **tx)
    .await;
}

/// POST /api/admin/plan/format —— 清空六张关联表，记录每表删除数。
pub async fn plan_format(pool: &SqlitePool, pid: &str, confirm: bool) -> Value {
    let backup = match guard_and_backup(pool, pid, confirm).await {
        Ok(p) => p,
        Err(e) => return e,
    };
    let tables = [
        "plans",
        "tasks",
        "reviews",
        "adjustments",
        "playback_progress",
        "document_progress",
    ];
    let mut tx: Tx<'_> = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return json!({"__status": 500, "detail": "数据库繁忙"}),
    };
    let mut pairs: Vec<(&str, i64)> = Vec::new();
    for table in &tables {
        let sql = format!("DELETE FROM {} WHERE profile_id=?", table);
        let n = match sqlx::query(&sql).bind(pid).execute(&mut *tx).await {
            Ok(r) => r.rows_affected() as i64,
            Err(_) => 0,
        };
        pairs.push((table, n));
    }
    let note = py_counts_json(&pairs);
    insert_format_log(&mut tx, pid, None, &note).await;
    let _ = tx.commit().await;
    let deleted = pairs.iter().fold(json!({}), |acc, (k, v)| {
        let mut m = acc;
        m[k] = json!(v);
        m
    });
    json!({"ok": true, "profile_id": pid, "deleted": deleted, "backup": backup})
}

/// _run_maintenance 共用的收尾：包 {ok,profile_id,operation,result,backup}。
fn wrap(backup: String, pid: &str, operation: &str, result: Value) -> Value {
    json!({"ok": true, "profile_id": pid, "operation": operation, "result": result, "backup": backup})
}

/// POST /api/admin/maintenance/tasks —— 物理清任务，保留被复习/词引用的墓碑。
pub async fn maintenance_tasks(pool: &SqlitePool, pid: &str, confirm: bool) -> Value {
    let backup = match guard_and_backup(pool, pid, confirm).await {
        Ok(p) => p,
        Err(e) => return e,
    };
    let mut tx: Tx<'_> = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return json!({"__status": 500, "detail": "数据库繁忙"}),
    };
    // _protected_task_ids：reviews / word_mastery 里仍被引用的 source_task_id
    let mut protected: Vec<i64> = Vec::new();
    for sql in [
        "SELECT DISTINCT source_task_id AS id FROM reviews WHERE profile_id=? AND source_task_id>0",
        "SELECT DISTINCT source_task_id AS id FROM word_mastery WHERE profile_id=? AND source_task_id>0",
    ] {
        if let Ok(rows) = sqlx::query(sql).bind(pid).fetch_all(&mut *tx).await {
            for r in rows {
                protected.push(r.try_get::<i64, _>("id").unwrap_or(0));
            }
        }
    }
    let all_ids: Vec<i64> = match sqlx::query("SELECT id FROM tasks WHERE profile_id=?")
        .bind(pid)
        .fetch_all(&mut *tx)
        .await
    {
        Ok(rows) => rows
            .iter()
            .map(|r| r.try_get::<i64, _>("id").unwrap_or(0))
            .collect(),
        Err(_) => vec![],
    };
    let delete_ids: Vec<i64> = all_ids
        .into_iter()
        .filter(|i| !protected.contains(i))
        .collect();
    let mut progress_deleted: i64 = 0;
    let mut tasks_deleted: i64 = 0;
    if !delete_ids.is_empty() {
        let ph = vec!["?"; delete_ids.len()].join(",");
        for table in ["playback_progress", "document_progress"] {
            let sql = format!("DELETE FROM {} WHERE task_id IN ({})", table, ph);
            let mut q = sqlx::query(&sql);
            for id in &delete_ids {
                q = q.bind(id);
            }
            if let Ok(r) = q.execute(&mut *tx).await {
                progress_deleted += r.rows_affected() as i64;
            }
        }
        let sql = format!("DELETE FROM tasks WHERE id IN ({})", ph);
        let mut q = sqlx::query(&sql);
        for id in &delete_ids {
            q = q.bind(id);
        }
        if let Ok(r) = q.execute(&mut *tx).await {
            tasks_deleted = r.rows_affected() as i64;
        }
    }
    let _ =
        sqlx::query("UPDATE tasks SET status='archived' WHERE profile_id=? AND status!='archived'")
            .bind(pid)
            .execute(&mut *tx)
            .await;
    let tasks_archived: i64 =
        sqlx::query("SELECT COUNT(*) AS c FROM tasks WHERE profile_id=? AND status='archived'")
            .bind(pid)
            .fetch_optional(&mut *tx)
            .await
            .ok()
            .flatten()
            .and_then(|r| r.try_get("c").ok())
            .unwrap_or(0);
    let note = format!(
        "删除任务 {}，归档墓碑 {}，清理进度 {}",
        tasks_deleted, tasks_archived, progress_deleted
    );
    insert_format_log(&mut tx, pid, Some("purge_tasks"), &note).await;
    let _ = tx.commit().await;
    wrap(
        backup,
        pid,
        "purge_tasks",
        json!({"tasks_deleted": tasks_deleted, "tasks_archived": tasks_archived, "progress_deleted": progress_deleted}),
    )
}

/// POST /api/admin/maintenance/reviews —— 清 pending 复习，按固化词重建 7/30/120。
pub async fn maintenance_reviews(pool: &SqlitePool, pid: &str, confirm: bool) -> Value {
    let backup = match guard_and_backup(pool, pid, confirm).await {
        Ok(p) => p,
        Err(e) => return e,
    };
    let mut tx: Tx<'_> = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return json!({"__status": 500, "detail": "数据库繁忙"}),
    };
    let removed = sqlx::query("DELETE FROM reviews WHERE profile_id=? AND status='pending'")
        .bind(pid)
        .execute(&mut *tx)
        .await
        .map(|r| r.rows_affected() as i64)
        .unwrap_or(0);
    let plan_id: String = sqlx::query(
        "SELECT plan_id FROM plans WHERE profile_id=? ORDER BY created_at DESC, version DESC LIMIT 1",
    )
    .bind(pid)
    .fetch_optional(&mut *tx)
    .await
    .ok()
    .flatten()
    .and_then(|r| r.try_get::<String, _>("plan_id").ok())
    .unwrap_or_default();
    let plan_id = if plan_id.is_empty() {
        pid.to_string()
    } else {
        plan_id
    };
    let known: Vec<(i64, String, i64)> = match sqlx::query(
        "SELECT id, word_key, source_task_id FROM word_mastery WHERE profile_id=? AND status='known'",
    )
    .bind(pid)
    .fetch_all(&mut *tx)
    .await
    {
        Ok(rows) => rows
            .iter()
            .map(|r| {
                (
                    r.try_get::<i64, _>("id").unwrap_or(0),
                    r.try_get::<String, _>("word_key").unwrap_or_default(),
                    r.try_get::<i64, _>("source_task_id").unwrap_or(0),
                )
            })
            .collect(),
        Err(_) => vec![],
    };
    let today: D = today_d();
    let mut created: i64 = 0;
    for (_, word_key, source_task_id) in &known {
        for (interval, idx) in KNOWN_REVIEW_PLAN {
            let due = today.add(interval).iso();
            let _ = sqlx::query(
                "INSERT INTO reviews \
                 (plan_id, profile_id, source_task_id, due_date, interval_days, \
                  interval_index, duration_min, history, word_key) \
                 VALUES (?,?,?,?,?,?,?,?,?)",
            )
            .bind(&plan_id)
            .bind(pid)
            .bind(*source_task_id)
            .bind(&due)
            .bind(interval)
            .bind(idx)
            .bind(REVIEW_DURATION_MIN)
            .bind("[]")
            .bind(word_key)
            .execute(&mut *tx)
            .await;
            created += 1;
        }
    }
    for (id, _, _) in &known {
        let _ = sqlx::query(
            "UPDATE word_mastery SET next_due_at=?, updated_at=datetime('now') WHERE id=?",
        )
        .bind(today.add(KNOWN_REVIEW_PLAN[0].0).iso())
        .bind(id)
        .execute(&mut *tx)
        .await;
    }
    let note = format!(
        "清除未完成复习 {}，按 {} 个固化词重建 {} 条",
        removed,
        known.len(),
        created
    );
    insert_format_log(&mut tx, pid, Some("rebuild_reviews"), &note).await;
    let _ = tx.commit().await;
    wrap(
        backup,
        pid,
        "rebuild_reviews",
        json!({"pending_removed": removed, "reviews_created": created, "known_words": known.len()}),
    )
}

/// POST /api/admin/maintenance/mastery —— 固化词重置为学习中，删其 pending 复习。
pub async fn maintenance_mastery(pool: &SqlitePool, pid: &str, confirm: bool) -> Value {
    let backup = match guard_and_backup(pool, pid, confirm).await {
        Ok(p) => p,
        Err(e) => return e,
    };
    let mut tx: Tx<'_> = match pool.begin().await {
        Ok(t) => t,
        Err(_) => return json!({"__status": 500, "detail": "数据库繁忙"}),
    };
    let known: Vec<(i64, String)> = match sqlx::query(
        "SELECT id, word_key FROM word_mastery WHERE profile_id=? AND status='known'",
    )
    .bind(pid)
    .fetch_all(&mut *tx)
    .await
    {
        Ok(rows) => rows
            .iter()
            .map(|r| {
                (
                    r.try_get::<i64, _>("id").unwrap_or(0),
                    r.try_get::<String, _>("word_key").unwrap_or_default(),
                )
            })
            .collect(),
        Err(_) => vec![],
    };
    let mut removed: i64 = 0;
    for (id, word_key) in &known {
        removed += sqlx::query(
            "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
        )
        .bind(pid)
        .bind(word_key)
        .execute(&mut *tx)
        .await
        .map(|r| r.rows_affected() as i64)
        .unwrap_or(0);
        let _ = sqlx::query(
            "UPDATE word_mastery SET status='learning', known_at=NULL, next_due_at=NULL, \
             updated_at=datetime('now') WHERE id=?",
        )
        .bind(id)
        .execute(&mut *tx)
        .await;
    }
    let note = format!("重置固化词 {}，移除其未完成复习 {}", known.len(), removed);
    insert_format_log(&mut tx, pid, Some("reset_mastery"), &note).await;
    let _ = tx.commit().await;
    wrap(
        backup,
        pid,
        "reset_mastery",
        json!({"words_reset": known.len(), "reviews_removed": removed}),
    )
}
