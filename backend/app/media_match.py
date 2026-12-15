"""媒体任务匹配（纯逻辑，不依赖 FastAPI）。

用于音频/无封面任务找同集视频任务抽封面。从 main.py 抽出，便于单测，
也是把文件系统/媒体操作逐步下沉到服务层的一小步。
"""
import re

_EPISODE_RE = re.compile(r"(?:^|[^A-Za-z0-9])[Ee][Pp]?[-\s.]?(\d{1,3})")


def episode_token(title: str):
    """从标题里提取集数记号（如 E01 / EP3）。"""
    m = _EPISODE_RE.search(title or "")
    return m.group(1) if m else None


def series_base(title: str):
    """去掉集数记号后的系列基底，用于防止不同系列的同集数误匹配。"""
    return _EPISODE_RE.sub(" ", title or "").strip().lower()


def match_video_task(rows, task):
    """按同标题 → 同集数，找一个视频任务（用于封面抽帧）。

    集数匹配时要求系列基底不冲突：两侧都有基底且不同则不匹配，
    避免不同系列的 E01 串台；单侧是纯集数（如 'E01'）时保持原行为。
    """
    videos = [t for t in rows if t.get("kind") == "video"]
    title = (task.get("title") or "").strip()
    # 1) 标题完全一致
    for t in videos:
        if (t.get("title") or "").strip() == title:
            return t
    # 2) 集数记号一致，但系列基底不能冲突
    token = episode_token(task.get("title"))
    if token:
        base = series_base(task.get("title"))
        for t in videos:
            if episode_token(t.get("title")) != token:
                continue
            other = series_base(t.get("title"))
            if base and other and base != other:
                continue
            return t
    return None
