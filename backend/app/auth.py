"""账号与会话：注册即用、角色隔离、按档案隔离学习数据。

设计要点：
- 公开注册只创建 role=client 的账号，并同步创建一个独立学习档案，无需管理员审核；
- 管理员账号只能由部署侧脚本创建（scripts/create_admin.py），不开放公开注册；
- 密码只存 PBKDF2-HMAC-SHA256 派生值，会话只存 token 哈希；
- 客户端会话在中间件里强制绑定自己的 profile_id，防止跨档案读写。
"""
import hashlib
import json
import os
import re
import secrets
import sqlite3
from datetime import datetime, timedelta, timezone
from urllib.parse import parse_qsl, urlencode

from fastapi import Request

from . import db

COOKIE_NAME = "temporis_session"
SESSION_DAYS = 7
PBKDF2_ROUNDS = 240_000
USERNAME_RE = re.compile(r"^[\w\u4e00-\u9fff-]{2,32}$", re.UNICODE)
RESERVED_USERNAMES = {"admin", "root", "administrator", "管理员", "系统管理员"}


def _utcnow() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")


def normalize_username(raw: str) -> str:
    return (raw or "").strip()


def validate_username(raw: str) -> str:
    """返回规范化账号；非法账号抛 ValueError。"""
    name = normalize_username(raw)
    if not USERNAME_RE.fullmatch(name):
        raise ValueError("账号需为 2-32 位字母、数字、下划线、连字符或汉字")
    if name.lower() in RESERVED_USERNAMES or name in RESERVED_USERNAMES:
        raise ValueError("该账号为系统保留账号，请使用其他账号")
    return name


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, PBKDF2_ROUNDS)
    return f"pbkdf2_sha256${PBKDF2_ROUNDS}${salt.hex()}${digest.hex()}"


def verify_password(password: str, stored: str) -> bool:
    try:
        scheme, rounds, salt_hex, digest_hex = (stored or "").split("$")
        if scheme != "pbkdf2_sha256":
            return False
        digest = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt_hex), int(rounds))
        return secrets.compare_digest(digest.hex(), digest_hex)
    except (ValueError, TypeError):
        return False


def public_user(row: dict) -> dict:
    """对外可见的账号信息，绝不返回密码哈希或会话 token。"""
    return {
        "id": row["id"],
        "username": row["username"],
        "role": row["role"],
        "profile_id": row.get("profile_id") or "",
    }


def create_user(username: str, password: str, role: str = "client",
                profile_id: str = None) -> dict:
    """创建账号。client 同时建独立档案；注册成功即可使用，无需审核。"""
    if role not in ("client", "admin"):
        raise ValueError("未知角色")
    if role == "client":
        name = validate_username(username)
    else:
        name = normalize_username(username)
        if not name:
            raise ValueError("管理员账号不能为空")
    if len(password or "") < 6:
        raise ValueError("密码至少 6 位")

    pid = profile_id or (db.default_profile_id() if role == "admin"
                         else "p-" + secrets.token_hex(8))
    with db.session() as conn:
        try:
            cur = conn.execute(
                "INSERT INTO users (username, username_key, password_hash, role, profile_id) "
                "VALUES (?, ?, ?, ?, ?)",
                (name, name.casefold(), hash_password(password), role, pid),
            )
        except sqlite3.IntegrityError as exc:
            raise ValueError("账号已存在") from exc
        if role == "client":
            conn.execute(
                "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?) "
                "ON CONFLICT(id) DO NOTHING",
                (pid, name, "violet"),
            )
        user_id = cur.lastrowid
    return {"id": user_id, "username": name, "role": role, "profile_id": pid}


def upsert_admin(username: str, password: str) -> tuple[dict, bool]:
    """创建或改密管理员账号；返回 (账号信息, 是否新建)。仅供部署脚本调用。"""
    name = normalize_username(username)
    if not name:
        raise ValueError("管理员账号不能为空")
    if len(password or "") < 6:
        raise ValueError("密码至少 6 位")
    with db.session() as conn:
        row = conn.execute(
            "SELECT * FROM users WHERE username_key = ?", (name.casefold(),)
        ).fetchone()
        if row:
            if row["role"] != "admin":
                raise ValueError("同名普通账号已存在，请换一个管理员账号")
            conn.execute(
                "UPDATE users SET password_hash = ? WHERE id = ?",
                (hash_password(password), row["id"]),
            )
            return public_user(dict(row)), False
    return create_user(name, password, role="admin"), True


def has_admin() -> bool:
    with db.session() as conn:
        return bool(conn.execute(
            "SELECT 1 FROM users WHERE role = 'admin' LIMIT 1").fetchone())


def setup_token_required() -> bool:
    return bool(os.environ.get("TEMPORIS_SETUP_TOKEN", "").strip())


def setup_admin(username: str, password: str, setup_token: str = "") -> dict:
    """首启引导设置唯一管理员；一旦存在管理员，入口永久关闭。

    可选 TEMPORIS_SETUP_TOKEN：配置后必须提供正确口令，防止内网他人抢先设置。
    """
    configured = os.environ.get("TEMPORIS_SETUP_TOKEN", "").strip()
    if configured and not secrets.compare_digest(setup_token or "", configured):
        raise PermissionError("设置口令错误")

    name = normalize_username(username)
    if not USERNAME_RE.fullmatch(name):
        raise ValueError("管理员账号需为 2-32 位字母、数字、下划线、连字符或汉字")
    if len(password or "") < 6:
        raise ValueError("密码至少 6 位")

    pid = db.default_profile_id()
    with db.session() as conn:
        conn.execute("BEGIN IMMEDIATE")
        if conn.execute("SELECT 1 FROM users WHERE role = 'admin' LIMIT 1").fetchone():
            raise ValueError("管理员账号已存在，首次设置入口已关闭")
        try:
            cur = conn.execute(
                "INSERT INTO users (username, username_key, password_hash, role, profile_id) "
                "VALUES (?, ?, ?, 'admin', ?)",
                (name, name.casefold(), hash_password(password), pid),
            )
        except sqlite3.IntegrityError as exc:
            raise ValueError("管理员账号已存在，首次设置入口已关闭") from exc
        conn.execute(
            "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?) "
            "ON CONFLICT(id) DO NOTHING",
            (pid, "管理员", "violet"),
        )
        user_id = cur.lastrowid
    return {"id": user_id, "username": name, "role": "admin", "profile_id": pid}


def authenticate(username: str, password: str, surface: str) -> dict:
    """登录校验。surface=client / admin 严格隔离角色。"""
    if surface not in ("client", "admin"):
        raise ValueError("未知的登录入口")
    with db.session() as conn:
        row = conn.execute(
            "SELECT * FROM users WHERE username_key = ?",
            (normalize_username(username).casefold(),),
        ).fetchone()
    if not row or not verify_password(password or "", row["password_hash"]):
        raise ValueError("账号或密码错误")
    user = public_user(dict(row))
    if surface == "client" and user["role"] == "admin":
        raise PermissionError("管理员账号不能在客户端登录，请使用普通账号")
    if surface == "admin" and user["role"] != "admin":
        raise PermissionError("管理后台仅限管理员登录")
    return user


def _purge_expired(conn):
    conn.execute("DELETE FROM auth_sessions WHERE expires_at <= ?", (_utcnow(),))


def create_session(user: dict) -> str:
    token = secrets.token_urlsafe(32)
    expires = (datetime.now(timezone.utc) + timedelta(days=SESSION_DAYS)).strftime(
        "%Y-%m-%d %H:%M:%S")
    token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
    with db.session() as conn:
        _purge_expired(conn)
        conn.execute(
            "INSERT INTO auth_sessions (token_hash, user_id, role, profile_id, expires_at) "
            "VALUES (?, ?, ?, ?, ?)",
            (token_hash, user["id"], user["role"], user.get("profile_id") or "", expires),
        )
    return token


def session_user(token: str):
    """按 cookie token 读会话；过期/非法返回 None。"""
    if not token:
        return None
    token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
    with db.session() as conn:
        row = conn.execute(
            "SELECT s.role, s.profile_id, s.expires_at, u.username "
            "FROM auth_sessions s JOIN users u ON u.id = s.user_id "
            "WHERE s.token_hash = ? AND s.expires_at > ?",
            (token_hash, _utcnow()),
        ).fetchone()
    return dict(row) if row else None


def delete_session(token: str):
    if not token:
        return
    token_hash = hashlib.sha256(token.encode("utf-8")).hexdigest()
    with db.session() as conn:
        conn.execute("DELETE FROM auth_sessions WHERE token_hash = ?", (token_hash,))


def list_users():
    with db.session() as conn:
        rows = conn.execute(
            "SELECT id, username, role, profile_id, created_at FROM users "
            "ORDER BY role, id"
        ).fetchall()
    return [dict(r) for r in rows]


def cookie_secure() -> bool:
    return os.environ.get("TEMPORIS_COOKIE_SECURE", "").strip() == "1"


async def bind_client_identity(request: Request, profile_id: str):
    """把客户端会话的档案写进 query/body，忽略请求自带的 profile_id。

    在中间件里调用；下游路由无需改动即可按自己的档案读写。
    """
    # query_string 在 Starlette 中不可变，替换 scope 里的原始字节即可。
    raw = request.scope.get("query_string", b"").decode("utf-8")
    pairs = parse_qsl(raw, keep_blank_values=True)
    pairs = [(k, v) for k, v in pairs if k != "profile_id"]
    pairs.append(("profile_id", profile_id))
    request.scope["query_string"] = urlencode(pairs).encode("utf-8")

    if request.method not in ("POST", "PUT", "PATCH"):
        return
    if "json" not in request.headers.get("content-type", "").lower():
        return
    body = await request.body()
    if not body:
        return
    try:
        payload = json.loads(body)
    except (ValueError, UnicodeDecodeError):
        return
    if isinstance(payload, dict) and "profile_id" in payload:
        payload["profile_id"] = profile_id
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")

    # Starlette 的 BaseHTTPMiddleware 会缓存 body 并原样转给下游，
    # 所以必须同时改它缓存的 _body（scope 里的 receive 只作兜底）。
    request._body = body

    async def _receive():
        return {"type": "http.request", "body": body, "more_body": False}

    request.scope["receive"] = _receive
