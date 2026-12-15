"""绞杀式迁移灰度接缝（canary）行为基准。

覆盖阶段 2 红线：
- 默认关闭 → 全部走 Python，生产零影响；
- 开启且命中名单 → 透传 Rust，status/headers/body 原样回传；
- 未命中名单 → 仍走 Python；
- Rust 不可达 → 自动降级回 Python（服务不中断）；
- 透传绑定后的 query_string（client 会话的 profile_id 必须带过去）。
"""
import asyncio
import urllib.error

import pytest

from app import canary


def asyncio_run(coro):
    return asyncio.run(coro)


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
    assert canary._should_proxy("/api/plan/info") is True
    assert canary._should_proxy("/api/stats/summary") is True
    assert canary._should_proxy("/api/stats/report") is True
    assert canary._should_proxy("/api/plan/today") is True
    assert canary._should_proxy("/api/plan/calendar") is True
    assert canary._should_proxy("/api/study/progress/task/12") is True
    assert canary._should_proxy("/api/profiles") is True
    assert canary._should_proxy("/api/profiles/p-kids") is True
    assert canary._should_proxy("/api/words/known") is True
    # admin 纯设置读写（阶段 2 第二批）
    assert canary._should_proxy("/api/admin/health") is True
    assert canary._should_proxy("/api/admin/users") is True
    assert canary._should_proxy("/api/admin/review-pool") is True
    assert canary._should_proxy("/api/admin/plan-lock") is True
    # 未迁移 / 能力边界：不得透传
    assert canary._should_proxy("/api/profiles/p-kids/avatar") is False
    assert canary._should_proxy("/api/study/progress/document") is False
    assert canary._should_proxy("/api/plan/import") is False
    assert canary._should_proxy("/api/speaker/play") is False
    # admin 维护/媒体/备份类（文件系统与子进程依赖）：不得误伤
    assert canary._should_proxy("/api/admin/backup") is False
    assert canary._should_proxy("/api/admin/media-paths") is False
    assert canary._should_proxy("/api/admin/plan/format") is False
    assert canary._should_proxy("/api/admin/maintenance/format") is False
    assert canary._should_proxy("/api/admin/cache/clear") is False
    importlib.reload(canary)  # 还原模块状态，避免污染其他测试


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
        raise urllib.error.URLError("connection refused")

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
