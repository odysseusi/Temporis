"""pytest 全局夹具（P8）。

关键：必须在 import app 之前设置 TEMPORIS_DB_PATH / 鉴权环境变量，
因为 app.state 在模块导入时即读取这些值。用 conftest 顶层设置（收集阶段最早），
保证后续所有测试模块 import app 时拿到的是临时库与测试配置。
"""
import os
import sys
from pathlib import Path

import pytest

BASE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BASE))

# 收集阶段即设定：临时库 + 关闭鉴权（鉴权本身由 test_auth.py 单独覆盖）
os.environ["TEMPORIS_DB_PATH"] = str(BASE / ".pytest-tmp" / "test.db")
os.environ["TEMPORIS_AUTH_DISABLED"] = "1"
os.environ["XIAOMUSIC_DISABLE"] = "1"
os.environ.setdefault("TZ", "Asia/Shanghai")

from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402
from app import db as _db  # noqa: E402
from app import broadcast as _broadcast  # noqa: E402
from app import recalc_daily as _recalc  # noqa: E402


@pytest.fixture(autouse=True)
def _no_background_threads(monkeypatch):
    """测试期间禁用后台线程：它们持有 DB 连接，会与清库/并发测试争锁。"""
    monkeypatch.setattr(_broadcast, "start", lambda: None)
    monkeypatch.setattr(_recalc, "start", lambda: None)


@pytest.fixture(autouse=True)
def _fresh_db():
    """每个测试前用 SQL 清空所有表（不删文件），测试之间完全隔离。

    不用 unlink 删库文件：CI/沙箱环境可能对文件删除有限制，且 WAL 模式下
    删主库而残留 -wal/-shm 会导致后续连接变成 readonly。
    """
    # 库与 schema 在模块顶部 import app.main 时已由 db.init_db() 建好，
    # 这里只清空业务数据表；保留 schema_version，避免重复跑迁移。
    import time
    conn = None
    for attempt in range(5):  # 后台线程可能短暂持锁，重试
        try:
            conn = _db.connect()
            conn.execute("BEGIN IMMEDIATE")
            break
        except Exception:
            if conn is not None:
                conn.close()
                conn = None
            time.sleep(0.2)
    if conn is None:
        raise RuntimeError("无法取得测试库写锁")
    try:
        tables = [r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' "
            "AND name NOT LIKE 'sqlite_%' AND name != 'schema_version'").fetchall()]
        for t in tables:
            conn.execute(f'DELETE FROM "{t}"')
        if conn.execute(
                "SELECT count(*) FROM sqlite_master WHERE type='table' AND name='sqlite_sequence'"
        ).fetchone()[0]:
            conn.execute("DELETE FROM sqlite_sequence")
        # 补回种子档案，保持与 init_db 后一致的状态
        conn.execute("INSERT INTO profiles (id, name, color) VALUES ('p-kids', '可可', 'violet')")
        conn.commit()
    finally:
        conn.close()
    yield


@pytest.fixture
def client():
    with TestClient(app) as c:
        yield c


@pytest.fixture
def seed_plan():
    """导入一份两天的测试课表，返回 (plan_id, profile_id)。"""
    from datetime import date, timedelta

    with TestClient(app) as c:
        today = date.today()
        payload = {
            "plan_id": "pytest-plan",
            "plan_version": 1,
            "profile_id": "pytest-kid",
            "start_date": today.isoformat(),
            "end_date": (today + timedelta(days=2)).isoformat(),
            "daily_budget_min": 40,
            "max_budget_min": 60,
            "buffer_days": 1,
            "days": [
                {"date": today.isoformat(), "tasks": [
                    {"id": "t1", "kind": "video", "title": "视频1", "duration_min": 10},
                    {"id": "t2", "kind": "audio", "title": "音频1", "duration_min": 10},
                ]},
                {"date": (today + timedelta(days=1)).isoformat(), "tasks": [
                    {"id": "t3", "kind": "document", "title": "绘本1", "duration_min": 10},
                ]},
            ],
        }
        r = c.post("/api/plan/import", json=payload)
        assert r.status_code == 200, r.text
    return "pytest-plan", "pytest-kid"
