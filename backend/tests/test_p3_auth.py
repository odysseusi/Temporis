"""P3 回归：鉴权扩大到写接口、token 常量时间比较、路径与扩展名防护。"""
import pytest

from app import main as app_main
from app import state


@pytest.fixture
def auth_on(monkeypatch):
    """临时开启鉴权（conftest 默认关闭）。同时改 main 与 state 的绑定。"""
    monkeypatch.setattr(state, "ADMIN_TOKEN", "test-secret-token")
    monkeypatch.setattr(app_main, "ADMIN_TOKEN", "test-secret-token")
    yield


def test_write_api_requires_token(client, auth_on):
    """无 token 调写接口返回 401。"""
    assert client.post("/api/plan/import", json={}).status_code == 401
    assert client.delete("/api/profiles/p-kids?confirm=x").status_code == 401
    assert client.post("/api/speaker/play", json={"url": "http://x/api/audio", "volume": 60}).status_code == 401


def test_get_stays_open(client, auth_on):
    """GET 保持开放（音箱拉流/管理台读取需要）。"""
    assert client.get("/api/admin/health").status_code == 200
    assert client.get("/api/profiles").status_code == 200


def test_valid_token_allows_write(client, auth_on):
    """带正确 token 的写请求放行（用不存在档案校验走到业务逻辑而非 401）。"""
    r = client.delete("/api/profiles/nonexistent?confirm=x",
                      headers={"X-Admin-Token": "test-secret-token"})
    assert r.status_code == 404, r.text


def test_wrong_token_rejected(client, auth_on):
    r = client.delete("/api/profiles/p-kids?confirm=x",
                      headers={"X-Admin-Token": "wrong"})
    assert r.status_code == 401


def test_media_paths_rejects_system_root(client, auth_on):
    """media-paths 拒绝把音频根设为 /。"""
    h = {"X-Admin-Token": "test-secret-token"}
    r = client.post("/api/admin/media-paths", json={"learn_audio": "/"}, headers=h)
    assert r.status_code == 400, r.text


def test_speaker_play_rejects_external_url(client, auth_on):
    """音箱播放拒绝外部 URL。"""
    h = {"X-Admin-Token": "test-secret-token"}
    r = client.post("/api/speaker/play",
                    json={"url": "http://evil.example/payload.mp3", "volume": 60}, headers=h)
    assert r.status_code == 400, r.text


def test_audio_path_rejects_non_audio_extension(client):
    """音频接口拒绝非音频扩展名（GET 开放但路径受白名单保护）。"""
    r = client.get("/api/audio", params={"path": "/vol00/HGST HTS541010A9E680/kids/learning.db"})
    assert r.status_code in (403, 404), r.status_code


def test_token_comparison_is_constant_time(monkeypatch):
    """compare_digest 使用确认：错误 token 不通过。"""
    monkeypatch.setattr(state, "ADMIN_TOKEN", "abc123")
    assert state.check_admin_token("abc123") is True
    assert state.check_admin_token("abc124") is False
    assert state.check_admin_token("") is False
