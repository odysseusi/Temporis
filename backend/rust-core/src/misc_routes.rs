//! 杂项读路由：profiles / task_progress / document_progress / words_today。
use crate::days::D;
use crate::db::*;
use serde_json::{json, Map, Value};
use sqlx::{Row, SqlitePool};

pub async fn profiles_list(pool: &SqlitePool) -> Value {
    let rows = sqlx::query("SELECT * FROM profiles ORDER BY created_at, id")
        .fetch_all(pool)
        .await;
    let list: Vec<Value> = match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, PROFILE_COLS)).collect(),
        Err(_) => vec![],
    };
    json!({"profiles": list})
}

pub async fn task_progress(pool: &SqlitePool, task_id: i64) -> Value {
    let rows = sqlx::query("SELECT * FROM playback_progress WHERE task_id=? ORDER BY id DESC")
        .bind(task_id)
        .fetch_all(pool)
        .await;
    let items: Vec<Value> = match rows {
        Ok(rs) => rs.iter().map(|r| row_to_value(r, PROGRESS_COLS)).collect(),
        Err(_) => vec![],
    };
    json!({"task_id": task_id, "items": items})
}

pub async fn document_progress_task(pool: &SqlitePool, task_id: i64) -> Value {
    let row =
        sqlx::query("SELECT * FROM document_progress WHERE task_id=? ORDER BY id DESC LIMIT 1")
            .bind(task_id)
            .fetch_optional(pool)
            .await;
    match row {
        Ok(Some(r)) => {
            let mut m = Map::new();
            let cols = [
                "id",
                "profile_id",
                "task_id",
                "page",
                "total_pages",
                "max_page",
                "effective_pages",
                "page_ms",
                "created_at",
            ];
            for c in cols {
                let v: Value = match r.try_get::<Option<String>, _>(c) {
                    Ok(Some(s)) => Value::String(s),
                    Ok(None) => {
                        if let Ok(Some(n)) = r.try_get::<Option<i64>, _>(c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                    Err(_) => {
                        if let Ok(n) = r.try_get::<i64, _>(c) {
                            json!(n)
                        } else {
                            Value::Null
                        }
                    }
                };
                m.insert(c.to_string(), v);
            }
            // get_document_progress: page_ms = json.loads(page_ms or "{}")
            let pm = parse_json_object(&jstr(m.get("page_ms")));
            m.insert("page_ms".into(), pm);
            Value::Object(m)
        }
        _ => json!({"task_id": task_id, "page": 1, "total_pages": 0, "page_ms": {}}),
    }
}

/// 对齐 scheduler.parse_word_token：支持 dict / dict字符串 / 短格式。
/// pub(crate) 供第 3 批 study_log 的词级复习派生复用（避免第三份实现）。
pub(crate) fn parse_word_token(token: &Value) -> (String, String) {
    match token {
        Value::Object(o) => {
            let w = jstr(o.get("word")).trim().to_string();
            let t = jstr(o.get("tier")).to_uppercase();
            (w, t)
        }
        other => {
            let text = match other {
                Value::String(s) => s.trim().to_string(),
                _ => String::new(),
            };
            if text.starts_with('{') && text.ends_with('}') {
                // 优先 json.loads，再 literal_eval（Python dict 字符串用单引号，json 会失败）
                if let Ok(v) = serde_json::from_str::<Value>(&text) {
                    if let Some(o) = v.as_object() {
                        return (
                            jstr(o.get("word")).trim().to_string(),
                            jstr(o.get("tier")).to_uppercase(),
                        );
                    }
                }
                // 简易 ast.literal_eval：单引号替换成双引号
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
            // 短格式：按 · 切分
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
    }
}

pub(crate) fn word_key(word: &str) -> String {
    // re.sub(r"\s+", " ", word.strip()).lower()
    word.trim()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase()
}
pub async fn words_today(pool: &SqlitePool, pid: &str, when: D) -> Value {
    let plan = get_active_plan(pool, pid).await;
    let tasks = match &plan {
        Some(p) => {
            get_tasks(
                pool,
                pid,
                Some(&when.iso()),
                &["pending", "in_progress", "done"],
                Some(&jstr(p.get("plan_id"))),
                Some(jint(p.get("version"))),
                false,
            )
            .await
        }
        None => vec![],
    };
    // mastery map: word_key -> row
    let mrows = sqlx::query("SELECT * FROM word_mastery WHERE profile_id=?")
        .bind(pid)
        .fetch_all(pool)
        .await;
    let mut mastery: std::collections::BTreeMap<String, Value> = std::collections::BTreeMap::new();
    if let Ok(rs) = mrows {
        for r in &rs {
            let v = row_to_value(r, MASTERY_COLS);
            mastery.insert(jstr(v.get("word_key")), v);
        }
    }
    let mut items = vec![];
    let mut seen: std::collections::BTreeSet<(String, String)> = std::collections::BTreeSet::new();
    for task in &tasks {
        let meta = parse_json_object(&jstr(task.get("meta")));
        for (group, field) in [("learn", "words"), ("review", "review_words")] {
            let tokens = match meta.get(field) {
                Some(Value::Array(a)) => a.clone(),
                _ => continue,
            };
            for tok in &tokens {
                let (word, tier) = parse_word_token(tok);
                let key = word_key(&word);
                if key.is_empty() || seen.contains(&(group.into(), key.clone())) {
                    continue;
                }
                seen.insert((group.into(), key.clone()));
                let state = mastery.get(&key);
                items.push(json!({
                    "word": word, "word_key": key, "tier": tier, "group": group,
                    "status": state.map(|s| jstr(s.get("status"))).unwrap_or_else(|| "learning".into()),
                    "known_at": state.map(|s| s.get("known_at").cloned().unwrap_or(Value::Null)).unwrap_or(Value::Null),
                    "review_count": state.map(|s| jint(s.get("review_count"))).unwrap_or(0),
                    "next_due_at": state.map(|s| s.get("next_due_at").cloned().unwrap_or(Value::Null)).unwrap_or(Value::Null),
                    "source_task_id": jint(task.get("id")),
                }));
            }
        }
    }
    let known = items
        .iter()
        .filter(|i| jstr(i.get("status")) == "known")
        .count() as i64;
    let learning = items
        .iter()
        .filter(|i| jstr(i.get("status")) == "learning")
        .count() as i64;
    json!({
        "profile_id": pid, "date": when.iso(), "items": items,
        "known_count": known, "learning_count": learning,
    })
}

#[cfg(test)]
mod misc_tests {
    use super::*;

    #[test]
    fn word_key_normalizes() {
        assert_eq!(word_key("  Hello   World  "), "hello world");
        assert_eq!(word_key("Apple\tPIE"), "apple pie");
    }

    #[test]
    fn parse_word_token_object_and_string() {
        // JSON 对象：word + tier 大写
        let obj = serde_json::json!({"word": "  apple ", "tier": "t2"});
        assert_eq!(parse_word_token(&obj), ("apple".into(), "T2".into()));
        // 普通字符串：短格式
        assert_eq!(
            parse_word_token(&serde_json::json!("梨·T1")),
            ("梨".into(), "T1".into())
        );
        // 非字符串非对象 → 空
        assert_eq!(
            parse_word_token(&serde_json::json!(123)),
            ("".into(), "".into())
        );
    }
}
