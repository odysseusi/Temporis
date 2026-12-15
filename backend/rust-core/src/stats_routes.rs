//! 统计与周报：逐行移植 Python app/stats.py，输出结构/字段顺序严格对齐。
use crate::days::{civil_from_days, civil_to_days, today_d, D};
use crate::db::*;
use serde_json::{json, Map, Value};
use sqlx::{Row, SqlitePool};

// Python round() 是银行家舍入（round half to even），且基于十进制精确值。
// 不能用 `x * 10^n` 再 round：浮点乘法会把 2.675 这类值凑成整 .5（267.5）导致误判。
// Rust 的 format!("{:.*}") 内部用精确十进制舍入，与 Python round() 语义一致。
pub(crate) fn py_round(x: f64, ndigits: i32) -> f64 {
    let n = ndigits.max(0) as usize;
    format!("{:.*}", n, x).parse().unwrap_or(0.0)
}
fn r3(x: f64) -> f64 {
    py_round(x, 3)
}
fn r1(x: f64) -> f64 {
    py_round(x, 1)
}

const WEEKDAY_CN: [&str; 7] = ["一", "二", "三", "四", "五", "六", "日"];

async fn logs_in(pool: &SqlitePool, pid: &str, start: &str, end: &str) -> Vec<Value> {
    let rows = sqlx::query(
        "SELECT * FROM study_logs WHERE profile_id=? AND date>=? AND date<=? ORDER BY date, id",
    )
    .bind(pid)
    .bind(start)
    .bind(end)
    .fetch_all(pool)
    .await;
    match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, LOG_COLS)).collect(),
        Err(_) => vec![],
    }
}

/// 区间内任务（按当前生效 plan 过滤），对齐 stats._tasks_in。
async fn tasks_in(
    pool: &SqlitePool,
    pid: &str,
    start: &str,
    end: &str,
    plan: &Value,
) -> Vec<Value> {
    let all = get_tasks(
        pool,
        pid,
        None,
        &[],
        Some(&jstr(plan.get("plan_id"))),
        Some(jint(plan.get("version"))),
        false,
    )
    .await;
    all.into_iter()
        .filter(|t| {
            let d = jstr(t.get("task_date"));
            d.as_str() >= start && d.as_str() <= end
        })
        .collect()
}

fn vset(v: &Value) -> Vec<String> {
    match v {
        Value::Array(a) => a
            .iter()
            .map(|x| match x {
                Value::String(s) => s.clone(),
                _ => x.to_string(),
            })
            .collect(),
        _ => vec![],
    }
}

async fn deferred_in(pool: &SqlitePool, pid: &str, start: &str, end: &str) -> i64 {
    let rows = sqlx::query(
        "SELECT a.task_id, t.status FROM adjustments a LEFT JOIN tasks t ON t.id=a.task_id \
         WHERE a.profile_id=? AND a.task_id IS NOT NULL AND a.from_date>=? AND a.from_date<=?",
    )
    .bind(pid)
    .bind(start)
    .bind(end)
    .fetch_all(pool)
    .await;
    let mut ids = std::collections::BTreeSet::new();
    if let Ok(rs) = rows {
        for r in rs {
            if let Ok(Some(id)) = r.try_get::<Option<i64>, _>("task_id") {
                ids.insert(id);
            }
        }
    }
    // skipped 任务（区间内、当前 plan）
    if let Some(plan) = get_active_plan(pool, pid).await {
        for t in tasks_in(pool, pid, start, end, &plan).await {
            if jstr(t.get("status")) == "skipped" {
                if let Some(id) = t.get("id") {
                    ids.insert(jint(Some(id)));
                }
            }
        }
    }
    ids.len() as i64
}

async fn period(pool: &SqlitePool, pid: &str, start: &str, end: &str, plan: &Value) -> Value {
    let tasks = tasks_in(pool, pid, start, end, plan).await;
    let logs = logs_in(pool, pid, start, end).await;
    let done: Vec<&Value> = tasks
        .iter()
        .filter(|t| jstr(t.get("status")) == "done")
        .collect();
    let review_logs: Vec<&Value> = logs
        .iter()
        .filter(|l| jstr(l.get("action")) == "review")
        .collect();
    let mut study_days = std::collections::BTreeSet::new();
    for l in &logs {
        let a = jstr(l.get("action"));
        if a == "complete" || a == "partial" || a == "review" {
            study_days.insert(jstr(l.get("date")));
        }
    }
    let cnt = |res: &str| {
        review_logs
            .iter()
            .filter(|l| jstr(l.get("result")) == res)
            .count() as i64
    };
    let remember = cnt("remember");
    let fuzzy = cnt("fuzzy");
    let forgot = cnt("forgot");
    let planned = tasks.len() as i64;
    let completion = if planned > 0 {
        json!(r3(done.len() as f64 / planned as f64))
    } else {
        Value::Null
    };
    let study_min: i64 = done.iter().map(|t| jint(t.get("duration_min"))).sum();
    let accuracy = if !review_logs.is_empty() {
        json!(r3(remember as f64 / review_logs.len() as f64))
    } else {
        Value::Null
    };
    json!({
        "start": start, "end": end,
        "planned": planned, "done": done.len() as i64,
        "completion_rate": completion,
        "study_min": study_min,
        "deferred": deferred_in(pool, pid, start, end).await,
        "reviews": review_logs.len() as i64,
        "review_remember": remember, "review_fuzzy": fuzzy, "review_forgot": forgot,
        "review_accuracy": accuracy,
        "study_days": study_days.len() as i64,
    })
}

async fn streak(pool: &SqlitePool, pid: &str, today: D) -> Value {
    let rows = sqlx::query(
        "SELECT DISTINCT date FROM study_logs WHERE profile_id=? AND action IN ('complete','partial','review') ORDER BY date DESC",
    ).bind(pid).fetch_all(pool).await;
    let mut days = std::collections::BTreeSet::new();
    if let Ok(rs) = rows {
        for r in rs {
            if let Ok(Some(s)) = r.try_get::<Option<String>, _>("date") {
                days.insert(s);
            }
        }
    }
    if days.is_empty() {
        return json!({"current": 0, "best": 0, "last_study_date": Value::Null});
    }
    let last = days.iter().next_back().unwrap().clone(); // max
    let anchor = if D::parse(&last) > today {
        D::parse(&last)
    } else {
        today
    };
    let mut cursor = if days.contains(&anchor.iso()) {
        anchor
    } else {
        anchor.add(-1)
    };
    let mut current = 0i64;
    while days.contains(&cursor.iso()) {
        current += 1;
        cursor = cursor.add(-1);
    }
    let mut best = 0i64;
    let mut run = 0i64;
    let mut prev: Option<D> = None;
    for d in &days {
        let cur = D::parse(d);
        run = if let Some(p) = prev {
            if cur.0 - p.0 == 1 {
                run + 1
            } else {
                1
            }
        } else {
            1
        };
        best = best.max(run);
        prev = Some(cur);
    }
    json!({"current": current, "best": best, "last_study_date": last})
}

async fn reviews_block(pool: &SqlitePool, pid: &str, today: D) -> Value {
    let all = get_reviews(pool, pid, &[]).await;
    let pending: Vec<&Value> = all
        .iter()
        .filter(|r| jstr(r.get("status")) == "pending")
        .collect();
    let due_today = pending
        .iter()
        .filter(|r| jstr(r.get("due_date")).as_str() <= today.iso().as_str())
        .count() as i64;
    let sumcnt = |k: &str| -> i64 { all.iter().map(|r| jint(r.get(k))).sum() };
    let remember = sumcnt("remember_cnt");
    let fuzzy = sumcnt("fuzzy_cnt");
    let forgot = sumcnt("forgot_cnt");
    let total = remember + fuzzy + forgot;
    let intervals: Vec<i64> = pending
        .iter()
        .map(|r| jint(r.get("interval_days")))
        .collect();
    let next_due = pending
        .first()
        .map(|r| json!(jstr(r.get("due_date"))))
        .unwrap_or(Value::Null);
    let accuracy = if total > 0 {
        json!(r3(remember as f64 / total as f64))
    } else {
        Value::Null
    };
    let avg = if !intervals.is_empty() {
        json!(r1(
            intervals.iter().sum::<i64>() as f64 / intervals.len() as f64
        ))
    } else {
        Value::Null
    };
    let mastered = all
        .iter()
        .filter(|r| jint(r.get("interval_index")) >= 4)
        .count() as i64;
    json!({
        "total": all.len() as i64, "pending": pending.len() as i64, "due_today": due_today,
        "next_due": next_due, "remember": remember, "fuzzy": fuzzy, "forgot": forgot,
        "accuracy": accuracy, "avg_interval_days": avg, "mastered": mastered,
    })
}

async fn library(pool: &SqlitePool, pid: &str, plan: &Value) -> Value {
    if plan.is_null() {
        return json!({
            "video": {"total":0,"done":0}, "audio": {"total":0,"done":0},
            "overall": {"total":0,"done":0,"percent":0}
        });
    }
    let tasks = get_tasks(
        pool,
        pid,
        None,
        &[],
        Some(&jstr(plan.get("plan_id"))),
        Some(jint(plan.get("version"))),
        false,
    )
    .await;
    let mut out = Map::new();
    for kind in ["video", "audio", "document"] {
        let sub: Vec<&Value> = tasks
            .iter()
            .filter(|t| jstr(t.get("kind")) == kind)
            .collect();
        if sub.is_empty() && kind == "document" {
            continue;
        }
        let done = sub
            .iter()
            .filter(|t| jstr(t.get("status")) == "done")
            .count() as i64;
        out.insert(
            kind.into(),
            json!({"total": sub.len() as i64, "done": done}),
        );
    }
    let total = tasks.len() as i64;
    let done = tasks
        .iter()
        .filter(|t| jstr(t.get("status")) == "done")
        .count() as i64;
    let percent = if total > 0 {
        json!(r3(done as f64 / total as f64))
    } else {
        json!(0)
    };
    out.insert(
        "overall".into(),
        json!({"total": total, "done": done, "percent": percent, "remaining": total - done}),
    );
    Value::Object(out)
}

fn local_time(s: &str) -> String {
    if s.is_empty() {
        return String::new();
    }
    // "YYYY-MM-DD HH:MM:SS" +8h → "MM-DD HH:MM"
    let p: Vec<&str> = s.split_whitespace().collect();
    if p.len() != 2 {
        return s.to_string();
    }
    let parts: Vec<i64> = p[0].split('-').filter_map(|x| x.parse().ok()).collect();
    let t: Vec<i64> = p[1].split(':').filter_map(|x| x.parse().ok()).collect();
    if parts.len() != 3 || t.len() != 3 {
        return s.to_string();
    }
    let z = civil_to_days(parts[0], parts[1], parts[2]) * 86400
        + t[0] * 3600
        + t[1] * 60
        + t[2]
        + 8 * 3600;
    let iso = civil_from_days(z.div_euclid(86400));
    let secs = z.rem_euclid(86400);
    let md: Vec<&str> = iso.split('-').collect();
    format!(
        "{}-{} {:02}:{:02}",
        md.get(1).unwrap_or(&"00"),
        md.get(2).unwrap_or(&"00"),
        secs / 3600,
        (secs % 3600) / 60
    )
}

async fn adjustments(pool: &SqlitePool, pid: &str, limit: i64) -> Vec<Value> {
    let rows = sqlx::query(
        "SELECT a.*, t.title AS task_title FROM adjustments a LEFT JOIN tasks t ON t.id=a.task_id \
         WHERE a.profile_id=? ORDER BY a.id DESC LIMIT ?",
    )
    .bind(pid)
    .bind(limit)
    .fetch_all(pool)
    .await;
    let mut out = vec![];
    if let Ok(rs) = rows {
        for r in rs {
            let mut m = Map::new();
            for c in ADJ_COLS {
                let v: Value = match r.try_get::<Option<String>, _>(*c) {
                    Ok(Some(s)) => Value::String(s),
                    Ok(None) => {
                        if let Ok(Some(n)) = r.try_get::<Option<i64>, _>(*c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                    Err(_) => {
                        if let Ok(n) = r.try_get::<i64, _>(*c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                };
                m.insert((*c).to_string(), v);
            }
            // JOIN 出的 task_title 不在 ADJ_COLS，单独读进 map（对齐 Python dict(row)）。
            let ttitle = r.try_get::<Option<String>, _>("task_title").ok().flatten();
            m.insert(
                "task_title".into(),
                ttitle.map(Value::String).unwrap_or(Value::Null),
            );
            let title = jstr(m.get("task_title"));
            let obj = if jint(m.get("review_id")) != 0 {
                format!("复习 #{}", jint(m.get("review_id")))
            } else if !title.is_empty() {
                title
            } else {
                "任务".into()
            };
            m.insert("object".into(), json!(obj));
            m.insert("at".into(), json!(local_time(&jstr(m.get("created_at")))));
            let summary = {
                let r = jstr(m.get("reason"));
                if !r.is_empty() {
                    r
                } else {
                    jstr(m.get("level"))
                }
            };
            m.insert("summary".into(), json!(summary));
            out.push(Value::Object(m));
        }
    }
    out
}

async fn recent(pool: &SqlitePool, pid: &str, limit: i64) -> Vec<Value> {
    let rows = sqlx::query(
        "SELECT l.date, l.action, l.result, l.task_id, l.review_id, t.title AS task_title, t.kind AS task_kind \
         FROM study_logs l LEFT JOIN tasks t ON t.id=l.task_id WHERE l.profile_id=? \
         ORDER BY l.date DESC, l.id DESC LIMIT ?",
    ).bind(pid).bind(limit).fetch_all(pool).await;
    let mut out = vec![];
    if let Ok(rs) = rows {
        for r in rs {
            let mut m = Map::new();
            for c in &[
                "date",
                "action",
                "result",
                "task_id",
                "review_id",
                "task_title",
                "task_kind",
            ] {
                let v: Value = match r.try_get::<Option<String>, _>(*c) {
                    Ok(Some(s)) => Value::String(s),
                    Ok(None) => {
                        if let Ok(Some(n)) = r.try_get::<Option<i64>, _>(*c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                    Err(_) => {
                        if let Ok(n) = r.try_get::<i64, _>(*c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                };
                m.insert((*c).to_string(), v);
            }
            let action = jstr(m.get("action"));
            let result = jstr(m.get("result"));
            let title = jstr(m.get("task_title"));
            let label = if action == "review" {
                let rlabel = match result.as_str() {
                    "remember" => "记得",
                    "fuzzy" => "模糊",
                    "forgot" => "忘记",
                    _ => result.as_str(),
                };
                format!("复习 · {}", rlabel)
            } else if action == "complete" {
                format!("完成 · {}", if title.is_empty() { "任务" } else { &title })
            } else {
                format!("{} · {}", action, title)
                    .trim()
                    .trim_start_matches("·")
                    .trim()
                    .to_string()
            };
            m.insert("label".into(), json!(label));
            out.push(Value::Object(m));
        }
    }
    out
}

pub async fn report(pool: &SqlitePool, pid: &str, week_of: Option<&str>) -> Value {
    let today = today_d();
    let week = week_of.map(D::parse).unwrap_or(today);
    let monday = week.add(-week.weekday());
    let start = monday;
    let end = monday.add(6);
    let prev_start = start.add(-7);
    let prev_end = end.add(-7);

    let plan = match get_active_plan(pool, pid).await {
        Some(p) => p,
        None => {
            return json!({
                "profile_id": pid, "error": "尚未导入课表",
                "week": {"start": start.iso(), "end": end.iso()}
            })
        }
    };

    let this_week = period(pool, pid, &start.iso(), &end.iso(), &plan).await;
    let last_week = period(pool, pid, &prev_start.iso(), &prev_end.iso(), &plan).await;

    let mut daily = vec![];
    for i in 0..7 {
        let d = start.add(i);
        let tasks = tasks_in(pool, pid, &d.iso(), &d.iso(), &plan).await;
        let done: Vec<&Value> = tasks
            .iter()
            .filter(|t| jstr(t.get("status")) == "done")
            .collect();
        let logs = logs_in(pool, pid, &d.iso(), &d.iso()).await;
        let minutes: i64 = done.iter().map(|t| jint(t.get("duration_min"))).sum();
        let reviews = logs
            .iter()
            .filter(|l| jstr(l.get("action")) == "review")
            .count() as i64;
        let rest: Vec<String> = plan.get("rest_dates").map(vset).unwrap_or_default();
        daily.push(json!({
            "date": d.iso(), "weekday": WEEKDAY_CN[d.weekday() as usize],
            "planned": tasks.len() as i64, "done": done.len() as i64,
            "minutes": minutes, "reviews": reviews,
            "is_today": d == today, "is_rest": rest.contains(&d.iso()),
        }));
    }

    let plan_start = D::parse(&jstr(plan.get("start_date")));
    let plan_end = D::parse(&jstr(plan.get("end_date")));
    let overall = period(pool, pid, &plan_start.iso(), &plan_end.iso(), &plan).await;

    json!({
        "profile_id": pid,
        "plan_id": jstr(plan.get("plan_id")),
        "version": jint(plan.get("version")),
        "plan_range": {"start": plan_start.iso(), "end": plan_end.iso()},
        "week": {"start": start.iso(), "end": end.iso(), "prev_start": prev_start.iso(), "prev_end": prev_end.iso()},
        "this_week": this_week, "last_week": last_week, "daily": daily,
        "streak": streak(pool, pid, today).await,
        "reviews": reviews_block(pool, pid, today).await,
        "library": library(pool, pid, &plan).await,
        "overall": overall,
        "adjustments": adjustments(pool, pid, 6).await,
        "recent": recent(pool, pid, 12).await,
    })
}

#[cfg(test)]
mod py_round_tests {
    use super::*;

    fn close(a: f64, b: f64) -> bool {
        (a - b).abs() < 1e-9
    }

    #[test]
    fn bankers_rounding_at_half() {
        // Python round() 是 round-half-to-even，Rust f64::round 是 half-away-from-zero。
        // 这些是两者会分歧的边界，必须锁死。
        assert!(close(py_round(0.5, 0), 0.0), "round(0.5)=0 (even)");
        assert!(close(py_round(1.5, 0), 2.0), "round(1.5)=2 (even)");
        assert!(close(py_round(2.5, 0), 2.0), "round(2.5)=2 (even)");
        assert!(close(py_round(3.5, 0), 4.0), "round(3.5)=4 (even)");
        assert!(close(py_round(-0.5, 0), -0.0), "round(-0.5)=-0");
        assert!(close(py_round(-1.5, 0), -2.0), "round(-1.5)=-2 (even)");
    }

    #[test]
    fn rounding_at_decimals() {
        assert!(close(py_round(1.2345, 3), 1.234)); // 银行家：4 是偶数，舍
        assert!(close(py_round(1.2355, 3), 1.236)); // 5 是奇数，进
        assert!(close(py_round(2.675, 2), 2.67)); // 浮点表示略小于 2.675
        assert!(close(r3(0.123456), 0.123));
        assert!(close(r1(9.95), 9.9)); // 浮点/银行家综合
    }

    #[test]
    fn rounding_non_half_is_plain() {
        assert!(close(py_round(1.44, 1), 1.4));
        assert!(close(py_round(1.46, 1), 1.5));
        assert!(close(py_round(0.0, 3), 0.0));
        assert!(close(py_round(-1.46, 1), -1.5));
    }
}
