"""路由注册（Temporis 内化裁剪版）。

只暴露本项目在用的端点：小米扫码登录、设备控制、播放、曲库、歌单、
文件上传与拉流。其余（在线音乐搜索/插件/下载任务/语音口令/WebSocket、
站点首页/版本更新/Swagger/下载日志）一律不注册，外部访问返回 404。

实现采用白名单：从原 router 的已注册路由中按函数名筛选，复用原实现逻辑
（尤其 /music/ 拉流的 ID3/转码细节），避免复制代码带来的行为漂移。
"""

from fastapi import APIRouter

from xiaomusic.api.routers import device, file, music, playlist, system

# 每个 router 保留的端点函数名（即路由处理函数名）。
_ALLOW = {
    "device": {
        "device_list", "getvolume", "getplayerstatus", "setvolume",
        "playurl", "playtts", "stop",
        # cmd/cmdstatus 保留：管理页面"自定义口令"入口已删，但接口保留兼容，
        # do_check_cmd 已改为 noop，不会执行语音口令。
        "do_cmd", "cmd_status",
    },
    "playlist": {
        "curplaylist", "playmusiclist", "playlistadd", "playlistdel",
        "playlistupdatename", "getplaylistnames", "playlistaddmusic",
        "playlistdelmusic", "playlistupdatemusic", "getplaylist",
    },
    "music": {
        "searchmusic", "playingmusic", "musiclist", "musicinfo",
        "musicinfos", "musicinfos_post", "setmusictag", "delmusic",
        "playmusic", "refreshmusictag", "refreshlist",
    },
    "system": {
        "get_qrcode", "getversion", "getsetting", "savesetting", "modifiysetting",
    },
    "file": {
        "cleantempdir", "upload_music", "music_file", "music_options", "get_picture",
    },
}

_ROUTERS = {
    "device": device.router,
    "playlist": playlist.router,
    "music": music.router,
    "system": system.router,
    "file": file.router,
}


def _filtered(name: str) -> APIRouter:
    """按白名单复制原 router 的依赖与路由，不改动原实现。"""
    src = _ROUTERS[name]
    allow = _ALLOW[name]
    out = APIRouter(dependencies=list(src.dependencies))
    for route in src.routes:
        endpoint = getattr(route, "endpoint", None)
        fn_name = getattr(endpoint, "__name__", None)
        if fn_name not in allow:
            continue
        # 逐条复制路由，保留 methods/path/response_model 等全部声明。
        out.routes.append(route)
    return out


def register_routers(app):
    """把裁剪后的路由注册到 FastAPI 应用。"""
    for name in ("system", "device", "music", "playlist", "file"):
        app.include_router(_filtered(name))
