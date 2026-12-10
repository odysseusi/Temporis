"""P2 回归：复习顺延 id 撞号时，顺延复习而不是同 id 任务。"""
from datetime import date, timedelta

from app import db, scheduler


def _make_collision(profile="p2-kid"):
    """构造一个任务 id 与复习 id 相同的数据：先导入任务，再手工插入复习。"""
    from types import SimpleNamespace as NS

    today = date.today()
    plan = NS(plan_id="p2-plan", plan_version=1, profile_id=profile,
              start_date=today, end_date=today + timedelta(days=10),
              daily_budget_min=40, max_budget_min=60, buffer_days=0,
              hard_deadline=None, rest_dates=[], days=[
                  NS(date=today, tasks=[
                      NS(id="t1", kind="video", title="t1", resource_ref="",
                         duration_min=10, sequence_group=None, depends_on=[], meta={})])])
    plan.model_dump_json = lambda: "{}"
    scheduler.expand_plan(plan)
    conn = db.connect()
    task = db.get_tasks(conn, profile)[0]
    task_id = task["id"]
    # 手工插入一条 source_task_id=task_id 的复习，其自增 id 会与某任务撞号
    db.insert_review(conn, "p2-plan", profile, task_id, today,
                     1, 0, 3, [], commit=False)
    reviews = db.get_reviews(conn, profile)
    conn.commit()
    conn.close()
    return task_id, reviews[0]["id"]


def test_review_defer_does_not_touch_colliding_task(client):
    """用例1：构造任务 id 与复习 id 相同的数据，对复习顺延，任务日期不变。"""
    task_id, review_id = _make_collision()
    assert task_id == review_id, (task_id, review_id)

    conn = db.connect()
    task_before = db.get_task(conn, task_id)["task_date"]
    review_before = db.get_review(conn, review_id)["due_date"]
    conn.close()

    r = client.post(f"/api/reviews/{review_id}/defer", json={})
    assert r.status_code == 200, r.text

    conn = db.connect()
    task_after = db.get_task(conn, task_id)["task_date"]
    review_after = db.get_review(conn, review_id)["due_date"]
    conn.close()
    assert review_after > review_before, (review_before, review_after)
    assert task_after == task_before, (task_before, task_after)


def test_old_patch_slot_review_skip_returns_400(client):
    """用例2：复习 id 调旧接口的 skip/complete，返回 4xx 而非 500。"""
    _, review_id = _make_collision("p2-kid2")
    for action in ("skip", "complete"):
        r = client.patch(f"/api/plan/slot/{review_id}",
                         json={"type": "review", "action": action})
        assert 400 <= r.status_code < 500, (action, r.status_code, r.text)


def test_nonexistent_review_returns_404(client):
    """用例3：不存在的复习 id 返回 404。"""
    r = client.post("/api/reviews/999999/defer", json={})
    assert r.status_code == 404, r.text


def test_patch_slot_with_type_task_uses_task(client):
    """补：旧客户端不带 type 时按 task 处理，带 type=task 明确走 task。"""
    task_id, _ = _make_collision("p2-kid3")
    r = client.patch(f"/api/plan/slot/{task_id}",
                     json={"type": "task", "action": "defer"})
    assert r.status_code == 200, r.text
    assert r.json()["task_id"] == task_id
