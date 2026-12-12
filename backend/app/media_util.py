"""媒体辅助逻辑：路径解析、抽帧、扫描、封面。

从 main.py 抽出，只依赖 state / db / media_match，不依赖 FastAPI 路由。
"""
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path
from typing import Optional

from fastapi import HTTPException

from . import db, media_match
from . import state

def _demo_task(task) -> bool:
    """演示任务（meta.demo=true）：只展示，不可完成。"""
    try:
        return bool(json.loads(task["meta"] or "{}").get("demo"))
    except (ValueError, TypeError, KeyError):
        return False



def _match_video_task(conn, task):
    """音频/无封面任务：按同标题 → 同集数，找一个视频任务（用于封面抽帧）。

    纯匹配逻辑在 media_match（可无 Web 依赖单测），这里只负责取数。
    """
    try:
        rows = db.get_tasks(conn, task["profile_id"])
    except Exception:
        return None
    return media_match.match_video_task(rows, task)



def _local_video_for_title(title: str):
    """从标题里的 S01E02 / E02 找本地同集视频文件（只在视频子目录里找，不扫 books）。"""
    key = (title or "").strip()
    if key in state._local_video_cache:
        return state._local_video_cache[key]
    found = None
    m = re.search(r"[Ss](\d{1,2})[Ee][Pp]?[-\s.]?(\d{1,3})", key)
    if not m:
        m = re.search(r"(?:^|[^A-Za-z0-9])[Ee][Pp]?[-\s.]?(\d{1,3})", key)
        needle = f"E{int(m.group(1)):02d}" if m else None
    else:
        needle = f"S{int(m.group(1)):02d}E{int(m.group(2)):02d}"
    if needle:
        exts = (".mp4", ".mkv", ".avi", ".mov", ".m4v")
        dirs = []
        for root in state.VIDEO_ROOTS:
            if not root.exists():
                continue
            dirs.append(root)
            try:
                dirs += [d for d in root.iterdir()
                         if d.is_dir() and d.name.lower() in (
                             "cartoon", "movie", "videos", "video", "1.0 video",
                             "audio", "2.0 audio", "books", "3.0 book",
                             "视频", "电影", "电视剧")]
            except OSError:
                pass
        for d in dirs:
            try:
                for p in d.rglob("*"):
                    if p.is_file() and p.suffix.lower() in exts and needle.lower() in p.name.lower():
                        found = p
                        break
            except OSError:
                continue
            if found:
                break
    state._local_video_cache[key] = found
    return found



def _local_video_for_task(task_id: int):
    """按 task_id 取标题并校验文件仍在允许的视频根目录内。"""
    if not state.VIDEO_LOCAL_FALLBACK:
        return None
    conn = db.connect()
    task = db.get_task(conn, task_id)
    conn.close()
    if not task:
        return None
    # PATCH-VIDEO-PATH：优先用任务里登记的显式路径（兼容 Little Fox 001_Series_Title 命名）
    try:
        _meta = json.loads(task["meta"] or "{}")
    except (ValueError, TypeError):
        _meta = {}
    for _cand in (_meta.get("episode_path"), _meta.get("video_path"), task["resource_ref"]):
        if not _cand or "://" in str(_cand):
            continue
        _p = state._local_path(_cand)
        try:
            if _p.is_file() and any(state._under(_p, _r) for _r in state.VIDEO_ROOTS):
                return _p
        except (OSError, ValueError):
            continue
    f = _local_video_for_title(task["title"])
    if not f or not any(state._under(f, r) for r in state.VIDEO_ROOTS):
        return None
    return f if f.is_file() else None



def _frame_thumb(task_id: int):
    """抽视频第 THUMB_AT_SEC 秒附近的一帧当缩略图，结果落盘缓存（data/thumbs/{task_id}.jpg）。
    文件名带时间点，改 THUMB_AT_SEC 后旧缓存自动失效。"""
    out = state.THUMB_DIR / f"task{task_id}_t{state.THUMB_AT_SEC}_s960.jpg"
    if out.is_file():
        return out
    src = _local_video_for_task(task_id)
    if not src:
        return None
    state.THUMB_DIR.mkdir(parents=True, exist_ok=True)
    tmp = out.with_suffix(".tmp.jpg")
    try:
        subprocess.run(
            ["ffmpeg", "-y", "-loglevel", "error", "-ss", str(state.THUMB_AT_SEC), "-i", str(src),
             "-frames:v", "1", "-vf", "scale=960:-2", "-q:v", "3", str(tmp)],
            check=True, timeout=40, capture_output=True,
        )
        tmp.rename(out)
        return out
    except Exception:
        try:
            tmp.unlink(missing_ok=True)
        except OSError:
            pass
        return None



def _movie_roots():
    """课外视频根目录：由 EXTRA_VIDEO_ROOTS 显式配置（去重、只保留存在的）。"""
    out = []
    for cand in state.EXTRA_VIDEO_ROOTS:
        if cand.is_dir():
            r = cand.resolve()
            if r not in out:
                out.append(r)
    return out



def _movie_root_dirs():
    """[(库名, 根目录)]：库名取配置根目录名（如 1.0 Video / 4.0 Movie），用于多库浏览。"""
    seen = set()
    out = []
    for root in _movie_roots():
        name = root.name
        if name in seen:
            continue
        seen.add(name)
        out.append((name, root))
    return out



def _movie_safe_dir(prefix: str) -> Path:
    """把 prefix 还原为绝对路径，拒绝越界。

    prefix 格式：``库名[/相对路径...]``（库名=EXTRA_VIDEO_ROOTS 的根目录名）。
    兼容旧格式：首段不是库名时，相对每个库找同名目录（单库部署的既有 prefix）。
    """
    roots = _movie_roots()
    if not roots:
        raise HTTPException(status_code=404, detail="没有找到 video 目录")
    parts = [x for x in (prefix or "").strip().strip("/").split("/")
             if x not in ("", ".", "..")]
    if not parts:
        return roots[0]
    for name, root in _movie_root_dirs():
        if name == parts[0]:
            d = root.joinpath(*parts[1:])
            if d.is_dir() and (d == root or any(state._under(d, r) for r in roots)):
                return d
            raise HTTPException(status_code=404, detail="文件夹不存在")
    clean = "/".join(parts)
    for root in roots:
        d = root / clean
        if d.is_dir() and (d == root or any(state._under(d, r) for r in roots)):
            return d
    raise HTTPException(status_code=404, detail="文件夹不存在")



def _scan_movie_dirs(refresh: int = 0):
    """扫描所有课外视频库下含视频的文件夹（缓存 5 分钟）。

    prefix 统一带库名首段（``库名/相对路径``），避免 1.0 Video 与 4.0 Movie
    下的同名剧集目录互相覆盖；sample 为绝对路径，供流/封面使用。
    """
    import time
    now = time.time()
    if not refresh and state._MOVIE_CACHE["dirs"] and now - state._MOVIE_CACHE["ts"] < state._MOVIE_CACHE_TTL:
        return state._MOVIE_CACHE["dirs"]
    dirs = []
    seen = set()
    for name, root in _movie_root_dirs():
        for dirpath, _, filenames in os.walk(root):
            vids = sorted(f for f in filenames if Path(f).suffix.lower() in state._MOVIE_EXTS)
            if not vids:
                continue
            d = Path(dirpath)
            try:
                rel = str(d.relative_to(root)).replace("\\", "/")
            except ValueError:
                continue
            key = str(d.resolve()).lower()
            if key in seen:
                continue
            seen.add(key)
            segs = [s for s in rel.split("/") if s]
            # 显示名：剧名（第一层）· 末层；库名首段已单独存在，不再重复显示
            if len(segs) == 1:
                display = segs[0]
            else:
                display = " · ".join(dict.fromkeys(segs))
            dirs.append({
                "name": d.name,
                "display": display,
                "prefix": f"{name}/{rel}" if rel else name,
                "library": name,
                "count": len(vids),
                "sample": str(d / vids[0]),
            })
    dirs.sort(key=lambda x: x["display"].lower())
    state._MOVIE_CACHE.update({"ts": now, "dirs": dirs})
    return dirs



def _movie_cover_image(d: Path, sample: str, descend: int = 0):
    """封面规则：本目录图片（poster/cover 优先）→ 子目录图片（descend 层）→ 代表视频抽帧。

    descend=0 保持旧行为（只看本目录）；目录逐级浏览传 1，按用户约定
    「封面用文件夹内的封面，没有就往下一层文件夹找」。
    """
    def _images_in(folder: Path):
        try:
            imgs = [p for p in folder.iterdir()
                    if p.is_file() and p.suffix.lower() in state._MOVIE_IMG_EXTS]
        except OSError:
            return []
        imgs.sort(key=lambda p: (
            0 if any(h in p.stem.lower() for h in state._COVER_HINTS) else 1,
            p.name.lower(),
        ))
        return imgs

    def _read_image(p: Path):
        try:
            data = p.read_bytes()
        except OSError:
            return None, None
        ctype = "image/jpeg"
        if data[:8] == b"\x89PNG\r\n\x1a\n":
            ctype = "image/png"
        elif data[:4] == b"RIFF" and data[8:12] == b"WEBP":
            ctype = "image/webp"
        return data, ctype

    for p in _images_in(d):
        data, ctype = _read_image(p)
        if data:
            return data, ctype

    if descend > 0:
        try:
            subs = sorted((p for p in d.iterdir() if p.is_dir()), key=lambda p: p.name.lower())
        except OSError:
            subs = []
        for sub in subs:
            for p in _images_in(sub):
                data, ctype = _read_image(p)
                if data:
                    return data, ctype
    src = Path(sample)
    if not src.is_file():
        return None, None
    key = hashlib.sha1((str(src) + "|m" + str(state.THUMB_AT_SEC)).encode("utf-8")).hexdigest()
    out = state._MOVIE_COVER_DIR / (key + ".jpg")
    if out.is_file():
        return out.read_bytes(), "image/jpeg"
    state._MOVIE_COVER_DIR.mkdir(parents=True, exist_ok=True)
    tmp = out.with_suffix(".tmp.jpg")
    for sec in (state.THUMB_AT_SEC, 1):
        try:
            subprocess.run(
                ["ffmpeg", "-y", "-loglevel", "error", "-ss", str(sec), "-i", str(src),
                 "-frames:v", "1", "-vf", "scale=960:-2", "-q:v", "3", str(tmp)],
                check=True, timeout=60, capture_output=True,
            )
            tmp.rename(out)
            return out.read_bytes(), "image/jpeg"
        except Exception:
            continue
    try:
        tmp.unlink(missing_ok=True)
    except OSError:
        pass
    return None, None


def _movie_browse(prefix: str, q: str = "", limit: int = 120, offset: int = 0, refresh: int = 0):
    """按库 → 文件夹层级列出当前目录的直属子目录与视频文件。

    prefix 为空时列出全部视频库（1.0 Video / 4.0 Movie …）；
    进入库后 prefix 形如 ``库名/子目录/…``。items 混排：文件夹在前、
    视频文件在后，均按名称排序；文件夹带 prefix（继续下钻 / 取封面）、
    count（子树视频数）、sample（子树代表视频）。
    """
    limit = max(1, min(limit, 400))
    offset = max(0, offset)
    needle = q.strip().lower()
    base = "" if not prefix or prefix == "." else prefix.strip("/")

    # 复用全量缓存推导子树视频数，避免每层重复 os.walk。
    try:
        all_dirs = _scan_movie_dirs(refresh)
    except Exception:
        all_dirs = []
    subtree_count: dict[str, int] = {}
    subtree_sample: dict[str, str] = {}
    for entry in all_dirs:
        parts = [p for p in entry["prefix"].split("/") if p]
        for i in range(1, len(parts) + 1):
            key = "/".join(parts[:i])
            subtree_count[key] = subtree_count.get(key, 0) + int(entry["count"])
            subtree_sample.setdefault(key, entry["sample"])

    if not base:
        # 根层：列出所有有视频的库
        dirs = []
        for name, root in _movie_root_dirs():
            cnt = subtree_count.get(name, 0)
            if cnt <= 0:
                continue
            if needle and needle not in name.lower():
                continue
            dirs.append({
                "kind": "library", "name": name, "display": name, "prefix": name,
                "count": cnt, "sample": subtree_sample.get(name, ""),
            })
        dirs.sort(key=lambda x: x["display"].lower())
        return {
            "items": dirs[offset:offset + limit], "matched": len(dirs),
            "limit": limit, "offset": offset, "prefix": "",
            "parent": "", "root": True,
        }

    d = _movie_safe_dir(base)
    dirs, files = [], []
    try:
        children = sorted(d.iterdir(), key=lambda p: p.name.lower())
    except OSError:
        children = []
    for child in children:
        if child.name.startswith("."):
            continue
        if child.is_dir():
            rel = f"{base}/{child.name}"
            cnt = subtree_count.get(rel, 0)
            # 只展示含视频的文件夹（跳过隐藏目录与空目录），与既有 folders 口径一致
            if cnt <= 0:
                continue
            if needle and needle not in child.name.lower() and needle not in rel.lower():
                continue
            dirs.append({
                "kind": "folder", "name": child.name, "display": child.name, "prefix": rel,
                "count": cnt, "sample": subtree_sample.get(rel, ""),
            })
        elif child.is_file() and child.suffix.lower() in state._MOVIE_EXTS:
            if needle and needle not in child.name.lower():
                continue
            try:
                st = child.stat()
            except OSError:
                continue
            files.append({
                "kind": "video", "name": child.name, "path": str(child),
                "size": st.st_size, "mtime": st.st_mtime,
            })
    items = dirs + files
    return {
        "items": items[offset:offset + limit], "matched": len(items),
        "limit": limit, "offset": offset, "prefix": base,
        "parent": base.rsplit("/", 1)[0] if "/" in base else "",
    }


def _representative_pdf(dir_path: Path, depth: int = 0) -> Optional[dict]:
    """取文件夹的代表 PDF：优先直属的书，没有则按名称顺序深入子文件夹找。"""
    if depth > 6:
        return None
    try:
        entries = sorted(dir_path.iterdir(), key=lambda x: x.name.lower())
    except OSError:
        return None
    for f in entries:  # 直属 PDF
        if f.is_file() and f.suffix.lower() == ".pdf":
            return {"path": str(f), "name": f.name}
    for sub in entries:  # 深入子文件夹
        if sub.is_dir():
            hit = _representative_pdf(sub, depth + 1)
            if hit:
                return hit
    return None



def _prefix_dir(prefix: str) -> Optional[Path]:
    """把相对 prefix 解析到允许目录内的真实子目录，不合法返回 None。"""
    prefix = (prefix or "").strip().strip("/")
    if not prefix or ".." in prefix.split("/"):
        return None
    for root in state.ALLOWED_DOC_ROOTS:
        base = root.resolve()
        if not base.is_dir():
            continue
        p = (base / prefix).resolve()
        if p == base or base in p.parents:
            if p.is_dir():
                return p
    return None



def _doc_file_or_404(path_str: str) -> Path:
    f = state.safe_doc_path(path_str)
    return f

