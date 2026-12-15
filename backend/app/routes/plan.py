import base64
import hashlib
import json
import re
import urllib.parse
import uuid
from datetime import date
from typing import Optional

from fastapi import APIRouter, HTTPException, Query, Request
from fastapi.responses import Response, StreamingResponse

from .. import db, scheduler, stats, streaming
from .. import state
from ..models import AvatarSetIn, PlanIn, PlaybackProgressIn, ProfileIn, SlotPatch, StudyLogIn
from ..media_util import _demo_task, _local_video_for_task

router = APIRouter()


def _require_unlocked(profile_id: str):
    """课表 / 复习计划的统一写守卫；锁定时返回 423，前端可明确提示。"""
    try:
        db.ensure_plan_unlocked(profile_id)
    except db.PlanLockedError as e:
        raise HTTPException(status_code=423, detail=str(e)) from e


@router.post("/api/plan/import")
def import_plan(plan: PlanIn):
    _require_unlocked(plan.profile_id)
    try:
        result = scheduler.expand_plan(plan)
    except Exception as e:
        raise HTTPException(status_code=400, detail=str(e)) from e
    # 课表导入只替换学习任务；复习（含旧任务派生的未完成复习）保持连续，
    # 不再无条件清除。需要重建时用后台「格式化复习任务」显式操作。
    return result



@router.get("/api/plan/today")
def plan_today(profile_id: Optional[str] = None, date: date = Query(default_factory=date.today)):
    return scheduler.build_today(profile_id or db.default_profile_id(), date)



@router.get("/api/plan/calendar")
def plan_calendar(profile_id: Optional[str] = None, start: date = None, end: date = None):
    profile_id = profile_id or db.default_profile_id()
    if start is None or end is None:
        today = date.today()
        start = start or today
        end = end or today
    if end < start:
        raise HTTPException(status_code=400, detail="end 不能早于 start")
    return scheduler.calendar(profile_id, start, end)



@router.post("/api/plan/recalculate")
def recalculate(profile_id: Optional[str] = None, date: date = Query(default_factory=date.today)):
    profile_id = profile_id or db.default_profile_id()
    _require_unlocked(profile_id)
    return scheduler.recalculate(profile_id, date)



@router.post("/api/reviews/{review_id}/defer")
def defer_review_route(review_id: int, date: date = Query(default_factory=date.today)):
    """P2：复习顺延专用接口。按 review_id 明确操作，不与任务 id 命名空间冲突。"""
    conn0 = db.connect()
    review0 = db.get_review(conn0, review_id)
    conn0.close()
    if not review0:
        raise HTTPException(status_code=404, detail="复习不存在")
    _require_unlocked(review0["profile_id"])
    try:
        new_date = scheduler.defer_review(review_id, date)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e
    if not new_date:
        raise HTTPException(status_code=404, detail="复习不存在")
    return {"ok": True, "review_id": review_id, "status": "deferred", "new_date": new_date}


@router.patch("/api/plan/slot/{item_id}")
def patch_slot(item_id: int, patch: SlotPatch):
    """P2：按 patch.type 明确查询 task / review，不再靠「先查 task」猜。

    复习 id 与任务 id 自增空间独立、几乎必然重叠；旧实现把撞号的复习
    defer 顺延成了同 id 的任务。旧客户端不带 type 时按 task 处理。
    """
    conn = db.connect()
    task = db.get_task(conn, item_id) if patch.type == "task" else None
    review = db.get_review(conn, item_id) if patch.type == "review" else None
    conn.close()
    if not task and not review:
        raise HTTPException(status_code=404, detail="任务或复习不存在")
    _require_unlocked((task or review)["profile_id"])

    # ---- 复习分支 ----
    if review:
        if patch.action == "defer":
            try:
                new_date = scheduler.defer_review(review["id"], patch.date or date.today())
            except ValueError as e:
                raise HTTPException(status_code=400, detail=str(e)) from e
            if not new_date:
                raise HTTPException(status_code=404, detail="复习不存在")
            return {"ok": True, "review_id": review["id"], "status": "deferred", "new_date": new_date}
        # skip/complete 对复习无意义，明确 400，杜绝 TypeError/ValueError → 500
        raise HTTPException(status_code=400, detail="复习不支持 complete/skip，请用 /api/study/log")

    # ---- 任务分支 ----
    if patch.action == "complete":
        if _demo_task(task):
            raise HTTPException(status_code=400, detail="演示任务不可完成")
        return scheduler.complete_task(item_id, patch.date or date.today())
    if patch.action == "skip":
        # 「已会」：任务跳过，但排入 1 周/1 月/4 月长期复习池，后续新学整体前移一天。
        if _demo_task(task):
            raise HTTPException(status_code=400, detail="演示任务不可跳过")
        try:
            return scheduler.mark_known(item_id, patch.date or date.today(), patch.note)
        except ValueError as e:
            raise HTTPException(status_code=400, detail=str(e)) from e
    # 任务顺延：显式 date 直接落到该日，否则 defer_task 找第一个可容纳日
    if patch.date:
        conn = db.connect()
        try:
            conn.execute("BEGIN IMMEDIATE")
            db.update_task_date(conn, item_id, patch.date.isoformat(), commit=False)
            db.insert_adjustment(conn, task["profile_id"], item_id, None,
                                 "手动指定顺延", "L1", date.today().isoformat(),
                                 patch.date.isoformat(), commit=False)
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()
        new_date = patch.date.isoformat()
    else:
        new_date = scheduler.defer_task(item_id, date.today())
    return {"ok": True, "task_id": item_id, "status": "deferred", "new_date": new_date}



@router.post("/api/study/log")
def study_log(log: StudyLogIn):
    try:
        if log.task_id and log.action in ("complete", "partial"):
            conn0 = db.connect()
            t0 = db.get_task(conn0, log.task_id)
            conn0.close()
            if t0:
                _require_unlocked(t0["profile_id"])
            if t0 and _demo_task(t0):
                raise HTTPException(status_code=400, detail="演示任务不可完成")
            if log.action == "complete":
                return scheduler.complete_task(log.task_id, log.date, log.mastery)
            conn = db.connect()
            try:
                conn.execute("BEGIN IMMEDIATE")
                db.update_task_status(conn, log.task_id, "partial", commit=False)
                db.insert_log(conn, log.profile_id, log.date.isoformat(), log.task_id, None,
                              "partial", None, log.note, commit=False)
                conn.commit()
            except Exception:
                conn.rollback()
                raise
            finally:
                conn.close()
            return {"ok": True, "task_id": log.task_id, "status": "partial"}
        if log.review_id and log.action == "review":
            conn0 = db.connect()
            r0 = db.get_review(conn0, log.review_id)
            demo = False
            if r0:
                _require_unlocked(r0["profile_id"])
                s0 = db.get_task(conn0, r0["source_task_id"])
                demo = bool(s0 and _demo_task(s0))
            conn0.close()
            if demo:
                raise HTTPException(status_code=400, detail="演示复习不可反馈")
            return scheduler.review_done(log.review_id, log.result or "remember", log.date)
        conn = db.connect()
        db.insert_log(conn, log.profile_id, log.date.isoformat(), log.task_id, log.review_id,
                      log.action, log.result, log.note)
        conn.close()
        return {"ok": True}
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e



@router.get("/api/study/progress")
def study_progress(profile_id: Optional[str] = None, media_id: str = Query(...)):
    profile_id = profile_id or db.default_profile_id()
    return scheduler.progress(profile_id, media_id)



@router.get("/api/stats/summary")
def summary(profile_id: Optional[str] = None):
    profile_id = profile_id or db.default_profile_id()
    conn = db.connect()
    result = db.stats(conn, profile_id)
    conn.close()
    return result



@router.get("/api/plan/info")
def plan_info(profile_id: Optional[str] = None):
    profile_id = profile_id or db.default_profile_id()
    """当前生效课表的元信息，供「计划 / 我的」页面展示。"""
    conn = db.connect()
    plan = db.get_active_plan(conn, profile_id)
    conn.close()
    if not plan:
        return {"profile_id": profile_id, "error": "尚未导入课表"}
    return {
        "profile_id": profile_id,
        "plan_id": plan["plan_id"],
        "version": plan["version"],
        "start_date": plan["start_date"],
        "end_date": plan["end_date"],
        "daily_budget_min": plan["daily_budget_min"],
        "max_budget_min": plan["max_budget_min"],
        "buffer_days": plan["buffer_days"],
        "hard_deadline": plan["hard_deadline"],
        "rest_dates": json.loads(plan["rest_dates"] or "[]"),
        "relative_schedule": bool(plan["relative_schedule"]),
    }



@router.get("/api/media/status")
def media_status():
    """本地媒体服务状态 + 四类媒体路径配置（Web 管理页状态面板用）。"""
    roots = [str(r) for r in state.VIDEO_ROOTS if r.exists()]
    return {
        "ok": bool(roots),
        "name": "本地媒体服务",
        "roots": roots,
        "paths": {
            "learn_video": [str(r) for r in state.VIDEO_ROOTS],
            "learn_audio": [str(r) for r in state.ALLOWED_AUDIO_ROOTS],
            "learn_book": [str(r) for r in state.ALLOWED_DOC_ROOTS],
            "extra_video": [str(r) for r in state.EXTRA_VIDEO_ROOTS],
        },
    }



@router.get("/api/stats/report")
def stats_report(profile_id: Optional[str] = None, week_of: date = None):
    profile_id = profile_id or db.default_profile_id()
    """学习周报：本周/上周对比、7 天明细、连续天数、复习掌握、素材消耗、最近记录。"""
    try:
        return stats.report(profile_id, week_of)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e



@router.get("/api/tasks/{task_id}")
def task_detail(task_id: int):
    conn = db.connect()
    task = db.get_task(conn, task_id)
    conn.close()
    if not task:
        raise HTTPException(status_code=404, detail="任务不存在")
    meta = json.loads(task["meta"] or "{}")
    # v8：绑定了同集视频的听力任务不再在 TV/手机端播放——视频本身已含音频，
    # 听力由「看两遍视频 / 小爱播一遍」驱动完成。给端上返回不可播 + 完成条件状态。
    conn = db.connect()
    try:
        listen_state = db.listening_status(conn, task) if task["kind"] == "audio" else None
    finally:
        conn.close()
    bound_listening = bool(listen_state and listen_state.get("mode") == "video_or_speaker")

    # 两端原生客户端（ExoPlayer）可软解 h264/mpeg4，本地流为唯一播放源。
    local_file = _local_video_for_task(task_id) if task["kind"] == "video" else None
    stream_url = f"/api/local-video/{task_id}/stream" if local_file else None
    # 音频没有本地视频文件可匹配，但 TV/手机都用同一个 /api/audio 流接口。
    # v8：已绑定视频的听力任务不给流地址（端上改为展示完成条件，不再播放）。
    if (stream_url is None and task["kind"] == "audio" and task["resource_ref"]
            and not bound_listening):
        stream_url = "/api/audio?path=" + urllib.parse.quote(task["resource_ref"], safe="")
    document_url = None
    document_path = None
    if task["kind"] == "document":
        ref = meta.get("book_path") or task["resource_ref"]
        if ref and not ref.startswith("doc://"):
            candidate = state._local_path(ref)
            if candidate.is_file():
                document_path = str(candidate.resolve())
            else:
                for root in state.ALLOWED_DOC_ROOTS:
                    p = (root.resolve() / ref).resolve()
                    if p.is_file():
                        document_path = str(p)
                        break
            if document_path:
                document_url = "/api/books/file?path=" + urllib.parse.quote(document_path)

    return {
        "id": task["id"],
        "title": task["title"],
        "kind": task["kind"],
        "status": task["status"],
        "duration_min": task["duration_min"],
        "resource_ref": task["resource_ref"],
        "stream_url": stream_url,
        "document_url": document_url,
        "document_path": document_path,
        "playable": not bound_listening,
        "listen_status": listen_state,
    }



@router.post("/api/study/progress")
def study_progress_report(body: PlaybackProgressIn):
    """P4：完成判定以服务端可验证数据为准，不再盲信客户端上报。"""
    conn = db.connect()
    task = db.get_task(conn, body.task_id)
    if not task:
        conn.close()
        raise HTTPException(status_code=404, detail="任务不存在")
    try:
        _require_unlocked(task["profile_id"])
    except Exception:
        conn.close()
        raise

    # 期望时长：客户端 duration_sec 是播放器读到的真实媒体时长，作为主依据。
    # duration_min 是课表预算分钟（含思考/复习，≠ 媒体实际时长），不能整体套用；
    # 只在客户端上报异常短（<5s）时用任务预算兜底，拦截「duration=1,effective=1」刷完成。
    duration = max(0.0, body.duration_sec)
    expected = duration if duration >= 5 else (task["duration_min"] or 0) * 60 or duration
    effective = max(0.0, body.effective_sec)
    # 钳制有效时长上限：不得超过上报时长，也不得超过期望时长的 1.05 倍
    effective = min(effective, duration) if duration > 0 else effective
    effective = min(effective, expected * 1.05) if expected > 0 else effective
    # 按类型阈值：视频 0.9、音频 0.8（与 EffectiveTracker 注释一致）
    ratio = 0.8 if task["kind"] == "audio" else 0.9
    threshold = expected * ratio if expected > 0 else duration * ratio

    # 服务端权威日期：客户端偏差超过 1 天时以服务器日期为准
    today = date.today()
    study_date = body.date if abs((body.date - today).days) <= 1 else today

    # v8：已绑定视频的听力任务不由本地播放完成（视频已含音频），
    # 只认「看两遍视频 / 小爱播一遍」两个服务端信号。
    meta = json.loads(task["meta"] or "{}")
    bound_listening = (task["kind"] == "audio" and isinstance(meta, dict)
                       and bool(meta.get("listen_video_task")))

    db.insert_progress(conn, body.profile_id, body.task_id, body.position_sec,
                       duration, effective, body.playback_rate)
    conn.close()

    # 视频完整看完一遍（ended）→ 记一次观看，达到 2 遍自动完成其绑定的听力任务。
    video_result = None
    if task["kind"] == "video" and body.event == "ended" and not _demo_task(task):
        video_result = scheduler.on_video_ended(body.task_id, study_date)

    completed = False
    if (not bound_listening and not _demo_task(task) and expected > 0
            and effective >= threshold and body.playback_rate <= 1.5):
        scheduler.complete_task(body.task_id, study_date, body.mastery)
        completed = True
    return {
        "ok": True,
        "completed": completed,
        "threshold_sec": round(threshold, 1),
        "effective_sec": round(effective, 1),
        "expected_sec": round(expected, 1),
        "date_used": study_date.isoformat(),
        "video_result": video_result,
    }



@router.get("/api/study/progress/task/{task_id}")
def task_progress(task_id: int):
    conn = db.connect()
    rows = db.get_progress(conn, task_id)
    conn.close()
    return {"task_id": task_id, "items": rows}



@router.get("/api/local-video/{task_id}/stream")
def local_video_stream(task_id: int, request: Request):
    """本机演示用：按任务标题匹配的 NAS 视频文件，支持 Range 供播放器拖动。"""
    f = _local_video_for_task(task_id)
    if not f:
        raise HTTPException(status_code=404, detail="本地视频文件不存在")
    size = f.stat().st_size
    start, end, status_code = streaming.parse_range(request.headers.get("range"), size)

    def chunks():
        with open(f, "rb") as fh:
            fh.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = fh.read(min(1024 * 1024, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
                yield chunk

    headers = {"Accept-Ranges": "bytes", "Content-Length": str(end - start + 1)}
    if status_code == 206:
        headers["Content-Range"] = f"bytes {start}-{end}/{size}"
    return StreamingResponse(
        chunks(), status_code=status_code, headers=headers, media_type="video/mp4",
    )



@router.get("/api/profiles")
def profiles_list():
    """全部学习档案。前端切换后把选中的 id 写入 localStorage 并刷新。"""
    return {"profiles": db.list_profiles()}



@router.post("/api/profiles")
def profiles_create(payload: ProfileIn):
    name = payload.name.strip()[:20]
    if not name:
        raise HTTPException(status_code=400, detail="档案名称不能为空")
    pid = "p-" + uuid.uuid4().hex[:8]
    db.upsert_profile(pid, name, payload.color)
    return {"ok": True, "profile": db.get_profile(pid)}



@router.patch("/api/profiles/{profile_id}")
def profiles_update(profile_id: str, payload: ProfileIn):
    if not db.get_profile(profile_id):
        raise HTTPException(status_code=404, detail="档案不存在")
    name = payload.name.strip()[:20]
    if not name:
        raise HTTPException(status_code=400, detail="档案名称不能为空")
    db.upsert_profile(profile_id, name, payload.color)
    return {"ok": True, "profile": db.get_profile(profile_id)}



# ---- 头像：内置素材随代码部署，自定义头像落持久卷 data/avatars ----
_BUILTIN_AVATAR_KEY = re.compile(r"^[0-9]{4}$")
_CUSTOM_AVATAR_KEY = re.compile(r"^custom-[0-9a-f]{16}\.(?:jpg|png|webp)$")
_AVATAR_MIME = {"jpg": "image/jpeg", "jpeg": "image/jpeg", "png": "image/png", "webp": "image/webp"}


def _avatar_path(key: str):
    """返回 (绝对路径, MIME)；key 必须走白名单，杜绝路径穿越。"""
    if not isinstance(key, str):
        return None, None
    if _BUILTIN_AVATAR_KEY.fullmatch(key):
        p = state._BUILTIN_AVATAR_DIR / (key + ".webp")
        return (p, "image/webp") if p.is_file() else (None, None)
    if _CUSTOM_AVATAR_KEY.fullmatch(key):
        p = state._AVATAR_DIR / key
        return (p, _AVATAR_MIME[key.rsplit(".", 1)[1]]) if p.is_file() else (None, None)
    return None, None


@router.get("/api/avatars")
def avatars_list():
    """内置头像 key 列表 + 已上传的自定义头像文件名，端侧按 key 取图。"""
    builtin = sorted(
        p.stem for p in state._BUILTIN_AVATAR_DIR.glob("*.webp")
        if _BUILTIN_AVATAR_KEY.fullmatch(p.stem)
    )
    custom = sorted(
        p.name for p in state._AVATAR_DIR.glob("*")
        if p.is_file() and _CUSTOM_AVATAR_KEY.fullmatch(p.name)
    ) if state._AVATAR_DIR.is_dir() else []
    return {"builtin": builtin, "custom": custom}


@router.get("/api/avatars/{key}")
def avatar_image(key: str):
    p, mime = _avatar_path(key)
    if not p:
        raise HTTPException(status_code=404, detail="头像不存在")
    cache = "public, max-age=86400" if _BUILTIN_AVATAR_KEY.fullmatch(key) else "no-cache"
    return Response(content=p.read_bytes(), media_type=mime,
                    headers={"Cache-Control": cache})


@router.post("/api/profiles/{profile_id}/avatar")
def profile_set_avatar(profile_id: str, payload: AvatarSetIn):
    """设置档案头像：avatar=内置 key / 已有 custom key / 空串清除；image=dataURL 上传新头像。"""
    if not db.get_profile(profile_id):
        raise HTTPException(status_code=404, detail="档案不存在")
    key = (payload.avatar or "").strip()
    if payload.image:
        m = re.match(r"^data:image/(jpeg|jpg|png|webp);base64,([A-Za-z0-9+/=\s]+)$",
                     payload.image, re.S)
        if not m:
            raise HTTPException(status_code=400, detail="头像图片格式不支持")
        try:
            raw = base64.b64decode(m.group(2))
        except Exception:
            raise HTTPException(status_code=400, detail="头像图片数据无效")
        if not raw or len(raw) > 2_000_000:
            raise HTTPException(status_code=400, detail="头像图片过大或为空")
        ext = {"jpeg": "jpg", "jpg": "jpg", "png": "png", "webp": "webp"}[m.group(1)]
        key = "custom-" + hashlib.sha1(raw).hexdigest()[:16] + "." + ext
        state._AVATAR_DIR.mkdir(parents=True, exist_ok=True)
        out = state._AVATAR_DIR / key
        tmp = out.with_suffix(".tmp")
        tmp.write_bytes(raw)
        tmp.replace(out)
    elif key:
        p, _ = _avatar_path(key)
        if not p:
            raise HTTPException(status_code=400, detail="头像 key 无效或文件不存在")
    db.set_profile_avatar(profile_id, key)
    return {"ok": True, "avatar": key, "profile": db.get_profile(profile_id)}


@router.delete("/api/profiles/{profile_id}")
def profiles_delete(profile_id: str, confirm: str = ""):
    """删除档案及其全部学习数据；至少保留一个档案。
    破坏性操作双保险：必须带 confirm=<档案名称> 才执行（2026-12-02 曾误删 p-kids）。"""
    pf = db.get_profile(profile_id)
    if not pf:
        raise HTTPException(status_code=404, detail="档案不存在")
    if len(db.list_profiles()) <= 1:
        raise HTTPException(status_code=400, detail="至少保留一个档案")
    if confirm != pf["name"]:
        raise HTTPException(
            status_code=400,
            detail=f"删除确认失败：请加 confirm={pf['name']}（档案名）后再删",
        )
    _require_unlocked(profile_id)
    # P3：删除前自动做一份 SQLite 一致性快照，误删可恢复
    backup_path = ""
    try:
        from .admin import admin_backup
        backup_path = admin_backup().get("path", "")
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"删除前备份失败，已中止删除：{e}") from e
    db.delete_profile(profile_id)
    return {"ok": True, "backup": backup_path}

