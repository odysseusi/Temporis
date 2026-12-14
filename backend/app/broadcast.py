"""小爱音箱晨间播报：每天定时朗读今日学习任务。

设置存于 app_settings：
  broadcast_enabled   "1"/"0"
  broadcast_time      "HH:MM"
  broadcast_profile   档案 id
  broadcast_speaker   device_id（空 = xiaomusic 默认音箱）
  broadcast_volume    0-100
  broadcast_template  播报文案模板（可编辑，占位符见 TEMPLATE_KEYS）
  broadcast_last_date 最后一次成功播报的日期（防止重复）
"""
import json
import re
import threading
import time
import traceback
from datetime import date, datetime

from . import db, scheduler, speaker_gateway

KIND_LABEL = {"video": "视频", "audio": "音频", "document": "绘本"}
RETRY_WINDOW_MIN = 10  # 目标时间过后仍重试的分钟数（音箱离线时补报）

# 一行一句；某个占位符没有值时整行跳过，避免念出空的主题/词。
DEFAULT_TEMPLATE = """早上好！今天是{date}。
今天学习的主题是‘{theme}’。
今天要学习的单词是{words}。
复习的单词是：{review_words}。
准备好了就打开 Temporis 开始吧！"""
TEMPLATE_KEYS = ("date", "theme", "words", "review_words", "tasks", "reviews")
_PLACEHOLDER = re.compile(r"\{(\w+)\}")


def get_settings() -> dict:
    def g(key, default):
        v = db.get_setting(key)
        return v if v else default

    try:
        volume = max(0, min(100, int(g("broadcast_volume", "40"))))
    except ValueError:
        volume = 40
    return {
        "enabled": g("broadcast_enabled", "0") == "1",
        "time": g("broadcast_time", "07:30"),
        "profile": g("broadcast_profile", "p-kids"),
        "speaker": g("broadcast_speaker", ""),
        "volume": volume,
        "template": g("broadcast_template", DEFAULT_TEMPLATE),
    }


def _clean(title: str) -> str:
    """清理标题里不适合朗读的符号与重复的类型词。"""
    t = " ".join((title or "").replace("·", " ").split())
    for word in ("绘本", "视频", "音频"):
        if t.startswith(word + " ") or t == word:
            t = t[len(word):].strip()
        if t.endswith(" " + word) or t == word:
            t = t[: len(t) - len(word)].strip()
    return t


def _dedupe(values) -> list:
    seen = set()
    out = []
    for v in values:
        v = (v or "").strip()
        if v and v not in seen:
            seen.add(v)
            out.append(v)
    return out


def _clean_words(values) -> list:
    """词串只保留可朗读的英文词：兼容短格式与字典字符串，去掉 T1/T2/复现 后缀。"""
    out = []
    for value in values or []:
        word, _ = scheduler.parse_word_token(value)
        if word:
            out.append(word)
    return _dedupe(out)


def _join_words(words: list, limit: int = 8) -> str:
    text = "、".join(words[:limit])
    return text + ("等" if len(words) > limit else "")


def _item_meta(item: dict) -> dict:
    meta = item.get("meta")
    return meta if isinstance(meta, dict) else {}


def validate_template(template: str) -> str:
    """保存前校验模板：限长、只认已知占位符；空模板恢复默认。"""
    t = (template or "").strip()
    if not t:
        return DEFAULT_TEMPLATE
    if len(t) > 800:
        raise ValueError("模板不能超过 800 字")
    unknown = set(_PLACEHOLDER.findall(t)) - set(TEMPLATE_KEYS)
    if unknown:
        raise ValueError("不支持的占位符：" + "、".join(sorted(unknown)))
    return t


def render_template(template: str, ctx: dict) -> str:
    """一行一句渲染；占位符无值的整行跳过，避免播出「今天学习的主题是」。"""
    out = []
    for raw in (template or DEFAULT_TEMPLATE).splitlines():
        line = raw.strip()
        if not line:
            continue
        keys = _PLACEHOLDER.findall(line)
        if any(not ctx.get(k) for k in keys):
            continue
        for key in keys:
            line = line.replace("{" + key + "}", str(ctx[key]))
        out.append(line)
    return "".join(out)


def compose_text(profile_id: str) -> str:
    now = date.today()
    plan = scheduler.build_today(profile_id, now)
    items = plan.get("items") or []
    reviews = [i for i in items if i["type"] == "review" and i.get("status") != "done"]
    tasks = [i for i in items if i["type"] == "task" and i.get("status") != "done"]
    if not reviews and not tasks:
        return f"早上好！今天是{now.month}月{now.day}日，今天没有安排学习任务，好好休息吧。"

    # 新结构：日级 theme/words/review_words 已在导入时下放到任务 meta。
    theme = ""
    learn_words = []
    review_words = []
    for task in tasks:
        meta = _item_meta(task)
        theme = theme or str(meta.get("theme") or "").strip()
        learn_words.extend(_clean_words(meta.get("words")))
        review_words.extend(_clean_words(meta.get("review_words")))

    # 到期复习：按 source_task_id 回查源任务，拿到那一天的单词。
    if reviews:
        conn = db.connect()
        try:
            for review in reviews:
                src = db.get_task(conn, review.get("source_task_id"))
                if not src:
                    continue
                try:
                    meta = json.loads(src.get("meta") or "{}")
                except (ValueError, TypeError):
                    meta = {}
                review_words.extend(_clean_words(meta.get("words")))
                review_words.extend(_clean_words(meta.get("review_words")))
        finally:
            conn.close()

    learn_words = _dedupe(learn_words)
    learn_set = set(learn_words)
    review_words = [w for w in _dedupe(review_words) if w not in learn_set]

    task_seg = "，".join(f"{KIND_LABEL.get(t['kind'], '')}{_clean(t['title'])}" for t in tasks[:6])
    review_seg = "，".join(f"{KIND_LABEL.get(r['kind'], '')}{_clean(r['title'])}" for r in reviews[:6])

    # 老课表没有词/主题字段时，维持原来的任务标题播报，避免升级后突然没声音。
    if not (theme or learn_words or review_words):
        parts = [f"早上好！今天是{now.month}月{now.day}日。"]
        if tasks:
            parts.append(f"今天要学习{len(tasks)}项：{task_seg}。")
        if reviews:
            parts.append(f"还有{len(reviews)}项要复习：{review_seg}。")
        parts.append("准备好了就打开 Temporis 开始吧！")
        return "".join(parts)

    ctx = {
        "date": f"{now.month}月{now.day}日",
        "theme": theme,
        "words": _join_words(learn_words),
        "review_words": _join_words(review_words),
        "tasks": task_seg,
        "reviews": review_seg,
    }
    return render_template(get_settings()["template"], ctx) or f"早上好！今天是{ctx['date']}。准备好了就打开 Temporis 开始吧！"


def speak(text: str, volume: int, device_id: str = "") -> dict:
    result = speaker_gateway.speaker().tts(text, volume, device_id=device_id or None)
    return {"ok": True, "device_id": device_id, "result": result}


def _tick():
    s = get_settings()
    if not s["enabled"]:
        return
    try:
        hh, mm = s["time"].split(":")[:2]
        target = int(hh) * 60 + int(mm)
    except ValueError:
        return
    now = datetime.now()
    cur = now.hour * 60 + now.minute
    today = now.strftime("%Y-%m-%d")
    if db.get_setting("broadcast_last_date") == today:
        return
    if cur < target or cur > target + RETRY_WINDOW_MIN:
        return
    text = compose_text(s["profile"])
    try:
        speak(text, s["volume"], s["speaker"])
        db.set_setting("broadcast_last_date", today)
        db.set_setting("broadcast_last_text", text)
        db.set_setting("broadcast_last_error", "")
    except Exception as e:  # 音箱离线等：10 分钟窗口内每轮重试
        db.set_setting("broadcast_last_error", f"{e}"[:300])


def _loop():
    while True:
        try:
            _tick()
        except Exception:
            traceback.print_exc()
        time.sleep(20)


def start():
    threading.Thread(target=_loop, daemon=True).start()
