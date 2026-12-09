"""P5 回归：L3 按容量填充、depends_on 顺序、循环依赖校验。"""
from datetime import date, timedelta

from app import db, scheduler


def _plan(profile="p5-kid", tasks=None, budget=28):
    """tasks: [(id, duration_min, depends_on), ...] 全放第一天。"""
    from types import SimpleNamespace as NS

    today = date.today()
    plan = NS(plan_id="p5-plan", plan_version=1, profile_id=profile,
              start_date=today, end_date=today + timedelta(days=1),
              daily_budget_min=budget, max_budget_min=budget,
              buffer_days=0, hard_deadline=None, rest_dates=[], days=[
                  NS(date=today, tasks=[
                      NS(id=tid, kind="video", title=tid, resource_ref="",
                         duration_min=mn, sequence_group=None,
                         depends_on=deps, meta={})
                      for tid, mn, deps in (tasks or [])])])
    plan.model_dump_json = lambda: "{}"
    return plan


def test_l3_fills_same_day_when_no_room(client):
    """L1(7天)/L2(buffer=0) 都无容量时进 L3：3×9 分钟、容量 28 落同一天。"""
    from types import SimpleNamespace as NS

    profile = "p5-fill"
    today = date.today()
    # 课表从今天起 10 天，每天排满 28 分钟 → L1 的 7 天都满、L2 buffer=0 跳过
    days = []
    for i in range(10):
        d = today + timedelta(days=i)
        # filler 19 分钟占满 L1 的 new_cap(28*0.7=19)，逼迫顺延进 L3
        days.append(NS(date=d, tasks=[
            NS(id=f"filler{i}", kind="video", title="filler", resource_ref="",
               duration_min=19, sequence_group=None, depends_on=[], meta={})]))
    # 3 个 9 分钟任务放在最后一天（超 70% 预算，但导入校验只看当天总量≤28）
    days[-1].tasks = [NS(id=f"extra{i}", kind="video", title="extra", resource_ref="",
                         duration_min=9, sequence_group=None, depends_on=[], meta={})
                      for i in range(3)]
    # 把 L1 会扫到的 7 天（末日+1 起）全设为休息日，强制跳过 L1；buffer=0 跳过 L2。
    rest = [today + timedelta(days=i) for i in range(10, 17)]
    plan = NS(plan_id="p5-fill-plan", plan_version=1, profile_id=profile,
              start_date=today, end_date=today + timedelta(days=9),
              daily_budget_min=28, max_budget_min=28, buffer_days=0,
              hard_deadline=None, rest_dates=rest, days=days)
    plan.model_dump_json = lambda: "{}"
    scheduler.expand_plan(plan)
    conn = db.connect()
    extras = [t for t in db.get_tasks(conn, profile) if t["task_key"].startswith("extra")]
    conn.close()

    # 三个 9 分钟任务依次顺延：L1(休息日跳过)/L2(buffer=0) 失败 → L3
    dates = [scheduler.defer_task(t["id"], today + timedelta(days=9)) for t in extras]
    # L3 从末日+1 起跳过休息日，到 12-23；容量 28，3×9=27 应全落同一天
    assert len(set(dates)) == 1, dates
    assert dates[0] == (today + timedelta(days=17)).isoformat(), dates


def test_dependency_order_respected(client):
    """A→B，顺延 A 后 B 的日期不早于 A。"""
    profile = "p5-dep"
    plan = _plan(profile, tasks=[("A", 10, []), ("B", 10, ["A"])], budget=10)
    scheduler.expand_plan(plan)
    conn = db.connect()
    tasks = {t["task_key"]: t for t in db.get_tasks(conn, profile)}
    conn.close()
    a_date = scheduler.defer_task(tasks["A"]["id"], date.today() + timedelta(days=1))
    conn = db.connect()
    b_after = db.get_task(conn, tasks["B"]["id"])["task_date"]
    conn.close()
    assert b_after >= a_date, (a_date, b_after)


def test_cycle_dependency_rejected(client):
    """循环依赖课表导入被拒绝（400）。"""
    plan = _plan("p5-cycle", tasks=[("A", 5, ["B"]), ("B", 5, ["A"])])
    r = client.post("/api/plan/import", json={
        "plan_id": plan.plan_id, "plan_version": 1, "profile_id": plan.profile_id,
        "start_date": plan.start_date.isoformat(), "end_date": plan.end_date.isoformat(),
        "daily_budget_min": plan.daily_budget_min,
        "days": [{"date": d.date.isoformat(), "tasks": [
            {"id": t.id, "kind": t.kind, "title": t.title,
             "duration_min": t.duration_min, "depends_on": t.depends_on}
            for t in d.tasks]} for d in plan.days]})
    assert r.status_code == 400, r.text


def test_missing_dependency_rejected(client):
    """引用不存在的依赖任务也被拒绝。"""
    plan = _plan("p5-missing", tasks=[("A", 5, ["GHOST"])])
    r = client.post("/api/plan/import", json={
        "plan_id": plan.plan_id, "plan_version": 1, "profile_id": plan.profile_id,
        "start_date": plan.start_date.isoformat(), "end_date": plan.end_date.isoformat(),
        "daily_budget_min": plan.daily_budget_min,
        "days": [{"date": d.date.isoformat(), "tasks": [
            {"id": t.id, "kind": t.kind, "title": t.title,
             "duration_min": t.duration_min, "depends_on": t.depends_on}
            for t in d.tasks]} for d in plan.days]})
    assert r.status_code == 400, r.text
