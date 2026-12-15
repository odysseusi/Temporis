//! Temporis Rust 内核（绞杀式迁移阶段 2+）。
//!
//! 与 Python 内核并存：FastAPI 的 canary 中间件在鉴权后按路径名单把只读请求
//! 透传到这里；未命中或本服务不可达时仍走 Python。认证/调度留在 Python（阶段 3），
//! xiaomusic 永久留在墙外。
//!
//! 红线：不改 SQLite 格式、不改 openapi 契约、每一步可回退。
//! 行为基准：Python 路由实现 + backend/tests 的 129 项测试。

use axum::extract::Query;
use axum::response::{IntoResponse, Response};
use axum::routing::{delete, get, patch, post};
use axum::{Json, Router};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sqlx::sqlite::SqlitePoolOptions;
use sqlx::{Row, SqlitePool};
use std::env;

mod admin_routes;
mod days;

mod db;
mod maintenance_routes;
mod misc_routes;
mod progress_routes;
mod scheduler_routes;
mod scheduler_slot_routes;
mod scheduler_state;
mod stats_routes;
mod study_log_routes;
mod write_routes;

use std::sync::OnceLock;
static POOL: OnceLock<SqlitePool> = OnceLock::new();

#[derive(Deserialize)]
struct InfoQuery {
    profile_id: Option<String>,
}

/// 与 Python routes/plan.py::plan_info 返回结构严格一致。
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
    env::var("TEMPORIS_DB_PATH").unwrap_or_else(|_| "../data/learning.db".to_string())
}

fn port() -> u16 {
    env::var("RUST_CORE_PORT")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(58101)
}

async fn default_profile_id(pool: &SqlitePool) -> String {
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

async fn plan_info(
    Query(q): Query<InfoQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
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
                max_budget_min: r
                    .try_get::<Option<i64>, _>("max_budget_min")
                    .unwrap_or(None),
                buffer_days: r.try_get("buffer_days").unwrap_or(0),
                // SQLite NULL 须显式 Option<String>；try_get::<String>.ok() 会得到空串。
                hard_deadline: r
                    .try_get::<Option<String>, _>("hard_deadline")
                    .unwrap_or(None)
                    .filter(|s| !s.is_empty()),
                rest_dates,
                relative_schedule: matches!(r.try_get::<i64, _>("relative_schedule"), Ok(v) if v != 0),
            };
            // 直接序列化 struct（按字段声明顺序），与 Python dict 顺序一致。
            // 若先转 serde_json::Value，Map 会按字母序重排，导致字节不一致（语义仍等价）。
            Json(info).into_response()
        }
        _ => Json(PlanInfoError {
            profile_id,
            error: "尚未导入课表".into(),
        })
        .into_response(),
    }
}

/// 与 Python db.stats 返回结构严格一致（纯 COUNT，字段顺序对齐）。
#[derive(Serialize)]
struct StatsSummary {
    plans: i64,
    tasks: i64,
    tasks_done: i64,
    reviews: i64,
    reviews_done: i64,
    adjustments: i64,
}

async fn stats_summary(
    Query(q): Query<InfoQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let profile_id = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    let count = |table: &str, extra: &str| -> String {
        format!(
            "SELECT COUNT(*) FROM {} WHERE profile_id = ? {}",
            table, extra
        )
    };
    let result: Result<StatsSummary, sqlx::Error> = async {
        Ok(StatsSummary {
            plans: sqlx::query_scalar(&count("plans", ""))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
            tasks: sqlx::query_scalar(&count("tasks", ""))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
            tasks_done: sqlx::query_scalar(&count("tasks", "AND status = 'done'"))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
            reviews: sqlx::query_scalar(&count("reviews", ""))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
            reviews_done: sqlx::query_scalar(&count("reviews", "AND status = 'done'"))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
            adjustments: sqlx::query_scalar(&count("adjustments", ""))
                .bind(&profile_id)
                .fetch_one(&pool)
                .await?,
        })
    }
    .await;

    match result {
        Ok(s) => Json(s).into_response(),
        // Python 侧对缺表会抛异常；此处保守降级为空计数，正常库不会触发。
        Err(_) => Json(StatsSummary {
            plans: 0,
            tasks: 0,
            tasks_done: 0,
            reviews: 0,
            reviews_done: 0,
            adjustments: 0,
        })
        .into_response(),
    }
}

#[derive(Deserialize)]
struct ReportQuery {
    profile_id: Option<String>,
    week_of: Option<String>,
}

async fn stats_report(
    Query(q): Query<ReportQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let pid = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    let report = stats_routes::report(&pool, &pid, q.week_of.as_deref()).await;
    Json(report).into_response()
}

#[derive(Deserialize)]
struct TodayQuery {
    profile_id: Option<String>,
    date: Option<String>,
}

async fn plan_today(
    Query(q): Query<TodayQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let pid = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    let when = q
        .date
        .map(|s| days::D::parse(&s))
        .unwrap_or_else(days::today_d);
    Json(scheduler_routes::build_today(&pool, &pid, when).await).into_response()
}

#[derive(Deserialize)]
struct CalendarQuery {
    profile_id: Option<String>,
    start: Option<String>,
    end: Option<String>,
}

async fn plan_calendar(
    Query(q): Query<CalendarQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let pid = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    let today = days::today_d();
    let start = q.start.map(|s| days::D::parse(&s)).unwrap_or(today);
    let end = q.end.map(|s| days::D::parse(&s)).unwrap_or(today);
    if end < start {
        return (
            axum::http::StatusCode::BAD_REQUEST,
            Json(serde_json::json!({"detail": "end 不能早于 start"})),
        )
            .into_response();
    }
    Json(scheduler_routes::calendar(&pool, &pid, start, end).await).into_response()
}

#[derive(Deserialize)]
struct ProgressQuery {
    profile_id: Option<String>,
    media_id: String,
}

async fn study_progress(
    Query(q): Query<ProgressQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let pid = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    Json(scheduler_routes::progress(&pool, &pid, &q.media_id).await).into_response()
}

async fn profiles_list(axum::Extension(pool): axum::Extension<SqlitePool>) -> Response {
    Json(misc_routes::profiles_list(&pool).await).into_response()
}

async fn task_progress(
    axum::extract::Path(task_id): axum::extract::Path<i64>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    Json(misc_routes::task_progress(&pool, task_id).await).into_response()
}

async fn document_progress_task(
    axum::extract::Path(task_id): axum::extract::Path<i64>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    Json(misc_routes::document_progress_task(&pool, task_id).await).into_response()
}

#[derive(Deserialize)]
struct WordsQuery {
    profile_id: Option<String>,
    date: Option<String>,
}

async fn words_today(
    Query(q): Query<WordsQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Response {
    let pid = match q.profile_id {
        Some(p) => p,
        None => default_profile_id(&pool).await,
    };
    let when = q
        .date
        .map(|s| days::D::parse(&s))
        .unwrap_or_else(days::today_d);
    Json(misc_routes::words_today(&pool, &pid, when).await).into_response()
}

async fn profiles_create(Json(body): Json<Value>) -> Response {
    let name = body.get("name").and_then(|v| v.as_str()).unwrap_or("");
    let color = body
        .get("color")
        .and_then(|v| v.as_str())
        .unwrap_or("violet");
    write_routes::response_with_status(
        write_routes::profiles_create(&POOL.get().unwrap(), name, color).await,
    )
}

async fn profiles_update(
    axum::extract::Path(pid): axum::extract::Path<String>,
    Json(body): Json<Value>,
) -> Response {
    let name = body.get("name").and_then(|v| v.as_str()).unwrap_or("");
    let color = body
        .get("color")
        .and_then(|v| v.as_str())
        .unwrap_or("violet");
    write_routes::response_with_status(
        write_routes::profiles_update(&POOL.get().unwrap(), &pid, name, color).await,
    )
}

async fn profiles_delete(
    axum::extract::Path(pid): axum::extract::Path<String>,
    axum::extract::Query(q): axum::extract::Query<std::collections::HashMap<String, String>>,
) -> Response {
    let confirm = q.get("confirm").cloned().unwrap_or_default();
    write_routes::response_with_status(
        write_routes::profiles_delete(&POOL.get().unwrap(), &pid, &confirm).await,
    )
}

async fn words_known(Json(body): Json<Value>) -> Response {
    let pool = POOL.get().unwrap();
    let pid = match body.get("profile_id").and_then(|v| v.as_str()) {
        Some(p) => p.to_string(),
        None => default_profile_id(pool).await,
    };
    let word = body.get("word").and_then(|v| v.as_str()).unwrap_or("");
    let tier = body.get("tier").and_then(|v| v.as_str()).unwrap_or("");
    let when = body
        .get("date")
        .and_then(|v| v.as_str())
        .map(days::D::parse)
        .unwrap_or_else(days::today_d);
    let sid = body
        .get("source_task_id")
        .and_then(|v| v.as_i64())
        .unwrap_or(0);
    let note = body.get("note").and_then(|v| v.as_str()).unwrap_or("");
    write_routes::response_with_status(
        write_routes::words_known(pool, &pid, word, tier, when, sid, note).await,
    )
}

#[derive(Deserialize)]
struct DeferQuery {
    date: Option<String>,
}

#[derive(Deserialize)]
struct RecalculateQuery {
    profile_id: Option<String>,
    date: Option<String>,
}

async fn reviews_defer(
    axum::extract::Path(review_id): axum::extract::Path<i64>,
    Query(q): Query<DeferQuery>,
) -> Response {
    let when = q
        .date
        .map(|s| days::D::parse(&s))
        .unwrap_or_else(days::today_d);
    write_routes::response_with_status(
        write_routes::review_defer(POOL.get().unwrap(), review_id, when).await,
    )
}

/// 第 3 批：学习记录（complete/partial/review/generic 四分支）。
async fn study_log(Json(body): Json<Value>) -> Response {
    write_routes::response_with_status(
        study_log_routes::study_log(POOL.get().unwrap(), &body).await,
    )
}

/// 第 4 批：PATCH /api/plan/slot/{item_id}。
async fn plan_slot_patch(
    axum::extract::Path(item_id): axum::extract::Path<i64>,
    Json(body): Json<Value>,
) -> Response {
    write_routes::response_with_status(
        scheduler_slot_routes::patch_slot(POOL.get().unwrap(), item_id, &body).await,
    )
}

/// 第 4 批：POST /api/study/progress（进度上报 + 完成判定）。
async fn study_progress_report(Json(body): Json<Value>) -> Response {
    write_routes::response_with_status(
        progress_routes::study_progress_report(POOL.get().unwrap(), &body).await,
    )
}

/// 第 4 批：POST /api/plan/recalculate。
async fn plan_recalculate(Query(q): Query<RecalculateQuery>) -> Response {
    let when = q
        .date
        .map(|s| days::D::parse(&s))
        .unwrap_or_else(days::today_d);
    let mut pid = q.profile_id.unwrap_or_default();
    if pid.is_empty() {
        pid = db::default_profile_id(POOL.get().unwrap()).await;
    }
    axum::Json(scheduler_state::recalculate(POOL.get().unwrap(), &pid, when).await).into_response()
}

async fn words_unmark(Json(body): Json<Value>) -> Response {
    let pool = POOL.get().unwrap();
    let pid = match body.get("profile_id").and_then(|v| v.as_str()) {
        Some(p) => p.to_string(),
        None => default_profile_id(pool).await,
    };
    let word = body.get("word").and_then(|v| v.as_str()).unwrap_or("");
    write_routes::response_with_status(write_routes::words_unmark(pool, &pid, word).await)
}

/// 内部对拍用健康端点，不放进 canary 灰度名单。
async fn health() -> Json<Value> {
    Json(serde_json::json!({"status": "ok", "core": "rust", "phase": 2}))
}

// ---- admin 纯设置读写路由（阶段 2 新增 6 条）----
async fn admin_health() -> Json<Value> {
    Json(admin_routes::health())
}

async fn admin_users(axum::Extension(pool): axum::Extension<SqlitePool>) -> Json<Value> {
    Json(admin_routes::users(&pool).await)
}

async fn admin_review_pool_get(axum::Extension(pool): axum::Extension<SqlitePool>) -> Json<Value> {
    Json(admin_routes::review_pool_get(&pool).await)
}

async fn admin_review_pool_set(Json(body): Json<Value>) -> Json<Value> {
    Json(admin_routes::review_pool_set(POOL.get().unwrap(), &body).await)
}

#[derive(Deserialize)]
struct PlanLockQuery {
    profile_id: String,
}

async fn admin_plan_lock_get(
    Query(q): Query<PlanLockQuery>,
    axum::Extension(pool): axum::Extension<SqlitePool>,
) -> Json<Value> {
    Json(admin_routes::plan_lock_get(&pool, &q.profile_id).await)
}

async fn admin_plan_lock_set(Json(body): Json<Value>) -> Response {
    write_routes::response_with_status(
        admin_routes::plan_lock_set(POOL.get().unwrap(), &body).await,
    )
}

// ---- admin 破坏性维护路由（阶段 2 解冻，4 条）----
/// body = PlanFormatIn { profile_id: str, confirm: bool }。
fn fmt_args(body: &Value) -> (String, bool) {
    let pid = body
        .get("profile_id")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .to_string();
    let confirm = body
        .get("confirm")
        .and_then(|v| v.as_bool())
        .unwrap_or(false);
    (pid, confirm)
}

async fn admin_plan_format(Json(body): Json<Value>) -> Response {
    let (pid, confirm) = fmt_args(&body);
    write_routes::response_with_status(
        maintenance_routes::plan_format(POOL.get().unwrap(), &pid, confirm).await,
    )
}

async fn admin_maintenance_tasks(Json(body): Json<Value>) -> Response {
    let (pid, confirm) = fmt_args(&body);
    write_routes::response_with_status(
        maintenance_routes::maintenance_tasks(POOL.get().unwrap(), &pid, confirm).await,
    )
}

async fn admin_maintenance_reviews(Json(body): Json<Value>) -> Response {
    let (pid, confirm) = fmt_args(&body);
    write_routes::response_with_status(
        maintenance_routes::maintenance_reviews(POOL.get().unwrap(), &pid, confirm).await,
    )
}

async fn admin_maintenance_mastery(Json(body): Json<Value>) -> Response {
    let (pid, confirm) = fmt_args(&body);
    write_routes::response_with_status(
        maintenance_routes::maintenance_mastery(POOL.get().unwrap(), &pid, confirm).await,
    )
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let path = db_path();
    let url = format!("sqlite://{}", path);
    let pool = SqlitePoolOptions::new()
        .max_connections(4)
        .after_connect(|conn, _| {
            Box::pin(async move {
                // 对齐 db.connect()：foreign_keys=ON + busy_timeout=5000。
                let _ = sqlx::query("PRAGMA foreign_keys=ON")
                    .execute(&mut *conn)
                    .await;
                let _ = sqlx::query("PRAGMA busy_timeout=5000")
                    .execute(&mut *conn)
                    .await;
                Ok(())
            })
        })
        .connect(&url)
        .await?;
    let _ = POOL.set(pool.clone());

    let app = Router::new()
        .route("/__rustcore/health", get(health))
        .route("/api/plan/info", get(plan_info))
        .route("/api/stats/summary", get(stats_summary))
        .route("/api/stats/report", get(stats_report))
        .route("/api/plan/today", get(plan_today))
        .route("/api/plan/calendar", get(plan_calendar))
        .route(
            "/api/study/progress",
            get(study_progress).post(study_progress_report),
        )
        .route("/api/profiles", get(profiles_list))
        .route("/api/study/progress/task/:task_id", get(task_progress))
        .route(
            "/api/study/progress/document/task/:task_id",
            get(document_progress_task),
        )
        .route("/api/words", get(words_today))
        .route("/api/profiles", post(profiles_create))
        .route(
            "/api/profiles/:profile_id",
            patch(profiles_update).delete(profiles_delete),
        )
        .route("/api/words/known", post(words_known).delete(words_unmark))
        // 调度状态机第 1 条：复习顺延（阶段 2 解冻）
        .route("/api/reviews/:review_id/defer", post(reviews_defer))
        // 第 3 批：学习记录状态机（complete/partial/review/generic）
        .route("/api/study/log", post(study_log))
        // 第 4 批：slot 状态机 + 进度上报 + 显式重算
        .route("/api/plan/slot/:item_id", patch(plan_slot_patch))
        .route("/api/plan/recalculate", post(plan_recalculate))
        // admin 纯设置读写（阶段 2 新增）
        .route("/api/admin/health", get(admin_health))
        .route("/api/admin/users", get(admin_users))
        .route(
            "/api/admin/review-pool",
            get(admin_review_pool_get).post(admin_review_pool_set),
        )
        .route(
            "/api/admin/plan-lock",
            get(admin_plan_lock_get).post(admin_plan_lock_set),
        )
        // admin 破坏性维护路由（阶段 2 解冻）
        .route("/api/admin/plan/format", post(admin_plan_format))
        .route(
            "/api/admin/maintenance/tasks",
            post(admin_maintenance_tasks),
        )
        .route(
            "/api/admin/maintenance/reviews",
            post(admin_maintenance_reviews),
        )
        .route(
            "/api/admin/maintenance/mastery",
            post(admin_maintenance_mastery),
        )
        .layer(axum::Extension(pool));

    let p = port();
    let listener = tokio::net::TcpListener::bind(format!("127.0.0.1:{}", p)).await?;
    println!("rust-core listening on http://127.0.0.1:{}", p);
    println!("db = {}", path);
    axum::serve(listener, app).await?;
    Ok(())
}
