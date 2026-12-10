import json
import os
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

# P7：移除所有硬编码的账号 ID / 设备 ID / 局域网 IP。
# 这些值必须由部署环境（.env / compose）显式提供；SONGLOFT_DISABLE=1 时不会用到。
BASE = os.environ.get("SONGLOFT_BASE", "http://127.0.0.1:58091")
ADMIN_USER = os.environ.get("SONGLOFT_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("SONGLOFT_ADMIN_PASSWORD", "").strip()
ACCOUNT_ID = os.environ.get("SONGLOFT_ACCOUNT_ID", "").strip()
DEVICE_ID = os.environ.get("SONGLOFT_DEVICE_ID", "").strip()
TOKEN_FILE = Path(os.environ.get("SONGLOFT_TOKEN_FILE", str(Path(__file__).resolve().parent.parent / "data" / "songloft_token.txt")))

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


class SongloftUnauthorized(RuntimeError):
    """P7：token 过期（HTTP 401），由 _api 捕获后重登一次。"""


def _request(method, path, payload=None, token=None):
    url = BASE + path
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with OPENER.open(req, timeout=12) as r:
            body = r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", "replace")
        if e.code == 401:
            # P7：token 过期由 _api 捕获后重登一次
            raise SongloftUnauthorized(f"Songloft 401: {body[:200]}") from e
        raise RuntimeError(f"Songloft {e.code}: {body[:200]}") from e
    try:
        return json.loads(body)
    except json.JSONDecodeError:
        return {"raw": body}


def login():
    if not ADMIN_PASSWORD:
        raise RuntimeError(
            "未配置 SONGLOFT_ADMIN_PASSWORD：请在 .env 中设置后重启服务"
        )
    d = _request("POST", "/api/v1/auth/login", {
        "username": ADMIN_USER, "password": ADMIN_PASSWORD,
    })
    token = d.get("access_token") or d.get("token")
    if not token:
        raise RuntimeError("Songloft 登录响应缺少 access_token")
    TOKEN_FILE.parent.mkdir(parents=True, exist_ok=True)
    TOKEN_FILE.write_text(token, encoding="utf-8")
    try:
        TOKEN_FILE.chmod(0o600)
    except OSError:
        pass
    return token


def token():
    try:
        t = TOKEN_FILE.read_text(encoding="utf-8").strip()
        if t:
            return t
    except OSError:
        pass
    return login()


def _api(method, path, payload=None, retry=True):
    t = token()
    try:
        d = _request(method, path, payload, t)
    except SongloftUnauthorized:
        if not retry:
            raise
        login()  # 401 过期：重新登录一次再试
        return _api(method, path, payload, False)
    if isinstance(d, dict) and d.get("success") is False and retry:
        login()
        return _api(method, path, payload, False)
    return d


def devices():
    """列出账号下全部小爱音箱（mina 插件）。"""
    d = _api("GET", "/api/v1/jsplugin/miot/mina/devices")
    out = []
    for acct in (d or {}).get("data") or []:
        for dev in acct.get("devices") or []:
            out.append({
                "device_id": dev.get("deviceID"),
                "name": dev.get("name") or dev.get("alias") or dev.get("deviceID"),
                "hardware": dev.get("hardware") or "",
                "presence": dev.get("presence") or "",
                "volume": dev.get("volume") or 0,
            })
    return out


def set_volume(volume: int, device_id: str = None):
    did = device_id or DEVICE_ID
    return _api("POST", "/api/v1/jsplugin/miot/mina/volume", {
        "account_id": ACCOUNT_ID, "device_id": did,
        "volume": max(0, min(100, int(volume))),
    })


def play_url(url: str, volume: int = 60, device_id: str = None):
    did = device_id or DEVICE_ID
    if volume is not None:
        set_volume(volume, did)
    return _api("POST", "/api/v1/jsplugin/miot/mina/play-url", {
        "account_id": ACCOUNT_ID, "device_id": did, "url": url,
    })


def pause(device_id: str = None):
    did = device_id or DEVICE_ID
    return _api("POST", "/api/v1/jsplugin/miot/mina/pause", {
        "account_id": ACCOUNT_ID, "device_id": did,
    })


def resume(device_id: str = None):
    did = device_id or DEVICE_ID
    return _api("POST", "/api/v1/jsplugin/miot/mina/resume", {
        "account_id": ACCOUNT_ID, "device_id": did,
    })


def tts(text: str, volume: int = None, device_id: str = None):
    """让小爱音箱直接朗读文本（mina tts 端点）。"""
    did = device_id or DEVICE_ID
    if volume is not None:
        _api("POST", "/api/v1/jsplugin/miot/mina/volume", {
            "account_id": ACCOUNT_ID, "device_id": did,
            "volume": max(0, min(100, int(volume))),
        })
    return _api("POST", "/api/v1/jsplugin/miot/mina/tts", {
        "account_id": ACCOUNT_ID, "device_id": did, "text": text,
    })


def status(device_id: str = None):
    did = device_id or DEVICE_ID
    q = urllib.parse.urlencode({"account_id": ACCOUNT_ID, "device_id": did})
    return _api("GET", f"/api/v1/jsplugin/miot/mina/status?{q}")


def stop(device_id: str = None):
    did = device_id or DEVICE_ID
    return _api("POST", "/api/v1/jsplugin/miot/mina/stop", {
        "account_id": ACCOUNT_ID, "device_id": did,
    })
