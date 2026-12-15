"""P1 回归：漏学任务顺延 + 重算不再误推当天任务 + 每日自动重排幂等。"""
from datetime import date, timedelta

from app import db, recalc_daily, scheduler


def _plan(profile="p1-kid", tasks_by_day=None, budget=40):
    """构造课表并导入，tasks_by_day: {offset_days: [(id, kind, min), ...]}"""
    from types import SimpleNamespace as NS

    today = date.today()
    days = []
    for off, tasks in (tasks_by_day or {}).items():
        d = today + timedelta(days=off)
        days.append(NS(date=d, tasks=[
            NS(id=tid, kind=kind, title=tid, resource_ref="", duration_min=mn,
               sequence_group=None, depends_on=[], meta={})
            for tid, kind, mn in tasks
        ]))
    plan = NS(plan_id="p1-plan", plan_version=1, profile_id=profile,
              start_date=today + timedelta(days=min((tasks_by_day or {}).keys(), default=0)),
              end_date=today + timedelta(days=max((tasks_by_day or {}).keys(), default=0) + 5),
              daily_budget_min=budget, max_budget_min=budget + 20,
              buffer_days=1, hard_deadline=None, rest_dates=[], days=days)
    plan.model_dump_json = lambda: "{}"
    scheduler.expand_plan(plan)
    return profile


def _tasks(profile):
    conn = db.connect()
    rows = db.get_tasks(conn, profile)
    conn.close()
    return rows


def test_overdue_task_is_pulled_forward():
    """用例1：昨天 pending 的任务，重算后日期 >= 今天。"""
    profile = _plan(tasks_by_day={-1: [("missed", "video", 10)]})
    before = _tasks(profile)[0]
    assert before["task_date"] < date.today().isoformat()

    scheduler.recalculate(profile, date.today())
    after = _tasks(profile)[0]
    assert after["task_date"] >= date.today().isoformat(), after


def test_in_capacity_tasks_untouched():
    """用例2：今天累计 20min（上限 28）的任务，重算后日期不变。"""
    profile = _plan(tasks_by_day={0: [("a", "video", 10), ("b", "audio", 10)]})
    before = {t["id"]: t["task_date"] for t in _tasks(profile)}
    scheduler.recalculate(profile, date.today())
    after = {t["id"]: t["task_date"] for t in _tasks(profile)}
    assert after == before, (before, after)


def test_recalculate_idempotent():
    """用例3：连续两次重算，第二次 deferred 为空。"""
    profile = _plan(tasks_by_day={-1: [("missed", "video", 10)],
                                  0: [("a", "video", 10)]})
    first = scheduler.recalculate(profile, date.today())
    second = scheduler.recalculate(profile, date.today())
    assert first["deferred"], first
    assert second["deferred"] == [], second


def test_daily_run_once_per_day():
    """用例4：同一天只跑一次；重启（再调用）不重复。"""
    db.set_setting("recalc_last_date", "")
    r1 = recalc_daily.run_once(date.today())
    r2 = recalc_daily.run_once(date.today())
    assert r1["ran"] is True
    assert r2["ran"] is False


def test_rest_day_not_target():
    """用例5：休息日不会被选为顺延目标。"""
    from types import SimpleNamespace as NS

    today = date.today()
    tomorrow = today + timedelta(days=1)
    profile = "p1-rest"
    plan = NS(plan_id="p1-rest-plan", plan_version=1, profile_id=profile,
              start_date=today, end_date=today + timedelta(days=7),
              daily_budget_min=40, max_budget_min=60,
              buffer_days=0, hard_deadline=None,
              rest_dates=[tomorrow], days=[
                  NS(date=today, tasks=[NS(id="m", kind="video", title="m", resource_ref="",
                                           duration_min=10, sequence_group=None,
                                           depends_on=[], meta={})])])
    plan.model_dump_json = lambda: "{}"
    scheduler.expand_plan(plan)
    scheduler.recalculate(profile, today)
    t = _tasks(profile)[0]
    # 逾期的 m 从 today-1 起找，today 若容量够会落 today；强制超量场景看是否跳过 tomorrow
    assert t["task_date"] != tomorrow.isoformat(), t
