"""Temporis 内化裁剪版：无头化存根。

背景：本项目只保留小米登录/设备/播放/曲库/歌单，语音口令、在线音乐、
JS 插件、统计上报等子系统一律停用。为避免改动 device_player.py / xiaomusic.py
里散布的调用点（风险高），这里提供接口兼容的空实现，在 XiaoMusic.__init__
中替换对应子系统。这样播放链无需改动即可继续工作，被停用功能真实失效。
"""


class _AsyncNoop:
    """任意方法都返回可 await 的无操作。"""

    async def __call__(self, *args, **kwargs):
        return None

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopAnalytics:
    """统计上报停用：所有事件静默丢弃。"""

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopOnlineMusic:
    """在线音乐/插件解析器停用。

    只保留 default_url —— handle_fatal_error 用它拼提示音 URL。
    URL 结构必须与原版 online_music.default_url 完全一致。
    """

    def __init__(self, config=None):
        self.config = config

    def default_url(self, name="silence.mp3"):
        config = self.config
        if config and hasattr(config, "hostname") and hasattr(config, "public_port"):
            base = f"{config.hostname}:{config.public_port}"
        else:
            base = "http://127.0.0.1:8899"
        return f"{base}/static/{name}"

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopJSPluginManager:
    """JS 插件运行时停用。

    device_player.auto_add_song 会判 None 直接返回，故这里可被置为 None；
    若保留对象则 get_auto_add_song 必须返回 False 才不触发在线加歌。
    """

    def get_auto_add_song(self):
        return False

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopPluginManager:
    """Python 插件执行停用。"""

    async def execute_plugin(self, code):
        return None

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopConversationPoller:
    """语音口令轮询停用。"""

    async def run_conversation_loop(self, *args, **kwargs):
        return None

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopCrontab:
    """定时任务停用。"""

    def start(self):
        return None

    def reload_config(self, *args, **kwargs):
        return None

    def __getattr__(self, name):
        return _AsyncNoop()


class NoopFileWatcher:
    """目录文件监控停用（曲库更新走管理页面手动刷新）。"""

    def start(self, *args, **kwargs):
        return None

    def stop(self):
        return None

    def __getattr__(self, name):
        return _AsyncNoop()
