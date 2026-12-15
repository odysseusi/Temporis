"""服务端绘本页图 / 封面渲染（PyMuPDF）。

前端与原生端共用的两条只读链路（由 main.py 挂载端点）：
- ``GET /api/books/page?path=&n=&w=``  绘本第 n 页 JPG（n 从 1 开始），
  响应头 ``X-Total-Pages`` 带总页数，供阅读器上报 total_pages。
- ``GET /api/books/cover?path=&w=``    智能封面：扫描前 COVER_SCAN_PAGES 页，
  按色块指数（内容覆盖率×0.55 + 色彩丰富度×0.45）挑第一张 ≥ 阈值的页，
  都不达标则取指数最高的一页；白封面绘本自动翻到第 2/3 页。

缓存落盘 ``data/pages`` 与 ``data/covers``，键含文件大小与 mtime，书更新后自动失效；
写入均为 tmp + rename 原子改名，防并发损坏。渲染按文件加锁，避免同书并发重复渲染。
"""
import hashlib
import json
import os
import threading
from pathlib import Path

import fitz  # PyMuPDF

PAGE_CACHE_DIR = Path(os.environ.get("PAGE_CACHE_DIR", "/app/data/pages"))
COVER_CACHE_DIR = Path(os.environ.get("COVER_CACHE_DIR", "/app/data/covers"))
COVER_SCAN_PAGES = int(os.environ.get("COVER_SCAN_PAGES", "3"))
# 色块指数达标阈值：低于它继续翻下一页（与前端 cover.js 的 0.35 口径一致）
COVER_COLOR_INDEX_MIN = float(os.environ.get("COVER_COLOR_INDEX_MIN", "0.35"))
JPG_QUALITY = int(os.environ.get("PAGE_JPG_QUALITY", "82"))

_locks: dict = {}
_locks_guard = threading.Lock()
_totals: dict = {}  # cache_key -> total pages
# P9：缓存总量上限，超过即整体淘汰（简单 LRU 近似），避免长期运行内存无限增长
_CACHE_MAX = 512


class RenderError(Exception):
    """PDF 无法渲染（打不开/加密/无页面/页码超界）。"""


def _lock_for(key: str) -> threading.Lock:
    with _locks_guard:
        if len(_locks) >= _CACHE_MAX:
            _locks.clear()
        return _locks.setdefault(key, threading.Lock())


def _stat_key(pdf: Path) -> str:
    st = pdf.stat()
    return hashlib.sha1(
        f"{pdf}|{st.st_size}|{st.st_mtime_ns}".encode("utf-8")
    ).hexdigest()


def _atomic_write(out: Path, data: bytes) -> None:
    out.parent.mkdir(parents=True, exist_ok=True)
    tmp = out.with_suffix(".tmp.jpg")
    tmp.write_bytes(data)
    tmp.replace(out)


def _open_doc(pdf: Path):
    try:
        doc = fitz.open(str(pdf))
    except Exception as exc:  # noqa: BLE001
        raise RenderError(f"PDF 打不开: {exc}") from exc
    try:
        if doc.needs_pass:
            raise RenderError("PDF 已加密")
        if doc.page_count <= 0:
            raise RenderError("PDF 没有页面")
    except RenderError:
        doc.close()
        raise
    return doc


def _color_index(pix: "fitz.Pixmap") -> float:
    """色块指数 = 内容覆盖率×0.55 + 色彩丰富度×0.45（采样网格约 48×48）。"""
    w, h = pix.width, pix.height
    if pix.n > 3:  # 带 alpha 的图转纯 RGB 再统计
        pix = fitz.Pixmap(fitz.csRGB, pix)
    data = pix.samples
    stride = pix.stride
    nc = pix.n
    step_x = max(1, w // 48)
    step_y = max(1, h // 48)
    total = 0
    content = 0
    color_sum = 0
    for y in range(0, h, step_y):
        row = y * stride
        for x in range(0, w, step_x):
            off = row + x * nc
            r = data[off]
            g = data[off + 1]
            b = data[off + 2]
            total += 1
            if 0.299 * r + 0.587 * g + 0.114 * b < 242:
                content += 1
            color_sum += max(r, g, b) - min(r, g, b)
    if not total:
        return 0.0
    coverage = content / total
    colorfulness = min(1.0, (color_sum / total) / 90.0)
    return 0.55 * coverage + 0.45 * colorfulness


def _page_jpg(doc, page_index0: int, width: int) -> bytes:
    page = doc[page_index0]
    rect = page.rect
    scale = max(0.05, width / max(1.0, rect.width))
    pix = page.get_pixmap(matrix=fitz.Matrix(scale, scale), alpha=False)
    return pix.tobytes("jpg", jpg_quality=JPG_QUALITY)


def total_pages(pdf: Path) -> int:
    """总页数（带内存缓存）。"""
    try:
        key = _stat_key(pdf)
    except OSError as exc:
        raise RenderError(f"文件不可读: {exc}") from exc
    cached = _totals.get(key)
    if cached:
        return cached
    doc = _open_doc(pdf)
    try:
        n = doc.page_count
    finally:
        doc.close()
    if len(_totals) >= _CACHE_MAX:
        _totals.clear()
    _totals[key] = n
    return n


def render_page(pdf: Path, page_no: int, width: int = 960):
    """渲染第 page_no（1-based）页为 JPEG。返回 (jpg_bytes, total_pages)。"""
    width = max(160, min(1920, width))
    if page_no < 1:
        page_no = 1
    key = _stat_key(pdf) + f"_p{page_no}_w{width}"
    out = PAGE_CACHE_DIR / (key + ".jpg")
    lock = _lock_for(key)
    with lock:
        if out.is_file():
            return out.read_bytes(), total_pages(pdf)
        doc = _open_doc(pdf)
        try:
            total = doc.page_count
            if page_no > total:
                raise RenderError(f"页码超界: {page_no}/{total}")
            data = _page_jpg(doc, page_no - 1, width)
        finally:
            doc.close()
        _atomic_write(out, data)
    return data, total


def render_cover(pdf: Path, width: int = 480):
    """智能封面。返回 (jpg_bytes, chosen_page_1based, total_pages)。"""
    width = max(160, min(1920, width))
    key = _stat_key(pdf) + f"_c_w{width}"
    out = COVER_CACHE_DIR / (key + ".jpg")
    meta_out = COVER_CACHE_DIR / (key + ".json")
    lock = _lock_for(key)
    with lock:
        if out.is_file() and meta_out.is_file():
            try:
                meta = json.loads(meta_out.read_text("utf-8"))
                return out.read_bytes(), int(meta["page"]), int(meta["total"])
            except (ValueError, KeyError, OSError):
                pass  # 缓存损坏则重渲染
        doc = _open_doc(pdf)
        try:
            total = doc.page_count
            scan = min(max(1, COVER_SCAN_PAGES), total)
            chosen = 0
            best_i = 0
            best_idx = -1.0
            # 扫描用小图（宽约 96px）算色块指数，达标即提前停
            small_w = 96.0
            for i in range(scan):
                page = doc[i]
                scale = max(0.02, small_w / max(1.0, page.rect.width))
                pix = page.get_pixmap(matrix=fitz.Matrix(scale, scale), alpha=False)
                idx = _color_index(pix)
                if idx > best_idx:
                    best_idx = idx
                    best_i = i
                if idx >= COVER_COLOR_INDEX_MIN:
                    chosen = i
                    break
            else:
                chosen = best_i
            data = _page_jpg(doc, chosen, width)
            meta = {"page": chosen + 1, "total": total}
        finally:
            doc.close()
        _atomic_write(out, data)
        _atomic_write(meta_out, json.dumps(meta).encode("utf-8"))
    return data, meta["page"], meta["total"]
