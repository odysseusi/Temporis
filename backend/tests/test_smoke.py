def test_health(client):
    r = client.get("/api/admin/health")
    assert r.status_code == 200
    assert r.json()["ok"] is True


def test_import_and_today(client, seed_plan):
    r = client.get("/api/plan/today?profile_id=pytest-kid")
    assert r.status_code == 200
    assert len(r.json()["items"]) >= 1


def test_audio_task_has_stream_url(client):
    """音频任务必须带 stream_url，否则手机端无法播放（TV 端靠 resource_ref 兜底）。"""
    from datetime import date

    from urllib.parse import quote

    from app import db

    ref = "/vol00/test/听力 01.mp3"
    today = date.today().isoformat()
    assert client.post("/api/plan/import", json={
        "plan_id": "audio-smoke", "profile_id": "pytest-kid",
        "start_date": today, "end_date": today, "daily_budget_min": 20,
        "days": [{"date": today, "tasks": [{
            "id": "a1", "kind": "audio", "title": "听力", "resource_ref": ref,
            "duration_min": 5,
        }]}],
    }).status_code == 200
    conn = db.connect()
    row = next(t for t in db.get_tasks(conn, "pytest-kid") if t["task_key"] == "a1")
    conn.close()
    r = client.get(f"/api/tasks/{row['id']}")
    assert r.status_code == 200
    assert r.json()["stream_url"] == "/api/audio?path=" + quote(ref, safe="")
