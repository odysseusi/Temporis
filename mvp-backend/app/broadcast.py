"""小爱音箱晨间播报：每天定时朗读今日学习任务。

设置存于 app_settings：
  broadcast_enabled   "1"/"0"
  broadcast_time      "HH:MM"
  broadcast_profile   档案 id
  broadcast_speaker   device_id（空 = Songloft 默认音箱）
  broadcast_volume    0-100
  broadcast_last_date 最后一次成功播报的日期（防止重复）
"""
import threading
import time
import traceback
from datetime import date, datetime

from . import db, scheduler, songloft

KIND_LABEL = {"video": "视频", "audio": "音频", "document": "绘本"}
RETRY_WINDOW_MIN = 10  # 目标时间过后仍重试的分钟数（音箱离线时补报）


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


def compose_text(profile_id: str) -> str:
    plan = scheduler.build_today(profile_id, date.today())
    items = plan.get("items") or []
    reviews = [i for i in items if i["type"] == "review" and i.get("status") != "done"]
    tasks = [i for i in items if i["type"] == "task" and i.get("status") != "done"]
    now = date.today()
    if not reviews and not tasks:
        return f"早上好！今天是{now.month}月{now.day}日，今天没有安排学习任务，好好休息吧。"
    parts = [f"早上好！今天是{now.month}月{now.day}日。"]
    if tasks:
        seg = "，".join(f"{KIND_LABEL.get(t['kind'], '')}{_clean(t['title'])}" for t in tasks[:6])
        parts.append(f"今天要学习{len(tasks)}项：{seg}。")
    if reviews:
        seg = "，".join(f"{KIND_LABEL.get(r['kind'], '')}{_clean(r['title'])}" for r in reviews[:6])
        parts.append(f"还有{len(reviews)}项要复习：{seg}。")
    parts.append("准备好了就打开 Temporis 开始吧！")
    return "".join(parts)


def speak(text: str, volume: int, device_id: str = "") -> dict:
    result = songloft.tts(text, volume, device_id=device_id or None)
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
