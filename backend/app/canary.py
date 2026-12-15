"""绞杀式迁移的灰度透传接缝（阶段 2）。

作用：把**已通过 Python 鉴权与身份绑定**的请求，按路径名单转发给 Rust 内核，
让业务路由逐一从 Python 迁到 Rust，而客户端与 openapi 契约零改动。

默认关闭（TEMPORIS_RUST_CANARY != 1），未开启时生产行为完全不变；
v0.7.2 起生产灰度开启，已迁移端点走 Rust。
可回退：关掉开关即全部回到 Python。降级有严格边界，避免重复执行：
- 仅"请求尚未抵达 Rust"（连接被拒）时降级回 Python；
- Rust 返回的 4xx/5xx（HTTPError）原样透传，不得误判为"不可达"；
- 写请求超时/连接中断不回退（Rust 可能已执行），返回 504/502 让客户端决定重试；
- 读请求幂等，连接被拒/超时均可安全回退。

设计要点（对齐 xm_proxy 的既有范式，零新依赖）：
- urllib 同步请求 + asyncio.to_thread，不阻塞主事件循环；
- 透传 request.scope 里被 session_guard 改写后的 query_string 与 body，
  保证 client 会话绑定的 profile_id 一并带过去；
- 只透传 content-type / authorization 两类头，cookie 不带——认证留在 Python（阶段 3 才迁），
  Rust 内核在此阶段是"受信任的内部只读服务"；
- 响应 status/headers/body 原样回传，保证契约逐字节一致。
"""
import asyncio
import json
import os
import urllib.error
import urllib.request

from fastapi import Request, Response

# 模块加载时读一次（与 xm_proxy 一致）；测试通过 monkeypatch 这些变量切换。
ENABLED = os.environ.get("TEMPORIS_RUST_CANARY", "").strip() == "1"
UPSTREAM = os.environ.get("TEMPORIS_RUST_CORE_BASE", "http://127.0.0.1:58101").rstrip("/")
TIMEOUT_SEC = float(os.environ.get("TEMPORIS_RUST_CANARY_TIMEOUT", "5") or 5)

# 灰度名单：fullmatch 精确匹配已迁移端点，且区分 HTTP method。
# 条目两种形态：
#   (methods, regex) —— methods 为 frozenset[str]，仅这些方法透传；
#   str              —— 老格式，任意方法匹配（兼容环境变量与既有调用）。
# 用精确匹配而非前缀，避免误伤未迁移的子路由（如 /api/profiles/{id}/avatar）；
# 用方法维度避免同路径异方法的端点被误透传（POST /api/study/progress 曾因此撞上 Rust 的 405）。
# 迁移一个路由 = 在 Rust 内核实现它 + 把它的 (methods, regex) 加入这里。
import re

_DEFAULT_PATTERNS = (
    (frozenset({"GET"}), r"/api/plan/info"),
    (frozenset({"GET"}), r"/api/plan/(today|calendar)"),
    (frozenset({"GET"}), r"/api/stats/(summary|report)"),
    # 第 4 批：GET + POST 均已迁（POST 完成判定/视频 ended/显式重算随本批上线）。
    (frozenset({"GET", "POST"}), r"/api/study/progress"),
    (frozenset({"GET"}), r"/api/study/progress/(task|document/task)/[^/]+"),
    # 第 3 批：学习记录状态机（仅 POST 已迁）
    (frozenset({"POST"}), r"/api/study/log"),
    # 第 4 批：slot 状态机（PATCH）+ 显式重算（POST）
    (frozenset({"PATCH"}), r"/api/plan/slot/[^/]+"),
    (frozenset({"POST"}), r"/api/plan/recalculate"),
    (frozenset({"GET", "POST"}), r"/api/profiles"),
    # PATCH/DELETE 档案；POST /api/profiles/{id}/avatar 多一段，不匹配
    (frozenset({"PATCH", "DELETE"}), r"/api/profiles/[^/]+"),
    (frozenset({"GET"}), r"/api/words"),
    (frozenset({"POST", "DELETE"}), r"/api/words/known"),
    # 调度状态机第 1 条：复习顺延（阶段 2 解冻）
    (frozenset({"POST"}), r"/api/reviews/[^/]+/defer"),
    # admin 维护类（阶段 2 解冻）：格式化与三类数据维护；backup/media-paths/cache 仍留 Python
    (frozenset({"POST"}), r"/api/admin/plan/format"),
    (frozenset({"POST"}), r"/api/admin/maintenance/(tasks|reviews|mastery)"),
    # admin 纯设置读写（阶段 2 第二批）：review-pool/plan-lock 各有 GET+POST
    (frozenset({"GET"}), r"/api/admin/health"),
    (frozenset({"GET"}), r"/api/admin/users"),
    (frozenset({"GET", "POST"}), r"/api/admin/review-pool"),
    (frozenset({"GET", "POST"}), r"/api/admin/plan-lock"),
)


def _parse_env_patterns(raw: str) -> tuple:
    """解析 TEMPORIS_RUST_CANARY_PATHS。

    新语法 ``METHOD1|METHOD2:REGEX`` 指定方法；不带前缀的 token 保持旧语义
    （任意方法匹配），使既有部署的环境变量无需修改即可继续工作。
    """
    out = []
    for token in raw.split(","):
        token = token.strip()
        if not token:
            continue
        if ":" in token:
            methods_s, regex = token.split(":", 1)
            methods = frozenset(m.strip().upper() for m in methods_s.split("|") if m.strip())
            if methods:
                out.append((methods, regex))
                continue
        out.append(token)  # 老格式：任意方法
    return tuple(out)


_env_patterns = os.environ.get("TEMPORIS_RUST_CANARY_PATHS", "").strip()
PATHS = _parse_env_patterns(_env_patterns) or _DEFAULT_PATTERNS

_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# 逐跳头不回传，避免与 uvicorn 的 hop-by-hop 处理冲突。
_SKIP_HEADERS = {
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailers", "transfer-encoding", "upgrade", "content-length",
}

# 写请求一旦可能已被 Rust 执行，降级会让 Python 再执行一次（重复建档案/重复记分）。
_WRITE_METHODS = frozenset({"POST", "PUT", "PATCH", "DELETE"})


def _root_reason(exc):
    """取异常链最底层原因，用于区分"未发出"与"已发出但失败"。"""
    reason = getattr(exc, "reason", None)
    return reason if reason is not None and reason is not exc else exc


def _is_connect_refused(exc) -> bool:
    """仅当请求尚未抵达 Rust 时返回 True——此时回退不会造成重复执行。"""
    if isinstance(exc, urllib.error.HTTPError):
        return False
    reason = _root_reason(exc)
    if isinstance(reason, TimeoutError):  # socket.timeout 在 3.10+ 是 TimeoutError 子类
        return False
    return isinstance(reason, ConnectionRefusedError)


def _should_proxy(path: str, method: str = "GET") -> bool:
    """按 (method, path) 二维匹配灰度名单。

    method 默认 GET 以兼容既有单参数调用；proxy_if_canary 必须传入请求真实 method。
    """
    if not ENABLED:
        return False
    for entry in PATHS:
        if isinstance(entry, tuple):
            methods, regex = entry
            if method not in methods:
                continue
        else:
            regex = entry  # 老格式：任意方法
        if re.fullmatch(regex, path):
            return True
    return False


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
    try:
        with _OPENER.open(req, timeout=TIMEOUT_SEC) as resp:
            out_headers = {k: v for k, v in resp.headers.items()
                           if k.lower() not in _SKIP_HEADERS}
            return resp.status, resp.read(), out_headers
    except urllib.error.HTTPError as exc:
        # HTTPError 是 URLError 的子类，但它代表 Rust 已给出明确响应（4xx/5xx）。
        # 必须原样透传：否则错误分支实际由 Python 回答，对拍失真且 Rust 的 500 被掩盖。
        out_headers = {k: v for k, v in exc.headers.items()
                       if k.lower() not in _SKIP_HEADERS}
        return exc.code, exc.read(), out_headers


async def proxy_if_canary(request: Request):
    """命中灰度名单则透传到 Rust；返回 Response，否则返回 None 交给 Python。

    必须由 session_guard 在鉴权/身份绑定之后调用，确保透传的是绑定后的请求。
    """
    if not _should_proxy(request.url.path, request.method):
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
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        if isinstance(exc, urllib.error.HTTPError):
            # 兜底：HTTPError 代表 Rust 已明确响应，绝不可当作"不可达"回退。
            # 正常路径已在 _proxy_request 内消化；此处防止异常从其他路径冒出被误判。
            out_headers = {k: v for k, v in exc.headers.items()
                           if k.lower() not in _SKIP_HEADERS}
            return Response(content=exc.read(), status_code=exc.code, headers=out_headers)
        # 回退红线：只有"请求尚未抵达 Rust"才降级。
        # 读请求幂等，连接失败/超时均可安全回退；写请求仅连接被拒时可回退。
        if _is_connect_refused(exc) or request.method not in _WRITE_METHODS:
            return None
        # 写请求在 Rust 可能已执行后失败 → 绝不回退，返回明确错误让客户端决定是否重试。
        code = 504 if isinstance(_root_reason(exc), TimeoutError) else 502
        return Response(
            content=json.dumps(
                {"detail": f"Rust 内核响应失败（{code}），未重试以避免重复写"}
            ).encode("utf-8"),
            status_code=code,
            headers={"Content-Type": "application/json"},
        )

    return Response(content=data, status_code=status, headers=headers)
