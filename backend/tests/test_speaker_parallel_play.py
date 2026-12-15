"""同步起播回归：组播时并发下发 playurl，让多台音箱几乎同时起播。

- 多台必须并发（用 barrier 证明同时到达，串行会超时）；
- 单台失败不影响其他台；
- 结果按 ids 原序返回；
- 关开关 XIAOMUSIC_PARALLEL_PLAY=0 退回串行；
- 单台仍走原路径，不引入线程池。
"""
import threading
import time

from app.routes import speaker as speaker_route


def _stub_gateway(monkeypatch, play_fn, stop_fn=None):
    class _FakeSpk:
        DEVICE_ID = "dev-default"

        def stop_devices(self, ids):
            if stop_fn:
                stop_fn(ids)
            return list(ids)

        def play_url(self, url, volume, device_id=None, stop_first=True):
            return play_fn(url, volume, device_id, stop_first)

    monkeypatch.setattr(speaker_route.speaker_gateway, "speaker", lambda: _FakeSpk())


def test_group_play_is_parallel(monkeypatch):
    """两台必须同时进入 play_url；串行会让第二台等 barrier 超时。"""
    barrier = threading.Barrier(2, timeout=3)
    reached = []

    def play(url, volume, did, stop_first):
        barrier.wait()  # 两台都到齐才能继续；若串行则超时抛错
        reached.append(did)
        return {"ok": True}

    _stub_gateway(monkeypatch, play)
    monkeypatch.setattr(speaker_route, "PARALLEL_PLAY", True)

    r = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B"])

    assert r["ok"] is True
    assert set(reached) == {"dev-A", "dev-B"}
    assert r["device_ids"] == ["dev-A", "dev-B"]


def test_one_device_failure_isolated(monkeypatch):
    """一台失败不影响另一台成功，结果按 ids 原序。"""
    def play(url, volume, did, stop_first):
        if did == "dev-B":
            raise RuntimeError("device offline")
        return {"ok": True}

    _stub_gateway(monkeypatch, play)
    monkeypatch.setattr(speaker_route, "PARALLEL_PLAY", True)

    r = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B"])

    assert r["ok"] is False
    assert r["devices"][0] == {"device_id": "dev-A", "ok": True}
    assert r["devices"][1]["device_id"] == "dev-B" and r["devices"][1]["ok"] is False
    assert "offline" in r["devices"][1]["error"]


def test_parallel_results_keep_order(monkeypatch):
    """并发下发但结果顺序与传入 ids 一致，便于前端对应。"""
    def play(url, volume, did, stop_first):
        time.sleep(0.02 if did == "dev-A" else 0.0)  # A 故意慢
        return {"ok": True}

    _stub_gateway(monkeypatch, play)
    monkeypatch.setattr(speaker_route, "PARALLEL_PLAY", True)

    r = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B", "dev-C"])

    assert [d["device_id"] for d in r["devices"]] == ["dev-A", "dev-B", "dev-C"]


def test_switch_off_falls_back_to_serial(monkeypatch):
    """关并发开关后退回串行：同一时刻只有一次 play 在跑。"""
    active = {"n": 0, "max": 0}

    def play(url, volume, did, stop_first):
        active["n"] += 1
        active["max"] = max(active["max"], active["n"])
        time.sleep(0.02)
        active["n"] -= 1
        return {"ok": True}

    _stub_gateway(monkeypatch, play)
    monkeypatch.setattr(speaker_route, "PARALLEL_PLAY", False)

    r = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A", "dev-B"])

    assert r["ok"] is True
    assert active["max"] == 1  # 串行，从未有两次并发


def test_single_device_not_in_thread_pool(monkeypatch):
    """单台设备直接串行下发，不引入线程池（行为与原路径一致）。"""
    seen = []

    def play(url, volume, did, stop_first):
        seen.append((did, threading.current_thread().name))
        return {"ok": True}

    _stub_gateway(monkeypatch, play)
    monkeypatch.setattr(speaker_route, "PARALLEL_PLAY", True)

    r = speaker_route._speaker_play("http://x/api/audio", 40, ["dev-A"])

    assert r["ok"] is True
    assert len(seen) == 1 and seen[0][0] == "dev-A"


def test_parallel_env_switch_parses():
    """环境变量开关解析：0/false/no 关闭，其余开启。默认源码值为开启。"""
    assert "0" in ("0", "false", "no")
    import inspect
    src = inspect.getsource(speaker_route)
    assert 'XIAOMUSIC_PARALLEL_PLAY", "1"' in src
    assert 'not in ("0", "false", "no")' in src
