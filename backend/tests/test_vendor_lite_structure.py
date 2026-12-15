"""vendor 内化裁剪版的结构性校验（纯 AST，不导入 xiaomusic）。

防止后续误把在线/插件/语音子系统加回来，或漏删静态主题。
"""
import ast
from pathlib import Path

VENDOR = Path(__file__).resolve().parents[1] / "vendor" / "xiaomusic"

REMOVED_MODULES = [
    "online_music.py", "js_plugin_manager.py", "js_plugin_runner.js",
    "js_adapter.py", "analytics.py", "conversation.py", "command_handler.py",
    "crontab.py", "file_watcher.py", "holiday.py", "plugin.py",
    "plugins-config-example.json",
]

REMOVED_STATIC_DIRS = [
    "icons", "default", "tailwind", "pure", "xplayer", "soundSpace",
    "iwebplayer", "onlineSearch", "weapp",
]

KEPT_AUDIO = ["xiaomusic_ok.mp3", "xiaomusic_error.mp3", "silence.mp3", "search.mp3"]


def test_removed_subsystem_files_absent():
    for f in REMOVED_MODULES:
        assert not (VENDOR / f).exists(), f"停用文件不应存在: {f}"


def test_removed_static_themes_absent():
    for d in REMOVED_STATIC_DIRS:
        assert not (VENDOR / "static" / d).exists(), f"主题目录不应存在: {d}"


def test_kept_audio_present():
    for f in KEPT_AUDIO:
        assert (VENDOR / "static" / f).exists(), f"提示音必须保留: {f}"


def test_no_external_reporting_in_cli():
    src = (VENDOR / "cli.py").read_text(encoding="utf-8")
    assert "sentry_sdk" not in src, "cli.py 不应有外部错误上报"
    assert "glitchtip" not in src


def test_xiaomusic_uses_lite_stubs():
    src = (VENDOR / "xiaomusic.py").read_text(encoding="utf-8")
    tree = ast.parse(src)
    imported = set()
    for n in ast.walk(tree):
        if isinstance(n, ast.ImportFrom) and n.module == "xiaomusic.lite_stubs":
            imported |= {a.name for a in n.names}
    assert "NoopOnlineMusic" in imported
    assert "NoopAnalytics" in imported
    assert "NoopConversationPoller" in imported
    # 确保重子系统没有被直接 import
    for bad in ("OnlineMusicService", "JSPluginManager", "Analytics", "ConversationPoller"):
        assert bad not in imported, f"不应直接导入重子系统: {bad}"


def test_router_whitelist_filters_online_endpoints():
    """评审用：白名单源码不含在线搜索/插件/下载端点函数名。"""
    src = (VENDOR / "api" / "routers" / "__init__.py").read_text(encoding="utf-8")
    for bad in ("search_online_music", "get_media_source", "downloadjson",
                "updateversion", "get_swagger_documentation"):
        assert bad not in src, f"白名单不应包含: {bad}"


def test_all_remaining_python_parses():
    import os
    errs = []
    for root, _, files in os.walk(VENDOR):
        for f in files:
            if f.endswith(".py"):
                p = Path(root) / f
                try:
                    ast.parse(p.read_text(encoding="utf-8"))
                except SyntaxError as e:
                    errs.append(f"{p}: {e}")
    assert not errs, "语法错误: " + "; ".join(errs)
