"""内化 xiaomusic 的 /xm/ 反向代理与路径重写验证。"""
import pytest

from app import xm_proxy


def test_rewrite_root_paths():
    out = xm_proxy._rewrite(
        'fetch("/musiclist"); src="/static/x.png"; href="/"; url="/playurl"'
    )
    assert '/xm/musiclist' in out
    assert '/xm/static/x.png' in out
    assert 'href="/xm/"' in out
    assert '/xm/playurl' in out


def test_rewrite_preserves_external_and_relative():
    src = 'https://github.com/x  //cdn/a.js  ./libs/tailwind.js  /xm/musiclist'
    assert xm_proxy._rewrite(src) == src


def test_rewrite_headers_location():
    h = xm_proxy._rewrite_headers({"Location": "/static/tailwind/index.html"})
    assert h["Location"] == "/xm/static/tailwind/index.html"
    # 外部绝对地址不动
    h2 = xm_proxy._rewrite_headers({"Location": "http://example.com/x"})
    assert h2["Location"] == "http://example.com/x"


def test_xm_page_and_music_routes_registered():
    paths = {getattr(r, "path", None) for r in xm_proxy.router.routes}
    assert "/xm/{path:path}" in paths
    assert "/music/{path:path}" in paths


def test_xm_root_html_rewritten(monkeypatch):
    """GET /xm/ 取回的 HTML 里根路径被改写为 /xm/。"""
    from fastapi.testclient import TestClient
    from app.main import app

    def fake_proxy(method, url, body, content_type, auth):
        html = '<a href="/static/tailwind/index.html">x</a>'
        return 200, html.encode("utf-8"), {"Content-Type": "text/html"}

    import asyncio

    async def fake_to_thread(fn, *a, **k):
        return fn(*a, **k)

    monkeypatch.setattr(xm_proxy, "_proxy_request", fake_proxy)
    monkeypatch.setattr(xm_proxy.asyncio, "to_thread", fake_to_thread)

    with TestClient(app) as c:
        resp = c.get("/xm/")
    assert resp.status_code == 200
    assert "/xm/static/tailwind/index.html" in resp.text
