"""按档案的数据维护：学习任务、复习计划、固化词三类格式化。

设计原则：
- 课表任务只是媒体/课程快照，可以被物理清理；
- word_mastery（固化词）和 reviews（复习计划）是孩子的记忆资产，
  只能重置或重建，不能随任务一起删除；
- reviews / study_logs 按 task_id 引用旧任务，物理删任务前必须保留
  仍被复习引用的任务行（转为 archived 墓碑），否则复习详情会断链；
- 所有操作单事务，失败整体回滚；备份与二次确认在路由层统一处理。
"""
from datetime import date, timedelta

from . import db, scheduler


def _protected_task_ids(conn, profile_id):
    """仍被复习或词级掌握引用的任务 id：物理清理时要保留为墓碑。"""
    ids = set()
    for sql in (
        "SELECT DISTINCT source_task_id AS id FROM reviews "
        "WHERE profile_id=? AND source_task_id>0",
        "SELECT DISTINCT source_task_id AS id FROM word_mastery "
        "WHERE profile_id=? AND source_task_id>0",
    ):
        ids.update(r["id"] for r in conn.execute(sql, (profile_id,)).fetchall())
    return ids


def purge_learning_tasks(profile_id: str):
    """物理清理当前档案的学习任务；保留复习引用、固化词与学习历史。"""
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        protected = _protected_task_ids(conn, profile_id)
        all_ids = [r["id"] for r in conn.execute(
            "SELECT id FROM tasks WHERE profile_id=?", (profile_id,)).fetchall()]
        delete_ids = [i for i in all_ids if i not in protected]
        progress_deleted = 0
        tasks_deleted = 0
        if delete_ids:
            ph = ",".join("?" for _ in delete_ids)
            for table in ("playback_progress", "document_progress"):
                progress_deleted += conn.execute(
                    f"DELETE FROM {table} WHERE task_id IN ({ph})", delete_ids
                ).rowcount
            tasks_deleted = conn.execute(
                f"DELETE FROM tasks WHERE id IN ({ph})", delete_ids
            ).rowcount
        # 保留下来的墓碑任务统一归档，从今日列表/词包/统计中隐藏。
        conn.execute(
            "UPDATE tasks SET status='archived' "
            "WHERE profile_id=? AND status!='archived'", (profile_id,)
        )
        tasks_archived = conn.execute(
            "SELECT COUNT(*) FROM tasks WHERE profile_id=? AND status='archived'",
            (profile_id,)
        ).fetchone()[0]
        db.insert_log(
            conn, profile_id, date.today().isoformat(), None, None,
            "format", "purge_tasks",
            f"删除任务 {tasks_deleted}，归档墓碑 {tasks_archived}，"
            f"清理进度 {progress_deleted}", commit=False,
        )
        conn.commit()
        return {
            "tasks_deleted": tasks_deleted,
            "tasks_archived": tasks_archived,
            "progress_deleted": progress_deleted,
        }
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def rebuild_reviews(profile_id: str):
    """按固化词重建复习计划：清未完成复习，重新派 7/30/120。

    已完成的复习记录、每个词的 review_count / last_review_at 都保留。
    """
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        removed = conn.execute(
            "DELETE FROM reviews WHERE profile_id=? AND status='pending'", (profile_id,)
        ).rowcount
        plan = db.get_active_plan(conn, profile_id)
        plan_id = (plan["plan_id"] if plan else "") or profile_id
        known = conn.execute(
            "SELECT * FROM word_mastery WHERE profile_id=? AND status='known'",
            (profile_id,),
        ).fetchall()
        today = date.today()
        created = 0
        for row in known:
            for interval, idx in scheduler.KNOWN_REVIEW_PLAN:
                db.insert_review(
                    conn, plan_id, profile_id, int(row["source_task_id"] or 0),
                    today + timedelta(days=interval), interval, idx,
                    scheduler.REVIEW_DURATION_MIN, [], commit=False,
                    word_key=row["word_key"],
                )
                created += 1
            conn.execute(
                "UPDATE word_mastery SET next_due_at=?, updated_at=datetime('now') "
                "WHERE id=?",
                ((today + timedelta(days=scheduler.KNOWN_REVIEW_PLAN[0][0])).isoformat(),
                 row["id"]),
            )
        db.insert_log(
            conn, profile_id, today.isoformat(), None, None,
            "format", "rebuild_reviews",
            f"清除未完成复习 {removed}，按 {len(known)} 个固化词重建 {created} 条",
            commit=False,
        )
        conn.commit()
        return {
            "pending_removed": removed,
            "reviews_created": created,
            "known_words": len(known),
        }
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def reset_mastery(profile_id: str):
    """把固化词重置为学习中；不删词、不删历史计数和已完成复习。"""
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        rows = conn.execute(
            "SELECT * FROM word_mastery WHERE profile_id=? AND status='known'",
            (profile_id,),
        ).fetchall()
        removed = 0
        for row in rows:
            removed += conn.execute(
                "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
                (profile_id, row["word_key"]),
            ).rowcount
            conn.execute(
                "UPDATE word_mastery SET status='learning', known_at=NULL, "
                "next_due_at=NULL, updated_at=datetime('now') WHERE id=?", (row["id"],)
            )
        db.insert_log(
            conn, profile_id, date.today().isoformat(), None, None,
            "format", "reset_mastery",
            f"重置固化词 {len(rows)}，移除其未完成复习 {removed}", commit=False,
        )
        conn.commit()
        return {"words_reset": len(rows), "reviews_removed": removed}
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
