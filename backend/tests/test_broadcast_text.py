import json
from datetime import date

from app import broadcast, db


class _FakeConn:
    def close(self):
        pass


def test_compose_text_uses_theme_and_words(monkeypatch):
    items = [
        {
            "type": "task", "id": 1, "title": "视频 banana", "kind": "video",
            "status": "pending",
            "meta": {
                "theme": "食物与饮品",
                "words": ["banana·T1", "apple·T2", "banana"],
                "review_words": [],
            },
        },
        {
            "type": "review", "id": 2, "title": "复习", "kind": "audio",
            "status": "pending", "source_task_id": 9,
        },
    ]
    monkeypatch.setattr(
        broadcast.scheduler, "build_today",
        lambda profile_id, when: {"items": items},
    )
    monkeypatch.setattr(broadcast.db, "connect", lambda: _FakeConn())
    monkeypatch.setattr(broadcast.db, "get_setting", lambda key: None)
    monkeypatch.setattr(
        broadcast.db, "get_task",
        lambda conn, task_id: {
            "meta": json.dumps({"words": ["milk·T1"], "review_words": ["bean·T1·复现"]})
        },
    )

    text = broadcast.compose_text("p-kids")
    assert "今天学习的主题是‘食物与饮品’" in text
    assert "今天要学习的单词是banana、apple" in text
    assert "复习的单词是：milk、bean" in text


def test_compose_text_falls_back_to_task_titles(monkeypatch):
    items = [{
        "type": "task", "id": 1, "title": "绘本 小红帽", "kind": "document",
        "status": "pending", "meta": {},
    }]
    monkeypatch.setattr(
        broadcast.scheduler, "build_today",
        lambda profile_id, when: {"items": items},
    )

    text = broadcast.compose_text("p-kids")
    assert "今天要学习1项" in text
    assert "绘本小红帽" in text


def test_plan_day_words_propagate_to_task_meta(client):
    today = date.today().isoformat()
    payload = {
        "plan_id": "words-plan",
        "plan_version": 1,
        "profile_id": "p-words",
        "start_date": today,
        "end_date": today,
        "daily_budget_min": 40,
        "days": [{
            "date": today,
            "theme": "食物与饮品",
            "words": ["banana", "apple"],
            "review_words": ["milk"],
            "tasks": [{
                "id": "w1", "kind": "video", "title": "视频1", "duration_min": 10,
            }],
        }],
    }
    r = client.post("/api/plan/import", json=payload)
    assert r.status_code == 200, r.text

    conn = db.connect()
    try:
        tasks = db.get_tasks(conn, "p-words", today)
    finally:
        conn.close()
    assert len(tasks) == 1
    meta = json.loads(tasks[0]["meta"])
    assert meta["theme"] == "食物与饮品"
    assert meta["words"] == ["banana", "apple"]
    assert meta["review_words"] == ["milk"]


def _word_items():
    return [{
        "type": "task", "id": 1, "title": "视频 banana", "kind": "video",
        "status": "pending",
        "meta": {"theme": "食物与饮品", "words": ["banana·T1", "apple·T2"], "review_words": []},
    }]


def test_custom_template_renders_placeholders(monkeypatch):
    monkeypatch.setattr(
        broadcast.scheduler, "build_today", lambda profile_id, when: {"items": _word_items()}
    )
    tpl = "今日主题：{theme}。\n单词：{words}。\n日期：{date}。"
    monkeypatch.setattr(
        broadcast.db, "get_setting",
        lambda key: tpl if key == "broadcast_template" else None,
    )
    today = date.today()
    text = broadcast.compose_text("p-kids")
    assert "今日主题：食物与饮品。" in text
    assert "单词：banana、apple。" in text
    assert f"日期：{today.month}月{today.day}日。" in text


def test_template_skips_empty_placeholder_lines(monkeypatch):
    items = _word_items()
    items[0]["meta"] = {"theme": "", "words": ["banana"], "review_words": []}
    monkeypatch.setattr(
        broadcast.scheduler, "build_today", lambda profile_id, when: {"items": items}
    )
    tpl = "主题：{theme}。\n单词：{words}。"
    monkeypatch.setattr(
        broadcast.db, "get_setting",
        lambda key: tpl if key == "broadcast_template" else None,
    )
    text = broadcast.compose_text("p-kids")
    assert "主题：" not in text
    assert "单词：banana。" in text


def test_validate_template_rejects_unknown_placeholder():
    try:
        broadcast.validate_template("你好 {unknown}")
    except ValueError as e:
        assert "unknown" in str(e)
    else:
        raise AssertionError("未知占位符应报错")


def test_validate_template_empty_restores_default():
    assert broadcast.validate_template("   ") == broadcast.DEFAULT_TEMPLATE
