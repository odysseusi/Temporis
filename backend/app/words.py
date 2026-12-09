"""词级掌握状态：逐词「已会」与任务粒度彻底解耦。

当前课表把词以字符串数组放在任务 meta（如 ["banana·T1", "bean·T1·复现"]），
没有词级主键。这里给每个 (profile_id, word_key) 建一行掌握状态：

- 点 banana「已会」只改 banana 这一行，不动 tasks.status、不动任务日期，
  因此同日其他词与视频/音频照常学，也不会触发任务级 skip 的整体前移；
- 已会的词排入与任务级 skip 相同的 7/30/120 天长期复习池，
  复习记录带 word_key，反馈时由 scheduler.review_done 累计 review_count；
- 取消已会删除该词尚未完成的复习，保留历史复习计数。
"""
import json
import re
from datetime import date, timedelta

from . import db, scheduler

_TIER_RE = re.compile(r"T[123]", re.IGNORECASE)


def parse_word_token(token: str):
    """'banana·T1' → ('banana', 'T1')；'bean·T1·复现' → ('bean', 'T1')。"""
    parts = [p.strip() for p in str(token or "").split("·") if p.strip()]
    word = parts[0] if parts else ""
    tier = ""
    for part in parts[1:]:
        m = _TIER_RE.fullmatch(part)
        if m:
            tier = m.group(0).upper()
            break
    return word, tier


def word_key(word: str) -> str:
    """掌握状态的唯一键：去首尾空白、合并内部空格、统一小写。"""
    return re.sub(r"\s+", " ", str(word or "").strip()).lower()


def _meta(task) -> dict:
    raw = task.get("meta") if task else "{}"
    if isinstance(raw, dict):
        return raw
    try:
        value = json.loads(raw or "{}")
    except (ValueError, TypeError):
        return {}
    return value if isinstance(value, dict) else {}


def mark_known(profile_id: str, token: str, when: date, tier: str = "",
               source_task_id: int = 0, note: str = ""):
    """把单个词标记为已会，并派 7/30/120 天复习。重复调用幂等。"""
    word, parsed_tier = parse_word_token(token)
    key = word_key(word)
    if not key:
        raise ValueError("词不能为空")
    tier = (tier or parsed_tier or "").upper()

    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        row = conn.execute(
            "SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?",
            (profile_id, key),
        ).fetchone()
        if row and row["status"] == "known":
            conn.commit()
            return {"ok": True, "word": row["word"], "tier": row["tier"],
                    "status": "known", "review_due": [], "already": True}

        plan = db.get_active_plan(conn, profile_id)
        plan_id = (plan["plan_id"] if plan else "") or profile_id
        if row:
            conn.execute(
                "UPDATE word_mastery SET word=?, tier=?, status='known', known_at=?, "
                "next_due_at=?, source_task_id=?, updated_at=datetime('now') "
                "WHERE profile_id=? AND word_key=?",
                (word, tier, when.isoformat(), (when + timedelta(days=7)).isoformat(),
                 source_task_id, profile_id, key),
            )
        else:
            conn.execute(
                "INSERT INTO word_mastery "
                "(profile_id, word_key, word, tier, status, known_at, next_due_at, "
                " source_task_id, created_at, updated_at) "
                "VALUES (?,?,?,?, 'known', ?, ?, ?, datetime('now'), datetime('now'))",
                (profile_id, key, word, tier, when.isoformat(),
                 (when + timedelta(days=7)).isoformat(), source_task_id),
            )

        due_dates = []
        # 先清掉该词学习阶段未完成的复习，避免「短档复习 + 长档复习」并存。
        conn.execute(
            "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
            (profile_id, key),
        )
        for interval, idx in scheduler.KNOWN_REVIEW_PLAN:
            due = when + timedelta(days=interval)
            db.insert_review(
                conn, plan_id, profile_id, int(source_task_id or 0), due,
                interval, idx, scheduler.REVIEW_DURATION_MIN, [], commit=False,
                word_key=key,
            )
            due_dates.append(due.isoformat())
        db.insert_log(conn, profile_id, when.isoformat(), None, None,
                      "skip", "known", note or f"逐词已会：{word}", commit=False)
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {"ok": True, "word": word, "tier": tier, "status": "known",
            "review_due": due_dates, "already": False}


def unmark_known(profile_id: str, token: str):
    """取消逐词已会：状态回到 learning，清掉该词未完成的复习。"""
    word, _ = parse_word_token(token)
    key = word_key(word)
    if not key:
        raise ValueError("词不能为空")

    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        row = conn.execute(
            "SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?",
            (profile_id, key),
        ).fetchone()
        if not row or row["status"] != "known":
            conn.commit()
            return {"ok": True, "word": row["word"] if row else word,
                    "status": "learning", "removed_reviews": 0, "already": True}
        cur = conn.execute(
            "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
            (profile_id, key),
        )
        removed = cur.rowcount
        conn.execute(
            "UPDATE word_mastery SET status='learning', known_at=NULL, next_due_at=NULL, "
            "updated_at=datetime('now') WHERE profile_id=? AND word_key=?",
            (profile_id, key),
        )
        db.insert_log(conn, profile_id, date.today().isoformat(), None, None,
                      "skip", "unmark", f"取消逐词已会：{row['word']}", commit=False)
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {"ok": True, "word": row["word"], "status": "learning",
            "removed_reviews": removed, "already": False}


def list_words(profile_id: str, when: date):
    """当天词包：从任务 meta 汇总新学词/复习词，附上每词的掌握状态。

    只读取任务，不改动任务状态。已会词仍返回（status=known），由端侧决定
    是过滤还是标记，便于三端分阶段接入。
    """
    conn = db.connect()
    try:
        tasks = db.get_tasks(conn, profile_id, when.isoformat(),
                             ("pending", "in_progress", "done"))
        mastery = {
            r["word_key"]: dict(r)
            for r in conn.execute(
                "SELECT * FROM word_mastery WHERE profile_id=?", (profile_id,)
            ).fetchall()
        }
        items = []
        seen = set()
        for task in tasks:
            meta = _meta(task)
            for group, field in (("learn", "words"), ("review", "review_words")):
                for token in meta.get(field) or []:
                    word, tier = parse_word_token(token)
                    key = word_key(word)
                    if not key or (group, key) in seen:
                        continue
                    seen.add((group, key))
                    state = mastery.get(key)
                    items.append({
                        "word": word,
                        "word_key": key,
                        "tier": tier,
                        "group": group,
                        "status": state["status"] if state else "learning",
                        "known_at": state["known_at"] if state else None,
                        "review_count": state["review_count"] if state else 0,
                        "next_due_at": state["next_due_at"] if state else None,
                        "source_task_id": task["id"],
                    })
    finally:
        conn.close()
    return {
        "profile_id": profile_id,
        "date": when.isoformat(),
        "items": items,
        "known_count": sum(1 for i in items if i["status"] == "known"),
        "learning_count": sum(1 for i in items if i["status"] == "learning"),
    }
