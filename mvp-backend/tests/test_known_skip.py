"""「已会跳过」回归：长期复习池 + 后续新学整体前移一天。"""
from datetime import date, timedelta

from app import db


def _import_plan(client, profile, rest=(), extra_days=()):
    """导入 4 天课表：day0=tSkip/tSame，day1=t1，day2=t2，day3=t3，再拼 extra_days。"""
    today = date.today()
    days = []
    for i in range(4):
        d = today + timedelta(days=i)
        tasks = [] if d in rest else [
            {"id": "tSkip" if i == 0 else f"t{i}",
             "kind": "video", "title": f"词{i}", "duration_min": 10}]
        if i == 0:
            tasks.append({"id": "tSame", "kind": "audio", "title": "同日词", "duration_min": 10})
        days.append({"date": d.isoformat(), "tasks": tasks})
    days.extend(extra_days)
    r = client.post("/api/plan/import", json={
        "plan_id": f"{profile}-plan", "plan_version": 1, "profile_id": profile,
        "start_date": today.isoformat(),
        "end_date": (today + timedelta(days=6)).isoformat(),
        "daily_budget_min": 40, "rest_dates": [d.isoformat() for d in rest],
        "days": days,
    })
    assert r.status_code == 200, r.text


def _tasks(profile):
    conn = db.connect()
    rows = {t["task_key"]: dict(t) for t in db.get_tasks(conn, profile)}
    conn.close()
    return rows


def test_mark_known_creates_long_term_reviews_and_pulls_forward(client):
    """点已会后：排 7/30/120 天三条复习，后面的新学各提前一天，同日的不动。"""
    profile = "known-main"
    _import_plan(client, profile)
    today = date.today()
    tasks = _tasks(profile)

    r = client.patch(f"/api/plan/slot/{tasks['tSkip']['id']}",
                     json={"action": "skip", "date": today.isoformat(), "note": "已会"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["status"] == "skipped"
    assert body["review_due"] == [(today + timedelta(days=d)).isoformat()
                                  for d in (7, 30, 120)]

    conn = db.connect()
    reviews = db.get_reviews(conn, profile)
    logs = db.get_logs(conn, profile)
    adjustments = db.get_adjustments(conn, profile)
    conn.close()
    assert [(x["interval_days"], x["interval_index"]) for x in reviews] == [
        (7, 3), (30, 5), (120, 7)]
    assert all(x["source_task_id"] == tasks["tSkip"]["id"] for x in reviews)
    assert any(x["action"] == "skip" and x["result"] == "known" for x in logs)
    assert len(adjustments) == 3

    after = _tasks(profile)
    assert after["tSame"]["task_date"] == today.isoformat(), "同日任务不动"
    for i in (1, 2, 3):
        assert after[f"t{i}"]["task_date"] == (today + timedelta(days=i - 1)).isoformat()
    assert after["tSkip"]["status"] == "skipped"


def test_mark_known_idempotent(client):
    """重复点已会：不重复派复习、不重复前移。"""
    profile = "known-idem"
    _import_plan(client, profile)
    today = date.today()
    tid = _tasks(profile)["tSkip"]["id"]
    client.patch(f"/api/plan/slot/{tid}", json={"action": "skip", "date": today.isoformat()})
    second = client.patch(f"/api/plan/slot/{tid}",
                          json={"action": "skip", "date": today.isoformat()}).json()
    assert second["already"] is True
    conn = db.connect()
    assert len(db.get_reviews(conn, profile)) == 3
    assert len(db.get_adjustments(conn, profile)) == 3
    conn.close()


def test_mark_known_respects_rest_dependency_and_locked_tasks(client):
    """休息日跳过、依赖链不倒序、已开始/已完成的任务不被前移。"""
    profile = "known-guard"
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    extra = [
        {"date": d(3), "tasks": [{"id": "tC", "kind": "video", "title": "受依赖约束",
                                   "duration_min": 10, "depends_on": ["tDone"]}]},
        {"date": d(5), "tasks": [{"id": "tD", "kind": "video", "title": "跨休息日",
                                   "duration_min": 10}]},
        {"date": d(6), "tasks": [{"id": "tDone", "kind": "video", "title": "已完成",
                                   "duration_min": 10}]},
    ]
    _import_plan(client, profile, rest=[today + timedelta(days=2), today + timedelta(days=4)],
                 extra_days=extra)
    tasks = _tasks(profile)
    conn = db.connect()
    db.update_task_status(conn, tasks["t1"]["id"], "in_progress", commit=False)
    db.update_task_status(conn, tasks["tDone"]["id"], "done", commit=False)
    conn.commit()
    conn.close()

    r = client.patch(f"/api/plan/slot/{tasks['tSkip']['id']}",
                     json={"action": "skip", "date": d(0)})
    assert r.status_code == 200, r.text
    after = _tasks(profile)
    assert after["t1"]["task_date"] == d(1), "in_progress 不动"
    assert after["tDone"]["task_date"] == d(6), "done 不动"
    assert after["tC"]["task_date"] == d(3), "依赖在前，不能前移"
    assert after["tD"]["task_date"] == d(3), "目标日休息，继续往前找非休息日"


def test_mark_known_review_graduation_path(client):
    """长期档反馈仍走原复习升级逻辑，7 天档记「记得」后进入 15 天档。"""
    profile = "known-review"
    _import_plan(client, profile)
    today = date.today()
    tid = _tasks(profile)["tSkip"]["id"]
    client.patch(f"/api/plan/slot/{tid}", json={"action": "skip", "date": today.isoformat()})
    conn = db.connect()
    reviews = db.get_reviews(conn, profile)
    conn.close()
    first = next(x for x in reviews if x["interval_days"] == 7)
    r = client.post("/api/study/log", json={
        "profile_id": profile, "date": (today + timedelta(days=7)).isoformat(),
        "review_id": first["id"], "action": "review", "result": "remember"})
    assert r.status_code == 200, r.text
    assert r.json()["interval_days"] == 15
