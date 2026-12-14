"""解耦验证：业务层只依赖 SpeakerPort，可注入假实现，不触碰真机/xiaomusic。"""
import pytest

from app import speaker_gateway
from app.adapters.fake_speaker import FakeSpeaker
from app.routes import speaker as speaker_route


@pytest.fixture
def fake_spk():
    fake = FakeSpeaker()
    speaker_gateway.use(fake)
    yield fake
    speaker_gateway.reset()


def test_gateway_returns_injected_fake(fake_spk):
    """注入后业务层拿到的是假实现，而非 xiaomusic 适配器。"""
    assert speaker_gateway.speaker() is fake_spk


def test_group_play_uses_port_without_network(fake_spk):
    """组播走端口：先集中停播，再逐台 stop_first=False 下发；全程无网络。"""
    result = speaker_route._speaker_play(
        "http://127.0.0.1:8899/api/audio?path=a.mp3", 40, ["dev-A", "dev-B"]
    )
    methods = [c["method"] for c in fake_spk.calls]
    assert "stop_devices" in methods
    plays = [c for c in fake_spk.calls if c["method"] == "play_url"]
    assert [p["device_id"] for p in plays] == ["dev-A", "dev-B"]
    assert all(p["stop_first"] is False for p in plays)
    assert methods.index("stop_devices") < methods.index("play_url")
    assert result["ok"] is True


def test_broadcast_tts_uses_port(fake_spk):
    """晨间播报走端口的 tts，不发 HTTP。"""
    from app import broadcast
    result = broadcast.speak("早上好", 30, "dev-A")
    tts = [c for c in fake_spk.calls if c["method"] == "tts"]
    assert len(tts) == 1
    assert tts[0]["text"] == "早上好"
    assert tts[0]["device_id"] == "dev-A"
    assert result["ok"] is True


def test_reset_rebuilds_default_adapter(fake_spk):
    """reset 后恢复默认 xiaomusic 适配器，不残留假实例。"""
    speaker_gateway.reset()
    from app.adapters.xiaomusic_adapter import XiaomusicAdapter
    assert isinstance(speaker_gateway.speaker(), XiaomusicAdapter)
