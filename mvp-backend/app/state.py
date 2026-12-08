"""共享运行时状态：媒体路径、缓存与路径工具。

从 main.py 抽出，供 routes/* 与 media_util 共用，避免循环导入。
注意：媒体路径类变量会被 _apply_media_paths() 原地重绑，
消费者必须用 state.XXX 访问，不要 from .state import XXX 后缓存旧值。
"""
import json
import os
import secrets
import urllib.parse
from pathlib import Path
from typing import Optional

from fastapi import HTTPException

from . import db, pageimg

# 原 main.py 的初始化顺序：先建表，再按 DB 配置重算媒体路径。
# 拆分后 state 先于入口加载，必须在这里保证 app_settings 表已存在。
db.init_db()

APP_VERSION = "v0.1.0"


def _resolve_admin_token() -> str:
    """P3 默认安全：未配置 token 时不再裸奔。

    - TEMPORIS_AUTH_DISABLED=1：显式关闭鉴权（仅开发/受信任内网），返回空串；
    - 配置了 TEMPORIS_ADMIN_TOKEN：用它；
    - 都没配：生成随机 token 持久化到 data/admin_token.txt（0600），重启后保持稳定。
    """
    if os.environ.get("TEMPORIS_AUTH_DISABLED", "").strip() == "1":
        return ""
    configured = os.environ.get("TEMPORIS_ADMIN_TOKEN", "").strip()
    if configured:
        return configured
    token_file = Path(os.environ.get(
        "TEMPORIS_TOKEN_FILE", str(db.DB_PATH.parent / "admin_token.txt")))
    try:
        if token_file.exists():
            token = token_file.read_text(encoding="utf-8").strip()
            if token:
                return token
        token_file.parent.mkdir(parents=True, exist_ok=True)
        token = secrets.token_urlsafe(32)
        token_file.write_text(token, encoding="utf-8")
        try:
            token_file.chmod(0o600)
        except OSError:
            pass
        return token
    except OSError:
        # 无法写文件时不能裸奔：随机 token 只存在于本次进程，日志会打印一次
        return secrets.token_urlsafe(32)


ADMIN_TOKEN = _resolve_admin_token()


ADMIN_PUBLIC_PATHS = {
    "/api/admin/health",
    # 注册/登录/退出必须匿名可达；角色与档案隔离在各自接口和中间件里做。
    "/api/auth/register",
    "/api/auth/login",
    "/api/auth/logout",
    "/api/auth/setup-admin",
}


def check_admin_token(provided: str) -> bool:
    """常量时间比较，避免时序侧信道。"""
    return secrets.compare_digest(provided or "", ADMIN_TOKEN)


MEDIA_ROOT = os.environ.get(
    "MEDIA_ROOT", "/vol00/HGST HTS541010A9E680/kids",
).strip().rstrip("/\\")


_OLD_MEDIA_ROOTS = ("/mnt/fnos-nfs/Media/kids", "/mnt/fnos-nfs/kids")


MEDIA_PATHS_KEY = "media_paths"


_MEDIA_PATH_DEFAULTS = {
    "media_root": MEDIA_ROOT,
    "learn_video": os.environ.get(
        "VIDEO_ROOTS", f"{MEDIA_ROOT}/1.0 Video,{MEDIA_ROOT}/video,{MEDIA_ROOT}"),
    "learn_audio": os.environ.get(
        "AUDIO_ROOTS", f"{MEDIA_ROOT}/2.0 Audio,{MEDIA_ROOT}/audio,/app/media"),
    "learn_book": os.environ.get(
        "BOOK_ROOTS", f"{MEDIA_ROOT}/3.0 Book,{MEDIA_ROOT}/books,/app/media/books"),
    "extra_video": os.environ.get(
        "EXTRA_VIDEO_ROOTS", f"{MEDIA_ROOT}/1.0 Video"),
}


def _normalize_media_root(s: str) -> str:
    """把历史容器路径前缀重写为当前 MEDIA_ROOT。"""
    n = s.replace("\\", "/")
    for old in _OLD_MEDIA_ROOTS:
        if n == old:
            return MEDIA_ROOT
        if n.startswith(old + "/"):
            return MEDIA_ROOT + n[len(old):]
    return n


NAS_LOCAL_ROOT = os.environ.get("NAS_LOCAL_ROOT", "").strip().rstrip("/\\")


def _local_path(raw) -> Path:
    n = _normalize_media_root(str(raw))
    s = n
    if NAS_LOCAL_ROOT:
        # 新盘上的 1.0 Video / 2.0 Audio / 3.0 Book 就是本机 X: 的同名目录；
        # 旧逻辑名 /video /audio /books 仍映射到带编号目录，兼容历史数据。
        alias_hit = False
        for alias, local in (("/books", "/3.0 Book"), ("/video", "/1.0 Video"),
                             ("/audio", "/2.0 Audio")):
            if n == MEDIA_ROOT + alias:
                s = NAS_LOCAL_ROOT + "/kids" + local
                alias_hit = True
                break
            if n.startswith(MEDIA_ROOT + alias + "/"):
                s = NAS_LOCAL_ROOT + "/kids" + local + n[len(MEDIA_ROOT + alias):]
                alias_hit = True
                break
        if alias_hit:
            pass
        elif n == MEDIA_ROOT:
            s = NAS_LOCAL_ROOT + "/kids/"
        elif n.startswith(MEDIA_ROOT + "/"):
            s = NAS_LOCAL_ROOT + "/kids" + n[len(MEDIA_ROOT):]
        elif n == "/mnt/fnos-nfs":
            s = NAS_LOCAL_ROOT + "/"
        elif n.startswith("/mnt/fnos-nfs/"):
            s = NAS_LOCAL_ROOT + n[len("/mnt/fnos-nfs"):]
    return Path(s)


def _unique_roots(paths):
    """按 resolve 后的实际位置去重（本机映射后多条路径可能指向同一 NAS 目录）。"""
    seen = set()
    out = []
    for p in paths:
        try:
            key = str(p.resolve()).lower()
        except OSError:
            key = str(p).lower()
        if key not in seen:
            seen.add(key)
            out.append(p)
    return out


def _read_media_paths() -> dict:
    """读取生效的四类路径：数据库覆盖值优先，缺省回落到环境变量默认值。"""
    raw = dict(_MEDIA_PATH_DEFAULTS)
    try:
        saved = json.loads(db.get_setting(MEDIA_PATHS_KEY, "{}") or "{}")
        if isinstance(saved, dict):
            for k in raw:
                v = saved.get(k)
                if isinstance(v, str) and v.strip():
                    raw[k] = v.strip().rstrip("/\\")
    except (ValueError, TypeError):
        pass
    return raw


def _split_roots(value: str):
    return [p.strip() for p in value.split(",") if p.strip()]


def _clear_media_caches():
    """路径变更后清掉扫描/抽帧缓存，使新路径立即生效。"""
    for name in ("_AUDIO_LIB_CACHE", "_BOOK_SCAN_CACHE", "_SERIES_CACHE", "_MOVIE_CACHE"):
        obj = globals().get(name)
        if isinstance(obj, dict):
            obj.update(ts=0.0)
            for key in ("items", "files", "data", "dirs"):
                if key in obj:
                    obj[key] = []
    for name in ("_AUDIO_FOLDER_CACHE", "_FOLDER_CACHE", "_local_video_cache"):
        obj = globals().get(name)
        if isinstance(obj, dict):
            obj.clear()
    try:
        pageimg._totals.clear()
    except Exception:
        pass


ALLOWED_AUDIO_ROOTS = _unique_roots([
    _local_path(p) for p in [
        Path(x) for x in os.environ.get(
            "AUDIO_ROOTS", f"{MEDIA_ROOT}/2.0 Audio,{MEDIA_ROOT}/audio,/app/media",
        ).split(",") if x.strip()
    ]
])


# P7：不再硬编码局域网 IP；默认本机回环，跨机访问由 AUDIO_HOST 环境变量提供。
AUDIO_HOST = os.environ.get("AUDIO_HOST", "127.0.0.1")


AUDIO_PORT = int(os.environ.get("AUDIO_PORT", "8899"))


ALLOWED_DOC_ROOTS = _unique_roots([
    _local_path(p) for p in os.environ.get(
        "BOOK_ROOTS",
        f"{MEDIA_ROOT}/3.0 Book,{MEDIA_ROOT}/books,/app/media/books",
    ).split(",") if p.strip()
])


DOC_MIN_PAGE_MS = int(os.environ.get("DOC_MIN_PAGE_MS", "3000"))


DOC_MIN_RATIO = float(os.environ.get("DOC_MIN_RATIO", "0.8"))


def safe_doc_path(raw: str) -> Path:
    p = _local_path(urllib.parse.unquote(raw)).resolve()
    for root in ALLOWED_DOC_ROOTS:
        r = root.resolve()
        if p == r or r in p.parents:
            if not p.is_file():
                raise HTTPException(status_code=404, detail="PDF 文件不存在")
            if p.suffix.lower() != ".pdf":
                raise HTTPException(status_code=400, detail="只支持 PDF 文件")
            return p
    raise HTTPException(status_code=403, detail="PDF 路径不在允许目录内")


def doc_rel_path(p: Path) -> str:
    """把绝对路径转成相对允许根目录的路径，供前端拼 URL 用。"""
    for root in ALLOWED_DOC_ROOTS:
        r = root.resolve()
        if p == r or r in p.parents:
            return str(p.relative_to(r)).replace("\\", "/")
    return p.name


VIDEO_ROOTS = [
    _local_path(p) for p in os.environ.get(
        "VIDEO_ROOTS", f"{MEDIA_ROOT}/1.0 Video,{MEDIA_ROOT}/video,{MEDIA_ROOT}",
    ).split(",") if p.strip()
]


EXTRA_VIDEO_ROOTS = [
    _local_path(p) for p in os.environ.get(
        "EXTRA_VIDEO_ROOTS", f"{MEDIA_ROOT}/1.0 Video",
    ).split(",") if p.strip()
]


def _apply_media_paths() -> dict:
    """按当前配置（数据库覆盖优先）重算四类路径的全局 Path 列表，并清缓存。"""
    global MEDIA_ROOT, VIDEO_ROOTS, ALLOWED_AUDIO_ROOTS, ALLOWED_DOC_ROOTS, EXTRA_VIDEO_ROOTS
    cfg = _read_media_paths()
    MEDIA_ROOT = cfg["media_root"]
    VIDEO_ROOTS = [_local_path(p) for p in _split_roots(cfg["learn_video"])]
    ALLOWED_AUDIO_ROOTS = _unique_roots([_local_path(p) for p in _split_roots(cfg["learn_audio"])])
    ALLOWED_DOC_ROOTS = _unique_roots([_local_path(p) for p in _split_roots(cfg["learn_book"])])
    EXTRA_VIDEO_ROOTS = [_local_path(p) for p in _split_roots(cfg["extra_video"])]
    _clear_media_caches()
    return cfg


_apply_media_paths()

THUMB_DIR = Path(os.environ.get("THUMB_DIR", "/app/data/thumbs"))


THUMB_AT_SEC = int(os.environ.get("THUMB_AT_SEC", "45"))


VIDEO_LOCAL_FALLBACK = os.environ.get("VIDEO_LOCAL_FALLBACK", "1") != "0"


_local_video_cache: dict = {}


def _under(path: Path, root: Path) -> bool:
    try:
        return root.resolve() in path.resolve().parents
    except (OSError, ValueError):
        return False


_MOVIE_EXTS = {".mp4", ".mkv", ".avi", ".mov", ".m4v"}


_MOVIE_IMG_EXTS = {".jpg", ".jpeg", ".png", ".webp"}


_COVER_HINTS = ("poster", "cover", "folder", "thumb", "封面", "banner")


_MOVIE_CACHE = {"ts": 0.0, "dirs": []}


_MOVIE_CACHE_TTL = 300


_MOVIE_COVER_DIR = THUMB_DIR / "movie"


_AUDIO_EXTS = {".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg", ".opus", ".wma"}


_AUDIO_LIB_CACHE = {"ts": 0.0, "items": []}


_AUDIO_FOLDER_CACHE: dict = {}


_AUDIO_LIB_TTL = 300  # 5 分钟；NAS 全盘扫描很慢，不要每次请求都扫


def audio_rel_path(p: Path) -> Optional[str]:
    """把音频绝对路径转成相对允许根目录的路径；不在允许目录内返回 None。"""
    for root in ALLOWED_AUDIO_ROOTS:
        r = root.resolve()
        if p == r or r in p.parents:
            return str(p.relative_to(r)).replace("\\", "/")
    return None


def safe_audio_path(raw: str) -> Path:
    p = _local_path(raw).resolve()
    # P3：扩展名白名单，防止借音频接口下载白名单目录内的 learning.db / token 等
    if p.suffix.lower() not in _AUDIO_EXTS:
        raise HTTPException(status_code=403, detail="仅允许播放音频文件")
    for root in ALLOWED_AUDIO_ROOTS:
        r = root.resolve()
        if p == r or r in p.parents:
            if not p.is_file():
                raise HTTPException(status_code=404, detail="音频文件不存在")
            return p
    raise HTTPException(status_code=403, detail="音频路径不在允许目录内")


_BOOK_SCAN_TTL = 600


_BOOK_SCAN_CACHE = {"ts": 0.0, "files": []}


_SERIES_CACHE = {"ts": 0.0, "data": []}


_FOLDER_CACHE: dict = {}


_FOLDER_COVER_DIR = Path("/app/data/folder_covers")


# 头像：内置素材随代码进镜像（48 张 256² WebP），用户自定义头像落持久卷。
_BUILTIN_AVATAR_DIR = Path(__file__).resolve().parent / "static" / "avatars"
_AVATAR_DIR = Path(os.environ.get("TEMPORIS_AVATAR_DIR", "/app/data/avatars"))


__all__ = [
    "ADMIN_PUBLIC_PATHS",
    "ADMIN_TOKEN",
    "ALLOWED_AUDIO_ROOTS",
    "ALLOWED_DOC_ROOTS",
    "APP_VERSION",
    "AUDIO_HOST",
    "AUDIO_PORT",
    "DOC_MIN_PAGE_MS",
    "DOC_MIN_RATIO",
    "EXTRA_VIDEO_ROOTS",
    "MEDIA_PATHS_KEY",
    "MEDIA_ROOT",
    "NAS_LOCAL_ROOT",
    "THUMB_AT_SEC",
    "THUMB_DIR",
    "VIDEO_LOCAL_FALLBACK",
    "VIDEO_ROOTS",
    "_AUDIO_EXTS",
    "_AVATAR_DIR",
    "_BUILTIN_AVATAR_DIR",
    "_AUDIO_FOLDER_CACHE",
    "_AUDIO_LIB_CACHE",
    "_AUDIO_LIB_TTL",
    "_BOOK_SCAN_CACHE",
    "_BOOK_SCAN_TTL",
    "_COVER_HINTS",
    "_FOLDER_CACHE",
    "_FOLDER_COVER_DIR",
    "_MEDIA_PATH_DEFAULTS",
    "_MOVIE_CACHE",
    "_MOVIE_CACHE_TTL",
    "_MOVIE_COVER_DIR",
    "_MOVIE_EXTS",
    "_MOVIE_IMG_EXTS",
    "_OLD_MEDIA_ROOTS",
    "_SERIES_CACHE",
    "_apply_media_paths",
    "_clear_media_caches",
    "_local_path",
    "_local_video_cache",
    "_normalize_media_root",
    "_read_media_paths",
    "_split_roots",
    "_under",
    "_unique_roots",
    "audio_rel_path",
    "doc_rel_path",
    "safe_audio_path",
    "safe_doc_path",
]
