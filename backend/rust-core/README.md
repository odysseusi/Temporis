# Temporis Rust 内核（绞杀式迁移阶段 2）

与 Python 内核**并存**的 Rust 服务。前端与 openapi 契约零改动，业务端点按精确白名单逐一从 Python 迁到这里。

## 迁移边界（红线）

- 认证/会话、媒体二进制处理、xiaomusic 协议栈**留在 Python**（见下方"能力边界"）。
- 不改 SQLite 文件格式、不改 `contracts/openapi.json`。
- 可回退：关掉灰度开关全部回 Python；Rust 不可达/超时自动降级回 Python。

## 数据流

```
客户端 ──同源 /api/*──> FastAPI(8899)
                          │ session_guard 鉴权 + 身份绑定(profile_id)
                          ▼
                       canary.py：(method, path) 二维已迁移白名单 ?
                          │ 否 / Rust 不可达 ──> call_next → Python 路由
                          │ 是 ──urllib+to_thread 透传──> rust-core(58101)
                          ▼
                       Rust 读写同一份 SQLite，响应原样回传
```

## 已接管端点（29 条，全部对拍通过）

| 类别 | 路由 | 基准 | 状态 |
| --- | --- | --- | --- |
| 读 | `GET /api/plan/info` | `plan_info` | 三方逐字节一致（含 error 分支） |
| 读 | `GET /api/plan/today` | `scheduler.build_today` | 多日期逐字节一致 |
| 读 | `GET /api/plan/calendar` | `scheduler.calendar` | 逐字节一致 |
| 读 | `GET /api/stats/summary` | `db.stats` | 三路径逐字节一致 |
| 读 | `GET /api/stats/report` | `stats.report` | 三场景逐字节一致 |
| 读 | `GET /api/study/progress` | `scheduler.progress` | 逐字节一致 |
| 读 | `GET /api/study/progress/task/{id}` | `db.get_progress` | 逐字节一致 |
| 读 | `GET /api/study/progress/document/task/{id}` | `db.get_document_progress` | 逐字节一致 |
| 读 | `GET /api/profiles` | `db.list_profiles` | 逐字节一致 |
| 读 | `GET /api/words` | `words.list_words` | 逐字节一致 |
| 写 | `POST /api/profiles` | `profiles_create` | 响应+库状态对齐 |
| 写 | `PATCH /api/profiles/{id}` | `profiles_update` | 响应+库状态对齐 |
| 写 | `DELETE /api/profiles/{id}` | `profiles_delete` | 响应+库状态对齐 |
| 写 | `POST /api/words/known` | `words.mark_known` | 响应逐字节+库状态一致，含幂等 |
| 写 | `DELETE /api/words/known` | `words.unmark_known` | 响应+库状态一致 |
| 读 | `GET /api/admin/health` | `health` | 常量逐字节一致（version 随切版同步） |
| 读 | `GET /api/admin/users` | `admin_users` | 列顺序/NULL/排序逐字节一致 |
| 读 | `GET /api/admin/review-pool` | `admin_get_review_pool` | 默认/clamp 逐字节一致 |
| 写 | `POST /api/admin/review-pool` | `admin_set_review_pool` | clamp(0,240)+upsert，响应一致 |
| 读 | `GET /api/admin/plan-lock` | `admin_get_plan_lock` | locked/updated_at NULL 逐字节一致 |
| 写 | `POST /api/admin/plan-lock` | `admin_set_plan_lock` | 404/upsert，响应一致 |
| 写 | `POST /api/reviews/{id}/defer` | `defer_review` | 404/锁/保留 history，响应+库一致 |
| 写 | `POST /api/admin/plan/format` | `admin_format_plan` | 守卫+VACUUM 快照+六表删除，库一致 |
| 写 | `POST /api/admin/maintenance/tasks` | `admin_purge_tasks` | 墓碑保留+归档，库一致 |
| 写 | `POST /api/admin/maintenance/reviews` | `admin_rebuild_reviews` | KNOWN_REVIEW_PLAN 重建，库一致 |
| 写 | `POST /api/admin/maintenance/mastery` | `admin_reset_mastery` | known→learning+删 pending，库一致 |
| 写 | `POST /api/study/log` | `study_log` | complete/partial/review/generic 四分支 + 词级复习派生 + 幂等，响应+库一致 |
| 写 | `PATCH /api/plan/slot/{id}` | `patch_slot` | complete/skip/显式 defer/L1-L3 容量顺延 + 依赖级联，响应+库一致 |
| 写 | `POST /api/study/progress` | `study_progress_report` | 完成判定双钳制/倍速拦截/日期纠偏 + 视频 ended 双事务，响应+库一致 |
| 写 | `POST /api/plan/recalculate` | `recalculate` | 逾期/超容量单事务重排 + 复习池合并顺延，响应+库一致 |

内部 `GET /__rustcore/health` 仅对拍用，不进白名单。

## 可复现对拍（已入库）

`backend/scripts/replay_diff.py` + `backend/scripts/replay_corpus.json` 把原先一次性手工对拍做成一条命令：

```bash
cd backend
python scripts/replay_diff.py --rust-bin <rust-core 二进制路径>
# CT107 生产容器内（有编译好的 ELF）：
docker exec -w /app mvp-backend python3 scripts/replay_diff.py \
  --rust-bin /usr/local/bin/temporis-rust-core --python-exe python3
```

- 起 4 个进程：纯 Python(18997)、灰度(18998)→ rust-proxy(15811)、直连 Rust(15810)；**三份独立库**，避免写请求跨路重复执行。
- 74 条脱敏语料覆盖 29 条已迁端点的读/写/错误分支（含 `profiles_delete` 守卫、`study/log` 四分支 + 三档复习反馈 + 幂等、`slot` 四分支、`study/progress` 完成判定各边界、`recalculate` 逾期/超容量/复习池）；响应逐字节 + 每次写后整库快照比对。
- 随机档案 ID、时间戳、备份路径归一化成占位符（备份路径 POSIX/Windows 分隔符均归一）；`recalc_last_date` 是后台线程产物，排除。
- 已知差异用语料的 `known_divergence` 标注、单列不计失败；修复后移除标记即转为硬校验。
- **当前结果**：74/74 全部一致（本地 Windows 实测 + CI run 待验证）。`profiles_delete` 已对齐 Python：删除前 `VACUUM INTO` 一致性快照 + 返回 `{ok,backup}`，并补齐 404 / 至少保留一个 / confirm / 计划锁守卫。
- 也支持 `--mode attach` 连已运行三方只比响应，用于生产复核。

## 能力边界（留在 Python，非遗漏）

- **剩余状态机写路由**：仅 `plan/import`（依赖 `expand_plan` + 依赖校验 + 相对排程 + 节假日表）。已有 `study/log`、`reviews/defer`、`plan/slot`（L1/L2/L3 + 依赖级联）、`study/progress`（完成判定 + 听力双事务）、`plan/recalculate`、`admin 维护类迁入 Rust。
- **媒体二进制处理**：video/audio/book 流、thumb、cover、page —— 依赖 `ffprobe`(subprocess)、`PyMuPDF`(fitz)、range 流，Rust 无对等实现。
- **speaker 控制**：依赖 speaker_gateway → xiaomusic（墙外进程）。
- **认证/会话**：网关层职责，Rust 作为内部服务不碰 cookie。
- **admin maintenance/backup/cache**：文件系统与子进程操作。

这与 docs/03 第 14.3/14.6 节的能力边界判断一致。

## 灰度开关（环境变量）

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `TEMPORIS_RUST_CANARY` | `0` | `1` 才开启透传；生产不设即完全走 Python |
| `TEMPORIS_RUST_CORE_BASE` | `http://127.0.0.1:58101` | Rust 内核上游 |
| `TEMPORIS_RUST_CANARY_PATHS` | 内置精确正则白名单 | 逗号分隔正则；fullmatch 精确匹配，避免误伤 avatar 等未迁移子路由 |
| `TEMPORIS_RUST_CANARY_TIMEOUT` | `5` | 超时秒数，超时即降级 |
| `RUST_CORE_PORT` | `58101` | rust-core 监听端口 |
| `TEMPORIS_DB_PATH` | `../data/learning.db` | 与 Python 共用同一份库（读写） |

## 构建与本地运行

rustup stable + mingw-w64（GNU 目标 `windows-sys` 依赖 `dlltool`；`BrechtSanders.WinLibs.POSIX.UCRT` 的 `mingw64/bin` 入 PATH）。sqlx 纯 Rust 驱动，不需 C 编译器。`serde_json` 开 `preserve_order` 以逐字节对齐 Python dict 顺序。

```bash
cargo build
RUST_CORE_PORT=58101 TEMPORIS_DB_PATH=/path/to/learning.db ./target/debug/temporis-rust-core
```

## 验证结果（2026-12-15）

- **读路由**：plan/info、plan/today、plan/calendar、stats/summary、stats/report、study/progress、task progress、document progress、profiles、words、admin health/users/review-pool/plan-lock —— Python/灰度/Rust 三方逐字节一致（多 profile、多日期、error 分支、NULL/列顺序）。
- **写路由**：words/known（含幂等）、words/unmark、profiles CRUD、admin review-pool（clamp/upsert）、admin plan-lock（404/upsert）—— 响应字节 + 库状态（行数与内容）双侧一致。
- **故障降级**：停掉 rust-core 后，读写路由（含 admin 6 条）经灰度实例自动回退 Python，服务不中断。
- **不误伤**：`/api/profiles/{id}/avatar`、`/api/speaker/*`、`/api/admin/backup`、`/api/admin/media-paths`、`/api/admin/plan/format`、`/api/admin/maintenance/*`、`/api/admin/cache/clear` 等未迁移路由经灰度仍由 Python 处理。
- **开关关闭**：不设 `TEMPORIS_RUST_CANARY` 时全部走 Python（生产行为不变）。
- **测试**：`test_canary.py` 7 项 + `test_admin_rust_contract.py` 4 项 + 全量 **134 项通过**；CI 同款 ruff（`--select F401,F403,F405`）干净。

## 再迁一个路由的步骤

1. `src/{module}.rs` 用 sqlx 实现，严格对齐 Python 返回结构（字段顺序、nullable、NULL 语义；`serde_json::Value` 承载动态 dict）。
2. 用同一份库副本对拍 Python 与 Rust：读路由逐字节 + error 分支；写路由比对响应与库状态。
3. 把端点正则加入 `canary.py` 的 `_DEFAULT_PATTERNS`。
4. `backend/tests/` 补行为基准；跑全量 pytest + ruff。
