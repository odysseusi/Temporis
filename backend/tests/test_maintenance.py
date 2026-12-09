"""后台分类格式化：任务可删，复习与固化词只重置/重建。"""
from datetime import date, timedelta

from app import db


def _import_plan(client, profile, version, word):
    db.upsert_profile(profile, profile)
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    payload = {
        "plan_id": "kids-en-pilot",
        "plan_version": version,
        "profile_id": profile,
        "start_date": d(0),
        "end_date": d(1),
        "daily_budget_min": 40,
        "max_budget_min": 60,
        "buffer_days": 0,
        "days": [
            {"date": d(0), "tasks": [
                {"id": "tWords", "kind": "video", "title": f"词包 v{version}",
                 "duration_min": 10, "meta": {"words": [f"{word}·T1"]}},
                {"id": "tNext", "kind": "audio", "title": f"明日 v{version}",
                 "duration_min": 5},
            ]},
        ],
    }
    r = client.post("/api/plan/import", json=payload)
    assert r.status_code == 200, r.text
    return r.json()


def _raw_tasks(profile):
    conn = db.connect()
    try:
        return [
            dict(r) for r in conn.execute(
                "SELECT id, version, task_key, status FROM tasks WHERE profile_id=?",
                (profile,)
            ).fetchall()
        ]
    finally:
        conn.close()


def _maintain(client, kind, profile, confirm=True):
    return client.post(f"/api/admin/maintenance/{kind}", json={
        "profile_id": profile, "confirm": confirm,
    })


def test_purge_tasks_keeps_mastery_reviews_and_review_tombstone(client, tmp_path, monkeypatch):
    monkeypatch.setenv("TEMPORIS_BACKUP_DIR", str(tmp_path))
    profile = "maint-purge"
    first = _import_plan(client, profile, 1, "banana")
    assert first["superseded_tasks_archived"] == 0
    conn = db.connect()
    old_tid = conn.execute(
        "SELECT id FROM tasks WHERE profile_id=? AND version=1 AND task_key='tWords'",
        (profile,)
    ).fetchone()[0]
    conn.close()
    r = client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana·T1",
        "date": date.today().isoformat(), "source_task_id": old_tid,
    })
    assert r.status_code == 200, r.text
    _import_plan(client, profile, 2, "apple")

    r = _maintain(client, "tasks", profile)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["result"]["tasks_deleted"] == 3
    assert body["result"]["tasks_archived"] == 1

    tasks = _raw_tasks(profile)
    # 只有被 word_mastery.source_task_id 引用的旧词包任务保留为墓碑。
    assert len(tasks) == 1
    assert tasks[0]["version"] == 1 and tasks[0]["task_key"] == "tWords"
    assert tasks[0]["status"] == "archived"

    conn = db.connect()
    try:
        assert db.get_word_mastery(conn, profile, "banana")["status"] == "known"
        assert len(db.get_reviews(conn, profile)) == 3
        assert any(x["result"] == "known" for x in db.get_logs(conn, profile))
    finally:
        conn.close()


def test_rebuild_reviews_keeps_done_history_and_counts(client, tmp_path, monkeypatch):
    monkeypatch.setenv("TEMPORIS_BACKUP_DIR", str(tmp_path))
    profile = "maint-reviews"
    _import_plan(client, profile, 1, "banana")
    conn = db.connect()
    tid = conn.execute(
        "SELECT id FROM tasks WHERE profile_id=? AND task_key='tWords'", (profile,)
    ).fetchone()[0]
    conn.close()
    assert client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana", "date": date.today().isoformat(),
        "source_task_id": tid,
    }).status_code == 200

    conn = db.connect()
    try:
        first_id = conn.execute(
            "SELECT id FROM reviews WHERE profile_id=? ORDER BY id LIMIT 1", (profile,)
        ).fetchone()[0]
        conn.execute("UPDATE reviews SET status='done' WHERE id=?", (first_id,))
        conn.execute("UPDATE word_mastery SET review_count=7 WHERE profile_id=?", (profile,))
        conn.commit()
    finally:
        conn.close()

    r = _maintain(client, "reviews", profile)
    assert r.status_code == 200, r.text
    body = r.json()["result"]
    assert body == {"pending_removed": 2, "reviews_created": 3, "known_words": 1}

    conn = db.connect()
    try:
        rows = db.get_reviews(conn, profile)
        assert len(rows) == 4  # 1 条已完成历史 + 3 条重建
        assert sum(1 for x in rows if x["status"] == "done") == 1
        assert sum(1 for x in rows if x["status"] == "pending") == 3
        assert all(x["word_key"] == "banana" for x in rows)
        assert db.get_word_mastery(conn, profile, "banana")["review_count"] == 7
    finally:
        conn.close()


def test_reset_mastery_keeps_word_row_and_history(client, tmp_path, monkeypatch):
    monkeypatch.setenv("TEMPORIS_BACKUP_DIR", str(tmp_path))
    profile = "maint-mastery"
    _import_plan(client, profile, 1, "banana")
    conn = db.connect()
    tid = conn.execute(
        "SELECT id FROM tasks WHERE profile_id=? AND task_key='tWords'", (profile,)
    ).fetchone()[0]
    conn.close()
    assert client.post("/api/words/known", json={
        "profile_id": profile, "word": "banana", "date": date.today().isoformat(),
        "source_task_id": tid,
    }).status_code == 200

    conn = db.connect()
    try:
        conn.execute("UPDATE word_mastery SET review_count=5 WHERE profile_id=?", (profile,))
        conn.commit()
    finally:
        conn.close()

    r = _maintain(client, "mastery", profile)
    assert r.status_code == 200, r.text
    assert r.json()["result"] == {"words_reset": 1, "reviews_removed": 3}

    conn = db.connect()
    try:
        row = db.get_word_mastery(conn, profile, "banana")
        assert row["status"] == "learning"
        assert row["review_count"] == 5
        assert row["known_at"] is None
        assert db.get_reviews(conn, profile) == []
    finally:
        conn.close()


def test_maintenance_requires_confirm(client, tmp_path, monkeypatch):
    monkeypatch.setenv("TEMPORIS_BACKUP_DIR", str(tmp_path))
    profile = "maint-confirm"
    _import_plan(client, profile, 1, "banana")
    r = _maintain(client, "tasks", profile, confirm=False)
    assert r.status_code == 400
    assert "confirm" in r.json()["detail"]
