//! admin 纯设置读写路由：health / users / review-pool / plan-lock。
//!
//! 与 Python routes/admin.py 的对应函数逐字节对齐（字段顺序、nullable、常量）。
//! 鉴权仍在 Python 网关（session_guard）完成，本模块只做 SQLite 读写与常量返回。
//! admin 的维护类路由（backup / media-paths / maintenance / cache / plan/format）
//! 依赖文件系统与子进程，属能力边界，留在 Python。
use serde_json::{json, Value};
use sqlx::{Row, SqlitePool};

use crate::db::row_to_value;

/// 对齐 Python state.APP_VERSION；切版时须与 Python 同步（health 是常量路由）。
const APP_VERSION: &str = "v0.7.2";
const REVIEW_POOL_MIN: i64 = 15;
const REVIEW_CAP_SOURCE: &str = "pool";
const PLAN_LOCK_PREFIX: &str = "plan_lock:";

/// GET /api/admin/health —— 与 health() 返回结构严格一致。
pub fn health() -> Value {
    json!({"ok": true, "service": "mvp-backend", "version": APP_VERSION})
}

/// GET /api/admin/users —— 与 admin_users() 一致。
/// SQL 与 auth.list_users() 相同，列顺序即 dict(row) 的键顺序。
pub async fn users(pool: &SqlitePool) -> Value {
    let rows = sqlx::query(
        "SELECT id, username, role, profile_id, created_at FROM users ORDER BY role, id",
    )
    .fetch_all(pool)
    .await
    .unwrap_or_default();
    let list: Vec<Value> = rows
        .iter()
        .map(|r| row_to_value(r, &["id", "username", "role", "profile_id", "created_at"]))
        .collect();
    json!({"ok": true, "users": list})
}

/// 对齐 scheduler._setting_int：无行→default；有行→clamp(low,high)，解析失败→default。
/// Python int(" 20 ") 会 strip，int("20.5") 抛错，这里用 trim + parse::<i64> 对齐。
fn setting_int(raw: Option<String>, default: i64, low: i64, high: i64) -> i64 {
    match raw {
        None => default,
        Some(s) => s
            .trim()
            .parse::<i64>()
            .map(|v| v.clamp(low, high))
            .unwrap_or(default),
    }
}
/// GET /api/admin/review-pool —— 与 admin_get_review_pool() 一致。
pub async fn review_pool_get(pool: &SqlitePool) -> Value {
    let raw: Option<String> =
        sqlx::query("SELECT value FROM app_settings WHERE key='review_pool_min'")
            .fetch_optional(pool)
            .await
            .ok()
            .flatten()
            .and_then(|r| r.try_get::<Option<String>, _>("value").ok().flatten());
    let value = setting_int(raw, REVIEW_POOL_MIN, 0, 240);
    json!({"ok": true, "review_pool_min": value,
           "default_min": REVIEW_POOL_MIN, "source": REVIEW_CAP_SOURCE})
}

/// POST /api/admin/review-pool —— 与 admin_set_review_pool() 一致。
/// Pydantic ReviewPoolIn 默认 15；int 转换在 handler 侧完成，这里做 clamp 与 upsert。
pub async fn review_pool_set(pool: &SqlitePool, body: &Value) -> Value {
    let raw = body
        .get("review_pool_min")
        .and_then(|v| {
            v.as_i64()
                .or_else(|| v.as_str().and_then(|s| s.trim().parse::<i64>().ok()))
                .or_else(|| v.as_f64().map(|f| f as i64))
        })
        .unwrap_or(REVIEW_POOL_MIN);
    let value = raw.clamp(0, 240);
    let _ = sqlx::query(
        "INSERT INTO app_settings (key, value) VALUES (?, ?) \
         ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=datetime('now')",
    )
    .bind("review_pool_min")
    .bind(value.to_string())
    .execute(pool)
    .await;
    json!({"ok": true, "review_pool_min": value})
}

/// GET /api/admin/plan-lock —— 与 admin_get_plan_lock() 一致。
/// Python 读两次（updated_at 一次、is_plan_locked 一次），这里一次取两列，语义等价。
pub async fn plan_lock_get(pool: &SqlitePool, profile_id: &str) -> Value {
    let key = format!("{}{}", PLAN_LOCK_PREFIX, profile_id);
    let row = sqlx::query("SELECT value, updated_at FROM app_settings WHERE key=?")
        .bind(&key)
        .fetch_optional(pool)
        .await
        .ok()
        .flatten();
    let locked = row
        .as_ref()
        .and_then(|r| r.try_get::<Option<String>, _>("value").ok().flatten())
        .map(|v| v == "1")
        .unwrap_or(false);
    let updated_at: Option<String> = row
        .as_ref()
        .and_then(|r| r.try_get::<Option<String>, _>("updated_at").ok().flatten());
    json!({"ok": true, "profile_id": profile_id,
           "locked": locked, "updated_at": updated_at})
}

/// POST /api/admin/plan-lock —— 与 admin_set_plan_lock() 一致。
/// get_profile 不存在时返回 404 detail（用 __status 交给 response_with_status 还原）。
pub async fn plan_lock_set(pool: &SqlitePool, body: &Value) -> Value {
    let pid = body
        .get("profile_id")
        .and_then(|v| v.as_str())
        .unwrap_or("");
    let locked = body
        .get("locked")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    let exists = sqlx::query("SELECT 1 FROM profiles WHERE id=?")
        .bind(pid)
        .fetch_optional(pool)
        .await
        .ok()
        .flatten()
        .is_some();
    if !exists {
        return json!({"__status": 404, "detail": "档案不存在"});
    }
    let key = format!("{}{}", PLAN_LOCK_PREFIX, pid);
    let val = if locked { "1" } else { "0" };
    let _ = sqlx::query(
        "INSERT INTO app_settings (key, value) VALUES (?, ?) \
         ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=datetime('now')",
    )
    .bind(&key)
    .bind(val)
    .execute(pool)
    .await;
    json!({"ok": true, "profile_id": pid, "locked": locked})
}

#[cfg(test)]
mod setting_int_tests {
    use super::*;

    #[test]
    fn default_on_missing_or_invalid() {
        assert_eq!(setting_int(None, 15, 1, 100), 15);
        assert_eq!(setting_int(Some("abc".into()), 15, 1, 100), 15);
        assert_eq!(setting_int(Some("".into()), 15, 1, 100), 15);
    }

    #[test]
    fn clamps_to_range() {
        assert_eq!(setting_int(Some("0".into()), 15, 1, 100), 1);
        assert_eq!(setting_int(Some("999".into()), 15, 1, 100), 100);
        assert_eq!(setting_int(Some("42".into()), 15, 1, 100), 42);
    }

    #[test]
    fn trims_whitespace() {
        assert_eq!(setting_int(Some("  7  ".into()), 15, 1, 100), 7);
        // review_pool 的实际区间默认是 1..100，default=15
        assert_eq!(setting_int(Some("-5".into()), 15, 1, 100), 1);
    }
}
