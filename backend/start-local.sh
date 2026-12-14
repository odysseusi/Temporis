#!/usr/bin/env bash
# 本机开发后端启动脚本（Windows Git Bash）
# 把 NAS 媒体根 /vol00/HGST HTS541010A9E680/kids 映射到本机已挂载的飞牛 SMB 盘符 X:，
# 媒体子目录为 1.0 Video / 2.0 Audio / 3.0 Book（与本机 X: 同名，直接对应）；
# 并跳过本机不可达的 xiaomusic 音箱探测（12s 超时会让「我的」页 timeout）。
# 线上 CT107 不使用本脚本，也不设置这些环境变量；上线前需先把新盘挂进容器。
set -e
cd "$(dirname "$0")"

export NAS_LOCAL_ROOT="${NAS_LOCAL_ROOT:-X:}"
export XIAOMUSIC_DISABLE="${XIAOMUSIC_DISABLE:-1}"
export THUMB_DIR="${THUMB_DIR:-$(pwd)/data/thumbs}"
# 按任务集数在 NAS 视频目录里找同集文件，给本机模拟器演示用
export VIDEO_LOCAL_FALLBACK="${VIDEO_LOCAL_FALLBACK:-1}"

# ---- 四类媒体路径（与线上 compose.yaml 一一对应，换目录只改这里）----
# NAS_LOCAL_ROOT=X: 会把下面的 /vol00 路径自动映射到本机 X:/kids 同名目录。
export MEDIA_ROOT="${MEDIA_ROOT:-/vol00/HGST HTS541010A9E680/kids}"
export VIDEO_ROOTS="${VIDEO_ROOTS:-/vol00/HGST HTS541010A9E680/kids/1.0 Video}"
export AUDIO_ROOTS="${AUDIO_ROOTS:-/vol00/HGST HTS541010A9E680/kids/2.0 Audio}"
export BOOK_ROOTS="${BOOK_ROOTS:-/vol00/HGST HTS541010A9E680/kids/3.0 Book}"
# 课外视频库：本机直接读 W: 盘（kids 目录），含 1.0 Video / 4.0 Movie 两个库
export EXTRA_VIDEO_ROOTS="${EXTRA_VIDEO_ROOTS:-W:/1.0 Video,W:/4.0 Movie}"

echo "Temporis local backend: NAS=$NAS_LOCAL_ROOT  xiaomusicDisabled=$XIAOMUSIC_DISABLE"
exec .venv/Scripts/python.exe -m uvicorn app.main:app --host 0.0.0.0 --port 8899
