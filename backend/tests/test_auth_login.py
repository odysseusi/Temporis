"""账号登录体系回归：注册即用、角色隔离、会话绑定档案。"""
from datetime import date

from fastapi.testclient import TestClient

from app import auth, db
from app.main import app


def _register(c: TestClient, username: str, password: str = "secret123",
              password2: str = None):
    return c.post("/api/auth/register", json={
        "username": username, "password": password,
        "password2": password if password2 is None else password2})


def test_register_is_immediate_and_creates_own_profile(client):
    r = _register(client, "小明")
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["user"]["role"] == "client"
    pid = body["user"]["profile_id"]
    assert pid and pid != "p-kids"
    assert db.get_profile(pid)["name"] == "小明"
    assert auth.COOKIE_NAME in client.cookies

    me = client.get("/api/auth/me")
    assert me.status_code == 200
    assert me.json()["profile_id"] == pid
    # 普通用户会话不能进后台
    assert client.get("/api/admin/users").status_code == 403


def test_register_validation_and_duplicate(client):
    assert _register(client, "kid", "abc").status_code == 400  # 太短
    r = client.post("/api/auth/register", json={
        "username": "kid", "password": "secret123", "password2": "other123"})
    assert r.status_code == 400
    assert _register(client, "admin").status_code == 400  # 保留账号
    assert _register(client, "kid").status_code == 200
    assert _register(client, "KID").status_code == 409  # 大小写视为同一账号


def test_login_role_isolation(client):
    auth.upsert_admin("boss", "admin123")
    _register(client, "kid")

    # 管理员不能登客户端
    r = client.post("/api/auth/login", json={
        "username": "boss", "password": "admin123", "surface": "client"})
    assert r.status_code == 403
    # 普通账号不能登后台
    r = client.post("/api/auth/login", json={
        "username": "kid", "password": "secret123", "surface": "admin"})
    assert r.status_code == 403
    # 错误密码
    r = client.post("/api/auth/login", json={
        "username": "boss", "password": "wrong", "surface": "admin"})
    assert r.status_code == 401
    # 管理员登后台成功
    r = client.post("/api/auth/login", json={
        "username": "boss", "password": "admin123", "surface": "admin"})
    assert r.status_code == 200, r.text
    assert r.json()["user"]["role"] == "admin"
    assert client.get("/api/admin/users").status_code == 200


def test_session_forces_own_profile_on_query_and_body(client):
    a = _register(client, "alice").json()["user"]["profile_id"]
    with TestClient(app) as other:
        b = _register(other, "bob").json()["user"]["profile_id"]

    # query 里冒用别人的档案，中间件改回自己的
    info = client.get("/api/plan/info", params={"profile_id": b})
    assert info.status_code == 200
    assert info.json()["profile_id"] == a

    # body 里冒用别人的档案，写日志也落到自己名下
    today = date.today().isoformat()
    r = client.post("/api/study/log", json={
        "profile_id": b, "date": today, "action": "skip", "note": "隔离测试"})
    assert r.status_code == 200, r.text
    with db.session() as conn:
        a_logs = conn.execute(
            "SELECT COUNT(*) FROM study_logs WHERE profile_id=? AND note='隔离测试'", (a,)
        ).fetchone()[0]
        b_logs = conn.execute(
            "SELECT COUNT(*) FROM study_logs WHERE profile_id=? AND note='隔离测试'", (b,)
        ).fetchone()[0]
    assert a_logs == 1 and b_logs == 0


def test_logout_invalidates_session(client):
    _register(client, "carol")
    assert client.get("/api/auth/me").status_code == 200
    assert client.post("/api/auth/logout").status_code == 200
    assert client.get("/api/auth/me").status_code == 401


def test_first_run_admin_setup_then_closed(client, monkeypatch):
    monkeypatch.delenv("TEMPORIS_SETUP_TOKEN", raising=False)
    status = client.get("/api/auth/setup-status").json()
    assert status["needs_setup"] is True
    assert status["token_required"] is False

    r = client.post("/api/auth/setup-admin", json={
        "username": "firstadmin", "password": "strong123", "password2": "strong123"})
    assert r.status_code == 200, r.text
    assert r.json()["user"]["role"] == "admin"
    assert client.get("/api/auth/me").json()["role"] == "admin"
    assert client.get("/api/admin/users").status_code == 200

    with TestClient(app) as other:
        assert other.get("/api/auth/setup-status").json()["needs_setup"] is False
        r2 = other.post("/api/auth/setup-admin", json={
            "username": "second", "password": "strong123", "password2": "strong123"})
        assert r2.status_code == 409


def test_setup_token_required(client, monkeypatch):
    monkeypatch.setenv("TEMPORIS_SETUP_TOKEN", "letmein")
    assert client.get("/api/auth/setup-status").json()["token_required"] is True
    payload = {"username": "boss", "password": "strong123",
               "password2": "strong123", "setup_token": "wrong"}
    assert client.post("/api/auth/setup-admin", json=payload).status_code == 403
    payload["setup_token"] = "letmein"
    assert client.post("/api/auth/setup-admin", json=payload).status_code == 200


def test_root_and_admin_console_redirect_by_session(client):
    r = client.get("/", follow_redirects=False)
    assert r.status_code == 302
    assert r.headers["location"] == "/admin/login-admin.html"

    r = client.get("/admin/", follow_redirects=False)
    assert r.status_code == 302
    assert r.headers["location"] == "/admin/login-admin.html"

    r = client.post("/api/auth/setup-admin", json={
        "username": "rootadmin", "password": "strong123", "password2": "strong123"})
    assert r.status_code == 200, r.text

    r = client.get("/", follow_redirects=False)
    assert r.status_code == 302
    assert r.headers["location"] == "/admin/"
    assert client.get("/admin/").status_code == 200
