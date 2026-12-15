"""P1：每日自动重排逾期与超量任务。

- 每天 00:05 之后对所有档案执行一次 scheduler.recalculate；
- 服务启动时补跑一次（应对夜间关机 / 容器重启）；
- 用 app_settings.recalc_last_date 记录，保证每天只跑一次、重启不重复；
- 与 broadcast.py 一样用 daemon 线程，不阻塞主服务。
"""
import threading
import time
import traceback
from datetime import date, datetime

from . import db, scheduler

RUN_HOUR = 0
RUN_MINUTE = 5
CHECK_INTERVAL_SEC = 30


def _profile_ids(conn):
    return [r["id"] for r in conn.execute("SELECT id FROM profiles").fetchall()]


def _cleanup_old_settings(today: date):
    """P9：清理 7 天前的 speaker_queue_manual:{档案}:{日期} 设置项。"""
    from datetime import timedelta
    cutoff = today - timedelta(days=7)
    conn = db.connect()
    try:
        rows = conn.execute(
            "SELECT key FROM app_settings WHERE key LIKE 'speaker_queue_manual:%'").fetchall()
        stale = []
        for r in rows:
            parts = r["key"].split(":")
            if len(parts) == 3:
                try:
                    if date.fromisoformat(parts[2]) < cutoff:
                        stale.append(r["key"])
                except ValueError:
                    stale.append(r["key"])  # 格式异常的也清掉
        for key in stale:
            conn.execute("DELETE FROM app_settings WHERE key=?", (key,))
        if stale:
            conn.commit()
        return len(stale)
    finally:
        conn.close()


def run_once(today: date = None) -> dict:
    """对所有档案执行一次重排（幂等：同一天再次调用直接跳过）。

    返回 {"ran": bool, "profiles": n, "date": ...}
    """
    today = today or date.today()
    conn = db.connect()
    try:
        last = db.get_setting("recalc_last_date", "")
        if last == today.isoformat():
            return {"ran": False, "profiles": 0, "date": today.isoformat(), "reason": "今天已重排"}
        profiles = _profile_ids(conn)
        conn.close()
        conn = None
        results = []
        for pid in profiles:
            try:
                results.append(scheduler.recalculate(pid, today))
            except Exception as e:  # 单档案失败不影响其它档案
                results.append({"profile_id": pid, "error": str(e)[:200]})
        db.set_setting("recalc_last_date", today.isoformat())
        cleaned = _cleanup_old_settings(today)
        return {"ran": True, "profiles": len(profiles), "date": today.isoformat(),
                "settings_cleaned": cleaned,
                "results": results}
    finally:
        if conn is not None:
            conn.close()


def _tick():
    now = datetime.now()
    today = now.date()
    last = db.get_setting("recalc_last_date", "")
    # 启动补跑：只要今天没跑过就执行（不严格限定 00:05，因为可能凌晨后才开机）；
    # 但若当前时间在 00:05 之前且昨天没跑，则等 00:05 再跑，避免过早重排。
    if last != today.isoformat() and (now.hour > RUN_HOUR or
                                      (now.hour == RUN_HOUR and now.minute >= RUN_MINUTE)):
        try:
            run_once(today)
        except Exception:
            traceback.print_exc()


def _loop():
    while True:
        try:
            _tick()
        except Exception:
            traceback.print_exc()
        time.sleep(CHECK_INTERVAL_SEC)


def start():
    threading.Thread(target=_loop, daemon=True, name="daily-recalc").start()
