"""登录/注册/会话接口。

注册公开且即时生效（不需要管理员审核）；管理员账号由部署脚本创建。
surface 字段把客户端与管理后台的账号严格隔开，避免管理员误登客户端、
普通用户越权进后台。
"""
from typing import Literal

from fastapi import APIRouter, HTTPException, Request, Response
from pydantic import BaseModel, Field

from .. import auth

router = APIRouter()


class RegisterIn(BaseModel):
    username: str
    password: str
    password2: str = Field(..., description="重新输入密码")


class SetupIn(BaseModel):
    username: str
    password: str
    password2: str
    setup_token: str = ""


class LoginIn(BaseModel):
    username: str
    password: str
    surface: Literal["client", "admin"] = "client"


def _set_cookie(response: Response, token: str):
    response.set_cookie(
        auth.COOKIE_NAME,
        token,
        max_age=auth.SESSION_DAYS * 86400,
        httponly=True,
        samesite="lax",
        secure=auth.cookie_secure(),
        path="/",
    )


def _fail(status: int, detail: str):
    raise HTTPException(status_code=status, detail=detail)


@router.get("/api/auth/setup-status")
def setup_status():
    """后台首启引导用：是否还需要设置管理员。"""
    needs_setup = not auth.has_admin()
    return {"ok": True, "needs_setup": needs_setup,
            "token_required": auth.setup_token_required()}


@router.post("/api/auth/setup-admin")
def setup_admin(body: SetupIn, response: Response, request: Request):
    """首次设置唯一管理员；已有管理员后直接关闭，不提供公开注册。"""
    if body.password != body.password2:
        _fail(400, "两次输入的密码不一致")
    try:
        user = auth.setup_admin(body.username, body.password, body.setup_token)
    except PermissionError as exc:
        _fail(403, str(exc))
    except ValueError as exc:
        _fail(409 if "已存在" in str(exc) else 400, str(exc))
    auth.delete_session(request.cookies.get(auth.COOKIE_NAME, ""))
    _set_cookie(response, auth.create_session(user))
    return {"ok": True, "user": auth.public_user(user)}


@router.post("/api/auth/register")
def register(body: RegisterIn, response: Response, request: Request):
    """注册即用：创建普通账号 + 独立学习档案，并直接登录。"""
    if body.password != body.password2:
        _fail(400, "两次输入的密码不一致")
    try:
        user = auth.create_user(body.username, body.password, role="client")
    except ValueError as exc:
        _fail(409 if str(exc) == "账号已存在" else 400, str(exc))
    auth.delete_session(request.cookies.get(auth.COOKIE_NAME, ""))
    _set_cookie(response, auth.create_session(user))
    return {"ok": True, "user": auth.public_user(user)}


@router.post("/api/auth/login")
def login(body: LoginIn, response: Response, request: Request):
    try:
        user = auth.authenticate(body.username, body.password, body.surface)
    except (ValueError, PermissionError) as exc:
        _fail(403 if isinstance(exc, PermissionError) else 401, str(exc))
    auth.delete_session(request.cookies.get(auth.COOKIE_NAME, ""))
    _set_cookie(response, auth.create_session(user))
    return {"ok": True, "user": auth.public_user(user)}


@router.post("/api/auth/logout")
def logout(request: Request, response: Response):
    auth.delete_session(request.cookies.get(auth.COOKIE_NAME, ""))
    response.delete_cookie(auth.COOKIE_NAME, path="/")
    return {"ok": True}


@router.get("/api/auth/me")
def me(request: Request):
    user = auth.session_user(request.cookies.get(auth.COOKIE_NAME, ""))
    if not user:
        _fail(401, "尚未登录或会话已过期")
    return {
        "ok": True,
        "username": user["username"],
        "role": user["role"],
        "profile_id": user["profile_id"] or "",
    }
