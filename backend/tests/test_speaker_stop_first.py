"""v0.4.4 回归：播放下发前先停旧播放，避免同一台音响叠出「一前一后两个音频」。"""
from types import SimpleNamespace

from app import songloft
from app.routes import speaker as speaker_route


def test_play_url_stops_before_playing(monkeypatch):
    """单台下发：stop → volume → play-url，顺序不能反。"""
    calls = []

    def fake_api(method, path, payload=None, retry=True):
        calls.append(path)
        return {"ok": True}

    monkeypatch.setattr(songloft, "_api", fake_api)
    monkeypatch.setattr(songloft, "STOP_SETTLE_SEC", 0.0)

    songloft.play_url("http://x/api/audio?path=a.mp3", volume=40, device_id="dev-A")

    assert calls == [
        "/api/v1/jsplugin/miot/mina/stop",
        "/api/v1/jsplugin/miot/mina/volume",
        "/api/v1/jsplugin/miot/mina/play-url",
    ]


def test_stop_failure_does_not_block_play(monkeypatch):
    """空闲设备 stop 报错也不能挡住本次下发。"""
    calls = []

    def fake_api(method, path, payload=None, retry=True):
        calls.append(path)
        if path.endswith("/stop"):
            raise RuntimeError("device offline")
        return {"ok": True}

    monkeypatch.setattr(songloft, "_api", fake_api)
    monkeypatch.setattr(songloft, "STOP_SETTLE_SEC", 0.0)

    result = songloft.play_url("http://x/api/audio", volume=40, device_id="dev-A")

    assert "/api/v1/jsplugin/miot/mina/play-url" in calls
    assert result == {"ok": True}


def test_stop_first_false_skips_stop(monkeypatch):
    """组播逐台下发时已集中清场，不再重复 stop。"""
    calls = []

    def fake_api(method, path, payload=None, retry=True):
        calls.append(path)
        return {"ok": True}

    monkeypatch.setattr(songloft, "_api", fake_api)
    monkeypatch.setattr(songloft, "STOP_SETTLE_SEC", 0.0)

    songloft.play_url("http://x/api/audio", volume=40, device_id="dev-A", stop_first=False)

    assert calls == [
        "/api/v1/jsplugin/miot/mina/volume",
        "/api/v1/jsplugin/miot/mina/play-url",
    ]


def test_stop_devices_stops_all_then_settles_once(monkeypatch):
    """集中清场：每台都 stop，但末尾只缓冲一次，不逐台累加等待。"""
    stops, sleeps = [], []
    monkeypatch.setattr(songloft, "stop", lambda did: stops.append(did))
    monkeypatch.setattr(songloft, "time", SimpleNamespace(sleep=lambda s: sleeps.append(s)))
    monkeypatch.setattr(songloft, "STOP_SETTLE_SEC", 0.5)

    ret = songloft.stop_devices(["a", "b", "c"])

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

    monkeypatch.setattr(songloft, "stop_devices", fake_stop_devices)
    monkeypatch.setattr(songloft, "play_url", fake_play_url)

    result = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B"])

    assert events[0] == ("stop_group", ["dev-A", "dev-B"])
    assert ("play", "dev-A", False) in events
    assert ("play", "dev-B", False) in events
    assert result["ok"] is True
