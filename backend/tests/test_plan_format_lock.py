"""后台「格式化课表」与「课表 / 复习锁定」回归测试。"""
from datetime import date, timedelta

from app import db


def _plan(profile_id, plan_id):
    today = date.today()
    return {
        "plan_id": plan_id,
        "plan_version": 1,
        "profile_id": profile_id,
        "start_date": today.isoformat(),
        "end_date": (today + timedelta(days=1)).isoformat(),
        "daily_budget_min": 30,
        "days": [
            {"date": today.isoformat(), "tasks": [
                {"id": "a1", "kind": "video", "title": "视频", "duration_min": 10},
            ]},
            {"date": (today + timedelta(days=1)).isoformat(), "tasks": [
                {"id": "a2", "kind": "audio", "title": "音频", "duration_min": 10},
            ]},
        ],
    }


def test_format_clears_only_target_profile(client):
    assert client.post("/api/plan/import", json=_plan("p-kids", "fmt-kids")).status_code == 200
    assert client.post("/api/plan/import", json=_plan("other-kid", "fmt-other")).status_code == 200

    conn = db.connect()
    task = next(t for t in db.get_tasks(conn, "p-kids") if t["task_key"] == "a1")
    db.insert_review(conn, "fmt-kids", "p-kids", task["id"],
                     date.today() + timedelta(days=1), 1, 0, 10, [])
    db.insert_log(conn, "p-kids", date.today().isoformat(), None, None,
                  "manual", None, "格式化前的学习历史")
    conn.close()

    r = client.post("/api/admin/plan/format", json={"profile_id": "p-kids", "confirm": True})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["deleted"]["tasks"] == 2
    assert body["deleted"]["reviews"] == 1

    conn = db.connect()
    assert not db.get_tasks(conn, "p-kids")
    assert len(db.get_tasks(conn, "other-kid")) == 2
    assert not conn.execute("SELECT 1 FROM reviews WHERE profile_id='p-kids'").fetchone()
    logs = db.get_logs(conn, "p-kids")
    conn.close()
    assert any(x["action"] == "manual" for x in logs), "学习历史应保留"
    assert any(x["action"] == "format" for x in logs), "格式化应留痕"


def test_format_requires_confirm_and_unlocked(client):
    assert client.post("/api/plan/import", json=_plan("p-kids", "fmt-guard")).status_code == 200

    r = client.post("/api/admin/plan/format", json={"profile_id": "p-kids", "confirm": False})
    assert r.status_code == 400

    assert client.post("/api/admin/plan-lock",
                       json={"profile_id": "p-kids", "locked": True}).status_code == 200
    r = client.post("/api/admin/plan/format", json={"profile_id": "p-kids", "confirm": True})
    assert r.status_code == 423
    conn = db.connect()
    assert len(db.get_tasks(conn, "p-kids")) == 2, "锁定时不应删除任何任务"
    conn.close()


def test_lock_blocks_mutations_then_unlock_restores(client):
    assert client.post("/api/plan/import", json=_plan("p-kids", "lock-plan")).status_code == 200
    conn = db.connect()
    task = next(t for t in db.get_tasks(conn, "p-kids") if t["task_key"] == "a1")
    conn.close()
    today = date.today().isoformat()

    assert client.post("/api/admin/plan-lock",
                       json={"profile_id": "p-kids", "locked": True}).status_code == 200
    assert client.get("/api/admin/plan-lock?profile_id=p-kids").json()["locked"] is True

    # 所有会改课表 / 复习的入口都应被拒绝
    assert client.post("/api/plan/import", json=_plan("p-kids", "lock-plan-2")).status_code == 423
    assert client.post("/api/plan/recalculate?profile_id=p-kids").status_code == 423
    assert client.patch(f"/api/plan/slot/{task['id']}",
                        json={"type": "task", "action": "complete"}).status_code == 423
    assert client.post("/api/study/log", json={
        "profile_id": "p-kids", "task_id": task["id"], "action": "complete", "date": today,
    }).status_code == 423
    assert client.post("/api/study/progress", json={
        "profile_id": "p-kids", "task_id": task["id"], "date": today,
        "duration_sec": 700, "effective_sec": 700, "playback_rate": 1.0,
    }).status_code == 423

    conn = db.connect()
    locked_task = db.get_task(conn, task["id"])
    conn.close()
    assert locked_task["status"] == "pending", "锁定时任务状态不应变化"

    # 解锁后恢复
    assert client.post("/api/admin/plan-lock",
                       json={"profile_id": "p-kids", "locked": False}).status_code == 200
    assert client.get("/api/admin/plan-lock?profile_id=p-kids").json()["locked"] is False
    r = client.patch(f"/api/plan/slot/{task['id']}",
                     json={"type": "task", "action": "complete"})
    assert r.status_code == 200, r.text


def test_lock_is_per_profile(client):
    assert client.post("/api/plan/import", json=_plan("p-kids", "lock-a")).status_code == 200
    assert client.post("/api/plan/import", json=_plan("other-kid", "lock-b")).status_code == 200

    assert client.post("/api/admin/plan-lock",
                       json={"profile_id": "p-kids", "locked": True}).status_code == 200
    assert client.get("/api/admin/plan-lock?profile_id=p-kids").json()["locked"] is True
    assert client.get("/api/admin/plan-lock?profile_id=other-kid").json()["locked"] is False

    # 另一档案仍可正常变更
    conn = db.connect()
    task = next(t for t in db.get_tasks(conn, "other-kid") if t["task_key"] == "a1")
    conn.close()
    assert client.patch(f"/api/plan/slot/{task['id']}",
                        json={"type": "task", "action": "complete"}).status_code == 200
