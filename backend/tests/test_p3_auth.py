"""P3 回归：写接口会话鉴权、路径与扩展名防护。

鉴权只认登录会话。
"""
import pytest

from app import auth, main as app_main


@pytest.fixture
def auth_on(monkeypatch):
    """临时开启写接口鉴权（conftest 默认用 TEMPORIS_AUTH_DISABLED 关闭）。"""
    monkeypatch.setattr(app_main, "AUTH_DISABLED", False)
    yield


def _login_admin(c):
    """建管理员并登录，拿到管理员会话。"""
    auth.upsert_admin("boss", "admin123")
    return c.post("/api/auth/login", json={
        "username": "boss", "password": "admin123", "surface": "admin"})


def test_write_api_requires_session(client, auth_on):
    """无会话调写接口返回 401。"""
    assert client.post("/api/plan/import", json={}).status_code == 401
    assert client.delete("/api/profiles/p-kids?confirm=x").status_code == 401
    assert client.post("/api/speaker/play", json={"url": "http://x/api/audio", "volume": 60}).status_code == 401


def test_get_stays_open(client, auth_on):
    """GET 保持开放（音箱拉流/管理台读取需要），健康接口始终公开。"""
    assert client.get("/api/admin/health").status_code == 200
    assert client.get("/api/profiles").status_code == 200


def test_admin_session_allows_write(client, auth_on):
    """管理员登录后写请求放行（用不存在档案校验走到业务逻辑而非 401）。"""
    r = _login_admin(client)
    assert r.status_code == 200, r.text
    r = client.delete("/api/profiles/nonexistent?confirm=x")
    assert r.status_code == 404, r.text


def test_client_session_cannot_use_admin_api(client, auth_on):
    """普通用户会话访问管理员接口返回 403。"""
    r = client.post("/api/auth/register", json={
        "username": "kid", "password": "secret123", "password2": "secret123"})
    assert r.status_code == 200, r.text
    assert client.get("/api/admin/users").status_code == 403


def test_media_paths_rejects_system_root(client):
    """media-paths 拒绝把音频根设为 /（鉴权关闭时测路径防护本身）。"""
    r = client.post("/api/admin/media-paths", json={"learn_audio": "/"})
    assert r.status_code == 400, r.text


def test_speaker_play_rejects_external_url(client):
    """音箱播放拒绝外部 URL。"""
    r = client.post("/api/speaker/play",
                    json={"url": "http://evil.example/payload.mp3", "volume": 60})
    assert r.status_code == 400, r.text


def test_audio_path_rejects_non_audio_extension(client):
    """音频接口拒绝非音频扩展名（GET 开放但路径受白名单保护）。"""
    r = client.get("/api/audio", params={"path": "/vol00/HGST HTS541010A9E680/kids/learning.db"})
    assert r.status_code in (403, 404), r.status_code
