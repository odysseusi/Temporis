"""绞杀式迁移的灰度透传接缝（阶段 2）。

作用：把**已通过 Python 鉴权与身份绑定**的请求，按路径名单转发给 Rust 内核，
让业务路由逐一从 Python 迁到 Rust，而客户端与 openapi 契约零改动。

默认关闭（TEMPORIS_RUST_CANARY != 1），未开启时生产行为完全不变；
v0.7.2 起生产灰度开启，已迁移端点走 Rust。
可回退：关掉开关即全部回到 Python；Rust 不可达/超时也自动降级回 Python。

设计要点（对齐 xm_proxy 的既有范式，零新依赖）：
- urllib 同步请求 + asyncio.to_thread，不阻塞主事件循环；
- 透传 request.scope 里被 session_guard 改写后的 query_string 与 body，
  保证 client 会话绑定的 profile_id 一并带过去；
- 只透传 content-type / authorization 两类头，cookie 不带——认证留在 Python（阶段 3 才迁），
  Rust 内核在此阶段是"受信任的内部只读服务"；
- 响应 status/headers/body 原样回传，保证契约逐字节一致。
"""
import asyncio
import os
import urllib.error
import urllib.request

from fastapi import Request, Response

# 模块加载时读一次（与 xm_proxy 一致）；测试通过 monkeypatch 这些变量切换。
ENABLED = os.environ.get("TEMPORIS_RUST_CANARY", "").strip() == "1"
UPSTREAM = os.environ.get("TEMPORIS_RUST_CORE_BASE", "http://127.0.0.1:58101").rstrip("/")
TIMEOUT_SEC = float(os.environ.get("TEMPORIS_RUST_CANARY_TIMEOUT", "5") or 5)

# 灰度名单：正则列表，fullmatch 精确匹配已迁移端点。
# 用精确匹配而非前缀，避免误伤未迁移的子路由（如 /api/profiles/{id}/avatar）。
# 迁移一个路由 = 在 Rust 内核实现它 + 把它的正则加入这里。
import re

_DEFAULT_PATTERNS = (
    r"/api/plan/info",
    r"/api/plan/(today|calendar)",
    r"/api/stats/(summary|report)",
    r"/api/study/progress",
    r"/api/study/progress/(task|document/task)/[^/]+",
    r"/api/profiles",
    r"/api/profiles/[^/]+",          # PATCH/DELETE 档案；不含 /avatar（多一段不匹配）
    r"/api/words",
    r"/api/words/known",
    # admin 纯设置读写（阶段 2 第二批）；维护类/媒体/备份路由不在此列
    r"/api/admin/health",
    r"/api/admin/users",
    r"/api/admin/review-pool",
    r"/api/admin/plan-lock",
)
_env_patterns = os.environ.get("TEMPORIS_RUST_CANARY_PATHS", "").strip()
PATHS = tuple(p.strip() for p in _env_patterns.split(",") if p.strip()) or _DEFAULT_PATTERNS

_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# 逐跳头不回传，避免与 uvicorn 的 hop-by-hop 处理冲突。
_SKIP_HEADERS = {
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailers", "transfer-encoding", "upgrade", "content-length",
}


def _should_proxy(path: str) -> bool:
    return ENABLED and any(re.fullmatch(p, path) for p in PATHS)


def _proxy_request(method: str, url: str, body: bytes,
                   content_type: str, auth: str) -> tuple[int, bytes, dict]:
    headers = {}
    if content_type:
        headers["Content-Type"] = content_type
    if auth:
        headers["Authorization"] = auth
    req = urllib.request.Request(
        url, data=body if body else None, headers=headers, method=method
    )
    with _OPENER.open(req, timeout=TIMEOUT_SEC) as resp:
        out_headers = {k: v for k, v in resp.headers.items()
                       if k.lower() not in _SKIP_HEADERS}
        return resp.status, resp.read(), out_headers


async def proxy_if_canary(request: Request):
    """命中灰度名单则透传到 Rust；返回 Response，否则返回 None 交给 Python。

    必须由 session_guard 在鉴权/身份绑定之后调用，确保透传的是绑定后的请求。
    """
    if not _should_proxy(request.url.path):
        return None

    url = UPSTREAM + request.url.path
    raw_qs = request.scope.get("query_string", b"")
    query = raw_qs.decode("utf-8") if isinstance(raw_qs, bytes) else str(raw_qs)
    if query:
        url += "?" + query

    body = await request.body()
    content_type = request.headers.get("content-type", "")
    auth = request.headers.get("authorization", "")

    try:
        status, data, headers = await asyncio.to_thread(
            _proxy_request, request.method, url, body, content_type, auth
        )
    except (urllib.error.URLError, TimeoutError, OSError):
        # Rust 内核不可用 → 降级回 Python，保证服务不中断（可回退红线）。
        return None

    return Response(content=data, status_code=status, headers=headers)
