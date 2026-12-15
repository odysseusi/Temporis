"""绞杀式迁移灰度接缝（canary）行为基准。

覆盖阶段 2 红线：
- 默认关闭 → 全部走 Python，生产零影响；
- 开启且命中名单 → 透传 Rust，status/headers/body 原样回传；
- 未命中名单 → 仍走 Python；
- Rust 不可达 → 自动降级回 Python（服务不中断）；
- 透传绑定后的 query_string（client 会话的 profile_id 必须带过去）。
"""
import asyncio
import io
import socket
import urllib.error
from types import SimpleNamespace

import pytest

from app import canary


def asyncio_run(coro):
    return asyncio.run(coro)


def _req(method="GET", path="/api/plan/info", body=b"", query=b"", headers=None):
    """构造灰接缝所需的最小 Request 替身。"""
    async def body_reader():
        return body

    return SimpleNamespace(
        url=SimpleNamespace(path=path),
        scope={"query_string": query},
        headers=headers or {},
        method=method,
        body=body_reader,
    )


@pytest.fixture
def canary_cfg(monkeypatch):
    """统一开关模块变量，测试间隔离。"""
    monkeypatch.setattr(canary, "ENABLED", True)
    monkeypatch.setattr(canary, "PATHS", ("/api/plan/info",))
    monkeypatch.setattr(canary, "UPSTREAM", "http://rust.internal")
    return canary


def test_disabled_all_python(monkeypatch):
    """默认关闭时 _should_proxy 恒 False，生产行为不变。"""
    monkeypatch.setattr(canary, "ENABLED", False)
    monkeypatch.setattr(canary, "PATHS", ("/api/plan/info",))
    assert canary._should_proxy("/api/plan/info") is False
    assert canary._should_proxy("/api/plan/today") is False


def test_path_prefix_match(canary_cfg):
    assert canary_cfg._should_proxy("/api/plan/info") is True
    assert canary_cfg._should_proxy("/api/plan/info?x=1") is False  # path 不含 query
    assert canary_cfg._should_proxy("/api/plan/today") is False
    assert canary_cfg._should_proxy("/api/plan") is False


def test_default_graylist_covers_migrated_routes(monkeypatch):
    """默认名单精确覆盖已迁移端点；未迁移的子路由（avatar 等）不被误伤。"""
    import importlib
    monkeypatch.delenv("TEMPORIS_RUST_CANARY_PATHS", raising=False)
    importlib.reload(canary)
    monkeypatch.setattr(canary, "ENABLED", True)

    # 只读端点：按 GET 命中
    assert canary._should_proxy("/api/plan/info", "GET") is True
    assert canary._should_proxy("/api/stats/summary", "GET") is True
    assert canary._should_proxy("/api/stats/report", "GET") is True
    assert canary._should_proxy("/api/plan/today", "GET") is True
    assert canary._should_proxy("/api/plan/calendar", "GET") is True
    assert canary._should_proxy("/api/study/progress/task/12", "GET") is True
    assert canary._should_proxy("/api/words", "GET") is True
    assert canary._should_proxy("/api/admin/health", "GET") is True
    assert canary._should_proxy("/api/admin/users", "GET") is True

    # 第 4 批：GET + POST 进度上报均已迁 Rust（POST 完成判定/视频 ended 随本批上线）
    assert canary._should_proxy("/api/study/progress", "GET") is True
    assert canary._should_proxy("/api/study/progress", "POST") is True

    # profiles 列表 GET+POST；单项 PATCH/DELETE；avatar（POST 且多一段）不命中
    assert canary._should_proxy("/api/profiles", "GET") is True
    assert canary._should_proxy("/api/profiles", "POST") is True
    assert canary._should_proxy("/api/profiles/p-kids", "PATCH") is True
    assert canary._should_proxy("/api/profiles/p-kids", "DELETE") is True
    assert canary._should_proxy("/api/profiles/p-kids", "GET") is False
    assert canary._should_proxy("/api/profiles/p-kids/avatar", "POST") is False

    # words/known: POST/DELETE 已迁
    assert canary._should_proxy("/api/words/known", "POST") is True
    assert canary._should_proxy("/api/words/known", "DELETE") is True
    assert canary._should_proxy("/api/words/known", "GET") is False

    # 调度状态机第 1 条：复习顺延仅 POST
    assert canary._should_proxy("/api/reviews/12/defer", "POST") is True
    assert canary._should_proxy("/api/reviews/12/defer", "GET") is False
    # 第 3 批：study/log 仅 POST
    assert canary._should_proxy("/api/study/log", "POST") is True
    assert canary._should_proxy("/api/study/log", "GET") is False
    # 第 4 批：slot 仅 PATCH、recalculate 仅 POST；GET 不命中
    assert canary._should_proxy("/api/plan/slot/12", "PATCH") is True
    assert canary._should_proxy("/api/plan/slot/12", "GET") is False
    assert canary._should_proxy("/api/plan/recalculate", "POST") is True
    assert canary._should_proxy("/api/plan/recalculate", "GET") is False

    # admin 纯设置读写：health/users 只读，review-pool/plan-lock GET+POST
    assert canary._should_proxy("/api/admin/review-pool", "GET") is True
    assert canary._should_proxy("/api/admin/review-pool", "POST") is True
    assert canary._should_proxy("/api/admin/review-pool", "DELETE") is False
    assert canary._should_proxy("/api/admin/plan-lock", "GET") is True
    assert canary._should_proxy("/api/admin/plan-lock", "POST") is True
    assert canary._should_proxy("/api/admin/plan-lock", "DELETE") is False

    # admin 维护类第 2 条（阶段 2 解冻）：格式化与三类数据维护，仅 POST
    assert canary._should_proxy("/api/admin/plan/format", "POST") is True
    assert canary._should_proxy("/api/admin/maintenance/tasks", "POST") is True
    assert canary._should_proxy("/api/admin/maintenance/reviews", "POST") is True
    assert canary._should_proxy("/api/admin/maintenance/mastery", "POST") is True
    assert canary._should_proxy("/api/admin/maintenance/tasks", "GET") is False

    # 未迁移 / 能力边界：不得透传
    assert canary._should_proxy("/api/study/progress/document", "POST") is False
    assert canary._should_proxy("/api/plan/import", "POST") is False
    assert canary._should_proxy("/api/speaker/play", "POST") is False
    assert canary._should_proxy("/api/admin/backup", "POST") is False
    assert canary._should_proxy("/api/admin/media-paths", "GET") is False
    assert canary._should_proxy("/api/admin/maintenance/format", "POST") is False
    assert canary._should_proxy("/api/admin/cache/clear", "POST") is False
    importlib.reload(canary)  # 还原模块状态，避免污染其他测试


def test_canary_paths_env_method_syntax(monkeypatch):
    """环境变量支持 METHOD|METHOD:REGEX；无前缀 token 保持旧语义（任意方法）。"""
    import importlib
    monkeypatch.setenv(
        "TEMPORIS_RUST_CANARY_PATHS",
        "GET:/api/study/progress,PATCH|DELETE:/api/profiles/x,/api/legacy",
    )
    importlib.reload(canary)
    try:
        assert canary.PATHS == (
            (frozenset({"GET"}), "/api/study/progress"),
            (frozenset({"PATCH", "DELETE"}), "/api/profiles/x"),
            "/api/legacy",
        )
        canary.ENABLED = True
        assert canary._should_proxy("/api/study/progress", "GET") is True
        assert canary._should_proxy("/api/study/progress", "POST") is False
        assert canary._should_proxy("/api/profiles/x", "PATCH") is True
        assert canary._should_proxy("/api/profiles/x", "GET") is False
        # 老格式 token 任意方法命中
        assert canary._should_proxy("/api/legacy", "POST") is True
        assert canary._should_proxy("/api/legacy", "GET") is True
    finally:
        monkeypatch.delenv("TEMPORIS_RUST_CANARY_PATHS", raising=False)
        importlib.reload(canary)


def test_proxy_uses_request_method_not_default(canary_cfg, monkeypatch):
    """proxy_if_canary 必须以请求真实 method 判定，不能沿用默认 GET。"""
    called = []

    def fake_proxy(*a, **kw):
        called.append(1)
        return 200, b"{}", {}

    monkeypatch.setattr(canary, "_proxy_request", fake_proxy)
    # canary_cfg 的 PATHS 为老格式（任意方法），这里换成二维名单验证方法传递
    monkeypatch.setattr(
        canary, "PATHS", ((frozenset({"GET"}), "/api/study/progress"),)
    )
    assert asyncio_run(canary.proxy_if_canary(
        _req(method="POST", path="/api/study/progress")
    )) is None
    assert called == []
    assert asyncio_run(canary.proxy_if_canary(
        _req(method="GET", path="/api/study/progress")
    )) is not None
    assert called == [1]


def test_proxy_returns_rust_response_verbatim(canary_cfg, monkeypatch):
    """命中 → 原样回传 status/headers/body。"""
    captured = {}

    def fake_proxy(method, url, body, content_type, auth):
        captured.update(method=method, url=url, body=body)
        return 207, b'{"ok":true}', {"Content-Type": "application/json", "X-Rust": "1"}

    monkeypatch.setattr(canary, "_proxy_request", fake_proxy)

    class Req:
        url = type("U", (), {"path": "/api/plan/info"})()
        scope = {"query_string": b"profile_id=p-kids"}
        headers = {"content-type": "application/json"}
        method = "GET"

        async def body(self):
            return b""

    resp = asyncio_run(canary.proxy_if_canary(Req()))
    assert resp is not None
    assert resp.status_code == 207
    assert resp.body == b'{"ok":true}'
    assert resp.headers["x-rust"] == "1"
    assert captured["method"] == "GET"
    assert captured["url"] == "http://rust.internal/api/plan/info?profile_id=p-kids"


def test_proxy_forwards_body(canary_cfg, monkeypatch):
    """POST 命中 → body 透传（含被绑定的 profile_id）。"""
    captured = {}

    def fake_proxy(method, url, body, content_type, auth):
        captured.update(method=method, body=body)
        return 200, b"{}", {}

    monkeypatch.setattr(canary, "_proxy_request", fake_proxy)

    class Req:
        url = type("U", (), {"path": "/api/plan/info"})()
        scope = {"query_string": b""}
        headers = {}
        method = "POST"

        async def body(self):
            return b'{"profile_id":"p-bound"}'

    asyncio_run(canary.proxy_if_canary(Req()))
    assert captured["method"] == "POST"
    assert captured["body"] == b'{"profile_id":"p-bound"}'


def test_rust_unavailable_degrades_to_python(canary_cfg, monkeypatch):
    """Rust 不可达 → 返回 None，交给 call_next 走 Python。"""

    def boom(*a, **kw):
        # 用真实的 ConnectionRefusedError 作 reason，才符合"请求未抵达"的回退条件。
        raise urllib.error.URLError(ConnectionRefusedError(111, "connection refused"))

    monkeypatch.setattr(canary, "_proxy_request", boom)

    class Req:
        url = type("U", (), {"path": "/api/plan/info"})()
        scope = {"query_string": b""}
        headers = {}
        method = "GET"

        async def body(self):
            return b""

    assert asyncio_run(canary.proxy_if_canary(Req())) is None


def test_unmatched_path_never_proxied(canary_cfg, monkeypatch):
    """未命中名单 → 直接返回 None，不触达上游。"""
    called = []

    def fake_proxy(*a, **kw):
        called.append(1)
        return 200, b"{}", {}

    monkeypatch.setattr(canary, "_proxy_request", fake_proxy)

    class Req:
        url = type("U", (), {"path": "/api/plan/today"})()
        scope = {"query_string": b""}
        headers = {}
        method = "GET"

        async def body(self):
            return b""

    assert asyncio_run(canary.proxy_if_canary(Req())) is None
    assert called == []


# --- 止血回归：HTTPError 透传 + 写请求不重复执行 ---

def test_http_error_passed_through_verbatim(canary_cfg, monkeypatch):
    """Rust 返回 4xx → 原样透传，不得当作"不可达"回退成 Python 的响应。"""
    def rust_423(*a, **kw):
        raise urllib.error.HTTPError(
            "http://rust.internal/api/plan/info", 423, "Locked",
            {"Content-Type": "application/json", "X-Rust": "1"},
            io.BytesIO(b'{"detail":"locked"}'),
        )

    monkeypatch.setattr(canary, "_proxy_request", rust_423)
    resp = asyncio_run(canary.proxy_if_canary(_req()))
    assert resp is not None
    assert resp.status_code == 423
    assert resp.body == b'{"detail":"locked"}'
    assert resp.headers["x-rust"] == "1"


def test_rust_500_not_masked(canary_cfg, monkeypatch):
    """Rust 返回 500 → 必须到达客户端，不能被静默降级掩盖。"""
    def rust_500(*a, **kw):
        raise urllib.error.HTTPError(
            "http://rust.internal/api/plan/info", 500, "Internal",
            {"Content-Type": "application/json"},
            io.BytesIO(b'{"detail":"rust boom"}'),
        )

    monkeypatch.setattr(canary, "_proxy_request", rust_500)
    resp = asyncio_run(canary.proxy_if_canary(_req()))
    assert resp is not None
    assert resp.status_code == 500
    assert resp.body == b'{"detail":"rust boom"}'


def test_write_timeout_never_retries(canary_cfg, monkeypatch):
    """写请求超时 → 504，绝不回退 Python（Rust 可能已执行，回退会重复写）。"""
    def slow(*a, **kw):
        raise TimeoutError("timed out")

    monkeypatch.setattr(canary, "_proxy_request", slow)
    resp = asyncio_run(canary.proxy_if_canary(
        _req(method="POST", body=b'{"name":"kids"}')
    ))
    assert resp is not None
    assert resp.status_code == 504
    assert b"504" in resp.body


def test_write_socket_timeout_never_retries(canary_cfg, monkeypatch):
    """URLError 包裹的 socket.timeout 同样是"已发出"，不得回退。"""
    def slow(*a, **kw):
        raise urllib.error.URLError(socket.timeout("timed out"))

    monkeypatch.setattr(canary, "_proxy_request", slow)
    resp = asyncio_run(canary.proxy_if_canary(_req(method="PATCH")))
    assert resp is not None
    assert resp.status_code == 504


def test_write_connect_refused_still_degrades(canary_cfg, monkeypatch):
    """写请求连接被拒 → Rust 一定没收到，可安全回退（保留可回退红线）。"""
    def refused(*a, **kw):
        raise urllib.error.URLError(ConnectionRefusedError(111, "connection refused"))

    monkeypatch.setattr(canary, "_proxy_request", refused)
    assert asyncio_run(canary.proxy_if_canary(_req(method="POST"))) is None


def test_read_timeout_degrades(canary_cfg, monkeypatch):
    """读请求幂等 → 超时可安全回退，保持服务可用性。"""
    def slow(*a, **kw):
        raise TimeoutError("timed out")

    monkeypatch.setattr(canary, "_proxy_request", slow)
    assert asyncio_run(canary.proxy_if_canary(_req(method="GET"))) is None


def test_proxy_request_converts_http_error(canary_cfg, monkeypatch):
    """真实 opener 路径：HTTPError 在 _proxy_request 内转成 (code, body, headers)。"""
    class FakeOpener:
        def open(self, req, timeout):
            raise urllib.error.HTTPError(
                "http://rust.internal/api/plan/info", 404, "Not Found",
                {"Content-Type": "application/json"},
                io.BytesIO(b'{"detail":"missing"}'),
            )

    monkeypatch.setattr(canary, "_OPENER", FakeOpener())
    status, data, headers = canary._proxy_request(
        "GET", "http://rust.internal/api/plan/info", b"", "", ""
    )
    assert status == 404
    assert data == b'{"detail":"missing"}'
    assert headers["Content-Type"] == "application/json"

