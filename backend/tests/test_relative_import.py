"""相对排程导入：从导入当天起按中国工作日排课，自动跳过周末与法定假日。"""

from datetime import date, timedelta

from fastapi.testclient import TestClient

from app import calendar_cn, db
from app.main import app
from app.models import PlanIn


def _payload(plan_id: str, task_ids, profile_id="rel-kid"):
    return {
        "plan_id": plan_id,
        "plan_version": 1,
        "profile_id": profile_id,
        "daily_budget_min": 30,
        "relative_schedule": True,
        "days": [
            {"tasks": [{"id": tid, "kind": "audio", "title": tid, "duration_min": 5}]}
            for tid in task_ids
        ],
    }


def test_workday_rules_follow_state_council():
    """周末跳过；调休补班的周末算工作日；法定假日即使在工作日也跳过。"""
    assert calendar_cn.is_workday(date(2026, 12, 12)) is False  # 周六
    assert calendar_cn.is_workday(date(2026, 12, 13)) is False  # 周日
    assert calendar_cn.is_workday(date(2027, 1, 1)) is False   # 元旦
    assert calendar_cn.is_workday(date(2027, 10, 1)) is False  # 国庆
    assert calendar_cn.is_workday(date(2027, 1, 31)) is True   # 春节调休补班（周日）
    assert calendar_cn.is_workday(date(2027, 5, 8)) is True    # 劳动节调休补班（周六）


def test_relative_schedule_skips_weekend_and_holiday():
    plan = PlanIn(**_payload("p", ["a", "b", "c"]))
    calendar_cn.apply_relative_schedule(plan, date(2026, 12, 31))
    # 12/31 周四 → 1/1 元旦、1/2~1/3 周末跳过 → 1/4、1/5
    assert [d.date for d in plan.days] == [
        date(2026, 12, 31), date(2027, 1, 4), date(2027, 1, 5)]
    assert {date(2027, 1, 1), date(2027, 1, 2), date(2027, 1, 3)} <= set(plan.rest_dates)
    assert plan.start_date == date(2026, 12, 31)
    assert plan.end_date == date(2027, 1, 5)
    assert plan.hard_deadline is None


def test_make_up_weekend_is_a_school_day():
    plan = PlanIn(**_payload("p", ["a", "b", "c"]))
    calendar_cn.apply_relative_schedule(plan, date(2027, 5, 8))
    # 5/8 周六调休上班 → 正常排课；5/9 周日跳过
    assert [d.date for d in plan.days] == [
        date(2027, 5, 8), date(2027, 5, 10), date(2027, 5, 11)]
    assert date(2027, 5, 9) in plan.rest_dates


def test_api_relative_import_and_info():
    with TestClient(app) as c:
        r = c.post("/api/plan/import", json=_payload("rel-plan", ["t1", "t2", "t3"]))
        assert r.status_code == 200, r.text
        assert r.json()["created"] == 3

        info = c.get("/api/plan/info", params={"profile_id": "rel-kid"}).json()
        assert info["relative_schedule"] is True
        assert date.fromisoformat(info["start_date"]) == calendar_cn.next_workday(date.today())

        conn = db.connect()
        rows = conn.execute(
            "SELECT DISTINCT task_date FROM tasks WHERE profile_id=? ORDER BY task_date",
            ("rel-kid",)).fetchall()
        conn.close()
        assert len(rows) == 3
        for row in rows:
            assert calendar_cn.is_workday(date.fromisoformat(row["task_date"]))
        for s in info["rest_dates"]:
            assert not calendar_cn.is_workday(date.fromisoformat(s))


def test_old_json_with_fixed_dates_is_remapped():
    """旧课表文件不用改：开启相对排程后原有日期/rest/hard_deadline 全部忽略。"""
    payload = _payload("old-json", ["t1", "t2"])
    payload.update({
        "start_date": "2020-01-01",
        "end_date": "2020-01-02",
        "rest_dates": ["2020-01-01"],
        "hard_deadline": "2020-01-03",
    })
    payload["days"][0]["date"] = "2020-01-01"
    payload["days"][1]["date"] = "2020-01-02"

    with TestClient(app) as c:
        r = c.post("/api/plan/import", json=payload)
        assert r.status_code == 200, r.text
        info = c.get("/api/plan/info", params={"profile_id": "rel-kid"}).json()
        assert date.fromisoformat(info["start_date"]) == calendar_cn.next_workday(date.today())
        assert info["hard_deadline"] is None
        assert all(date.fromisoformat(s) >= date.today() for s in info["rest_dates"])


def test_fixed_date_mode_still_available():
    today = date.today()
    payload = {
        "plan_id": "fixed-plan",
        "plan_version": 1,
        "profile_id": "fixed-kid",
        "daily_budget_min": 30,
        "relative_schedule": False,
        "start_date": today.isoformat(),
        "end_date": (today + timedelta(days=2)).isoformat(),
        "days": [{"date": today.isoformat(), "tasks": [
            {"id": "fx1", "kind": "audio", "title": "fx1", "duration_min": 5}]}],
    }
    with TestClient(app) as c:
        r = c.post("/api/plan/import", json=payload)
        assert r.status_code == 200, r.text
        info = c.get("/api/plan/info", params={"profile_id": "fixed-kid"}).json()
        assert info["relative_schedule"] is False
        assert info["start_date"] == today.isoformat()
