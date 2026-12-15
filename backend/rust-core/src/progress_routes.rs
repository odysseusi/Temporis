//! 第 4 批：POST /api/study/progress 的 Rust 实现。
//! 对齐 Python routes/plan.py::study_progress_report：完成判定以服务端可验证数据为准。
use crate::days::{today_d, D};
use crate::db::{jstr, row_to_value, TASK_COLS};
use crate::scheduler_state;
use crate::stats_routes::py_round;
use crate::study_log_routes::{complete_task, is_demo};
use crate::write_routes::ensure_unlocked;
use serde_json::{json, Value};
use sqlx::SqlitePool;

fn err(status: u16, detail: impl Into<String>) -> Value {
    json!({"__status": status, "detail": detail.into()})
}

fn f64_of(v: Option<&Value>) -> f64 {
    match v {
        Some(Value::Number(n)) => n.as_f64().unwrap_or(0.0),
        Some(Value::String(s)) => s.parse().unwrap_or(0.0),
        _ => 0.0,
    }
}

/// 对齐 routes/plan.py::study_progress_report。
pub(crate) async fn study_progress_report(pool: &SqlitePool, body: &Value) -> Value {
    let task_id = body.get("task_id").and_then(|v| v.as_i64()).unwrap_or(0);
    let row = sqlx::query("SELECT * FROM tasks WHERE id=?")
        .bind(task_id)
        .fetch_optional(pool)
        .await
        .ok()
        .flatten();
    let task = match row {
        Some(r) => row_to_value(&r, TASK_COLS),
        None => return err(404, "任务不存在"),
    };
    let task_pid = jstr(task.get("profile_id"));
    if let Err(msg) = ensure_unlocked(pool, &task_pid).await {
        return err(423, msg);
    }

    let duration = 0.0_f64.max(f64_of(body.get("duration_sec")));
    let duration_min = crate::db::jint(task.get("duration_min"));
    // expected = duration if >=5 else (duration_min*60 or duration)。
    // Python: round(int, 1) 返回 int，round(float, 1) 返回 float；
    // duration_min*60 是 int 来源，需保留整数类型（expected_sec 输出 600 而非 600.0）。
    let mut expected_is_int = false;
    let expected = if duration >= 5.0 {
        duration
    } else if duration_min != 0 {
        expected_is_int = true;
        (duration_min as f64) * 60.0
    } else {
        duration
    };
    let mut effective = 0.0_f64.max(f64_of(body.get("effective_sec")));
    if duration > 0.0 {
        effective = effective.min(duration);
    }
    if expected > 0.0 {
        effective = effective.min(expected * 1.05);
    }
    let kind = jstr(task.get("kind"));
    let ratio = if kind == "audio" { 0.8 } else { 0.9 };
    let threshold = if expected > 0.0 {
        expected * ratio
    } else {
        duration * ratio
    };

    // 服务端权威日期：客户端偏差 >1 天以服务器为准。
    let today = today_d();
    let date_raw = jstr(body.get("date"));
    let client_date = if date_raw.is_empty() {
        today
    } else {
        D::parse(&date_raw)
    };
    let study_date = if (client_date.0 - today.0).abs() <= 1 {
        client_date
    } else {
        today
    };

    // 已绑定视频的听力任务不由本地播放完成。
    let meta = crate::db::parse_json_object(&jstr(task.get("meta")));
    let bound_listening = kind == "audio"
        && meta
            .get("listen_video_task")
            .and_then(|v| v.as_i64())
            .unwrap_or(0)
            != 0;

    // profile_id：body 给的使用 body 的，缺省回任务档案（Python 用 body.profile_id 默认值＝default_profile）。
    let body_pid = {
        let p = jstr(body.get("profile_id"));
        if p.is_empty() {
            task_pid.clone()
        } else {
            p
        }
    };
    let position = f64_of(body.get("position_sec"));
    let playback_rate = f64_of(body.get("playback_rate"));
    // insert_progress 单事务（Python 里 insert_progress 自己 commit）。
    let _ = sqlx::query(
        "INSERT INTO playback_progress \
         (profile_id, task_id, position_sec, duration_sec, effective_sec, playback_rate) \
         VALUES (?,?,?,?,?,?)",
    )
    .bind(&body_pid)
    .bind(task_id)
    .bind(position)
    .bind(duration)
    .bind(effective)
    .bind(playback_rate)
    .execute(pool)
    .await;

    // 视频 ended（非演示任务）→ on_video_ended。
    let event = jstr(body.get("event"));
    let video_result: Option<Value> = if kind == "video" && event == "ended" && !is_demo(&task) {
        Some(scheduler_state::on_video_ended(pool, task_id, study_date).await)
    } else {
        None
    };

    // 完成判定：未绑定听力、非演示、expected>0、effective>=threshold、倍速<=1.5。
    let mastery = body
        .get("mastery")
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty());
    let completed = if !bound_listening
        && !is_demo(&task)
        && expected > 0.0
        && effective >= threshold
        && playback_rate <= 1.5
    {
        let _ = complete_task(pool, task_id, study_date, mastery).await;
        true
    } else {
        false
    };

    json!({
        "ok": true,
        "completed": completed,
        "threshold_sec": py_round(threshold, 1),
        "effective_sec": py_round(effective, 1),
        "expected_sec": if expected_is_int {
            json!(expected as i64)
        } else {
            json!(py_round(expected, 1))
        },
        "date_used": study_date.iso(),
        "video_result": video_result,
    })
}
