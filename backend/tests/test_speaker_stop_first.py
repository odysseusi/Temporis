"""DEV_xiaomusic 回归：播放下发前先停旧播放，避免同一台音响叠出「一前一后两个音频」。"""
from types import SimpleNamespace

from app import xiaomusic
from app.routes import speaker as speaker_route


def test_play_url_stops_before_playing(monkeypatch):
    """单台下发：device/stop → setvolume → playurl，顺序不能反。"""
    calls = []

    def fake_request(method, path, params=None, payload=None):
        calls.append(path)
        return {"ok": True}

    monkeypatch.setattr(xiaomusic, "_request", fake_request)
    monkeypatch.setattr(xiaomusic, "_did", lambda did=None: "did-A")
    monkeypatch.setattr(xiaomusic, "STOP_SETTLE_SEC", 0.0)

    xiaomusic.play_url("http://x/api/audio?path=a.mp3", volume=40, device_id="dev-A")

    assert calls == ["/device/stop", "/setvolume", "/playurl"]


def test_stop_failure_does_not_block_play(monkeypatch):
    """空闲设备 stop 报错也不能挡住本次下发。"""
    calls = []

    def fake_request(method, path, params=None, payload=None):
        calls.append(path)
        if path == "/device/stop":
            raise RuntimeError("device offline")
        return {"ok": True}

    monkeypatch.setattr(xiaomusic, "_request", fake_request)
    monkeypatch.setattr(xiaomusic, "_did", lambda did=None: "did-A")
    monkeypatch.setattr(xiaomusic, "STOP_SETTLE_SEC", 0.0)

    result = xiaomusic.play_url("http://x/api/audio", volume=40, device_id="dev-A")

    assert "/playurl" in calls
    assert result == {"ok": True}


def test_stop_first_false_skips_stop(monkeypatch):
    """组播逐台下发时已集中清场，不再重复 stop。"""
    calls = []

    def fake_request(method, path, params=None, payload=None):
        calls.append(path)
        return {"ok": True}

    monkeypatch.setattr(xiaomusic, "_request", fake_request)
    monkeypatch.setattr(xiaomusic, "_did", lambda did=None: "did-A")
    monkeypatch.setattr(xiaomusic, "STOP_SETTLE_SEC", 0.0)

    xiaomusic.play_url("http://x/api/audio", volume=40, device_id="dev-A", stop_first=False)

    assert calls == ["/setvolume", "/playurl"]


def test_devices_maps_uuid_to_did(monkeypatch):
    """device_id(UUID) → miotDID 映射是 xiaomusic 适配层的关键。"""
    monkeypatch.setattr(xiaomusic, "_request", lambda *a, **k: {"devices": [{
        "deviceID": "bc19b057-uuid", "miotDID": "123456", "hardware": "LX06", "alias": "小爱音箱pro",
    }]})

    out = xiaomusic.devices()

    assert out[0]["device_id"] == "bc19b057-uuid"
    assert xiaomusic._did("bc19b057-uuid") == "123456"


def test_play_url_double_encodes_for_xiaomusic(monkeypatch):
    """xiaomusic /playurl 会二次 unquote，%20 必须以 %2520 进入查询串。"""
    seen = {}

    def fake_request(method, path, params=None, payload=None):
        if path == "/playurl":
            seen["url"] = params["url"]
        return {"ok": True}

    monkeypatch.setattr(xiaomusic, "_request", fake_request)
    monkeypatch.setattr(xiaomusic, "_did", lambda did=None: "did-A")
    monkeypatch.setattr(xiaomusic, "STOP_SETTLE_SEC", 0.0)

    xiaomusic.play_url("http://x/api/audio?path=a%20b.mp3", volume=40,
                       device_id="dev-A", stop_first=False)

    assert "%2520" in seen["url"]


def test_stop_devices_stops_all_then_settles_once(monkeypatch):
    """集中清场：每台都 stop，但末尾只缓冲一次，不逐台累加等待。"""
    stops, sleeps = [], []
    monkeypatch.setattr(xiaomusic, "stop", lambda did: stops.append(did))
    monkeypatch.setattr(xiaomusic, "time", SimpleNamespace(sleep=lambda s: sleeps.append(s)))
    monkeypatch.setattr(xiaomusic, "STOP_SETTLE_SEC", 0.5)

    ret = xiaomusic.stop_devices(["a", "b", "c"])

    assert stops == ["a", "b", "c"]
    assert ret == ["a", "b", "c"]
    assert sleeps == [0.5]


def test_speaker_play_group_clears_before_playing(monkeypatch):
    """组播入口：先集中停所有设备，再逐台以 stop_first=False 下发。"""
    events = []

    def fake_stop_devices(ids):
        events.append(("stop_group", list(ids)))
        return list(ids)

    def fake_play_url(url, volume, device_id=None, stop_first=True):
        events.append(("play", device_id, stop_first))
        return {"ok": True}

    monkeypatch.setattr(xiaomusic, "stop_devices", fake_stop_devices)
    monkeypatch.setattr(xiaomusic, "play_url", fake_play_url)

    result = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B"])

    assert events[0] == ("stop_group", ["dev-A", "dev-B"])
    assert ("play", "dev-A", False) in events
    assert ("play", "dev-B", False) in events
    assert result["ok"] is True
