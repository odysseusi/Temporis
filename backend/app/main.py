"""Temporis 后端入口。

路由按职责拆到 app/routes/*；共享配置与缓存集中在 app/state.py；
媒体路径、抽帧与扫描逻辑在 app/media_util.py。
本文件只负责：应用创建、全局中间件、启动任务、路由注册与静态托管。
"""
import os
import threading
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from pathlib import Path

from . import auth
from . import canary
from . import db
from . import broadcast as morning_broadcast
from . import recalc_daily
from .state import ADMIN_PUBLIC_PATHS, APP_VERSION

db.init_db()

# 写接口只认登录会话；TEMPORIS_AUTH_DISABLED=1 仅供测试/受信任内网关闭鉴权。
AUTH_DISABLED = os.environ.get("TEMPORIS_AUTH_DISABLED", "").strip() == "1"


@asynccontextmanager
async def lifespan(app: FastAPI):
    """统一生命周期：启动时拉起后台线程，关闭时留给 daemon 自然退出。"""
    morning_broadcast.start()
    recalc_daily.start()
    yield


app = FastAPI(title="Temporis 学习计划系统", version=APP_VERSION, lifespan=lifespan)


@app.middleware("http")
async def session_guard(request: Request, call_next):
    """写接口鉴权：必须持有已登录会话（TEMPORIS_AUTH_DISABLED=1 时跳过）。

    - 管理后台路径只允许管理员会话，普通用户会话直接 403；
    - 普通用户会话强制按自己的 profile_id 读写，忽略请求里带的档案；
    - GET 仍保持开放（音箱拉流、媒体白名单本身已有保护），静态页面不受影响。
    """
    path = request.url.path
    session_user = None
    if path.startswith("/api/"):
        session_user = auth.session_user(request.cookies.get(auth.COOKIE_NAME, ""))
        if session_user:
            if (path.startswith("/api/admin/") and path != "/api/admin/health"
                    and session_user["role"] != "admin"):
                return JSONResponse(status_code=403, content={"detail": "管理后台仅限管理员登录"})
            if session_user["role"] == "client":
                await auth.bind_client_identity(request, session_user["profile_id"] or "")
        if (not AUTH_DISABLED
                and not session_user
                and path not in ADMIN_PUBLIC_PATHS
                and request.method not in ("GET", "HEAD", "OPTIONS")):
            return JSONResponse(status_code=401, content={"detail": "请先登录"})
    # 内化的 xiaomusic 界面：GET 开放（页面与音频拉流无法带会话），
    # 写操作（改设置/播放控制）要求已登录，避免管理接口裸奔。
    if (not AUTH_DISABLED
            and (path.startswith("/xm/") or path == "/xm" or path.startswith("/music/"))
            and request.method not in ("GET", "HEAD", "OPTIONS")):
        if not auth.session_user(request.cookies.get(auth.COOKIE_NAME, "")):
            return JSONResponse(status_code=401, content={"detail": "请先登录"})
    # 绞杀式迁移接缝（阶段 2）：鉴权/身份绑定完成后，命中灰度名单的只读路由
    # 透传给 Rust 内核；未命中或 Rust 不可达时继续走 Python（默认全走 Python）。
    canary_response = await canary.proxy_if_canary(request)
    if canary_response is not None:
        return canary_response
    return await call_next(request)


from .routes import admin as admin_routes
from .routes import auth as auth_routes
from .routes import media as media_routes
from .routes import plan as plan_routes
from .routes import speaker as speaker_routes
from .routes import words as word_routes
from .routes import xm as xm_routes
from . import xm_proxy

app.include_router(admin_routes.router)
app.include_router(auth_routes.router)
app.include_router(media_routes.router)
app.include_router(plan_routes.router)
app.include_router(speaker_routes.router)
app.include_router(word_routes.router)
# 小爱音乐：/api/xm/* 管理 API（并入后台、走 Temporis 会话鉴权）。
app.include_router(xm_routes.router)
# xiaomusic 音频流代理 /music/* 与旧 /xm/* 兼容入口，必须在根 StaticFiles mount 之前注册。
app.include_router(xm_proxy.router)

# 后台预热绘本 PDF 清单：NAS 全盘扫描可能数十秒，提前在后台做掉，
# 避免手机端首次进书架时 HTTP 超时。
threading.Thread(
    target=media_routes._warmup_books, daemon=True, name="book-scan-warmup"
).start()

# 容器内：Dockerfile 把 frontend/web 组装到 app/static，走该路径。
# 本地开发：backend/app/static 不存在，回退到仓库内的 frontend/web 源码目录。
STATIC_DIR = Path(__file__).resolve().parent / "static"
if not (STATIC_DIR / "admin").exists():
    STATIC_DIR = Path(__file__).resolve().parents[2] / "frontend" / "web"


def _is_admin_session(request: Request) -> bool:
    user = auth.session_user(request.cookies.get(auth.COOKIE_NAME, ""))
    return bool(user and user["role"] == "admin")


@app.get("/")
def entry(request: Request):
    """后端根路径即登录入口：未登录去管理员登录页，已登录进管理台首页。"""
    if _is_admin_session(request):
        return RedirectResponse("/admin/", status_code=302)
    return RedirectResponse("/admin/login-admin.html", status_code=302)


@app.get("/admin")
@app.get("/admin/")
@app.get("/admin/index.html")
def admin_console(request: Request):
    """管理台首页需要管理员会话；未登录一律回登录页。"""
    if not _is_admin_session(request):
        return RedirectResponse("/admin/login-admin.html", status_code=302)
    return FileResponse(STATIC_DIR / "admin" / "index.html")


app.mount("/", StaticFiles(directory=str(STATIC_DIR), html=True), name="static")
