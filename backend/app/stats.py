"""学习统计与周报。

口径说明：
- 「计划」= tasks 表里 task_date 落在区间内的任务（按当前生效版本过滤）。
- 「完成」= 上述任务中 status='done'。
- 「学习时长」= 已完成任务的 duration_min 之和（课表口径，不是播放器实际时长）。
- 「复习」以 study_logs 的 action='review' 事件为准，result 记 记得/模糊/忘记。
- 「学习天数 / 连续学习天数」= 只统计有效学习事件（complete / partial / review）的日期；
  跳过（skip）只记调整、不算学习，避免只点跳过也涨天数。
- 「延期」以 adjustments 表为准（顺延只改 task_date、从不写 status='deferred'，
  旧口径按 status 统计恒为 0）：from_date（发起日）落在区间内、且属于当前生效计划
  的任务去重计数；区间内 status='skipped' 的任务同样计入延期类。
"""

import json
from datetime import date, datetime, timedelta

from . import db

WEEKDAY_CN = ["一", "二", "三", "四", "五", "六", "日"]
RESULT_LABEL = {"remember": "记得", "fuzzy": "模糊", "forgot": "忘记"}
# 计入「学习天数 / 连续天数」的事件；skip 表示未学，不计入
STUDY_ACTIONS = ("complete", "partial", "review")


def week_range(day: date):
    """返回 day 所在自然周（周一~周日）。"""
    monday = day - timedelta(days=day.weekday())
    return monday, monday + timedelta(days=6)


def _active_plan(conn, profile_id):
    return db.get_active_plan(conn, profile_id)


def _tasks_in(conn, profile_id, start, end, plan=None):
    plan = plan or _active_plan(conn, profile_id)
    if not plan:
        return []
    rows = db.get_tasks(conn, profile_id, plan_id=plan["plan_id"], version=plan["version"])
    return [t for t in rows if start.isoformat() <= t["task_date"] <= end.isoformat()]


def _logs_in(conn, profile_id, start, end, action=None):
    sql = "SELECT * FROM study_logs WHERE profile_id=? AND date>=? AND date<=?"
    args = [profile_id, start.isoformat(), end.isoformat()]
    if action:
        sql += " AND action=?"
        args.append(action)
    sql += " ORDER BY date, id"
    return [dict(r) for r in conn.execute(sql, args).fetchall()]


def _deferred_in(conn, profile_id, start, end):
    """延期任务数：以 adjustments 的 from_date（发起顺延当天）为准。

    顺延只改 task_date、从不写 status='deferred'，旧口径按 status 统计恒为 0。
    这里数「本周期发起过顺延的任务」+「本周期跳过（status=skipped）的任务」，
    按 task_id 去重（同一任务多次顺延只算一次），且不重复计入已计入 skipped 的任务。
    """
    rows = conn.execute(
        """SELECT a.task_id, t.status FROM adjustments a
           LEFT JOIN tasks t ON t.id = a.task_id
           WHERE a.profile_id=? AND a.task_id IS NOT NULL
             AND a.from_date>=? AND a.from_date<=?""",
        (profile_id, start.isoformat(), end.isoformat()),
    ).fetchall()
    deferred_ids = {r["task_id"] for r in rows}
    skipped_ids = {
        t["id"] for t in _tasks_in(conn, profile_id, start, end)
        if t["status"] == "skipped"
    }
    return len(deferred_ids | skipped_ids)


def _period(conn, profile_id, start, end, plan=None):
    tasks = _tasks_in(conn, profile_id, start, end, plan)
    done = [t for t in tasks if t["status"] == "done"]
    logs = _logs_in(conn, profile_id, start, end)
    review_logs = [l for l in logs if l["action"] == "review"]
    study_days = {l["date"] for l in logs if l["action"] in STUDY_ACTIONS}

    remember = sum(1 for l in review_logs if l["result"] == "remember")
    fuzzy = sum(1 for l in review_logs if l["result"] == "fuzzy")
    forgot = sum(1 for l in review_logs if l["result"] == "forgot")

    planned = len(tasks)
    return {
        "start": start.isoformat(),
        "end": end.isoformat(),
        "planned": planned,
        "done": len(done),
        "completion_rate": round(len(done) / planned, 3) if planned else None,
        "study_min": sum(t["duration_min"] for t in done),
        "deferred": _deferred_in(conn, profile_id, start, end),
        "reviews": len(review_logs),
        "review_remember": remember,
        "review_fuzzy": fuzzy,
        "review_forgot": forgot,
        "review_accuracy": round(remember / len(review_logs), 3) if review_logs else None,
        "study_days": len(study_days),
    }


def _streak(conn, profile_id, today: date):
    rows = conn.execute(
        "SELECT DISTINCT date FROM study_logs WHERE profile_id=? AND action IN "
        "('complete','partial','review') ORDER BY date DESC",
        (profile_id,),
    ).fetchall()
    days = {r[0] for r in rows}
    if not days:
        return {"current": 0, "best": 0, "last_study_date": None}

    last = max(days)
    # 若最新记录晚于今天（时钟偏差或补录），以最新记录为锚点，避免连续天数被算成 0
    anchor = max(today, date.fromisoformat(last))
    # 今天还没学不算断：从昨天开始数
    cursor = anchor if anchor.isoformat() in days else anchor - timedelta(days=1)
    current = 0
    while cursor.isoformat() in days:
        current += 1
        cursor -= timedelta(days=1)

    best = 0
    run = 0
    prev = None
    for d in sorted(days):
        cur = date.fromisoformat(d)
        run = run + 1 if prev and (cur - prev).days == 1 else 1
        best = max(best, run)
        prev = cur

    return {"current": current, "best": best, "last_study_date": last}


def _reviews(conn, profile_id, today: date):
    rows = [dict(r) for r in conn.execute(
        "SELECT * FROM reviews WHERE profile_id=? ORDER BY due_date, id", (profile_id,)
    ).fetchall()]

    pending = [r for r in rows if r["status"] == "pending"]
    due_today = [r for r in pending if r["due_date"] <= today.isoformat()]

    # A2：统计读累计列，不再遍历 history（history 只保留最近 8 条明细）
    remember = sum(int(r.get("remember_cnt") or 0) for r in rows)
    fuzzy = sum(int(r.get("fuzzy_cnt") or 0) for r in rows)
    forgot = sum(int(r.get("forgot_cnt") or 0) for r in rows)
    total = remember + fuzzy + forgot
    intervals = [r["interval_days"] for r in pending] or []

    return {
        "total": len(rows),
        "pending": len(pending),
        "due_today": len(due_today),
        "next_due": pending[0]["due_date"] if pending else None,
        "remember": remember,
        "fuzzy": fuzzy,
        "forgot": forgot,
        "accuracy": round(remember / total, 3) if total else None,
        "avg_interval_days": round(sum(intervals) / len(intervals), 1) if intervals else None,
        "mastered": sum(1 for r in rows if r["interval_index"] >= 4),
    }


def _library(conn, profile_id, plan=None):
    plan = plan or _active_plan(conn, profile_id)
    if not plan:
        return {"video": {"total": 0, "done": 0}, "audio": {"total": 0, "done": 0},
                "overall": {"total": 0, "done": 0, "percent": 0}}

    tasks = db.get_tasks(conn, profile_id, plan_id=plan["plan_id"], version=plan["version"])
    out = {}
    for kind in ("video", "audio", "document"):
        sub = [t for t in tasks if t["kind"] == kind]
        if not sub and kind == "document":
            continue
        out[kind] = {"total": len(sub), "done": sum(1 for t in sub if t["status"] == "done")}

    total = len(tasks)
    done = sum(1 for t in tasks if t["status"] == "done")
    out["overall"] = {
        "total": total,
        "done": done,
        "percent": round(done / total, 3) if total else 0,
        "remaining": total - done,
    }
    return out


def _recent(conn, profile_id, limit=12):
    rows = conn.execute(
        """SELECT l.date, l.action, l.result, l.task_id, l.review_id,
                  t.title AS task_title, t.kind AS task_kind
           FROM study_logs l LEFT JOIN tasks t ON t.id = l.task_id
           WHERE l.profile_id=?
           ORDER BY l.date DESC, l.id DESC LIMIT ?""",
        (profile_id, limit),
    ).fetchall()
    out = []
    for r in rows:
        d = dict(r)
        if d["action"] == "review":
            d["label"] = f"复习 · {RESULT_LABEL.get(d['result'], d['result'] or '')}"
        elif d["action"] == "complete":
            d["label"] = f"完成 · {d['task_title'] or '任务'}"
        else:
            d["label"] = f"{d['action']} · {d['task_title'] or ''}".strip(" ·")
        out.append(d)
    return out


def _local_time(s):
    """DB 里 created_at 是 UTC，转成东八区展示。"""
    if not s:
        return ""
    try:
        dt = datetime.strptime(s, "%Y-%m-%d %H:%M:%S") + timedelta(hours=8)
        return dt.strftime("%m-%d %H:%M")
    except ValueError:
        return s


def _adjustments(conn, profile_id, limit=6):
    rows = conn.execute(
        """SELECT a.*, t.title AS task_title
           FROM adjustments a LEFT JOIN tasks t ON t.id = a.task_id
           WHERE a.profile_id=? ORDER BY a.id DESC LIMIT ?""",
        (profile_id, limit),
    ).fetchall()
    out = []
    for r in rows:
        d = dict(r)
        if d["review_id"]:
            obj = f"复习 #{d['review_id']}"
        elif d["task_title"]:
            obj = d["task_title"]
        else:
            obj = "任务"
        d["object"] = obj
        d["at"] = _local_time(d["created_at"])
        # reason 里已经带了级别（如「L1 容量顺延」），不再重复拼 level
        d["summary"] = d["reason"] or d["level"]
        out.append(d)
    return out


def report(profile_id: str, week_of: date = None, today: date = None):
    today = today or date.today()
    week_of = week_of or today
    start, end = week_range(week_of)
    prev_start, prev_end = start - timedelta(days=7), end - timedelta(days=7)

    conn = db.connect()
    try:
        plan = _active_plan(conn, profile_id)
        if not plan:
            return {"profile_id": profile_id, "error": "尚未导入课表", "week": {
                "start": start.isoformat(), "end": end.isoformat()}}

        this_week = _period(conn, profile_id, start, end, plan)
        last_week = _period(conn, profile_id, prev_start, prev_end, plan)

        daily = []
        for i in range(7):
            d = start + timedelta(days=i)
            tasks = _tasks_in(conn, profile_id, d, d, plan)
            done = [t for t in tasks if t["status"] == "done"]
            logs = _logs_in(conn, profile_id, d, d)
            daily.append({
                "date": d.isoformat(),
                "weekday": WEEKDAY_CN[d.weekday()],
                "planned": len(tasks),
                "done": len(done),
                "minutes": sum(t["duration_min"] for t in done),
                "reviews": sum(1 for l in logs if l["action"] == "review"),
                "is_today": d == today,
                "is_rest": d.isoformat() in set(json.loads(plan["rest_dates"] or "[]")),
            })

        plan_start = date.fromisoformat(plan["start_date"])
        plan_end = date.fromisoformat(plan["end_date"])
        overall = _period(conn, profile_id, plan_start, plan_end, plan)

        return {
            "profile_id": profile_id,
            "plan_id": plan["plan_id"],
            "version": plan["version"],
            "plan_range": {"start": plan_start.isoformat(), "end": plan_end.isoformat()},
            "week": {"start": start.isoformat(), "end": end.isoformat(),
                     "prev_start": prev_start.isoformat(), "prev_end": prev_end.isoformat()},
            "this_week": this_week,
            "last_week": last_week,
            "daily": daily,
            "streak": _streak(conn, profile_id, today),
            "reviews": _reviews(conn, profile_id, today),
            "library": _library(conn, profile_id, plan),
            "overall": overall,
            "adjustments": _adjustments(conn, profile_id),
            "recent": _recent(conn, profile_id),
        }
    finally:
        conn.close()
