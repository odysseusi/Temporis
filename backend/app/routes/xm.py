"""小爱音乐管理 API（并入后台的薄代理）。

把 xiaomusic 无头引擎保留的端点，以 Temporis 自己的 /api/xm/* 暴露给 admin
页面。鉴权走 Temporis 会话（/api/* 由 main.session_guard 保护），不再依赖
xiaomusic 自身的 basic auth，也不再让前端打开 /xm/ 独立站点。

后端仍复用 xm_proxy._proxy_request 与 58091 通信，保持单一转发实现；
路径白名单固定，在线搜索/插件/下载等已裁剪端点无法从这里触达。
"""
import asyncio

from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse, Response

from .. import xm_proxy

router = APIRouter(prefix="/api/xm", tags=["小爱音乐"])

# 允许代理到上游的 xiaomusic 端点白名单（路径前缀）。
# 与 vendor 路由白名单一致：设备/播放/曲库/歌单/扫码/设置。
_ALLOWED = (
    "device_list", "getvolume", "getplayerstatus", "setvolume",
    "playurl", "playtts", "device/stop", "cmd", "cmdstatus",
    "playingmusic", "musiclist", "musicinfo", "musicinfos",
    "setmusictag", "delmusic", "playmusic", "refreshmusictag",
    "searchmusic", "refreshlist",
    "curplaylist", "playmusiclist", "playlistadd", "playlistdel",
    "playlistupdatename", "playlistnames", "playlistaddmusic",
    "playlistdelmusic", "playlistupdatemusic", "playlistmusics",
    "api/get_qrcode", "getversion", "getsetting", "savesetting",
    "api/system/modifiysetting", "api/file/cleantempdir", "uploadmusic",
)


def _allowed(path: str) -> bool:
    return path in _ALLOWED


async def _forward(request: Request, path: str):
    """把请求原样转发到 58091，并回传上游响应。"""
    if not _allowed(path):
        return JSONResponse(status_code=404, content={"detail": f"端点不可用: {path}"})
    url = xm_proxy._UPSTREAM + "/" + path
    if request.url.query:
        url += "?" + request.url.query
    body = await request.body()
    ctype = request.headers.get("content-type", "")
    # xiaomusic 侧 disable_httpauth=true，无需透传浏览器会话 cookie；
    # 管理鉴权已在 Temporis session_guard 完成。
    status, data, headers = await asyncio.to_thread(
        xm_proxy._proxy_request, request.method, url, body, ctype, ""
    )
    out_headers = {k: v for k, v in headers.items()
                   if k.lower() in ("content-type",)}
    return Response(content=data, status_code=status, headers=out_headers)


@router.get("/{path:path}")
async def xm_get(request: Request, path: str):
    return await _forward(request, path)


@router.post("/{path:path}")
async def xm_post(request: Request, path: str):
    return await _forward(request, path)
