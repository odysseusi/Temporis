"""重复导入课表：旧版本任务归档，词级掌握与历史记录保留。

验收重点：
- 导入新版本后，旧版本任务不再进入今日任务、词包、统计和日历；
- 旧任务行本身保留，reviews / logs 的历史引用不失效；
- word_mastery 与词级复习不受课表重导影响；
- 同版本重复导入直接覆盖：旧任务归档并腾出 task_key，新任务重建，已会词保留。
"""
from datetime import date, timedelta

from app import db


def _payload(profile, version, word, task_id="tWords"):
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    return {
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
                {"id": task_id, "kind": "video", "title": f"词包 v{version}",
                 "duration_min": 10, "meta": {"words": [f"{word}·T1"]}},
            ]},
            {"date": d(1), "tasks": [
                {"id": f"tNext{version}", "kind": "audio", "title": f"明日 v{version}",
                 "duration_min": 5},
            ]},
        ],
    }


def _raw_tasks(profile):
    conn = db.connect()
    try:
        return {
            (r["version"], r["task_key"]): dict(r)
            for r in conn.execute(
                "SELECT * FROM tasks WHERE profile_id=?", (profile,)
            ).fetchall()
        }
    finally:
        conn.close()


def _words(client, profile):
    r = client.get("/api/words", params={
        "profile_id": profile, "date": date.today().isoformat(),
    })
    assert r.status_code == 200, r.text
    return [i["word"] for i in r.json()["items"]]


def test_import_new_version_archives_old_tasks_and_keeps_word_mastery(client):
    profile = "supersede-import"
    assert client.post("/api/plan/import", json=_payload(profile, 1, "old")).status_code == 200
    old_task_id = _raw_tasks(profile)[(1, "tWords")]["id"]

    # 旧词先标已会：重导课表不能把孩子的掌握状态清掉。
    r = client.post("/api/words/known", json={
        "profile_id": profile, "word": "old·T1",
        "date": date.today().isoformat(), "source_task_id": old_task_id,
    })
    assert r.status_code == 200, r.text
    conn = db.connect()
    assert len(db.get_reviews(conn, profile)) == 3
    conn.close()

    r = client.post("/api/plan/import", json=_payload(profile, 2, "new"))
    assert r.status_code == 200, r.text
    assert r.json()["superseded_tasks_archived"] == 2

    tasks = _raw_tasks(profile)
    assert tasks[(1, "tWords")]["status"] == "archived"
    assert tasks[(1, "tNext1")]["status"] == "archived"
    assert tasks[(2, "tWords")]["status"] == "pending"
    assert tasks[(2, "tNext2")]["status"] == "pending"

    # 常规查询、今日词包都只看当前版本。
    conn = db.connect()
    try:
        assert {(t["version"], t["task_key"]) for t in db.get_tasks(conn, profile)} == {
            (2, "tWords"), (2, "tNext2")}
        assert {(t["version"], t["task_key"]) for t in db.get_tasks(
            conn, profile, statuses=("archived",), include_archived=True)} == {
                (1, "tWords"), (1, "tNext1")}
        mastery = db.get_word_mastery(conn, profile, "old")
        assert mastery["status"] == "known"
        assert len(db.get_reviews(conn, profile)) == 3
    finally:
        conn.close()
    assert _words(client, profile) == ["new"]


def test_same_version_import_rebuilds_tasks_and_keeps_mastery(client):
    profile = "supersede-duplicate"
    first = client.post("/api/plan/import", json=_payload(profile, 3, "stay"))
    assert first.status_code == 200, first.text
    old_task_id = _raw_tasks(profile)[(3, "tWords")]["id"]

    # 旧词先标已会：同版本覆盖不能把孩子的掌握状态清掉。
    r = client.post("/api/words/known", json={
        "profile_id": profile, "word": "stay·T1",
        "date": date.today().isoformat(), "source_task_id": old_task_id,
    })
    assert r.status_code == 200, r.text

    second = client.post("/api/plan/import", json=_payload(profile, 3, "new"))
    assert second.status_code == 200, second.text
    body = second.json()
    assert body["duplicate"] is False
    assert body["replaced"] is True
    assert body["replaced_tasks_archived"] == 2

    tasks = _raw_tasks(profile)
    # 旧任务归档且 task_key 让位（行与 id 保留，复习引用仍有效）。
    archived = [t for t in tasks.values() if t["status"] == "archived"]
    assert len(archived) == 2
    assert all("__archived_" in t["task_key"] for t in archived)
    assert any(t["id"] == old_task_id for t in archived)
    # 新任务用原 task_key 落库，今日词包只显示新词。
    active = [t for t in tasks.values() if t["status"] != "archived"]
    assert {t["task_key"] for t in active} == {"tWords", "tNext3"}
    assert all(t["id"] != old_task_id for t in active)

    conn = db.connect()
    try:
        assert db.get_word_mastery(conn, profile, "stay")["status"] == "known"
        assert len(db.get_reviews(conn, profile)) == 3
    finally:
        conn.close()
    assert _words(client, profile) == ["new"]


def test_same_version_import_twice_stays_idempotent_for_word_pack(client):
    """连续覆盖同一版本，词包始终只有最新那份，不累加旧词。"""
    profile = "supersede-repeat"
    assert client.post("/api/plan/import", json=_payload(profile, 4, "one")).status_code == 200
    assert client.post("/api/plan/import", json=_payload(profile, 4, "two")).status_code == 200
    third = client.post("/api/plan/import", json=_payload(profile, 4, "three"))
    assert third.status_code == 200, third.text
    assert third.json()["replaced"] is True
    assert third.json()["created"] == 2
    assert _words(client, profile) == ["three"]
    assert len([t for t in _raw_tasks(profile).values() if t["status"] != "archived"]) == 2


def test_v7_migration_archives_tasks_outside_active_plan(client):
    """升级前遗留的多版本数据，在后端启动时自动归档。"""
    profile = "supersede-migration"
    assert client.post("/api/plan/import", json=_payload(profile, 1, "old")).status_code == 200
    assert client.post("/api/plan/import", json=_payload(profile, 2, "new")).status_code == 200

    conn = db.connect()
    try:
        # 模拟旧库：v7 归档迁移尚未执行（导入接口已归档的先手工还原）。
        # 删掉 7 及之后的所有版本记录，让 _migrate 从 v6 状态重新跑到最新。
        conn.execute("UPDATE tasks SET status='pending' WHERE profile_id=?", (profile,))
        conn.execute("DELETE FROM schema_version WHERE version>=7")
        db._migrate(conn)
        conn.commit()
        rows = conn.execute(
            "SELECT task_key, version, status FROM tasks WHERE profile_id=? "
            "ORDER BY task_key", (profile,)
        ).fetchall()
        assert [dict(r) for r in rows] == [
            {"task_key": "tNext1", "version": 1, "status": "archived"},
            {"task_key": "tNext2", "version": 2, "status": "pending"},
            {"task_key": "tWords", "version": 1, "status": "archived"},
            {"task_key": "tWords", "version": 2, "status": "pending"},
        ]
    finally:
        conn.close()
    assert _words(client, profile) == ["new"]
