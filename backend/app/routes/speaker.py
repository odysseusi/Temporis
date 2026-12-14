import concurrent.futures
import json
import os
import urllib.parse
import uuid
from datetime import date
from pathlib import Path
from typing import List, Optional

from fastapi import APIRouter, HTTPException, Query

from .. import db, scheduler, speaker_gateway
from .. import broadcast as morning_broadcast
from .. import state
from ..models import BroadcastConfigIn, BroadcastPreviewIn, PlayTaskIn, SpeakerConfigIn, SpeakerControlIn, SpeakerPlayIn, SpeakerQueueAddIn, SpeakerQueuePlayIn, SpeakerRenameIn, SpeakerTestIn, SpeakerVolumeIn

router = APIRouter()

from .media import audio_library  # _pick_test_audio 复用音频库扫描

@router.post("/api/speaker/play-task/{task_id}")
def speaker_play_task(task_id: int, body: PlayTaskIn):
    conn = db.connect()
    task = db.get_task(conn, task_id)
    conn.close()
    if not task:
        raise HTTPException(status_code=404, detail="任务不存在")
    if task["kind"] != "audio":
        raise HTTPException(status_code=400, detail="只有音频任务可以直接用小爱播放")
    f = state.safe_audio_path(task["resource_ref"])
    url = f"http://{state.AUDIO_HOST}:{state.AUDIO_PORT}/api/audio?path={urllib.parse.quote(str(f))}"
    result = _speaker_play(url, body.volume, body.device_ids)
    # v8：听力音频成功推送到小爱即记一次「已播」，达到 1 次完成该听力任务。
    if result.get("ok"):
        try:
            result["listening"] = scheduler.on_speaker_play(task_id, date.today())
        except Exception:
            pass  # 完成判定失败不影响播放下发本身
    return result



@router.post("/api/speaker/play")
def speaker_play(body: SpeakerPlayIn):
    """P3：只接受本后端 /api/audio 的 URL，防止借音箱播放任意外网地址。"""
    url = body.url.strip()
    parsed = urllib.parse.urlparse(url)
    audio_path = parsed.path.rstrip("/")
    allowed_hosts = {"127.0.0.1", "localhost", state.AUDIO_HOST}
    if audio_path != "/api/audio" or (parsed.hostname and parsed.hostname not in allowed_hosts):
        raise HTTPException(status_code=400, detail="仅允许播放本机 /api/audio 音频流")
    return _speaker_play(url, body.volume, body.device_ids)



@router.post("/api/speaker/play-path")
def speaker_play_path(body: SpeakerQueuePlayIn):
    """推送本地音频文件：后端把路径转成小爱可访问的 stream URL。"""
    f = state.safe_audio_path(body.path)
    url = f"http://{state.AUDIO_HOST}:{state.AUDIO_PORT}/api/audio?path={urllib.parse.quote(str(f))}"
    return _speaker_play(url, body.volume, body.device_ids)



def _resolve_speaker_ids(device_ids: List[str] = None) -> List[str]:
    """优先用请求指定；否则用已保存的播放组；最后退回环境变量默认设备。"""
    if device_ids:
        ids = [d for d in device_ids if d]
        if ids:
            return ids
    raw = db.get_setting("speaker_selected_ids")
    if raw:
        try:
            saved = json.loads(raw)
            if isinstance(saved, list) and saved:
                return [str(i) for i in saved if i]
        except (ValueError, TypeError):
            pass
    return [speaker_gateway.speaker().DEVICE_ID]



# 同步起播：组播时并发下发，让多台音箱几乎同一时刻收到 playurl，
# 把起播时间差从「逐台 HTTP 往返累加」压到线程调度级别。
# 环境变量 XIAOMUSIC_PARALLEL_PLAY=0 可关闭，退回串行（兼容/排障用）。
PARALLEL_PLAY = os.environ.get("XIAOMUSIC_PARALLEL_PLAY", "1").strip().lower() not in ("0", "false", "no")
PARALLEL_PLAY_MAX = max(1, min(16, int(os.environ.get("XIAOMUSIC_PARALLEL_PLAY_MAX", "8") or 8)))


def _speaker_play(url: str, volume: int, device_ids: List[str] = None):
    ids = _resolve_speaker_ids(device_ids)
    # v0.4.4：先集中停掉所有目标设备的旧播放再下发，避免同一台设备重复下发
    # 时旧音频未结束、新音频又起，形成「一前一后两个音频」。逐台 play 时
    # stop_first=False，因为清场已在这里统一做过，不再逐台重复 stop+sleep。
    spk = speaker_gateway.speaker()
    spk.stop_devices(ids)

    def _push(did):
        try:
            spk.play_url(url, volume, device_id=did, stop_first=False)
            return {"device_id": did, "ok": True}
        except RuntimeError as e:
            return {"device_id": did, "ok": False, "error": str(e)[:200]}

    if PARALLEL_PLAY and len(ids) > 1:
        # 并发下发：多台同时提交，起播差≈线程调度，而非逐台 HTTP 往返累加。
        # 每台用独立 future 收集结果，单台失败不影响其他台；结果按 ids 原序返回。
        with concurrent.futures.ThreadPoolExecutor(max_workers=min(len(ids), PARALLEL_PLAY_MAX)) as pool:
            futures = [pool.submit(_push, did) for did in ids]
            results = [f.result() for f in futures]
    else:
        results = [_push(did) for did in ids]

    ok = all(r["ok"] for r in results)
    return {"ok": ok, "device_ids": ids, "devices": results}



def _speaker_control(action: str, device_ids: List[str] = None, volume: int = None):
    """对播放组（或指定设备）执行暂停/继续/停止/音量，逐台返回结果。"""
    ids = _resolve_speaker_ids(device_ids)
    spk = speaker_gateway.speaker()
    fn = {"pause": spk.pause, "resume": spk.resume, "stop": spk.stop}.get(action)
    results, ok = [], True
    for did in ids:
        try:
            if action == "volume":
                spk.set_volume(volume, device_id=did)
            else:
                fn(device_id=did)
            results.append({"device_id": did, "ok": True})
        except RuntimeError as e:
            ok = False
            results.append({"device_id": did, "ok": False, "error": str(e)[:200]})
    return {"ok": ok, "action": action, "device_ids": ids, "devices": results}



@router.post("/api/speaker/pause")
def speaker_pause(body: SpeakerControlIn):
    return _speaker_control("pause", body.device_ids)



@router.post("/api/speaker/resume")
def speaker_resume(body: SpeakerControlIn):
    return _speaker_control("resume", body.device_ids)



@router.post("/api/speaker/volume")
def speaker_volume(body: SpeakerVolumeIn):
    return _speaker_control("volume", body.device_ids, body.volume)



def _speaker_aliases() -> dict:
    raw = db.get_setting("speaker_aliases", "{}")
    try:
        d = json.loads(raw) if raw else {}
        return d if isinstance(d, dict) else {}
    except (ValueError, TypeError):
        return {}



def _speaker_display(device_id: str, default_name: str) -> str:
    alias = str(_speaker_aliases().get(device_id, "") or "").strip()
    return alias or default_name or device_id



@router.get("/api/speakers")
def list_speakers():
    # 本机调试开关：CT107/xiaomusic 不可达时跳过 12 秒探测，直接返回空列表，避免「我的」页 timeout。
    if os.environ.get("XIAOMUSIC_DISABLE", "").strip() in ("1", "true", "yes"):
        return {"devices": [], "selected": []}
    try:
        devs = speaker_gateway.speaker().devices()
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e)) from e
    selected = _resolve_speaker_ids()
    return {
        "devices": [{
            **d,
            "default_name": d.get("name") or d.get("device_id"),
            "name": _speaker_display(d["device_id"], d.get("name") or d.get("device_id")),
            "selected": d["device_id"] in selected,
        } for d in devs],
        "selected": [i for i in selected if i in {d["device_id"] for d in devs}],
    }



@router.post("/api/speakers/rename")
def rename_speaker(body: SpeakerRenameIn):
    """给音箱起一个自己看得懂的名字；名称留空则恢复设备默认名。"""
    did = body.device_id.strip()
    if not did:
        raise HTTPException(status_code=400, detail="缺少设备 ID")
    try:
        live = {d["device_id"]: d for d in speaker_gateway.speaker().devices()}
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e)) from e
    if did not in live:
        raise HTTPException(status_code=404, detail="音箱不存在")
    aliases = _speaker_aliases()
    name = body.name.strip()
    if name:
        aliases[did] = name
    else:
        aliases.pop(did, None)
    db.set_setting("speaker_aliases", json.dumps(aliases, ensure_ascii=False))
    return {"ok": True, "device_id": did,
            "name": _speaker_display(did, live[did].get("name") or did)}



@router.post("/api/speakers/config")
def save_speaker_config(body: SpeakerConfigIn):
    ids = [d for d in body.selected if d]
    if not ids:
        raise HTTPException(status_code=400, detail="至少选择一台音箱")
    live = {d["device_id"] for d in speaker_gateway.speaker().devices()}
    unknown = [i for i in ids if i not in live]
    if unknown:
        raise HTTPException(status_code=400, detail=f"音箱不存在：{unknown}")
    db.set_setting("speaker_selected_ids", json.dumps(ids))
    return {"ok": True, "selected": ids}



def _pick_test_audio() -> Path:
    """试听音频：优先 TEST_AUDIO；否则从已允许的音频库里取第一首可用文件。"""
    raw = os.environ.get("TEST_AUDIO", "").strip()
    if raw:
        return state.safe_audio_path(raw)
    items = state._AUDIO_LIB_CACHE.get("items") or []
    if not items:
        try:
            audio_library(limit=1)
        except OSError:
            pass
        items = state._AUDIO_LIB_CACHE.get("items") or []
    for x in items:
        try:
            return state.safe_audio_path(str(x.get("path", "")))
        except HTTPException:
            continue
    # 缓存为空时逐个允许根目录找一首（找到就停，不做全量扫描）
    for root in state.ALLOWED_AUDIO_ROOTS:
        if not root.is_dir():
            continue
        try:
            for p in root.rglob("*"):
                if p.is_file() and p.suffix.lower() in state._AUDIO_EXTS:
                    return p
        except OSError:
            continue
    raise HTTPException(status_code=404, detail="没有找到可试听的音频，请检查音频目录配置")



@router.post("/api/speaker/test")
def speaker_test(body: SpeakerTestIn):
    """单台试听：帮助确认音箱对应关系。音量默认 25。"""
    f = _pick_test_audio()
    url = f"http://{state.AUDIO_HOST}:{state.AUDIO_PORT}/api/audio?path={urllib.parse.quote(str(f))}"
    try:
        result = speaker_gateway.speaker().play_url(url, body.volume, device_id=body.device_id)
        return {"ok": True, "device_id": body.device_id, "result": result}
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e)) from e



@router.get("/api/speaker/status")
def speaker_status():
    try:
        ids = _resolve_speaker_ids()
        names = {d["device_id"]: d for d in speaker_gateway.speaker().devices()}
        out = []
        for did in ids:
            meta = names.get(did) or {}
            disp = _speaker_display(did, meta.get("name") or did)
            try:
                st = speaker_gateway.speaker().status(did)
                out.append({"device_id": did, "name": disp,
                            "ok": True, "status": st})
            except RuntimeError as e:
                out.append({"device_id": did, "name": disp,
                            "ok": False, "error": str(e)[:200]})
        return {"devices": out}
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=str(e)) from e



def _queue_key(profile_id: str, day: date) -> str:
    return f"speaker_queue_manual:{profile_id}:{day.isoformat()}"



def _load_manual_queue(profile_id: str, day: date) -> List[dict]:
    raw = db.get_setting(_queue_key(profile_id, day), "[]")
    try:
        data = json.loads(raw)
        return data if isinstance(data, list) else []
    except (ValueError, TypeError):
        return []



def _save_manual_queue(profile_id: str, day: date, items: List[dict]):
    db.set_setting(_queue_key(profile_id, day), json.dumps(items, ensure_ascii=False))



def _auto_queue(profile_id: str, day: date) -> List[dict]:
    """按当天课表生成音频曲目：音频任务 + 音频复习（源任务），按课表顺序。"""
    out = []
    today = scheduler.build_today(profile_id, day)
    conn = db.connect()
    for it in today.get("items") or []:
        if it.get("kind") != "audio":
            continue
        task_id = it.get("id") if it.get("type") == "task" else it.get("source_task_id")
        task = db.get_task(conn, task_id) if task_id else None
        if not task:
            continue
        path = task.get("resource_ref") or ""
        # 只要能直接推给小爱的本地音频；虚拟路径跳过
        if not path or "://" in path:
            continue
        try:
            state.safe_audio_path(path)
        except HTTPException:
            continue
        out.append({
            "key": f"auto:{it.get('type')}:{it.get('id')}",
            "title": it.get("title") or task.get("title") or f"任务 #{task_id}",
            "path": path,
            "source": "auto",
            "locked": True,
            "duration_min": it.get("duration_min") or 0,
        })
    conn.close()
    return out



@router.get("/api/speaker/queue")
def speaker_queue_get(profile_id: Optional[str] = None, date: date = Query(default_factory=date.today)):
    profile_id = profile_id or db.default_profile_id()
    auto = _auto_queue(profile_id, date)
    manual = _load_manual_queue(profile_id, date)
    # 过滤掉与自动生成重复路径的手动项，避免同曲播两遍
    auto_paths = {x["path"] for x in auto}
    manual = [m for m in manual if m.get("path") not in auto_paths]
    return {
        "profile_id": profile_id, "date": date.isoformat(),
        "items": auto + manual,
        "auto_count": len(auto), "manual_count": len(manual),
    }



@router.post("/api/speaker/queue/add")
def speaker_queue_add(body: SpeakerQueueAddIn):
    try:
        day = date.fromisoformat(body.date) if body.date else date.today()
    except ValueError:
        raise HTTPException(status_code=400, detail="date 格式应为 YYYY-MM-DD")
    f = state.safe_audio_path(body.path)  # 校验路径在允许目录内且文件存在
    manual = _load_manual_queue(body.profile_id, day)
    path = str(f)
    if any(m.get("path") == path for m in manual):
        return {"ok": True, "added": False, "reason": "已在播放列表", "items": _load_manual_queue(body.profile_id, day)}
    title = body.title.strip() or f.stem
    manual.append({
        "key": f"manual:{uuid.uuid4().hex[:12]}",
        "title": title, "path": path,
        "source": "manual", "locked": False, "duration_min": 0,
    })
    _save_manual_queue(body.profile_id, day, manual)
    return {"ok": True, "added": True, "items": manual}



@router.delete("/api/speaker/queue/{key}")
def speaker_queue_remove(key: str, profile_id: Optional[str] = None, date: date = Query(default_factory=date.today)):
    profile_id = profile_id or db.default_profile_id()
    """只允许删除手动追加项；课表自动生成的曲目锁定不可删。"""
    if key.startswith("auto:"):
        raise HTTPException(status_code=400, detail="课表自动生成的曲目不可删除")
    manual = _load_manual_queue(profile_id, date)
    left = [m for m in manual if m.get("key") != key]
    if len(left) == len(manual):
        raise HTTPException(status_code=404, detail="曲目不存在")
    _save_manual_queue(profile_id, date, left)
    return {"ok": True, "removed": key, "items": left}



@router.post("/api/speaker/stop")
def speaker_stop(all: bool = False):
    """all=true 停止账号下全部音箱（含不在播放组里的试听设备）；默认只停播放组。"""
    if all:
        try:
            ids = [d["device_id"] for d in speaker_gateway.speaker().devices()]
        except RuntimeError as e:
            raise HTTPException(status_code=502, detail=str(e)) from e
    else:
        ids = _resolve_speaker_ids()
    results, ok = [], True
    for did in ids:
        try:
            speaker_gateway.speaker().stop(device_id=did)
            results.append({"device_id": did, "ok": True})
        except RuntimeError as e:
            ok = False
            results.append({"device_id": did, "ok": False, "error": str(e)[:200]})
    return {"ok": ok, "stopped": ids, "devices": results}



@router.get("/api/broadcast")
def broadcast_get():
    s = morning_broadcast.get_settings()
    return {
        **s,
        "last_date": db.get_setting("broadcast_last_date") or "",
        "last_text": db.get_setting("broadcast_last_text") or "",
        "last_error": db.get_setting("broadcast_last_error") or "",
        # 页面直接展示将要播报的文案，不必等定时触发或试播。
        "today_text": morning_broadcast.compose_text(s["profile"]),
    }



@router.post("/api/broadcast/config")
def broadcast_save(payload: BroadcastConfigIn):
    import re as _re
    if not _re.match(r"^\d{1,2}:\d{2}$", payload.time.strip()):
        raise HTTPException(status_code=400, detail="时间格式应为 HH:MM")
    hh, mm = payload.time.strip().split(":")
    if not (0 <= int(hh) <= 23 and 0 <= int(mm) <= 59):
        raise HTTPException(status_code=400, detail="时间超出范围")
    if payload.speaker:
        live = {d["device_id"] for d in speaker_gateway.speaker().devices()}
        if payload.speaker not in live:
            raise HTTPException(status_code=400, detail="音箱不存在")
    if payload.template is not None:
        try:
            template = morning_broadcast.validate_template(payload.template)
        except ValueError as e:
            raise HTTPException(status_code=400, detail=str(e)) from e
        db.set_setting("broadcast_template", template)
    db.set_setting("broadcast_enabled", "1" if payload.enabled else "0")
    db.set_setting("broadcast_time", f"{int(hh):02d}:{int(mm):02d}")
    db.set_setting("broadcast_profile", payload.profile.strip() or "p-kids")
    db.set_setting("broadcast_speaker", payload.speaker.strip())
    db.set_setting("broadcast_volume", str(max(0, min(100, int(payload.volume)))))
    return {"ok": True, **morning_broadcast.get_settings()}



@router.post("/api/broadcast/preview")
def broadcast_preview(payload: BroadcastPreviewIn):
    """立即播报今日任务（试听）。"""
    profile = payload.profile or morning_broadcast.get_settings()["profile"]
    text = morning_broadcast.compose_text(profile)
    s = morning_broadcast.get_settings()
    volume = payload.volume if payload.volume is not None else s["volume"]
    speaker = payload.speaker if payload.speaker is not None else s["speaker"]
    try:
        result = morning_broadcast.speak(text, volume, speaker)
    except RuntimeError as e:
        raise HTTPException(status_code=502, detail=f"{e}") from e
    # 试播也记录文案，方便后台回看；last_date 不动，不影响当天定时播报。
    db.set_setting("broadcast_last_text", text)
    return {"ok": True, "text": text, "profile": profile, **result}

