import base64
import hashlib
import json
import mimetypes
import re
import urllib.parse
from datetime import date
from pathlib import Path
from typing import Optional

from fastapi import APIRouter, HTTPException, Query, Request
from fastapi.responses import Response, StreamingResponse

from .. import db, scheduler, pageimg, streaming
from .. import state
from ..models import DocumentProgressIn, FolderCoverIn
from ..media_util import (
    _demo_task, _frame_thumb, _match_video_task, _movie_cover_image,
    _movie_browse, _movie_roots, _movie_safe_dir, _scan_movie_dirs,
    _representative_pdf, _prefix_dir, _doc_file_or_404,
)

router = APIRouter()

@router.get("/api/video/browse")
def video_browse(
    prefix: str = "", q: str = "", limit: int = 120, offset: int = 0, refresh: int = 0,
):
    """按文件夹层级浏览课外视频：列当前目录的直属子目录与视频文件。"""
    return _movie_browse(prefix, q, limit, offset, refresh)


@router.get("/api/video/folders")
def video_folders(q: str = "", limit: int = 60, offset: int = 0, refresh: int = 0):
    """课外视频文件夹：video 下所有含视频的文件夹，TV 首页卡片网格。"""
    limit = max(1, min(limit, 200))
    offset = max(0, offset)
    dirs = _scan_movie_dirs(refresh)
    needle = q.strip().lower()
    if needle:
        dirs = [d for d in dirs if needle in d["display"].lower() or needle in d["prefix"].lower()]
    slice_ = dirs[offset:offset + limit]
    return {
        "items": [{k: d[k] for k in ("name", "display", "prefix", "count", "sample")} for d in slice_],
        "matched": len(dirs), "limit": limit, "offset": offset,
    }



@router.get("/api/video/files")
def video_files(prefix: str = "", limit: int = 120, offset: int = 0):
    """进入文件夹后列出直属视频文件。"""
    d = _movie_safe_dir(prefix)
    limit = max(1, min(limit, 400))
    offset = max(0, offset)
    files = []
    for f in d.iterdir():
        if f.is_file() and f.suffix.lower() in state._MOVIE_EXTS:
            try:
                st = f.stat()
            except OSError:
                continue
            files.append({"path": str(f), "name": f.name, "size": st.st_size, "mtime": st.st_mtime})
    files.sort(key=lambda x: x["name"].lower())
    return {"items": files[offset:offset + limit], "matched": len(files),
            "limit": limit, "offset": offset}



@router.get("/api/video/cover")
def video_cover(prefix: str = "", descend: int = 1):
    """文件夹封面：本目录图片 → 下一层子目录图片 → 代表视频抽帧。

    库根目录（如 4.0 Movie）本身没有直属视频，回退到扫描缓存里的子树
    代表视频，避免这类"只有子目录"的层取不到封面。
    """
    d = _movie_safe_dir(prefix)
    sample = ""
    for f in sorted(d.iterdir(), key=lambda x: x.name.lower()):
        if f.is_file() and f.suffix.lower() in state._MOVIE_EXTS:
            sample = str(f)
            break
    if not sample:
        base = prefix.strip().strip("/")
        for entry in _scan_movie_dirs():
            if entry["prefix"] == base or entry["prefix"].startswith(base + "/"):
                sample = entry["sample"]
                break
    data, ctype = _movie_cover_image(d, sample, descend=max(0, min(descend, 1)))
    if not data:
        raise HTTPException(status_code=404, detail="没有可用封面")
    return Response(content=data, media_type=ctype,
                    headers={"Cache-Control": "public, max-age=86400"})



@router.get("/api/video/stream")
def video_stream(request: Request, path: str = Query(...)):
    """课外视频 Range 流：只允许 video 目录内的视频文件。"""
    p = state._local_path(urllib.parse.unquote(path)).resolve()
    roots = _movie_roots()
    if not any(p == r or r in p.parents for r in roots):
        raise HTTPException(status_code=403, detail="视频路径不在 video 目录内")
    if not p.is_file() or p.suffix.lower() not in state._MOVIE_EXTS:
        raise HTTPException(status_code=404, detail="视频文件不存在")
    size = p.stat().st_size
    start, end, status_code = streaming.parse_range(request.headers.get("range"), size)

    def chunks():
        with open(p, "rb") as fh:
            fh.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = fh.read(min(1024 * 1024, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
                yield chunk

    headers = {"Accept-Ranges": "bytes", "Content-Length": str(end - start + 1)}
    if status_code == 206:
        headers["Content-Range"] = f"bytes {start}-{end}/{size}"
    return StreamingResponse(
        chunks(), status_code=status_code, headers=headers, media_type="video/mp4",
    )



@router.get("/api/thumb/{task_id}")
def task_thumb(task_id: int):
    """任务封面：视频用 ffmpeg 抽真实画面帧（音频匹配同集视频）；绘本由前端渲染首页。"""
    conn = db.connect()
    task = db.get_task(conn, task_id)
    if not task:
        conn.close()
        raise HTTPException(status_code=404, detail="任务不存在")

    thumb_task_id = task_id
    if task["kind"] == "document":
        conn.close()
        raise HTTPException(status_code=404, detail="没有可用封面")
    if task["kind"] == "audio":
        matched = _match_video_task(conn, task)
        conn.close()
        if not matched:
            raise HTTPException(status_code=404, detail="没有可用封面")
        thumb_task_id = matched["id"]
    else:
        conn.close()

    frame = _frame_thumb(thumb_task_id)
    if frame:
        return Response(
            content=frame.read_bytes(), media_type="image/jpeg",
            headers={"Cache-Control": "public, max-age=86400"},
        )
    raise HTTPException(status_code=404, detail="封面获取失败")



@router.get("/api/audio/library")
def audio_library(
    q: str = "", limit: int = 120, offset: int = 0, refresh: int = 0,
    prefix: str = "", direct: int = 0,
):
    """列出可推送到音箱的本地音频文件，供手机端手动追加到播放队列。

    prefix 为相对允许根目录的子目录；direct=1 只列当前目录直属的音频，
    否则递归整个子树（原行为）。q 有关键词时仍为全库搜索。
    """
    import time
    now = time.time()
    if refresh or not state._AUDIO_LIB_CACHE["items"] or now - state._AUDIO_LIB_CACHE["ts"] > state._AUDIO_LIB_TTL:
        found = []
        for root in state.ALLOWED_AUDIO_ROOTS:
            if not root.is_dir():
                continue
            try:
                for p in root.rglob("*"):
                    if p.is_file() and p.suffix.lower() in state._AUDIO_EXTS:
                        try:
                            st = p.stat()
                        except OSError:
                            continue
                        found.append({
                            "path": str(p), "name": p.name,
                            "size": st.st_size, "mtime": int(st.st_mtime),
                        })
            except OSError:
                continue
        found.sort(key=lambda x: x["path"])
        state._AUDIO_LIB_CACHE.update(ts=now, items=found)
    items = state._AUDIO_LIB_CACHE["items"]
    needle = q.strip().lower()
    if needle:
        items = [x for x in items if needle in x["name"].lower() or needle in x["path"].lower()]
    want_dir = direct == 1 or bool(prefix.strip())
    if want_dir:
        base_prefix = prefix.strip().strip("/")
        scoped = []
        for x in items:
            rel = state.audio_rel_path(Path(x["path"]))
            if rel is None:
                continue
            if base_prefix:
                if not rel.startswith(base_prefix + "/"):
                    continue
                tail = rel[len(base_prefix) + 1:]
            else:
                tail = rel
            if direct == 1 and "/" in tail:
                continue
            scoped.append(x)
        items = scoped
    limit = max(1, min(limit, 400))
    offset = max(0, offset)
    return {"items": items[offset:offset + limit], "matched": len(items), "limit": limit, "offset": offset}



@router.get("/api/audio/folders")
def audio_folders(prefix: str = "", q: str = "", limit: int = 120, offset: int = 0):
    """列出 prefix 下的子文件夹 + 递归音频数量，供手机端手动添加听力时钻取浏览。"""
    import time
    limit = max(1, min(limit, 300))
    offset = max(0, offset)
    needle = q.strip().lower()
    now = time.time()
    cache_key = prefix.strip()
    cached = state._AUDIO_FOLDER_CACHE.get(cache_key)
    if cached and now - cached["ts"] < state._AUDIO_LIB_TTL and not needle:
        all_dirs = cached["dirs"]
    else:
        all_dirs = []
        for root in state.ALLOWED_AUDIO_ROOTS:
            base = root.resolve()
            if not base.is_dir():
                continue
            start = (base / prefix).resolve() if prefix else base
            if base != start and base not in start.parents:
                continue
            if not start.is_dir():
                continue
            try:
                dirs = [d for d in start.iterdir() if d.is_dir()]
            except OSError:
                continue
            for d in sorted(dirs):
                n = 0
                sub_n = 0
                try:
                    for f in d.rglob("*"):
                        if f.is_file() and f.suffix.lower() in state._AUDIO_EXTS:
                            n += 1
                    sub_n = sum(1 for x in d.iterdir() if x.is_dir())
                except OSError:
                    pass
                if n or sub_n:
                    all_dirs.append({
                        "name": d.name,
                        "prefix": str(d.relative_to(base)).replace("\\", "/"),
                        "count": n,
                        "subdirs": sub_n,
                    })
        state._AUDIO_FOLDER_CACHE[cache_key] = {"ts": now, "dirs": all_dirs}
    if needle:
        all_dirs = [d for d in all_dirs if needle in d["name"].lower()]
    return {"items": all_dirs[offset:offset + limit], "matched": len(all_dirs), "limit": limit, "offset": offset}



@router.get("/api/audio")
def audio_stream(request: Request, path: str = Query(...)):
    f = state.safe_audio_path(path)
    size = f.stat().st_size
    ctype = mimetypes.guess_type(str(f))[0] or "audio/mpeg"
    start, end = 0, size - 1
    status = 200
    headers = {
        "Accept-Ranges": "bytes",
        "Content-Type": ctype,
        "Cache-Control": "no-cache",
    }
    start, end, status = streaming.parse_range(request.headers.get("range"), size)
    if status == 206:
        headers["Content-Range"] = f"bytes {start}-{end}/{size}"
        headers["Content-Length"] = str(end - start + 1)

    def iter_file():
        with open(f, "rb") as fh:
            fh.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = fh.read(min(64 * 1024, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
                yield chunk

    return StreamingResponse(iter_file(), status_code=status, headers=headers, media_type=ctype)



def _scan_all_books():
    import time
    now = time.time()
    if state._BOOK_SCAN_CACHE["files"] and now - state._BOOK_SCAN_CACHE["ts"] < state._BOOK_SCAN_TTL:
        return state._BOOK_SCAN_CACHE["files"]
    found = []
    for root in state.ALLOWED_DOC_ROOTS:
        base = root.resolve()
        if not base.is_dir():
            continue
        try:
            for f in base.rglob("*.pdf"):
                if not f.is_file():
                    continue
                try:
                    st = f.stat()
                except OSError:
                    continue
                found.append((f, str(f), st.st_size, int(st.st_mtime)))
        except OSError:
            continue
    state._BOOK_SCAN_CACHE.update(ts=now, files=found)
    return found


def _book_entry_prefix():
    """绘本浏览入口下钻：若配置根下存在名为 PDF 的子目录，根层浏览直接进入它，
    跳过 PDF/TXT 这层包装目录，避免展示对绘本无用的 TXT 文件夹。
    仅作用于 prefix 为空的浏览请求；搜索与文件访问仍走原路径。"""
    for root in state.ALLOWED_DOC_ROOTS:
        try:
            base = root.resolve()
        except OSError:
            continue
        pdf_dir = base / "PDF"
        if pdf_dir.is_dir():
            return "PDF"
    return ""



def _book_progress_for_profile(profile_id: str):
    """按当前档案把 document_progress 映射到书架文件路径，供 TV/手机回显真实阅读进度。"""
    conn = db.connect()
    try:
        rows = conn.execute(
            "SELECT id, resource_ref, meta FROM tasks WHERE kind='document' AND profile_id=?",
            (profile_id,),
        ).fetchall()
        ref_to_task = {}
        for r in rows:
            meta = json.loads(r["meta"] or "{}")
            ref = meta.get("book_path") or r["resource_ref"]
            if not ref or str(ref).startswith("doc://"):
                continue
            candidate = state._local_path(str(ref))
            try:
                resolved = str(candidate.resolve())
            except OSError:
                resolved = str(candidate)
            for key in (
                str(ref), str(candidate), str(candidate).replace("\\", "/"),
                resolved, resolved.replace("\\", "/"),
            ):
                ref_to_task[key] = r["id"]
        pmap = db.get_document_progress_map(conn, ref_to_task.values(), profile_id)
        return ref_to_task, pmap
    finally:
        conn.close()



@router.get("/api/books")
def books_list(
    prefix: str = "", q: str = "", limit: int = 60, offset: int = 0,
    direct: int = 0, profile_id: Optional[str] = None,
):
    """列出允许目录下的 PDF。prefix 为相对根目录的子目录，q 为文件名关键词。
    direct=1 只列当前目录直属的书（文件夹浏览用），否则递归整个子树。
    profile_id 用于回显该档案的真实阅读进度（0 未开始 / 1 读到一半 / 2 已读完）。"""
    profile_id = profile_id or db.default_profile_id()
    limit = max(1, min(limit, 200))
    offset = max(0, offset)
    items = []
    matched = 0
    needle = q.strip().lower()
    ref_to_task, progress_map = _book_progress_for_profile(profile_id)

    # 确定扫描起点（相对允许根目录）
    # 绘本页取当前目录直属书（direct=1、无搜索词）时，根层自动下钻到 PDF 子目录，
    # 与 folders 入口保持一致，避免顶层多出 PDF/TXT 包装层
    browse_prefix = prefix
    if direct == 1 and not prefix.strip() and not needle:
        browse_prefix = _book_entry_prefix()
    starts = []
    for root in state.ALLOWED_DOC_ROOTS:
        base = root.resolve()
        if not base.is_dir():
            continue
        start = (base / browse_prefix).resolve() if browse_prefix else base
        if base != start and base not in start.parents:
            continue
        starts.append((base, start))

    for f, fpath, size, mtime in _scan_all_books():
        if not any(s == f or s in f.parents for _, s in starts):
            continue
        if direct == 1 and not any(s == f.parent for _, s in starts):
            continue
        if needle and needle not in f.name.lower() and needle not in fpath.lower():
            continue
        matched += 1
        if matched <= offset or len(items) >= limit:
            continue
        rel = state.doc_rel_path(f)
        progress = 0
        progress_page = 0
        progress_pages = 0
        progress_percent = 0
        task_id = None
        for key in (fpath, fpath.replace("\\", "/"), rel, f.name):
            if key in ref_to_task:
                task_id = ref_to_task[key]
                break
        if task_id and task_id in progress_map:
            rec = progress_map[task_id]
            progress_pages = int(rec.get("total_pages") or 0)
            progress_page = int(rec.get("max_page") or rec.get("page") or 0)
            effective = int(rec.get("effective_pages") or 0)
            if progress_pages > 0:
                progress_percent = min(100, round(effective * 100 / progress_pages))
                progress = 2 if effective >= progress_pages * 0.8 else (
                    1 if effective > 0 or progress_page > 1 else 0
                )
            elif progress_page > 1:
                progress = 1
        items.append({
            "path": fpath,
            "rel": rel,
            "name": f.name,
            "size": size,
            "mtime": mtime,
            "progress": progress,
            "progress_page": progress_page,
            "progress_pages": progress_pages,
            "progress_percent": progress_percent,
        })
    return {"items": items, "matched": matched, "limit": limit, "offset": offset}



@router.get("/api/books/series")
def books_series():
    """书库顶级系列（子目录）清单 + 数量，供书架分级浏览，缓存 120 秒。"""
    import time
    now = time.time()
    if state._SERIES_CACHE["data"] and now - state._SERIES_CACHE["ts"] < 120:
        return {"series": state._SERIES_CACHE["data"]}
    out = []
    counts: dict = {}
    for f, _, _, _ in _scan_all_books():
        for root in state.ALLOWED_DOC_ROOTS:
            base = root.resolve()
            if base == f or base in f.parents:
                top = f.relative_to(base).parts[0] if f != base else f.name
                counts[top] = counts.get(top, 0) + 1
                break
    for name, n in counts.items():
        out.append({"name": name, "count": n})
    out.sort(key=lambda x: -x["count"])
    state._SERIES_CACHE.update(ts=now, data=out)
    return {"series": out}



@router.get("/api/books/folders")
def books_folders(prefix: str = "", q: str = "", limit: int = 120, offset: int = 0):
    """列出 prefix 下的子文件夹 + 递归 PDF 数量，供书架文件夹钻取浏览，缓存 120 秒。"""
    import time
    limit = max(1, min(limit, 300))
    offset = max(0, offset)
    needle = q.strip().lower()
    now = time.time()
    # 根层浏览自动下钻到 PDF 子目录，跳过 PDF/TXT 包装层
    browse_prefix = prefix.strip() or _book_entry_prefix()
    cache_key = browse_prefix
    cached = state._FOLDER_CACHE.get(cache_key)
    if cached and now - cached["ts"] < 120 and not needle:
        all_dirs = cached["dirs"]
    else:
        # 从全库 PDF 缓存 + 目录结构缓存推导，避免对每个文件夹 rglob（NAS 上极慢）
        counts: dict = {}       # (base, 完整相对目录) -> 递归 PDF 数
        subdirs: dict = {}      # (base, 完整相对目录) -> 直属子目录数
        dir_names: dict = {}    # (base, 完整相对目录) -> 显示名
        all_files = _scan_all_books()
        prefix_norm = browse_prefix.strip("/")
        for root in state.ALLOWED_DOC_ROOTS:
            base = root.resolve()
            if not base.is_dir():
                continue
            start = (base / prefix_norm).resolve() if prefix_norm else base
            if base != start and base not in start.parents:
                continue
            if not start.is_dir():
                continue
            try:
                children = [d for d in start.iterdir() if d.is_dir()]
            except OSError:
                continue
            for d in children:
                key = (base, d)
                prefix_str = str(d.relative_to(base)).replace("\\", "/")
                dir_names[key] = prefix_str
                subdirs[key] = sum(1 for x in d.iterdir() if x.is_dir())
                counts[key] = 0
            # 用缓存的 PDF 清单按完整相对路径前缀累加到一级子目录
            for f, _, _, _ in all_files:
                if base == f or base not in f.parents:
                    continue
                rel = str(f.relative_to(base)).replace("\\", "/")
                if prefix_norm:
                    if not rel.startswith(prefix_norm + "/"):
                        continue
                    child = rel[len(prefix_norm) + 1:].split("/")[0]
                    k = (base, base / prefix_norm / child)
                else:
                    child = rel.split("/")[0]
                    k = (base, base / child)
                if k in counts:
                    counts[k] += 1
        all_dirs = []
        for key, pref in dir_names.items():
            n, sn = counts.get(key, 0), subdirs.get(key, 0)
            if n or sn:
                all_dirs.append({"name": key[1].name, "prefix": pref, "count": n, "subdirs": sn})
        state._FOLDER_CACHE[cache_key] = {"ts": now, "dirs": all_dirs}
    if needle:
        all_dirs = [d for d in all_dirs if needle in d["name"].lower()]
    all_dirs.sort(key=lambda x: x["name"].lower())
    slice_ = all_dirs[offset:offset + limit]
    # 每个文件夹补充：是否有自定义封面 + 代表书缩略图（优先直属 PDF，否则深入第一个有书的子文件夹）
    for d in slice_:
        d["custom"] = bool(db.get_setting("folder_cover:" + d["prefix"]))
        rep_dir = _prefix_dir(d["prefix"])
        d["sample"] = _representative_pdf(rep_dir) if rep_dir else None
    return {
        "items": slice_,
        "matched": len(all_dirs),
        "limit": limit,
        "offset": offset,
    }



@router.post("/api/books/folder-cover")
def set_folder_cover(payload: FolderCoverIn):
    """设置/移除文件夹自定义封面图。图片由前端压缩为 dataURL 上传，落盘 data/folder_covers。"""
    target = _prefix_dir(payload.prefix)
    if not target:
        raise HTTPException(status_code=400, detail="文件夹路径不在允许目录内")
    key = "folder_cover:" + payload.prefix.strip().strip("/")
    if payload.remove:
        db.set_setting(key, "")
        return {"ok": True, "removed": True}
    m = re.match(r"^data:image/(jpeg|jpg|png|webp);base64,(.+)$", payload.image or "", re.S)
    if not m:
        raise HTTPException(status_code=400, detail="图片格式不支持")
    try:
        raw = base64.b64decode(m.group(2))
    except Exception:
        raise HTTPException(status_code=400, detail="图片数据无效")
    if len(raw) > 2_000_000:
        raise HTTPException(status_code=400, detail="图片太大，请压缩后上传")
    state._FOLDER_COVER_DIR.mkdir(parents=True, exist_ok=True)
    ext = {"jpeg": ".jpg", "jpg": ".jpg", "png": ".png", "webp": ".webp"}[m.group(1)]
    fname = hashlib.sha1(key.encode("utf-8")).hexdigest() + ext
    out = state._FOLDER_COVER_DIR / fname
    tmp = out.with_suffix(".tmp")
    tmp.write_bytes(raw)
    tmp.replace(out)
    db.set_setting(key, fname)
    return {"ok": True, "file": fname}



@router.get("/api/books/folder-image")
def get_folder_image(prefix: str = Query("")):
    """取文件夹自定义封面图；未设置返回 404，前端回退到代表书封面/图标。"""
    prefix = prefix.strip().strip("/")
    fname = db.get_setting("folder_cover:" + prefix)
    if not fname:
        raise HTTPException(status_code=404, detail="未设置自定义封面")
    p = state._FOLDER_COVER_DIR / fname
    if not p.is_file():
        raise HTTPException(status_code=404, detail="封面文件丢失")
    data = p.read_bytes()
    ctype = "image/jpeg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        ctype = "image/png"
    elif data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        ctype = "image/webp"
    return Response(
        content=data, media_type=ctype,
        headers={"Cache-Control": "no-cache"},
    )



@router.get("/api/books/file")
def books_file(request: Request, path: str = Query(...)):
    """PDF Range 流，供 pdf.js 分块加载，避免整本下载。"""
    f = state.safe_doc_path(path)
    size = f.stat().st_size
    start, end = 0, size - 1
    status = 200
    headers = {
        "Accept-Ranges": "bytes",
        "Content-Type": "application/pdf",
        "Cache-Control": "public, max-age=86400",
    }
    start, end, status = streaming.parse_range(request.headers.get("range"), size)
    if status == 206:
        headers["Content-Range"] = f"bytes {start}-{end}/{size}"
        headers["Content-Length"] = str(end - start + 1)

    def iter_file():
        with open(f, "rb") as fh:
            fh.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = fh.read(min(128 * 1024, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
                yield chunk

    return StreamingResponse(iter_file(), status_code=status, headers=headers,
                             media_type="application/pdf")



@router.get("/api/books/page")
def book_page(path: str = Query(...), n: int = 1, w: int = 960):
    """绘本第 n 页 JPG（n 从 1 开始）。X-Total-Pages 返回总页数，供阅读器上报进度。"""
    f = _doc_file_or_404(path)
    try:
        data, total = pageimg.render_page(f, n, w)
    except pageimg.RenderError as e:
        raise HTTPException(status_code=404, detail=str(e))
    except OSError as e:
        raise HTTPException(status_code=404, detail=f"文件不可读: {e}")
    return Response(
        content=data, media_type="image/jpeg",
        headers={
            "Cache-Control": "public, max-age=86400",
            "X-Total-Pages": str(total),
            "X-Page": str(n),
        },
    )



@router.get("/api/books/cover")
def book_cover(
    path: str = Query(None),
    prefix: str = Query(None),
    w: int = 480,
):
    """智能封面：前 1~3 页按色块指数挑第一张达标页（白封面自动翻页）。
    传 prefix 时取该文件夹的代表书封面；传 path 时渲染指定 PDF。"""
    if prefix:
        d = _prefix_dir(prefix)
        rep = _representative_pdf(d) if d else None
        if not rep:
            raise HTTPException(status_code=404, detail="文件夹里没有绘本")
        f = Path(rep["path"])
        try:
            state.safe_doc_path(str(f))
        except HTTPException:
            raise HTTPException(status_code=404, detail="代表书不可读")
    elif path:
        f = _doc_file_or_404(path)
    else:
        raise HTTPException(status_code=400, detail="需要 path 或 prefix 参数")
    try:
        data, chosen, total = pageimg.render_cover(f, w)
    except pageimg.RenderError as e:
        raise HTTPException(status_code=404, detail=str(e))
    except OSError as e:
        raise HTTPException(status_code=404, detail=f"文件不可读: {e}")
    return Response(
        content=data, media_type="image/jpeg",
        headers={
            "Cache-Control": "public, max-age=86400",
            "X-Total-Pages": str(total),
            "X-Cover-Page": str(chosen),
        },
    )



@router.post("/api/study/progress/document")
def document_progress_report(body: DocumentProgressIn):
    """阅读进度上报。每页停留 >= DOC_MIN_PAGE_MS 才计入有效页，有效页占比达标即自动完成。

    P4：页数优先由服务端从 PDF 读取（权威），读不到时才用客户端值；
    page_ms 条目数与单页时长设上限，防止刷完成。
    """
    conn = db.connect()
    task = db.get_task(conn, body.task_id)
    if not task:
        conn.close()
        raise HTTPException(status_code=404, detail="任务不存在")

    # 服务端权威页数：从任务关联的 PDF 读取；本机无挂载时回退客户端值
    total_pages = body.total_pages
    total_cap = 2000  # 极端上限，防止超大 page_ms 字典
    try:
        meta = json.loads(task["meta"] or "{}")
        pdf_raw = meta.get("book_path") or task["resource_ref"]
        pdf = state.safe_doc_path(pdf_raw) if pdf_raw else None
        if pdf:
            server_pages = pageimg.total_pages(pdf)
            if server_pages > 0:
                total_pages = server_pages
    except Exception:
        pass  # 文件不可读/无挂载：保持客户端上报值
    total_pages = max(0, min(total_pages, total_cap))

    page_ms = {}
    for k, v in list(body.page_ms.items())[:total_cap]:
        try:
            # 单页停留上限 10 分钟，超出按上限计
            page_ms[str(int(k))] = min(max(0, int(v)), 600_000)
        except (ValueError, TypeError):
            continue
    effective = sum(1 for v in page_ms.values() if v >= state.DOC_MIN_PAGE_MS)
    read_pages = [int(k) for k in page_ms if str(k).isdigit()] + [body.page]
    max_page = max(read_pages) if read_pages else 1

    # 服务端权威日期
    today = date.today()
    study_date = body.date if abs((body.date - today).days) <= 1 else today

    db.insert_document_progress(conn, body.profile_id, body.task_id, body.page,
                                total_pages, max_page, effective, page_ms)
    ratio = effective / total_pages if total_pages else 0.0
    completed = False
    if not _demo_task(task) and total_pages and ratio >= state.DOC_MIN_RATIO and task["status"] != "done":
        scheduler.complete_task(body.task_id, study_date)
        completed = True
    conn.close()
    return {
        "ok": True,
        "completed": completed,
        "ratio": round(ratio, 3),
        "effective_pages": effective,
        "total_pages": total_pages,
        "page": body.page,
        "max_page": max_page,
        "page_ms": page_ms,
        "date_used": study_date.isoformat(),
    }



@router.get("/api/study/progress/document/task/{task_id}")
def document_progress_task(task_id: int):
    conn = db.connect()
    row = db.get_document_progress(conn, task_id)
    conn.close()
    if not row:
        return {"task_id": task_id, "page": 1, "total_pages": 0, "page_ms": {}}
    return row



def _warmup_books():
    try:
        _scan_all_books()
    except Exception:
        pass

