"""音箱控制端口：Temporis 业务层与底层音箱网关之间的唯一契约。

业务代码（routes/speaker.py、broadcast.py）只依赖本协议的接口，
不 import 任何具体实现。当前实现是 xiaomusic HTTP 适配器，
未来可替换为其他网关而不动业务代码。
"""
from typing import Any, List, Optional, Protocol


class SpeakerPort(Protocol):
    """音箱网关能力集合。

    所有方法语义与既有 app/xiaomusic.py 保持一致，避免迁移期行为漂移。
    device_id 一律使用 Temporis 侧的 deviceID（UUID），实现内部自行翻译成
    底层网关标识；did 映射是实现细节，不暴露给业务层。
    """

    #: 未指定设备时的默认设备 ID（来自配置/环境变量）。
    DEVICE_ID: str

    def devices(self) -> List[dict]:
        """返回当前账号下可用设备列表。"""
        ...

    def stop_devices(self, device_ids: List[str]) -> List[str]:
        """组播前集中停掉一组设备，返回成功停止的设备 ID。"""
        ...

    def play_url(
        self,
        url: str,
        volume: int = 60,
        device_id: Optional[str] = None,
        stop_first: bool = True,
    ) -> Any:
        """向单台设备下发音频 URL 播放。"""
        ...

    def set_volume(self, volume: int, device_id: Optional[str] = None) -> Any:
        ...

    def stop(self, device_id: Optional[str] = None) -> Any:
        ...

    def pause(self, device_id: Optional[str] = None) -> Any:
        ...

    def resume(self, device_id: Optional[str] = None) -> Any:
        ...

    def tts(
        self,
        text: str,
        volume: Optional[int] = None,
        device_id: Optional[str] = None,
    ) -> Any:
        """文本转语音播报。"""
        ...

    def status(self, device_id: Optional[str] = None) -> Any:
        ...
