"""SpeakerPort 的 xiaomusic HTTP 实现。

这是唯一知道「底层是 xiaomusic」的地方。内部委托给 app.xiaomusic
（同容器内 HTTP 客户端），把端口语义翻译成 xiaomusic API 调用。
device_id → miotDID 映射、stop-first 顺序、URL 二次编码等底层细节全部封在此处。
"""
from typing import Any, List, Optional

from .. import xiaomusic as _xm
from ..ports.speaker import SpeakerPort


class XiaomusicAdapter:
    """把现有函数式模块包装成 SpeakerPort 实例，保持行为完全一致。"""

    @property
    def DEVICE_ID(self) -> str:
        return _xm.DEVICE_ID

    def devices(self) -> List[dict]:
        return _xm.devices()

    def stop_devices(self, device_ids: List[str]) -> List[str]:
        return _xm.stop_devices(device_ids)

    def play_url(
        self,
        url: str,
        volume: int = 60,
        device_id: Optional[str] = None,
        stop_first: bool = True,
    ) -> Any:
        return _xm.play_url(url, volume, device_id=device_id, stop_first=stop_first)

    def set_volume(self, volume: int, device_id: Optional[str] = None) -> Any:
        return _xm.set_volume(volume, device_id=device_id)

    def stop(self, device_id: Optional[str] = None) -> Any:
        return _xm.stop(device_id=device_id)

    def pause(self, device_id: Optional[str] = None) -> Any:
        return _xm.pause(device_id=device_id)

    def resume(self, device_id: Optional[str] = None) -> Any:
        return _xm.resume(device_id=device_id)

    def tts(
        self,
        text: str,
        volume: Optional[int] = None,
        device_id: Optional[str] = None,
    ) -> Any:
        return _xm.tts(text, volume, device_id=device_id)

    def status(self, device_id: Optional[str] = None) -> Any:
        return _xm.status(device_id=device_id)


# 供类型检查：确认实现满足契约（运行时无副作用）
_PORT_CHECK: SpeakerPort = XiaomusicAdapter()
