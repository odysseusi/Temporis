"""Temporis → xiaomusic 音箱适配层（DEV_xiaomusic 分支）。

本分支已彻底移除 Songloft：后端不再依赖 Songloft 静态二进制、miot 插件或 token。
所有音箱控制都通过同容器内 xiaomusic 的 HTTP API 完成。

xiaomusic 对外暴露的是它自己的设备标识 did（MiNA 的 miotDID），而 Temporis
数据库/UI 保存的是小爱设备的 deviceID（UUID）。这里在 devices() 时缓存两者
映射，其他接口统一接收 Temporis 侧的 device_id，内部翻译成 did 再调用。
"""
import base64
import os
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("XIAOMUSIC_BASE", "http://127.0.0.1:58091").rstrip("/")
HTTPAUTH_USER = os.environ.get("XIAOMUSIC_HTTPAUTH_USER", "").strip()
HTTPAUTH_PASSWORD = os.environ.get("XIAOMUSIC_HTTPAUTH_PASSWORD", "").strip()
DEVICE_ID = os.environ.get("XIAOMUSIC_DEVICE_ID", "").strip()
STOP_SETTLE_SEC = float(os.environ.get("XIAOMUSIC_STOP_SETTLE_SEC", "0.5"))

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
_DID_CACHE = {}  # Temporis device_id(UUID) -> xiaomusic did(miotDID)


def _request(method, path, params=None, payload=None):
    url = BASE + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    headers = {"Content-Type": "application/json"}
    if HTTPAUTH_USER or HTTPAUTH_PASSWORD:
        raw = f"{HTTPAUTH_USER}:{HTTPAUTH_PASSWORD}".encode("utf-8")
        headers["Authorization"] = "Basic " + base64.b64encode(raw).decode("ascii")
    data = None
    if payload is not None:
        import json
        data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with OPENER.open(req, timeout=12) as r:
            body = r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", "replace")
        raise RuntimeError(f"xiaomusic {e.code}: {body[:200]}") from e
    except urllib.error.URLError as e:
        raise RuntimeError(f"xiaomusic 不可达: {e}") from e
    import json
    try:
        return json.loads(body)
    except json.JSONDecodeError:
        return {"raw": body}


def _refresh_devices():
    """刷新设备并维护 device_id(UUID) → did(miotDID) 映射。"""
    data = _request("GET", "/device_list") or {}
    raw = data.get("devices") or []
    out, mapping = [], {}
    for h in raw:
        if not isinstance(h, dict):
            continue
        uuid = str(h.get("deviceID") or "").strip()
        did = str(h.get("miotDID") or h.get("did") or "").strip()
        if not uuid:
            continue
        if did:
            mapping[uuid] = did
        out.append({
            "device_id": uuid,
            "name": str(h.get("alias") or h.get("name") or uuid),
            "hardware": str(h.get("hardware") or ""),
            "presence": str(h.get("presence") or ("online" if h.get("online") else "")),
            "volume": h.get("volume") or 0,
            "did": did,
        })
    _DID_CACHE.clear()
    _DID_CACHE.update(mapping)
    return out


def devices():
    return _refresh_devices()


def _did(device_id=None):
    did_id = str(device_id or DEVICE_ID or "").strip()
    if not did_id:
        raise RuntimeError("未配置音箱设备 ID（XIAOMUSIC_DEVICE_ID）")
    did = _DID_CACHE.get(did_id)
    if not did:
        # 缓存未命中时刷新一次，兼容 xiaomusic 重启后设备列表变化。
        _refresh_devices()
        did = _DID_CACHE.get(did_id)
    if not did:
        raise RuntimeError(f"xiaomusic 中找不到设备 {did_id}，请先在「我的」页选择音箱")
    return did


def set_volume(volume: int, device_id: str = None):
    return _request("POST", "/setvolume", payload={
        "did": _did(device_id),
        "volume": max(0, min(100, int(volume))),
    })


def stop(device_id: str = None):
    return _request("POST", "/device/stop", payload={"did": _did(device_id)})


def play_url(url: str, volume: int = 60, device_id: str = None, stop_first: bool = True):
    """下发播放。默认先停旧播放，避免同一台设备叠出「一前一后两个音频」。"""
    did = _did(device_id)
    if stop_first:
        try:
            _request("POST", "/device/stop", payload={"did": did})
        except RuntimeError:
            pass  # 空闲设备 stop 可能报错，不影响继续下发
        if STOP_SETTLE_SEC > 0:
            time.sleep(STOP_SETTLE_SEC)
    if volume is not None:
        _request("POST", "/setvolume", payload={
            "did": did, "volume": max(0, min(100, int(volume))),
        })
    # xiaomusic 的 /playurl 路由会再 unquote 一次 URL；Temporis 传进来的
    # URL 已用 urllib.parse.quote 编码过路径（空格等为 %20），这里把 % 再
    # 编码一层，抵消路由层的二次解码，保证最终推给音箱的仍是合法编码 URL。
    return _request("GET", "/playurl", params={"did": did, "url": url.replace("%", "%25")})


def stop_devices(device_ids):
    """组播前集中停掉一组设备，末尾只缓冲一次。"""
    stopped = []
    for did_id in device_ids or []:
        try:
            stop(did_id)
            stopped.append(did_id)
        except RuntimeError:
            pass
    if device_ids and STOP_SETTLE_SEC > 0:
        time.sleep(STOP_SETTLE_SEC)
    return stopped


def pause(device_id: str = None):
    # xiaomusic 没有独立的暂停接口，"暂停" 口令映射到 stop。
    return stop(device_id)


def resume(device_id: str = None):
    did = _did(device_id)
    info = _request("GET", "/playingmusic", params={"did": did}) or {}
    name = str(info.get("cur_music") or "").strip()
    if not name:
        raise RuntimeError("xiaomusic 没有可恢复的当前曲目")
    return _request("POST", "/playmusic", payload={"did": did, "musicname": name})


def tts(text: str, volume: int = None, device_id: str = None):
    did = _did(device_id)
    if volume is not None:
        _request("POST", "/setvolume", payload={
            "did": did, "volume": max(0, min(100, int(volume))),
        })
    return _request("GET", "/playtts", params={"did": did, "text": text})


def status(device_id: str = None):
    return _request("GET", "/getplayerstatus", params={"did": _did(device_id)})
