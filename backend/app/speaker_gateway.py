"""音箱端口的运行时绑定点。

业务代码统一通过 speaker_gateway.speaker() 获取 SpeakerPort 实例，
而不是直接 import xiaomusic。这样：
- 业务层与具体实现解耦（依赖倒置）；
- 测试可用 SPEAKER_ADAPTER=fake 或 use(fake) 注入假实现；
- 未来替换网关只需在这里改一行，不动业务代码。

默认实现 = xiaomusic HTTP 适配器（同容器内 HTTP 边界，刻意保留以隔离故障）。
"""
import os
from typing import Optional

from .ports.speaker import SpeakerPort

_INSTANCE: Optional[SpeakerPort] = None


def _build() -> SpeakerPort:
    kind = os.environ.get("SPEAKER_ADAPTER", "xiaomusic").strip().lower()
    if kind == "fake":
        from .adapters.fake_speaker import FakeSpeaker
        return FakeSpeaker()
    # 默认且唯一生产实现
    from .adapters.xiaomusic_adapter import XiaomusicAdapter
    return XiaomusicAdapter()


def speaker() -> SpeakerPort:
    """返回共享的端口实例（懒加载）。"""
    global _INSTANCE
    if _INSTANCE is None:
        _INSTANCE = _build()
    return _INSTANCE


def use(instance: Optional[SpeakerPort]) -> None:
    """覆盖端口实例（测试/本地注入用）；传 None 恢复默认。"""
    global _INSTANCE
    _INSTANCE = instance


def reset() -> None:
    """丢弃当前实例，下次 speaker() 按环境变量重建。"""
    global _INSTANCE
    _INSTANCE = None
