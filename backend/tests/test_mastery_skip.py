"""词包全已会 → 跳过媒体任务（纯词级、动态计算）。

验收：
- 任务词包里所有词都 known 时，该新学任务不进今日列表（媒体不播），
  但任务状态/课表日期不动，撤销已会后自动恢复。
- 混编词包（部分已会）不误杀：任务照播，只是不派生已会词的复习。
- 无词包的媒体任务、复习任务不受影响。
"""
from datetime import date, timedelta

from app import db


def _import(client, profile):
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    payload = {
        "plan_id": f"{profile}-plan", "plan_version": 1, "profile_id": profile,
        "start_date": d(0), "end_date": d(2),
        "daily_budget_min": 120, "max_budget_min": 180, "buffer_days": 0,
        "days": [
            {"date": d(0), "tasks": [
                {"id": "packFull", "kind": "video", "title": "全已会词包视频", "duration_min": 5,
                 "meta": {"words": ["banana·T1", "apple·T1"]}},
                {"id": "packMix", "kind": "audio", "title": "混编词包音频", "duration_min": 5,
                 "meta": {"words": ["dog·T1", "cat·T1"]}},
                {"id": "plainVideo", "kind": "video", "title": "无词包视频", "duration_min": 5},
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


def _today(client, profile, d):
    r = client.get("/api/plan/today", params={"profile_id": profile, "date": d(0)})
    assert r.status_code == 200, r.text
    return r.json()


def _mark(client, profile, word, date_str, task_id):
    r = client.post("/api/words/known", json={
        "profile_id": profile, "word": word, "date": date_str,
        "source_task_id": task_id,
    })
    assert r.status_code == 200, r.text


def _unmark(client, profile, word):
    r = client.request("DELETE", "/api/words/known", json={
        "profile_id": profile, "word": word,
    })
    assert r.status_code == 200, r.text


def test_full_known_pack_skips_media_and_unmark_restores(client):
    """词包全部已会 → 媒体视频跳过；撤销一个词 → 视频自动回来。"""
    profile = "skip-full"
    d = _import(client, profile)
    pack = _tasks(profile)

    body = _today(client, profile, d)
    ids = {i["id"] for i in body["items"] if i["type"] == "task"}
    assert {pack["packFull"]["id"], pack["packMix"]["id"],
            pack["plainVideo"]["id"]} <= ids

    _mark(client, profile, "banana·T1", d(0), pack["packFull"]["id"])
    _mark(client, profile, "apple·T1", d(0), pack["packFull"]["id"])

    body = _today(client, profile, d)
    ids = {i["id"] for i in body["items"] if i["type"] == "task"}
    assert pack["packFull"]["id"] not in ids          # 全已会词包的媒体被跳过
    assert pack["packMix"]["id"] in ids and pack["plainVideo"]["id"] in ids
    assert pack["packFull"]["id"] in body["mastery_skipped"]

    # 任务状态与课表日期都没被改动
    after = _tasks(profile)
    assert after["packFull"]["status"] == pack["packFull"]["status"]
    assert after["packFull"]["task_date"] == pack["packFull"]["task_date"]

    # 撤销一个词：词包不再全已会，媒体自动恢复
    _unmark(client, profile, "banana·T1")
    body = _today(client, profile, d)
    ids = {i["id"] for i in body["items"] if i["type"] == "task"}
    assert pack["packFull"]["id"] in ids
    assert pack["packFull"]["id"] not in body["mastery_skipped"]


def test_partial_known_pack_keeps_media(client):
    """混编词包只有一个词已会 → 媒体照播，不误杀。"""
    profile = "skip-mix"
    d = _import(client, profile)
    pack = _tasks(profile)

    _mark(client, profile, "dog·T1", d(0), pack["packMix"]["id"])
    body = _today(client, profile, d)
    ids = {i["id"] for i in body["items"] if i["type"] == "task"}
    assert pack["packMix"]["id"] in ids
    assert pack["packMix"]["id"] not in body["mastery_skipped"]


def test_review_words_do_not_trigger_skip(client):
    """review_words 里的词已会，不应让新学任务被跳过。"""
    profile = "skip-review-safe"
    today = date.today()
    d = lambda n: (today + timedelta(days=n)).isoformat()
    payload = {
        "plan_id": f"{profile}-plan", "plan_version": 1, "profile_id": profile,
        "start_date": d(0), "end_date": d(1),
        "daily_budget_min": 60, "max_budget_min": 90, "buffer_days": 0,
        "days": [{"date": d(0), "tasks": [
            {"id": "onlyReview", "kind": "video", "title": "仅复习词", "duration_min": 5,
             "meta": {"review_words": ["milk·T1"]}},
        ]}],
    }
    r = client.post("/api/plan/import", json=payload)
    assert r.status_code == 200, r.text
    row = _tasks(profile)["onlyReview"]

    _mark(client, profile, "milk·T1", d(0), row["id"])
    body = _today(client, profile, d)
    ids = {i["id"] for i in body["items"] if i["type"] == "task"}
    assert row["id"] in ids
    assert row["id"] not in body["mastery_skipped"]
