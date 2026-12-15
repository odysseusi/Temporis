# Temporis Rust 内核 spike

> 状态：**验证性 spike，非生产代码**。对应 docs/03 第 14.4 节阶段 1。
> 全程不碰生产 v0.7.1；本目录独立编译、独立端口，不接任何真实流量。

## 目的

用 Rust 复现一个真实只读端点 `/api/plan/info`，验证三件事：

1. **契约兼容**：输出 JSON 与 Python `routes/plan.py::plan_info` 逐字段一致；
2. **SQLite 互通**：sqlx 直接读同一份 `learning.db`，不改格式、不复制数据；
3. **真实数据**：拿到 Rust 侧延迟/内存基线，判断是否值得继续迁移。

## 技术选型

- Axum 0.7（HTTP）+ tokio 1（异步运行时）
- sqlx 0.8，`runtime-tokio` + `sqlite`（**纯 Rust 驱动，无需 C 编译器/link**）
- 环境：rustc 1.100.1（x86_64-pc-windows-gnu）。GNU 目标下 `windows-sys` 需要
  mingw 的 `dlltool`，本机用 winget 装 `BrechtSanders.WinLibs.POSIX.UCRT`，
  把其 `mingw64/bin` 加入 PATH 后 `cargo build` 通过。

## 构建与运行

```bash
export PATH="$HOME/.cargo/bin:<WinLibs>/mingw64/bin:$PATH"
cd backend/rust-spike
cargo build
TEMPORIS_DB_PATH=../data/learning.db ./target/debug/temporis-rust-spike
# 监听 127.0.0.1:58100（独立端口，不影响生产 8899）
curl http://127.0.0.1:58100/api/plan/info
```

## 验证结果（2026-12-14 实测，本地 learning.db）

**契约逐字节对拍通过**（`sort_keys` 后完全一致），正常路径与「尚未导入课表」路径均一致：

```
Python: {"buffer_days":14,"daily_budget_min":40,"end_date":"2027-12-06","hard_deadline":null,
         "max_budget_min":50,"plan_id":"kids-en-pilot","profile_id":"p-kids",
         "relative_schedule":false,"rest_dates":[],"start_date":"2026-12-07","version":14}
Rust:   （同上，完全一致）
空档案: {"error":"尚未导入课表","profile_id":"no-such-profile"}  —— 双方一致
```

**踩坑**：SQLite NULL 用 `try_get::<String>().ok()` 会得到空串 `""` 而非 `null`；
必须显式 `try_get::<Option<String>>()`。已修正（hard_deadline / max_budget_min）。

**延迟/资源基线**（仅作方向性参考，非严格 benchmark）：

| 指标 | Rust spike（含 HTTP） | Python（进程内直调） |
| --- | --- | --- |
| 单次延迟 | ~8.8 ms（keep-alive 200 次均值） | ~27.3 ms（200 次均值） |
| 常驻内存 RSS | ~20 MB | —（未单独测，含在 uvicorn 进程） |

Rust 端点含 HTTP 往返仍明显快于 Python 进程内直调——后者每次 `default_profile_id()`
与查询各开一次 SQLite 连接。这印证了"响应卡顿非 GIL/GC 瓶颈、而是实现细节"的既有判断，
也说明迁移的收益更多来自工程结构而非语言本身。

## 结论与下一步

spike 达成三项目的：**契约可对齐、SQLite 可互通、工具链可落地**。是否继续迁移内核，
需按 docs/03 第 14.5 节由用户拍板范围（spike / 业务路由 / 全内核）后再定。

本目录不进生产镜像、不注册路由、不改 openapi 契约。
