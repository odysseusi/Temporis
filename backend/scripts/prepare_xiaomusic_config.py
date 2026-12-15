#!/usr/bin/env python3
"""容器启动时根据环境变量生成 xiaomusic 配置。

凭据只来自环境变量（.env / compose），不写进仓库；配置文件落在持久化卷
/app/conf/config.json，权限 0600。未配置账号/密码/cookie 时仍生成骨架，
xiaomusic 会以"无设备"状态启动，后台"我的"页会明确提示探测不到音箱。
"""
import json
import os
from pathlib import Path

CONF_DIR = Path(os.environ.get("XIAOMUSIC_CONF_DIR", "/app/conf"))
MUSIC_DIR = Path(os.environ.get("XIAOMUSIC_MUSIC_DIR", "/app/music"))
TARGET = CONF_DIR / "config.json"


def main():
    CONF_DIR.mkdir(parents=True, exist_ok=True)
    MUSIC_DIR.mkdir(parents=True, exist_ok=True)
    cfg = {
        "account": os.environ.get("XIAOMUSIC_ACCOUNT", "").strip(),
        "password": os.environ.get("XIAOMUSIC_PASSWORD", "").strip(),
        "cookie": os.environ.get("XIAOMUSIC_COOKIE", "").strip(),
        "mi_did": os.environ.get("XIAOMUSIC_MI_DID", "").strip(),
        "music_path": str(MUSIC_DIR),
        "temp_path": str(MUSIC_DIR / "tmp"),
        "download_path": str(MUSIC_DIR / "download"),
        "cache_dir": str(MUSIC_DIR / "cache"),
        "conf_path": str(CONF_DIR),
        "hostname": os.environ.get("XIAOMUSIC_HOSTNAME", "http://127.0.0.1"),
        "port": int(os.environ.get("XIAOMUSIC_PORT", "58091")),
        "public_port": int(os.environ.get("XIAOMUSIC_PUBLIC_PORT", "8899")),
        # 大曲库性能关键项：默认 ffprobe 路径 ./ffmpeg/bin 不存在，会逐首失败并写标签缓存导致 CPU 95%。
        # 固定用 mutagen 读时长，ffmpeg 走系统路径，首次启动即为正确值。
        "get_duration_type": os.environ.get("XIAOMUSIC_GET_DURATION_TYPE", "mutagen"),
        "ffmpeg_location": os.environ.get("XIAOMUSIC_FFMPEG_LOCATION", "/usr/bin"),
        "disable_httpauth": os.environ.get(
            "XIAOMUSIC_DISABLE_HTTPAUTH", "1"
        ).strip().lower() in ("1", "true", "yes"),
        "httpauth_username": os.environ.get("XIAOMUSIC_HTTPAUTH_USER", "").strip(),
        "httpauth_password": os.environ.get("XIAOMUSIC_HTTPAUTH_PASSWORD", "").strip(),
        "enable_analytics": False,
        "enable_file_watch": False,
        "disable_download": True,
        "verbose": os.environ.get("XIAOMUSIC_VERBOSE", "").strip().lower()
        in ("1", "true", "yes"),
    }
    TARGET.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), encoding="utf-8")
    try:
        TARGET.chmod(0o600)
    except OSError:
        pass
    print(f"xiaomusic config ready: {TARGET}")


if __name__ == "__main__":
    main()
