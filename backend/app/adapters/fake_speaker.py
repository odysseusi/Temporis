"""SpeakerPort 的内存假实现，供单元测试使用。

不发起任何网络请求，记录所有调用，便于断言「停播→下发」顺序、
组播清场等行为。通过 SPEAKER_ADAPTER=fake 或 speaker_gateway.use() 启用。
"""
from typing import Any, Dict, List, Optional


class FakeSpeaker:
    def __init__(self, devices_list: Optional[List[dict]] = None):
        self.DEVICE_ID = "fake-device"
        self.calls: List[dict] = []
        self._devices = devices_list if devices_list is not None else [
            {"device_id": "dev-A", "name": "客厅", "hardware": "LX06", "did": "did-A"},
            {"device_id": "dev-B", "name": "卧室", "hardware": "LX06", "did": "did-B"},
        ]

    def _log(self, method: str, **kw):
        self.calls.append({"method": method, **kw})
        return {"ok": True}

    def devices(self) -> List[dict]:
        self._log("devices")
        return [dict(d) for d in self._devices]

    def stop_devices(self, device_ids: List[str]) -> List[str]:
        self._log("stop_devices", device_ids=list(device_ids))
        return list(device_ids)

    def play_url(self, url, volume=60, device_id=None, stop_first=True):
        return self._log("play_url", url=url, volume=volume,
                         device_id=device_id, stop_first=stop_first)

    def set_volume(self, volume, device_id=None):
        return self._log("set_volume", volume=volume, device_id=device_id)

    def stop(self, device_id=None):
        return self._log("stop", device_id=device_id)

    def pause(self, device_id=None):
        return self._log("pause", device_id=device_id)

    def resume(self, device_id=None):
        return self._log("resume", device_id=device_id)

    def tts(self, text, volume=None, device_id=None):
        return self._log("tts", text=text, volume=volume, device_id=device_id)

    def status(self, device_id=None):
        return self._log("status", device_id=device_id)
