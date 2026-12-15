"""逐词已会：词级掌握表与接口。

核心验收：点 banana「已会」只影响 banana 一行，不动任务状态/日期，
同日其他词、视频、音频与后续任务全部照常。
"""
from datetime import date, timedelta

from app import db


def _import_plan(client, profile):
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    payload = {
        "plan_id": f"{profile}-plan", "plan_version": 1, "profile_id": profile,
        "start_date": d(0), "end_date": d(2),
        "daily_budget_min": 40, "max_budget_min": 60, "buffer_days": 0,
        "days": [
            {"date": d(0), "tasks": [
                {"id": "tWords", "kind": "video", "title": "词包", "duration_min": 10,
                 "meta": {"words": ["banana·T1", "apple·T1", "king·T2", "bean·T1·复现"],
                          "review_words": ["milk·T1"]}},
                {"id": "tVideo", "kind": "video", "title": "视频", "duration_min": 5},
                {"id": "tAudio", "kind": "audio", "title": "音频", "duration_min": 5},
            ]},
            {"date": d(1), "tasks": [
                {"id": "tNext", "kind": "video", "title": "明天的词", "duration_min": 10},
            ]},
        ],
    }
    r = client.post("/api/plan/import", json=payload)
    assert r.status_code == 200, r.text
    return d


def _tasks(profile):
    conn = db.connect()
    rows = {t["task_key"]: dict(t) for t in db.get_tasks(conn, profile)}
    conn.close()
    return rows


def _word_map(client, profile, d):
    r = client.get("/api/words", params={"profile_id": profile, "date": d(0)})
    assert r.status_code == 200, r.text
    return {i["word"]: i for i in r.json()["items"]}


def test_words_today_parses_tier_and_group(client):
    profile = "words-list"
    d = _import_plan(client, profile)
    words = _word_map(client, profile, d)
    assert set(words) == {"banana", "apple", "king", "bean", "milk"}
    assert words["banana"]["tier"] == "T1"
    assert words["king"]["tier"] == "T2"
    assert words["bean"]["tier"] == "T1"
    assert words["milk"]["group"] == "review"
    assert all(w["status"] == "learning" for w in words.values())


def test_mark_one_word_keeps_tasks_and_other_words_untouched(client):
    profile = "words-known"
    d = _import_plan(client, profile)
    before = _tasks(profile)
    tid = before["tWords"]["id"]

    r = client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana·T1", "date": d(0),
        "source_task_id": tid, "note": "已会",
    })
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["status"] == "known" and body["already"] is False
    assert body["review_due"] == [(date.today() + timedelta(days=n)).isoformat()
                                  for n in (7, 30, 120)]

    words = _word_map(client, profile, d)
    assert words["banana"]["status"] == "known"
    assert words["banana"]["tier"] == "T1"
    assert all(words[w]["status"] == "learning" for w in ("apple", "king", "bean", "milk"))

    after = _tasks(profile)
    for key in ("tWords", "tVideo", "tAudio", "tNext"):
        assert after[key]["status"] == before[key]["status"], key
        assert after[key]["task_date"] == before[key]["task_date"], key

    conn = db.connect()
    reviews = db.get_reviews(conn, profile)
    logs = db.get_logs(conn, profile)
    conn.close()
    assert len(reviews) == 3
    assert all(x["word_key"] == "banana" and x["source_task_id"] == tid for x in reviews)
    assert [(x["interval_days"], x["interval_index"]) for x in reviews] == [
        (7, 3), (30, 5), (120, 7)]
    assert any(x["action"] == "skip" and x["result"] == "known" for x in logs)


def test_mark_known_is_idempotent(client):
    profile = "words-idem"
    d = _import_plan(client, profile)
    tid = _tasks(profile)["tWords"]["id"]
    body = {"profile_id": profile, "word": "banana", "date": d(0), "source_task_id": tid}
    first = client.post("/api/words/known", json=body)
    second = client.post("/api/words/known", json=body).json()
    assert first.status_code == 200
    assert second["already"] is True
    conn = db.connect()
    assert len(db.get_reviews(conn, profile)) == 3
    conn.close()


def test_unmark_known_removes_pending_reviews(client):
    profile = "words-unmark"
    d = _import_plan(client, profile)
    tid = _tasks(profile)["tWords"]["id"]
    client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana", "date": d(0), "source_task_id": tid})
    r = client.request("DELETE", "/api/words/known", json={"profile_id": profile, "word": "banana"})
    assert r.status_code == 200, r.text
    assert r.json()["removed_reviews"] == 3
    assert _word_map(client, profile, d)["banana"]["status"] == "learning"
    conn = db.connect()
    assert db.get_reviews(conn, profile) == []
    conn.close()


def test_review_feedback_increments_word_review_count(client):
    profile = "words-review"
    d = _import_plan(client, profile)
    tid = _tasks(profile)["tWords"]["id"]
    client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana", "date": d(0), "source_task_id": tid})
    conn = db.connect()
    review = db.get_reviews(conn, profile)[0]
    conn.close()
    r = client.post("/api/study/log", json={
        "profile_id": profile, "review_id": review["id"], "action": "review",
        "result": "remember", "date": review["due_date"],
    })
    assert r.status_code == 200, r.text
    word = _word_map(client, profile, d)["banana"]
    assert word["review_count"] == 1
    assert word["next_due_at"]


def test_locked_plan_rejects_word_writes(client):
    profile = "words-lock"
    d = _import_plan(client, profile)
    db.set_plan_lock(profile, True)
    try:
        r = client.post("/api/words/known", json={
            "profile_id": profile, "word": "banana", "date": d(0)})
        assert r.status_code == 423, r.text
    finally:
        db.set_plan_lock(profile, False)


def test_empty_word_rejected(client):
    profile = "words-empty"
    _import_plan(client, profile)
    r = client.post("/api/words/known", json={"profile_id": profile, "word": "  "})
    assert r.status_code == 400
