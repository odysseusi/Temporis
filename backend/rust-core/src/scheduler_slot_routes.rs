//! 第 4 批：PATCH /api/plan/slot/{item_id} 的 Rust 实现。
//! 对齐 Python routes/plan.py::patch_slot + scheduler 的
//! complete_task / mark_known / defer_task / defer_review 状态机。
use crate::days::{today_d, D};
use crate::db::{jstr, row_to_value, REVIEW_COLS, TASK_COLS};
use crate::scheduler_state;
use crate::study_log_routes::{complete_task, is_demo};
use crate::write_routes::ensure_unlocked;
use serde_json::{json, Value};
use sqlx::{SqlitePool, Transaction};

type Tx<'a> = Transaction<'a, sqlx::Sqlite>;

fn err(status: u16, detail: impl Into<String>) -> Value {
    json!({"__status": status, "detail": detail.into()})
}

/// 对齐 routes/plan.py::patch_slot：先按 type 查 task/review，二者都无 → 404。
pub(crate) async fn patch_slot(pool: &SqlitePool, item_id: i64, body: &Value) -> Value {
    let ptype = jstr(body.get("type"));
    let ptype = if ptype.is_empty() { "task" } else { &ptype };
    let action = jstr(body.get("action"));
    let note = jstr(body.get("note"));
    let date_raw = jstr(body.get("date"));
    let patch_date: Option<D> = if date_raw.is_empty() {
        None
    } else {
        Some(D::parse(&date_raw))
    };

    // 先查对象（对齐 Python：type=='task' 查 task，type=='review' 查 review）。
    let task = if ptype == "task" {
        sqlx::query("SELECT * FROM tasks WHERE id=?")
            .bind(item_id)
            .fetch_optional(pool)
            .await
            .ok()
            .flatten()
            .map(|r| row_to_value(&r, TASK_COLS))
    } else {
        None
    };
    let review = if ptype == "review" {
        sqlx::query("SELECT * FROM reviews WHERE id=?")
            .bind(item_id)
            .fetch_optional(pool)
            .await
            .ok()
            .flatten()
            .map(|r| row_to_value(&r, REVIEW_COLS))
    } else {
        None
    };
    let obj = task.as_ref().or(review.as_ref());
    let pid = match obj {
        Some(o) => jstr(o.get("profile_id")),
        None => return err(404, "任务或复习不存在"),
    };
    if let Err(msg) = ensure_unlocked(pool, &pid).await {
        return err(423, msg);
    }

    // ---- 复习分支 ----
    if let Some(r) = &review {
        if action == "defer" {
            let from = patch_date.unwrap_or_else(today_d);
            let rid = jint_of(r.get("id"));
            return match scheduler_state::defer_review(pool, rid, from).await {
                Ok(Some(nd)) => {
                    json!({"ok": true, "review_id": rid, "status": "deferred", "new_date": nd})
                }
                Ok(None) => err(404, "复习不存在"),
                Err(e) => err(400, e),
            };
        }
        return err(400, "复习不支持 complete/skip，请用 /api/study/log");
    }

    // ---- 任务分支 ----
    let t = task.unwrap();
    let tid = jint_of(t.get("id"));
    if action == "complete" {
        if is_demo(&t) {
            return err(400, "演示任务不可完成");
        }
        let when = patch_date.unwrap_or_else(today_d);
        return match complete_task(pool, tid, when, None).await {
            Ok(v) => v,
            Err(e) => e,
        };
    }
    if action == "skip" {
        if is_demo(&t) {
            return err(400, "演示任务不可跳过");
        }
        let when = patch_date.unwrap_or_else(today_d);
        return match scheduler_state::mark_known(pool, tid, when, &note).await {
            Ok(v) => v,
            Err(e) => e,
        };
    }

    // defer：显式 date 直接落该日（L1 手动指定），from_date 用 today（不是 patch.date）；
    //       无显式日期才走容量顺延。
    if let Some(pd) = patch_date {
        let today = today_d();
        let mut tx = match pool.begin().await {
            Ok(t) => t,
            Err(_) => return err(500, "数据库繁忙"),
        };
        if let Err(e) = update_task_date(&mut tx, tid, &pd.iso()).await {
            let _ = tx.rollback().await;
            return err(500, e);
        }
        if let Err(e) = insert_adjustment(
            &mut tx,
            &pid,
            Some(tid),
            None,
            "手动指定顺延",
            "L1",
            &today.iso(),
            &pd.iso(),
        )
        .await
        {
            let _ = tx.rollback().await;
            return err(500, e);
        }
        if let Err(e) = tx.commit().await {
            return err(500, e.to_string());
        }
        json!({"ok": true, "task_id": tid, "status": "deferred", "new_date": pd.iso()})
    } else {
        match scheduler_state::defer_task(pool, tid, today_d()).await {
            Ok(nd) => json!({"ok": true, "task_id": tid, "status": "deferred", "new_date": nd}),
            Err(e) => err(500, e),
        }
    }
}

fn jint_of(v: Option<&Value>) -> i64 {
    match v {
        Some(Value::Number(n)) => n.as_i64().unwrap_or(0),
        Some(Value::String(s)) => s.parse().unwrap_or(0),
        _ => 0,
    }
}

async fn update_task_date(tx: &mut Tx<'_>, task_id: i64, new_date: &str) -> Result<(), String> {
    sqlx::query("UPDATE tasks SET task_date=? WHERE id=?")
        .bind(new_date)
        .bind(task_id)
        .execute(&mut **tx)
        .await
        .map_err(|e| e.to_string())?;
    Ok(())
}

// 参数与 Python db.insert_adjustment 的 7 字段一一对应，不为凑 lint 改签名。
#[allow(clippy::too_many_arguments)]
async fn insert_adjustment(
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
        "INSERT INTO adjustments (profile_id, task_id, review_id, reason, level, from_date, to_date) \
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
