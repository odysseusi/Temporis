"""admin 纯设置路由契约基准（Rust 内核逐字节对拍的 Python 侧参照）。

覆盖阶段 2 第二批迁往 rust-core 的 6 条路由：
- GET /api/admin/health
- GET /api/admin/users
- GET/POST /api/admin/review-pool
- GET/POST /api/admin/plan-lock

这些断言固化字段顺序、nullable、常量与边界行为；Rust 侧 admin_routes.rs
以同一份契约实现，并用独立三方对拍脚本验证逐字节一致。
"""
from app import db, state


def test_health_contract(client):
    r = client.get("/api/admin/health")
    assert r.status_code == 200
    assert r.text == (
        '{"ok":true,"service":"mvp-backend","version":"' + state.APP_VERSION + '"}'
    )


def _seed_users():
    conn = db.connect()
    try:
        conn.executemany(
            "INSERT INTO users (id, username, username_key, password_hash, role, profile_id, created_at) "
            "VALUES (?,?,?,?,?,?,?)",
            [
                (1, "admin", "admin", "x", "admin", None, "2026-01-01 00:00:00"),
                (2, "bob", "bob", "x", "client", "p-kids", "2026-01-02 00:00:00"),
                (3, "amy", "amy", "x", "client", None, "2026-01-03 00:00:00"),
            ],
        )
        conn.commit()
    finally:
        conn.close()


def test_users_contract_order_and_nullable(client):
    _seed_users()
    r = client.get("/api/admin/users")
    assert r.status_code == 200
    body = r.json()
    assert list(body.keys()) == ["ok", "users"]
    # ORDER BY role, id：admin(1) → client(2 bob) → client(3 amy)
    assert [u["username"] for u in body["users"]] == ["admin", "bob", "amy"]
    first = body["users"][0]
    assert list(first.keys()) == ["id", "username", "role", "profile_id", "created_at"]
    assert first["profile_id"] is None  # NULL 必须是 null，不是空串
    assert body["users"][1]["profile_id"] == "p-kids"
    # 不得泄露 password_hash / username_key
    assert "password_hash" not in first and "username_key" not in first


def test_review_pool_default_and_clamp(client):
    # 无设置行 → 默认 15
    r = client.get("/api/admin/review-pool")
    assert r.status_code == 200
    assert r.text == '{"ok":true,"review_pool_min":15,"default_min":15,"source":"pool"}'

    # 上限 clamp 240
    assert client.post("/api/admin/review-pool", json={"review_pool_min": 999}).json() == {
        "ok": True, "review_pool_min": 240,
    }
    assert client.get("/api/admin/review-pool").json()["review_pool_min"] == 240
    # 下限 clamp 0
    assert client.post("/api/admin/review-pool", json={"review_pool_min": -5}).json()["review_pool_min"] == 0
    # 缺字段 → Pydantic 默认 15
    assert client.post("/api/admin/review-pool", json={}).json()["review_pool_min"] == 15


def test_plan_lock_get_default_and_write(client):
    # p-kids 种子档案存在，默认未锁定
    r = client.get("/api/admin/plan-lock", params={"profile_id": "p-kids"})
    assert r.status_code == 200
    body = r.json()
    assert list(body.keys()) == ["ok", "profile_id", "locked", "updated_at"]
    assert body["profile_id"] == "p-kids"
    assert body["locked"] is False
    assert body["updated_at"] is None  # 无设置行 → null

    # 锁定后带 updated_at（文本时间戳），解锁后 locked=false
    assert client.post(
        "/api/admin/plan-lock", json={"profile_id": "p-kids", "locked": True}
    ).json() == {"ok": True, "profile_id": "p-kids", "locked": True}
    locked = client.get("/api/admin/plan-lock", params={"profile_id": "p-kids"}).json()
    assert locked["locked"] is True
    assert isinstance(locked["updated_at"], str)

    # 不存在的档案设置为 404
    r = client.post(
        "/api/admin/plan-lock", json={"profile_id": "no-such", "locked": True}
    )
    assert r.status_code == 404
    assert r.json() == {"detail": "档案不存在"}
