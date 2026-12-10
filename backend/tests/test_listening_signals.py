"""v8：听力任务改由「看两遍视频 / 小爱播一遍」驱动完成。

验收重点：
- 导入时按同集 episode_path 把听力绑定到视频（meta.listen_video_task）；
- 视频完整看两遍（ended）→ 自动完成绑定听力，派生词级复习；
- 同一遍的连续 ended 上报只计一次；
- 小爱成功下发听力音频一次 → 完成该听力；
- 已绑定听力任务在 task_detail 里不可播（stream_url=null + listen_status）；
- 听力任务不再通过本地播放进度完成（bound_listening 拦截）。
"""
import json
from datetime import date, timedelta

from app import db, scheduler


EPISODE = "/vol00/media/Yakka Dee/Season 01/S01E01_Banana.mp4"


def _payload(profile):
    today = date.today()
    t = today.isoformat()
    return {
        "plan_id": "listen-plan",
        "plan_version": 1,
        "profile_id": profile,
        "start_date": t,
        "end_date": t,
        "daily_budget_min": 60,
        "max_budget_min": 90,
        "buffer_days": 0,
        "days": [{
            "date": t,
            "tasks": [
                {"id": "v1", "kind": "video", "title": "Banana 视频",
                 "resource_ref": EPISODE, "duration_min": 5,
                 "meta": {"episode_paths": [EPISODE],
                          "series": "Yakka Dee", "words": ["banana·T1"]}},
                {"id": "a1", "kind": "audio", "title": "Banana 听力",
                 "resource_ref": EPISODE.replace(".mp4", ".mp3"),
                 "duration_min": 3,
                 "meta": {"task_category": "listening", "episode_path": EPISODE,
                          "series": "Yakka Dee", "words": ["banana·T1"]}},
            ],
        }],
    }


def _ids(profile):
    conn = db.connect()
    try:
        rows = conn.execute(
            "SELECT id, task_key, kind, meta FROM tasks WHERE profile_id=? ORDER BY task_key",
            (profile,)).fetchall()
        return {r["task_key"]: dict(r) for r in rows}
    finally:
        conn.close()


def test_import_binds_listening_to_same_episode_video(client):
    profile = "listen-bind"
    assert client.post("/api/plan/import", json=_payload(profile)).status_code == 200
    ids = _ids(profile)
    meta = json.loads(ids["a1"]["meta"])
    assert meta.get("listen_video_task") == ids["v1"]["id"]

    # 视频未被误绑
    vmeta = json.loads(ids["v1"]["meta"])
    assert "listen_video_task" not in vmeta


def test_video_twice_completes_listening(client):
    profile = "listen-twice"
    client.post("/api/plan/import", json=_payload(profile))
    ids = _ids(profile)
    vid, aid = ids["v1"]["id"], ids["a1"]["id"]
    today = date.today()

    r1 = scheduler.on_video_ended(vid, today)
    assert r1["video_views"] == 1 and not r1["listening_completed"]
    # 同一遍的连发不重复计
    r1b = scheduler.on_video_ended(vid, today)
    assert r1b["video_views"] == 1

    # 模拟隔了几分钟重看第二遍：把首条记录时间往前推，越过 30 秒去重窗口
    conn = db.connect()
    try:
        conn.execute("UPDATE listen_video_views SET created_at=datetime('now','-5 minutes') "
                     "WHERE listening_task_id=?", (aid,))
        conn.commit()
    finally:
        conn.close()
    r2 = scheduler.on_video_ended(vid, today)
    assert r2["video_views"] == 2 and r2["listening_completed"]
    assert r2["listening_task_id"] == aid

    conn = db.connect()
    try:
        assert db.get_task(conn, aid)["status"] == "done"
        assert db.count_listen_video_views(conn, profile, aid) == 2
        assert len(db.get_reviews(conn, profile)) == 1  # 派生了词级复习
    finally:
        conn.close()


def test_speaker_once_completes_listening(client):
    profile = "listen-speaker"
    client.post("/api/plan/import", json=_payload(profile))
    aid = _ids(profile)["a1"]["id"]
    today = date.today()

    r1 = scheduler.on_speaker_play(aid, today)
    assert r1["first_play"] is True and r1["listening_completed"]
    r2 = scheduler.on_speaker_play(aid, today)
    assert r2["first_play"] is False and r2["speaker_plays"] == 1

    conn = db.connect()
    try:
        assert db.get_task(conn, aid)["status"] == "done"
    finally:
        conn.close()


def test_task_detail_not_playable_for_bound_listening(client):
    profile = "listen-detail"
    client.post("/api/plan/import", json=_payload(profile))
    aid = _ids(profile)["a1"]["id"]
    detail = client.get(f"/api/tasks/{aid}").json()
    assert detail["playable"] is False
    assert detail["stream_url"] is None
    st = detail["listen_status"]
    assert st["mode"] == "video_or_speaker"
    assert st["video_target"] == 2 and st["speaker_target"] == 1
    assert st["video_views"] == 0 and st["speaker_plays"] == 0


def test_bound_listening_not_completed_by_playback(client):
    profile = "listen-noplay"
    client.post("/api/plan/import", json=_payload(profile))
    aid = _ids(profile)["a1"]["id"]
    today = date.today()
    # 即便客户端仍上报一段完整音频播放，也不完成绑定听力
    resp = client.post("/api/study/progress", json={
        "profile_id": profile, "task_id": aid, "date": today.isoformat(),
        "position_sec": 180, "duration_sec": 180, "effective_sec": 180,
        "playback_rate": 1.0, "event": "ended",
    })
    assert resp.status_code == 200
    assert resp.json()["completed"] is False
    conn = db.connect()
    try:
        assert db.get_task(conn, aid)["status"] != "done"
    finally:
        conn.close()


def test_video_ended_reports_result(client):
    profile = "listen-report"
    client.post("/api/plan/import", json=_payload(profile))
    vid = _ids(profile)["v1"]["id"]
    today = date.today()
    resp = client.post("/api/study/progress", json={
        "profile_id": profile, "task_id": vid, "date": today.isoformat(),
        "position_sec": 300, "duration_sec": 300, "effective_sec": 290,
        "playback_rate": 1.0, "event": "ended",
    })
    assert resp.status_code == 200
    vr = resp.json()["video_result"]
    assert vr is not None and vr["video_views"] == 1
    # 视频本身照常完成（阈值 0.9）
    assert resp.json()["completed"] is True
