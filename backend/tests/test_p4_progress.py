"""P4 回归：完成判定以服务端可验证数据为准。"""
from datetime import date, timedelta

from app import db, scheduler


def _seed(profile="p4-kid", kind="video", duration_min=10):
    from types import SimpleNamespace as NS

    today = date.today()
    plan = NS(plan_id="p4-plan", plan_version=1, profile_id=profile,
              start_date=today, end_date=today + timedelta(days=7),
              daily_budget_min=60, max_budget_min=80, buffer_days=0,
              hard_deadline=None, rest_dates=[], days=[
                  NS(date=today, tasks=[
                      NS(id="t1", kind=kind, title="t1", resource_ref="",
                         duration_min=duration_min, sequence_group=None,
                         depends_on=[], meta={})])])
    plan.model_dump_json = lambda: "{}"
    scheduler.expand_plan(plan)
    conn = db.connect()
    tid = db.get_tasks(conn, profile)[0]["id"]
    conn.close()
    return tid


def test_fake_short_duration_not_completed(client):
    """上报 duration=1,effective=1（任务实际 10 分钟）不触发完成。"""
    tid = _seed(duration_min=10)
    r = client.post("/api/study/progress", json={
        "profile_id": "p4-kid", "task_id": tid, "date": date.today().isoformat(),
        "position_sec": 1, "duration_sec": 1, "effective_sec": 1,
        "playback_rate": 1.0, "event": "progress"})
    assert r.status_code == 200, r.text
    assert r.json()["completed"] is False, r.json()


def test_effective_sec_clamped(client):
    """effective_sec 超过上报时长时被钳制。"""
    tid = _seed(profile="p4-kid2", duration_min=10)
    r = client.post("/api/study/progress", json={
        "profile_id": "p4-kid2", "task_id": tid, "date": date.today().isoformat(),
        "position_sec": 100, "duration_sec": 100, "effective_sec": 9999,
        "playback_rate": 1.0, "event": "progress"})
    assert r.json()["effective_sec"] <= 100, r.json()


def test_audio_threshold_80(client):
    """音频按 80% 阈值完成。"""
    tid = _seed(profile="p4-kid3", kind="audio", duration_min=10)
    r = client.post("/api/study/progress", json={
        "profile_id": "p4-kid3", "task_id": tid, "date": date.today().isoformat(),
        "position_sec": 100, "duration_sec": 100, "effective_sec": 85,
        "playback_rate": 1.0, "event": "progress"})
    assert r.json()["completed"] is True, r.json()


def test_video_threshold_90(client):
    """视频 85% 不完成、91% 完成。"""
    tid = _seed(profile="p4-kid4", kind="video", duration_min=10)
    base = {"profile_id": "p4-kid4", "task_id": tid,
            "date": date.today().isoformat(), "duration_sec": 100,
            "playback_rate": 1.0, "event": "progress"}
    r1 = client.post("/api/study/progress", json={**base, "effective_sec": 85, "position_sec": 85})
    assert r1.json()["completed"] is False, r1.json()
    r2 = client.post("/api/study/progress", json={**base, "effective_sec": 91, "position_sec": 91})
    assert r2.json()["completed"] is True, r2.json()


def test_client_date_drift_ignored(client):
    """客户端日期偏差 3 天时按服务器日期处理。"""
    tid = _seed(profile="p4-kid5", duration_min=10)
    drift = (date.today() - timedelta(days=3)).isoformat()
    r = client.post("/api/study/progress", json={
        "profile_id": "p4-kid5", "task_id": tid, "date": drift,
        "position_sec": 100, "duration_sec": 100, "effective_sec": 95,
        "playback_rate": 1.0, "event": "progress"})
    assert r.json()["date_used"] == date.today().isoformat(), r.json()


def test_document_page_ms_bounded(client):
    """绘本 page_ms 单页时长被钳制到 10 分钟。"""
    tid = _seed(profile="p4-kid6", kind="document", duration_min=10)
    r = client.post("/api/study/progress/document", json={
        "profile_id": "p4-kid6", "task_id": tid, "date": date.today().isoformat(),
        "page": 1, "total_pages": 10, "page_ms": {"1": 99_999_999},
        "event": "progress"})
    assert r.status_code == 200, r.text
    assert r.json()["page_ms"]["1"] <= 600_000, r.json()
