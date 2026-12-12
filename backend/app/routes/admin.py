import json
import os
import re
import time as _time
from datetime import date
from pathlib import Path

from fastapi import APIRouter, HTTPException, Query

from .. import auth, db, maintenance, scheduler, pageimg
from .. import state
from ..models import MediaPathsIn, PlanFormatIn, PlanLockIn, ReviewPoolIn

router = APIRouter()

@router.get("/api/admin/health")
def health():
    return {"ok": True, "service": "mvp-backend", "version": state.APP_VERSION}


@router.get("/api/admin/users")
def admin_users():
    """账号列表（不含密码哈希/会话 token），供管理后台用户管理页展示。"""
    return {"ok": True, "users": auth.list_users()}



@router.get("/api/admin/review-pool")
def admin_get_review_pool():
    """读取独立复习池容量（分钟），与日预算 30% 解耦。"""
    conn = db.connect()
    try:
        value = scheduler.get_review_pool_min(conn)
    finally:
        conn.close()
    return {"ok": True, "review_pool_min": value,
            "default_min": scheduler.REVIEW_POOL_MIN,
            "source": scheduler.REVIEW_CAP_SOURCE}



@router.post("/api/admin/review-pool")
def admin_set_review_pool(body: ReviewPoolIn):
    """保存复习池容量，立即生效；0 表示当天不排复习。"""
    value = max(0, min(240, int(body.review_pool_min)))
    db.set_setting("review_pool_min", str(value))
    return {"ok": True, "review_pool_min": value}



@router.get("/api/admin/media-paths")
def admin_get_media_paths():
    """读取四类媒体路径配置（数据库覆盖优先），并标注每项是否来自后台自定义。"""
    cfg = state._read_media_paths()
    saved = {}
    try:
        saved = json.loads(db.get_setting(state.MEDIA_PATHS_KEY, "{}") or "{}")
        if not isinstance(saved, dict):
            saved = {}
    except (ValueError, TypeError):
        pass
    labels = {
        "media_root": "媒体根",
        "learn_video": "学习视频",
        "learn_audio": "学习音频",
        "learn_book": "学习绘本",
        "extra_video": "课外视频",
    }
    # 输入框只展示主路径（第一候选），多候选可用英文逗号分隔填写
    primary = {k: state._split_roots(v)[0] if state._split_roots(v) else "" for k, v in cfg.items()}
    return {
        "ok": True,
        "values": cfg,
        "primary": primary,
        "custom": {k: (k in saved and bool(str(saved.get(k, "")).strip())) for k in cfg},
        "labels": labels,
        "default": {k: (state._split_roots(v)[0] if state._split_roots(v) else "") for k, v in state._MEDIA_PATH_DEFAULTS.items()},
    }



@router.post("/api/admin/media-paths")
def admin_set_media_paths(body: MediaPathsIn):
    """保存四类媒体路径并立即生效（热更新，无需重启容器）。"""
    incoming = {k: v for k, v in body.dict().items() if v is not None}
    if not incoming:
        raise HTTPException(status_code=400, detail="没有提供任何路径")
    # P3：拒绝系统敏感根路径，防止借 media-paths 把音频根设为 / 读取任意文件
    forbidden = {"/", "/app", "/etc", "/proc", "/sys", "/dev", "/root", "/boot",
                 "C:\\", "C:\\Windows", "C:\\Program Files"}
    for k, v in incoming.items():
        if k not in state._MEDIA_PATH_DEFAULTS:
            raise HTTPException(status_code=400, detail=f"未知配置项：{k}")
        if not isinstance(v, str) or not v.strip():
            raise HTTPException(status_code=400, detail=f"{k} 路径不能为空")
        raw = v.strip()
        # 基本安全约束：路径必须是绝对路径
        if not raw.startswith(("/", "\\")) and not re.match(r"^[A-Za-z]:[\\/]", raw):
            raise HTTPException(status_code=400, detail=f"{k} 必须是绝对路径：{v}")
        # 多根用逗号分隔，逐段校验
        for segment in raw.split(","):
            seg = segment.strip()
            trimmed = seg.rstrip("/\\")
            # "/" 在 rstrip 后变空串，需单独识别；其余按去尾斜杠后比较
            if seg == "/" or trimmed in forbidden or seg in forbidden:
                raise HTTPException(status_code=400, detail=f"{k} 不允许使用系统目录：{seg}")

    # 合并保存：未提供的项保留原值
    saved = {}
    try:
        saved = json.loads(db.get_setting(state.MEDIA_PATHS_KEY, "{}") or "{}")
        if not isinstance(saved, dict):
            saved = {}
    except (ValueError, TypeError):
        saved = {}
    saved.update({k: v.strip().rstrip("/\\") for k, v in incoming.items()})
    db.set_setting(state.MEDIA_PATHS_KEY, json.dumps(saved, ensure_ascii=False))

    cfg = state._apply_media_paths()
    return {
        "ok": True,
        "values": cfg,
        "applied": {
            "learn_video": [str(r) for r in state.VIDEO_ROOTS],
            "learn_audio": [str(r) for r in state.ALLOWED_AUDIO_ROOTS],
            "learn_book": [str(r) for r in state.ALLOWED_DOC_ROOTS],
            "extra_video": [str(r) for r in state.EXTRA_VIDEO_ROOTS],
        },
    }



def _snapshot_db():
    """SQLite 一致性快照，返回目标路径。破坏性操作前统一调用。"""
    import sqlite3

    if not db.DB_PATH.exists():
        raise HTTPException(status_code=500, detail="数据库文件不存在")
    out_dir = Path(os.environ.get("TEMPORIS_BACKUP_DIR", str(db.DB_PATH.parent / "backups")))
    dest = None
    try:
        out_dir.mkdir(parents=True, exist_ok=True)
        dest = out_dir / f"learning_{_time.strftime('%Y%m%d_%H%M%S')}.db"
        src = sqlite3.connect(f"file:{db.DB_PATH.as_posix()}?mode=ro", uri=True)
        dst = sqlite3.connect(str(dest))
        try:
            with dst:
                src.backup(dst)
        finally:
            dst.close()
            src.close()
    except (OSError, sqlite3.Error) as e:
        raise HTTPException(status_code=500, detail=f"备份失败：{e}") from e
    return dest, out_dir


@router.post("/api/admin/backup")
def admin_backup():
    """SQLite 一致性快照（等价 scripts/backup_db.py），保留最近 BACKUP_KEEP 份。"""
    dest, out_dir = _snapshot_db()
    keep = int(os.environ.get("TEMPORIS_BACKUP_KEEP", "14"))
    snaps = sorted(out_dir.glob("learning_*.db"))
    for old in snaps[:-keep]:
        try:
            old.unlink()
        except OSError:
            pass
    return {
        "ok": True,
        "path": str(dest),
        "size": dest.stat().st_size if dest and dest.exists() else 0,
        "kept": min(len(snaps), keep),
    }



@router.get("/api/admin/plan-lock")
def admin_get_plan_lock(profile_id: str = Query(...)):
    """读取指定档案的课表 / 复习锁定状态。"""
    conn = db.connect()
    row = conn.execute(
        "SELECT updated_at FROM app_settings WHERE key=?",
        (db.PLAN_LOCK_PREFIX + profile_id,),
    ).fetchone()
    conn.close()
    return {
        "ok": True,
        "profile_id": profile_id,
        "locked": db.is_plan_locked(profile_id),
        "updated_at": row["updated_at"] if row else None,
    }


@router.post("/api/admin/plan-lock")
def admin_set_plan_lock(body: PlanLockIn):
    """一键锁定 / 解锁。锁定后所有变更课表与复习的入口均返回 423。"""
    if not db.get_profile(body.profile_id):
        raise HTTPException(status_code=404, detail="档案不存在")
    db.set_plan_lock(body.profile_id, body.locked)
    return {"ok": True, "profile_id": body.profile_id, "locked": body.locked}


@router.post("/api/admin/plan/format")
def admin_format_plan(body: PlanFormatIn):
    """格式化课表：清空指定档案的课表、任务、复习及关联进度；先备份、需确认、锁定时拒绝。"""
    if not db.get_profile(body.profile_id):
        raise HTTPException(status_code=404, detail="档案不存在")
    if not body.confirm:
        raise HTTPException(status_code=400, detail="格式化需显式确认（confirm=true）")
    try:
        db.ensure_plan_unlocked(body.profile_id)
    except db.PlanLockedError as e:
        raise HTTPException(status_code=423, detail=str(e)) from e

    backup, _ = _snapshot_db()
    tables = ("plans", "tasks", "reviews", "adjustments",
              "playback_progress", "document_progress")
    counts = {}
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        for table in tables:
            counts[table] = conn.execute(
                f"DELETE FROM {table} WHERE profile_id=?", (body.profile_id,)
            ).rowcount
        db.insert_log(conn, body.profile_id, date.today().isoformat(), None, None,
                      "format", None, json.dumps(counts, ensure_ascii=False), commit=False)
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {"ok": True, "profile_id": body.profile_id, "deleted": counts,
            "backup": str(backup)}


def _run_maintenance(body: PlanFormatIn, operation: str, fn):
    """三类格式化共用：校验 → 备份 → 执行；失败由各维护函数回滚。"""
    if not db.get_profile(body.profile_id):
        raise HTTPException(status_code=404, detail="档案不存在")
    if not body.confirm:
        raise HTTPException(status_code=400, detail="格式化需显式确认（confirm=true）")
    try:
        db.ensure_plan_unlocked(body.profile_id)
    except db.PlanLockedError as e:
        raise HTTPException(status_code=423, detail=str(e)) from e
    backup, _ = _snapshot_db()
    result = fn(body.profile_id)
    return {"ok": True, "profile_id": body.profile_id,
            "operation": operation, "result": result, "backup": str(backup)}


@router.post("/api/admin/maintenance/tasks")
def admin_maintenance_tasks(body: PlanFormatIn):
    """格式化所有学习任务：物理清任务，保留复习引用与固化词。"""
    return _run_maintenance(body, "purge_tasks", maintenance.purge_learning_tasks)


@router.post("/api/admin/maintenance/reviews")
def admin_maintenance_reviews(body: PlanFormatIn):
    """格式化复习任务：按固化词重建 7/30/120，保留历史与计数。"""
    return _run_maintenance(body, "rebuild_reviews", maintenance.rebuild_reviews)


@router.post("/api/admin/maintenance/mastery")
def admin_maintenance_mastery(body: PlanFormatIn):
    """格式化固化词：重置为学习中，不清词库、不清历史计数。"""
    return _run_maintenance(body, "reset_mastery", maintenance.reset_mastery)


@router.post("/api/admin/cache/clear")
def admin_cache_clear(covers: int = 0):
    """清空书库/音频扫描内存缓存；covers=1 时一并删除封面图缓存文件。"""
    try:
        state._AUDIO_LIB_CACHE.update(ts=0.0, items=[])
        state._AUDIO_FOLDER_CACHE.clear()
        state._BOOK_SCAN_CACHE.update(ts=0.0, files=[])
        state._SERIES_CACHE.update(ts=0.0, data=[])
        state._FOLDER_CACHE.clear()
        pageimg._totals.clear()
    except Exception as e:  # 缓存结构变化不应让后台直接 500 无提示
        raise HTTPException(status_code=500, detail=f"清理失败：{e}") from e

    cleared = ["书库扫描缓存", "音频扫描缓存", "封面计数缓存"]
    failed = 0
    if covers:
        n = 0
        try:
            files = list(pageimg.COVER_CACHE_DIR.glob("*.jpg")) + list(pageimg.COVER_CACHE_DIR.glob("*.json"))
        except OSError:
            files = []
        for f in files:
            try:
                f.unlink()
                n += 1
            except BaseException:  # 单个缓存文件删不掉（占用/权限/沙箱拦截）不应让整次刷新失败
                failed += 1
        cleared.append(f"封面缓存 {n} 个文件" + (f"（{failed} 个未能删除）" if failed else ""))
    return {"ok": True, "cleared": cleared, "covers_failed": failed}

