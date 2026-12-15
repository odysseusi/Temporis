"""小爱音乐内化裁剪回归测试。

验证：并入后台的 /api/xm/* 白名单只暴露在用端点；在线/插件/下载端点一律 404。
不依赖真实 xiaomusic 运行（conftest 设置 XIAOMUSIC_DISABLE=1）。
"""
import asyncio

import pytest
from fastapi.testclient import TestClient

from app import xm_proxy
from app.main import app
from app.routes import xm as xm_routes


@pytest.fixture
def client():
    with TestClient(app) as c:
        yield c


# ---- 白名单：在用端点可命中（转发到上游，这里 mock 掉避免真实连接） ----

KEEP_PATHS = [
    "device_list", "getplayerstatus", "playurl", "playtts",
    "playingmusic", "musiclist", "playlistnames", "api/get_qrcode",
]

DROP_PATHS = [
    "api/search/online", "api/plugin-source/load", "downloadjson",
    "updateversion", "latestversion", "openapi.json", "ws/playingmusic",
]


def test_xm_whitelist_keeps_used_endpoints(client, monkeypatch):
    async def fake_to_thread(fn, *a, **k):
        return 200, b'{"devices": []}', {"Content-Type": "application/json"}
    monkeypatch.setattr(xm_proxy.asyncio, "to_thread", fake_to_thread)

    for p in KEEP_PATHS:
        resp = client.get("/api/xm/" + p)
        assert resp.status_code == 200, (p, resp.status_code, resp.text[:80])


def test_xm_whitelist_drops_online_and_site_endpoints(client):
    for p in DROP_PATHS:
        resp = client.get("/api/xm/" + p)
        assert resp.status_code == 404, (p, resp.status_code)


def test_xm_write_uses_upstream(monkeypatch):
    calls = []

    async def fake_to_thread(fn, *a, **k):
        calls.append((a[0], a[1]))
        return 200, b'{"ret":"OK"}', {"Content-Type": "application/json"}

    monkeypatch.setattr(xm_proxy.asyncio, "to_thread", fake_to_thread)
    with TestClient(app) as c:
        resp = c.post("/api/xm/setvolume", json={"did": "d1", "volume": 30})
    assert resp.status_code == 200
    assert any("/setvolume" in u for _, u in calls)


def test_xm_whitelist_is_exact():
    # 白名单必须是精确路径集合，不能用前缀匹配导致绕过
    assert "device_list" in xm_routes._ALLOWED
    assert "api/get_qrcode" in xm_routes._ALLOWED
    assert xm_routes._allowed("device_list/../../admin") is False
    assert xm_routes._allowed("api/search/online") is False
