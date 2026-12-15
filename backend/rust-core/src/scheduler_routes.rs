//! 调度读路由：逐行移植 Python app/scheduler.py 的 build_today/calendar/progress。
//! 只读、不改库。输出结构/字段顺序严格对齐。
use crate::days::D;
use crate::db::*;
use serde_json::{json, Value};
use sqlx::SqlitePool;
use std::collections::{BTreeMap, BTreeSet};

const REVIEW_CAP_SOURCE: &str = "pool";
const REVIEW_MERGE_WINDOW_DAYS: i64 = 3;

// Python re.sub(r"\s+", " ", word.strip()).lower()
fn word_key(word: &str) -> String {
    let mut out = String::new();
    let mut in_space = false;
    for ch in word.trim().chars() {
        if ch.is_whitespace() {
            if !in_space {
                out.push(' ');
            }
            in_space = true;
        } else {
            out.push(ch);
            in_space = false;
        }
    }
    out.trim().to_lowercase()
}

// 进度项：对齐 _task_item 里的 progress 计算（round 保留位）。
fn round1(x: f64) -> f64 {
    (x * 10.0).round() / 10.0
}
fn round3(x: f64) -> f64 {
    (x * 1000.0).round() / 1000.0
}
async fn task_item(pool: &SqlitePool, t: &Value, prog: Option<&Value>, reason: &str) -> Value {
    let progress = if let Some(p) = prog {
        let ds = jf64(p.get("duration_sec"));
        if ds != 0.0 {
            json!({
                "position_sec": round1(jf64(p.get("position_sec"))),
                "duration_sec": round1(ds),
                "effective_sec": round1(jf64(p.get("effective_sec"))),
                "percent": round3((jf64(p.get("effective_sec")) / ds).min(1.0)),
            })
        } else {
            Value::Null
        }
    } else {
        Value::Null
    };
    let mut playable = true;
    let mut listen_state = Value::Null;
    if jstr(t.get("kind")) == "audio" {
        let ls = listening_status(pool, t).await;
        if jstr(ls.get("mode")) == "video_or_speaker" {
            playable = false;
        }
        listen_state = ls;
    }
    json!({
        "type": "task", "id": jint(t.get("id")), "title": jstr(t.get("title")),
        "kind": jstr(t.get("kind")), "duration_min": jint(t.get("duration_min")),
        "resource_ref": jstr(t.get("resource_ref")),
        "meta": parse_json_object(&jstr(t.get("meta"))),
        "status": jstr(t.get("status")), "progress": progress, "reason": reason,
        "playable": playable, "listen_status": listen_state,
    })
}

// _task_mastery_skip：meta.words 非空且每个词 word_mastery.status=='known'
async fn task_mastery_skip(pool: &SqlitePool, pid: &str, task: &Value) -> bool {
    let meta = parse_json_object(&jstr(task.get("meta")));
    let tokens = match meta.get("words") {
        Some(Value::Array(a)) => a.clone(),
        _ => return false,
    };
    if tokens.is_empty() {
        return false;
    }
    let mut seen = BTreeSet::new();
    for tok in &tokens {
        // parse_word_token：这里词包 multi 形式，取 word 字段或简单字符串
        let word = match tok {
            Value::String(s) => s.split('·').next().unwrap_or("").trim().to_string(),
            Value::Object(o) => jstr(o.get("word")).trim().to_string(),
            _ => String::new(),
        };
        let key = word_key(&word);
        if key.is_empty() || seen.contains(&key) {
            continue;
        }
        seen.insert(key.clone());
        let row = get_word_mastery(pool, pid, &key).await;
        match row {
            Some(r) if jstr(r.get("status")) == "known" => {}
            _ => return false,
        }
    }
    !seen.is_empty()
}

// _review_source → (title, kind, resource_ref, demo)
async fn review_source(pool: &SqlitePool, pid: &str, r: &Value) -> (String, String, String, bool) {
    let key = jstr(r.get("word_key")).trim().to_string();
    if !key.is_empty() {
        let row = get_word_mastery(pool, pid, &key).await;
        let word = row
            .as_ref()
            .map(|x| {
                let w = jstr(x.get("word"));
                if w.is_empty() {
                    key.clone()
                } else {
                    w
                }
            })
            .unwrap_or_else(|| key.clone());
        return (
            format!("复习单词 · {}", word),
            "word".into(),
            String::new(),
            false,
        );
    }
    let sid = jint(r.get("source_task_id"));
    let src = get_task(pool, sid).await.unwrap_or(json!({}));
    let demo = parse_json_object(&jstr(src.get("meta")))
        .get("demo")
        .map(|v| matches!(v, Value::Bool(true)))
        .unwrap_or(false);
    let title = {
        let t = jstr(src.get("title"));
        if t.is_empty() {
            format!("任务 #{}", sid)
        } else {
            t
        }
    };
    let kind = {
        let k = jstr(src.get("kind"));
        if k.is_empty() {
            "audio".into()
        } else {
            k
        }
    };
    (title, kind, jstr(src.get("resource_ref")), demo)
}

// _merge_same_source：同源、到期差≤3天的 pending 复习合并为一条展示。
fn merge_same_source(reviews: &[Value]) -> Vec<(&Value, Vec<&Value>)> {
    // groups key: (source_task_id, word_key)
    let mut groups: std::collections::BTreeMap<(i64, String), Vec<&Value>> =
        std::collections::BTreeMap::new();
    for r in reviews {
        groups
            .entry((jint(r.get("source_task_id")), jstr(r.get("word_key"))))
            .or_default()
            .push(r);
    }
    let mut merged: BTreeSet<i64> = BTreeSet::new();
    let mut result = vec![];
    for r in reviews {
        let rid = jint(r.get("id"));
        if merged.contains(&rid) {
            continue;
        }
        let bucket = groups
            .get(&(jint(r.get("source_task_id")), jstr(r.get("word_key"))))
            .cloned()
            .unwrap_or_default();
        let base = D::parse(&jstr(r.get("due_date")));
        let mut absorbed = vec![];
        for other in bucket {
            let oid = jint(other.get("id"));
            if oid == rid || merged.contains(&oid) {
                continue;
            }
            let delta = D::parse(&jstr(other.get("due_date"))).0 - base.0;
            if (0..=REVIEW_MERGE_WINDOW_DAYS).contains(&delta) {
                absorbed.push(other);
                merged.insert(oid);
            }
        }
        result.push((r, absorbed));
    }
    result
}

pub async fn build_today(pool: &SqlitePool, pid: &str, when: D) -> Value {
    let plan = match get_active_plan(pool, pid).await {
        Some(p) => p,
        None => {
            return json!({
                "profile_id": pid, "date": when.iso(), "items": [], "error": "尚未导入课表"
            })
        }
    };
    let rest: Vec<String> = plan
        .get("rest_dates")
        .and_then(|v| serde_json::from_str(v.as_str().unwrap_or("[]")).ok())
        .unwrap_or_default();
    if rest.contains(&when.iso()) {
        return json!({"profile_id": pid, "date": when.iso(), "items": [], "reason": "休息日不排任务"});
    }
    let budget = jint(plan.get("daily_budget_min"));
    let review_cap = get_setting_int(pool, "review_pool_min", 15).await;
    let new_cap = (budget as f64 * 0.7) as i64;
    let mut items: Vec<Value> = vec![];
    let mut done_today: Vec<Value> = vec![];
    let today_str = when.iso();

    let reviews = get_reviews(pool, pid, &["pending"]).await;
    let mut review_load = 0i64;
    for (r, absorbed) in merge_same_source(&reviews) {
        let merged_ids: Vec<i64> = absorbed.iter().map(|x| jint(x.get("id"))).collect();
        let merge_note = if merged_ids.is_empty() {
            String::new()
        } else {
            format!("（同源合并 {} 条）", merged_ids.len())
        };
        let hist: Vec<Value> =
            serde_json::from_str(jstr(r.get("history")).as_str()).unwrap_or_default();
        let done_recent = hist
            .last()
            .map(|h| jstr(h.get("date")) == today_str)
            .unwrap_or(false);
        let (src_title, src_kind, src_ref, src_demo) = review_source(pool, pid, r).await;
        if done_recent {
            done_today.push(json!({
                "type":"review","id":jint(r.get("id")),"title":src_title,"kind":src_kind,
                "duration_min":jint(r.get("duration_min")),"due_date":jstr(r.get("due_date")),
                "interval_index":jint(r.get("interval_index")),"interval_days":jint(r.get("interval_days")),
                "source_task_id":jint(r.get("source_task_id")),
                "word_key":jstr(r.get("word_key")),"resource_ref":src_ref,"demo":src_demo,
                "status":"done","merged_review_ids":merged_ids,
                "reason":format!("今天已复习，保留展示到次日{}", merge_note),
            }));
            continue;
        }
        if jstr(r.get("due_date")).as_str() > today_str.as_str() {
            continue;
        }
        let dur = jint(r.get("duration_min"));
        if review_load + dur <= review_cap {
            items.push(json!({
                "type":"review","id":jint(r.get("id")),"title":src_title,"kind":src_kind,
                "duration_min":dur,"due_date":jstr(r.get("due_date")),
                "interval_index":jint(r.get("interval_index")),"interval_days":jint(r.get("interval_days")),
                "source_task_id":jint(r.get("source_task_id")),
                "word_key":jstr(r.get("word_key")),"resource_ref":src_ref,"demo":src_demo,
                "status":jstr(r.get("status")),"merged_review_ids":merged_ids,
                "reason":format!("复习优先，占用独立复习池{}", merge_note),
            }));
            review_load += dur;
        }
    }

    let tasks = get_tasks(
        pool,
        pid,
        Some(&today_str),
        &["pending", "in_progress", "done"],
        Some(&jstr(plan.get("plan_id"))),
        Some(jint(plan.get("version"))),
        false,
    )
    .await;
    let ids: Vec<i64> = tasks.iter().map(|t| jint(t.get("id"))).collect();
    let prog_map = latest_progress_map(pool, &ids).await;
    let mut task_load = 0i64;
    let mut seen: BTreeSet<i64> = BTreeSet::new();
    let mut mastery_skipped: Vec<i64> = vec![];
    for t in &tasks {
        let tid = jint(t.get("id"));
        seen.insert(tid);
        if jstr(t.get("status")) == "done" {
            done_today
                .push(task_item(pool, t, prog_map.get(&tid), "今天已学完，保留展示到次日").await);
            continue;
        }
        if task_mastery_skip(pool, pid, t).await {
            mastery_skipped.push(tid);
            continue;
        }
        let dm = jint(t.get("duration_min"));
        if task_load + dm <= new_cap {
            items.push(task_item(pool, t, prog_map.get(&tid), "课表新学任务，占用 70% 预算").await);
            task_load += dm;
        }
    }

    for lg in get_logs_date(pool, pid, &today_str).await {
        let tid = jint(lg.get("task_id"));
        if jstr(lg.get("action")) != "complete"
            || tid == 0
            || jstr(lg.get("date")) != today_str
            || seen.contains(&tid)
        {
            continue;
        }
        let t = match get_task(pool, tid).await {
            Some(t) => t,
            None => continue,
        };
        if jstr(t.get("status")) != "done" {
            continue;
        }
        seen.insert(tid);
        let ep = latest_progress_map(pool, &[tid]).await;
        done_today.push(task_item(pool, &t, ep.get(&tid), "今天已学完，保留展示到次日").await);
    }

    items.extend(done_today);
    json!({
        "profile_id": pid, "date": when.iso(),
        "plan_id": jstr(plan.get("plan_id")), "version": jint(plan.get("version")),
        "budget": {
            "total_min": budget, "review_cap_min": review_cap, "new_cap_min": new_cap,
            "review_used_min": review_load, "new_used_min": task_load,
            "review_pool_min": review_cap, "review_cap_source": "pool",
        },
        "items": items, "mastery_skipped": mastery_skipped,
    })
}

pub async fn calendar(pool: &SqlitePool, pid: &str, start: D, end: D) -> Value {
    let plan = get_active_plan(pool, pid).await;
    let mut result: BTreeMap<String, Vec<Value>> = BTreeMap::new();
    let tasks = if let Some(p) = &plan {
        get_tasks(
            pool,
            pid,
            None,
            &[],
            Some(&jstr(p.get("plan_id"))),
            Some(jint(p.get("version"))),
            false,
        )
        .await
    } else {
        vec![]
    };
    for t in tasks {
        let d = jstr(t.get("task_date"));
        if d.as_str() >= start.iso().as_str() && d.as_str() <= end.iso().as_str() {
            result.entry(d).or_default().push(json!({
                "type":"task","id":jint(t.get("id")),"title":jstr(t.get("title")),
                "kind":jstr(t.get("kind")),"status":jstr(t.get("status")),
                "duration_min":jint(t.get("duration_min")),
            }));
        }
    }
    for r in get_reviews(pool, pid, &[]).await {
        let d = jstr(r.get("due_date"));
        if d.as_str() >= start.iso().as_str() && d.as_str() <= end.iso().as_str() {
            let sid = jint(r.get("source_task_id"));
            let src = get_task(pool, sid).await;
            let (title, kind) = match src {
                Some(s) => {
                    let t = jstr(s.get("title"));
                    let k = jstr(s.get("kind"));
                    (
                        if t.is_empty() {
                            format!("复习任务 #{}", sid)
                        } else {
                            t
                        },
                        if k.is_empty() { "video".into() } else { k },
                    )
                }
                None => (format!("复习任务 #{}", sid), "video".into()),
            };
            result.entry(d).or_default().push(json!({
                "type":"review","id":jint(r.get("id")),"title":title,"kind":kind,
                "source_task_id":sid,"status":jstr(r.get("status")),
                "duration_min":jint(r.get("duration_min")),
            }));
        }
    }
    json!({"profile_id": pid, "start": start.iso(), "end": end.iso(), "days": result})
}

pub async fn progress(pool: &SqlitePool, pid: &str, media_id: &str) -> Value {
    let tasks: Vec<Value> = get_tasks(pool, pid, None, &[], None, None, false)
        .await
        .into_iter()
        .filter(|t| jstr(t.get("resource_ref")).contains(media_id))
        .collect();
    let rows =
        sqlx::query("SELECT * FROM study_logs WHERE profile_id=? AND note LIKE ? ORDER BY id DESC")
            .bind(pid)
            .bind(format!("%{}%", media_id))
            .fetch_all(pool)
            .await;
    let logs: Vec<Value> = match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, LOG_COLS)).collect(),
        Err(_) => vec![],
    };
    let done = tasks.iter().any(|t| jstr(t.get("status")) == "done");
    json!({"profile_id": pid, "media_id": media_id, "completed": done, "task_count": tasks.len() as i64, "logs": logs})
}

#[cfg(test)]
mod scheduler_pure_tests {
    use super::*;

    #[test]
    fn word_key_folds_unicode_whitespace() {
        assert_eq!(word_key("  Hello   World  "), "hello world");
        // 逐字符实现：全角空格、换行都折叠为单个半角空格
        assert_eq!(word_key("A\u{3000}B\nC"), "a b c");
        assert_eq!(word_key(""), "");
    }

    #[test]
    fn round1_round3_half_away_from_zero() {
        // scheduler 用 Rust round（half-away），与 stats 的 py_round 有意不同。
        assert_eq!(round1(1.25), 1.3);
        assert_eq!(round1(1.24), 1.2);
        assert_eq!(round3(0.1234), 0.123);
        assert_eq!(round3(0.1235), 0.124);
    }
}
