//! Temporis Rust 内核 spike：复现 /api/plan/info 只读端点。
//!
//! 目的（见 docs/03 第 14.4 节阶段 1）：
//!   1. 契约兼容 —— 输出与 Python routes/plan.py::plan_info 逐字段对齐；
//!   2. SQLite 互通 —— 用 sqlx 直接读同一份 learning.db（不复制、不改格式）；
//!   3. 拿到 Rust 侧真实资源/延迟数据，为是否继续迁移提供依据。
//!
//! 只读、无状态、无鉴权副作用（spike 独立端口，不接生产流量）。

use axum::extract::Query;
use axum::routing::get;
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sqlx::sqlite::SqlitePoolOptions;
use sqlx::{Row, SqlitePool};
use std::env;

#[derive(Deserialize)]
struct InfoQuery {
    profile_id: Option<String>,
}

/// 与 Python plan_info 返回结构严格一致（字段顺序/类型/nullable 对齐）。
#[derive(Serialize)]
struct PlanInfo {
    profile_id: String,
    plan_id: String,
    version: i64,
    start_date: String,
    end_date: String,
    daily_budget_min: i64,
    max_budget_min: Option<i64>,
    buffer_days: i64,
    hard_deadline: Option<String>,
    rest_dates: Value,
    relative_schedule: bool,
}

#[derive(Serialize)]
struct PlanInfoError {
    profile_id: String,
    error: String,
}

fn db_path() -> String {
    env::var("TEMPORIS_DB_PATH").unwrap_or_else(|_| {
        // 本地 spike 默认指向仓库内测试库；部署时由环境变量覆盖。
        "../data/learning.db".to_string()
    })
}

async fn default_profile_id(pool: &SqlitePool) -> String {
    // 对齐 db.default_profile_id：先读 app_settings.default_profile，否则取最早档案。
    if let Ok(Some(row)) =
        sqlx::query("SELECT value FROM app_settings WHERE key = 'default_profile'")
            .fetch_optional(pool)
            .await
    {
        if let Ok(v) = row.try_get::<String, _>("value") {
            if !v.is_empty() {
                return v;
            }
        }
    }
    if let Ok(Some(row)) =
        sqlx::query("SELECT id FROM profiles ORDER BY created_at, id LIMIT 1")
            .fetch_optional(pool)
            .await
    {
        if let Ok(id) = row.try_get::<String, _>("id") {
            return id;
        }
    }
    "p-kids".to_string()
}

async fn plan_info(
    Query(q): Query<InfoQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Json<Value> {
    let profile_id = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };

    let row = sqlx::query(
        "SELECT plan_id, version, start_date, end_date, daily_budget_min, \
         max_budget_min, buffer_days, hard_deadline, rest_dates, relative_schedule \
         FROM plans WHERE profile_id = ? \
         ORDER BY created_at DESC, version DESC LIMIT 1",
    )
    .bind(&profile_id)
    .fetch_optional(&pool)
    .await;

    match row {
        Ok(Some(r)) => {
            let rest_raw: String = r.try_get("rest_dates").unwrap_or_else(|_| "[]".into());
            let rest_dates: Value =
                serde_json::from_str(&rest_raw).unwrap_or_else(|_| Value::Array(vec![]));
            let info = PlanInfo {
                profile_id,
                plan_id: r.try_get("plan_id").unwrap_or_default(),
                version: r.try_get("version").unwrap_or(0),
                start_date: r.try_get("start_date").unwrap_or_default(),
                end_date: r.try_get("end_date").unwrap_or_default(),
                daily_budget_min: r.try_get("daily_budget_min").unwrap_or(0),
                max_budget_min: r.try_get::<Option<i64>, _>("max_budget_min").unwrap_or(None),
                buffer_days: r.try_get("buffer_days").unwrap_or(0),
                // SQLite NULL 必须显式按 Option<String> 取；try_get::<String>.ok() 会得到空串。
                hard_deadline: r
                    .try_get::<Option<String>, _>("hard_deadline")
                    .unwrap_or(None)
                    .filter(|s| !s.is_empty()),
                rest_dates,
                relative_schedule: matches!(r.try_get::<i64, _>("relative_schedule"), Ok(v) if v != 0),
            };
            Json(serde_json::to_value(info).unwrap())
        }
        _ => Json(
            serde_json::to_value(PlanInfoError {
                profile_id,
                error: "尚未导入课表".into(),
            })
            .unwrap(),
        ),
    }
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let path = db_path();
    let url = format!("sqlite://{}?mode=ro", path);
    let pool = SqlitePoolOptions::new()
        .max_connections(4)
        .connect(&url)
        .await?;

    let app = Router::new()
        .route("/api/plan/info", get(plan_info))
        .layer(axum::Extension(pool));

    let listener = tokio::net::TcpListener::bind("127.0.0.1:58100").await?;
    println!("rust-spike listening on http://127.0.0.1:58100");
    println!("db = {}", path);
    axum::serve(listener, app).await?;
    Ok(())
}
