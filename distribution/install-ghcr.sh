#!/usr/bin/env bash
# Temporis 一键安装：直接从 GitHub GHCR 拉取后端镜像，无需源码、无需本地构建。
# 可单独下载本文件执行：
#   curl -fsSL https://raw.githubusercontent.com/odysseusi/Temporis/main/distribution/install-ghcr.sh -o install-ghcr.sh
#   chmod +x install-ghcr.sh && ./install-ghcr.sh
#
# 用法：
#   ./install-ghcr.sh                                   # 交互安装（-latest）
#   ./install-ghcr.sh --version v0.6.0 --media-dir /srv/temporis/media --quiet
set -euo pipefail

DEFAULT_VERSION="latest"
DEFAULT_DIR="./temporis"
DEFAULT_PORT="8899"

VERSION="${VERSION:-$DEFAULT_VERSION}"
INSTALL_DIR="${INSTALL_DIR:-$DEFAULT_DIR}"
MEDIA_DIR="${MEDIA_DIR:-}"
HTTP_PORT="${HTTP_PORT:-$DEFAULT_PORT}"
XIAOMUSIC_PORT="${XIAOMUSIC_PORT:-58091}"
XIAOMUSIC_DISABLE="${XIAOMUSIC_DISABLE:-1}"
XIAOMUSIC_ACCOUNT="${XIAOMUSIC_ACCOUNT:-}"
XIAOMUSIC_PASSWORD="${XIAOMUSIC_PASSWORD:-}"
XIAOMUSIC_COOKIE="${XIAOMUSIC_COOKIE:-}"
XIAOMUSIC_MI_DID="${XIAOMUSIC_MI_DID:-}"
XIAOMUSIC_DEVICE_ID="${XIAOMUSIC_DEVICE_ID:-}"
QUIET="${QUIET:-}"

while [ $# -gt 0 ]; do
  case "$1" in
    --version)    VERSION="${2:-}"; shift 2 ;;
    --dir)        INSTALL_DIR="${2:-}"; shift 2 ;;
    --media-dir)  MEDIA_DIR="${2:-}"; shift 2 ;;
    --port)       HTTP_PORT="${2:-}"; shift 2 ;;
    --quiet)      QUIET=1; shift ;;
    -h|--help)
      sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
      exit 0 ;;
    *) echo "未知参数: $1" >&2; exit 1 ;;
  esac
done

echo "================================================"
echo " Temporis 一键安装（GitHub / GHCR 镜像）"
echo "================================================"

command -v docker >/dev/null 2>&1 || { echo "请先安装 Docker" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "需要 Docker Compose v2 插件" >&2; exit 1; }

if [ -z "$MEDIA_DIR" ] && [ -z "$QUIET" ]; then
  read -r -p "媒体根目录绝对路径（含 1.0 Video / 2.0 Audio / 3.0 Book / 4.0 Movie）: " MEDIA_DIR
fi
[ -n "$MEDIA_DIR" ] || { echo "必须用 --media-dir 或 MEDIA_DIR 指定媒体目录" >&2; exit 1; }
case "$MEDIA_DIR" in
  /*) ;;
  *) echo "媒体目录必须是绝对路径（以 / 开头）" >&2; exit 1 ;;
esac
MEDIA_DIR="${MEDIA_DIR/#\~/$HOME}"
mkdir -p "$MEDIA_DIR"
for d in "1.0 Video" "2.0 Audio" "3.0 Book" "4.0 Movie"; do mkdir -p "$MEDIA_DIR/$d"; done

if [ -z "$QUIET" ]; then
  read -r -p "镜像版本 [默认 $VERSION，填 latest 表示最新]: " ans; VERSION="${ans:-$VERSION}"
  read -r -p "HTTP 端口 [默认 $HTTP_PORT]: " ans; HTTP_PORT="${ans:-$HTTP_PORT}"
  read -r -p "要用小爱音箱联动吗？[y/N]: " ans
  case "$ans" in
    y|Y)
      XIAOMUSIC_DISABLE=0
      read -r -p "小米账号（留空则用 cookie）: " XIAOMUSIC_ACCOUNT
      read -r -p "小米密码（留空则用 cookie）: " XIAOMUSIC_PASSWORD
      read -r -p "小米 cookie（可留空）: " XIAOMUSIC_COOKIE
      read -r -p "音箱设备 ID（可留空，后台再选）: " XIAOMUSIC_DEVICE_ID ;;
    *) XIAOMUSIC_DISABLE=1 ;;
  esac
fi

mkdir -p "$INSTALL_DIR"
cd "$INSTALL_DIR"

cat > .env <<EOF
VERSION=$VERSION
MEDIA_DIR=$MEDIA_DIR
HTTP_PORT=$HTTP_PORT
XIAOMUSIC_PORT=$XIAOMUSIC_PORT
XIAOMUSIC_DISABLE=$XIAOMUSIC_DISABLE
XIAOMUSIC_ACCOUNT=$XIAOMUSIC_ACCOUNT
XIAOMUSIC_PASSWORD=$XIAOMUSIC_PASSWORD
XIAOMUSIC_COOKIE=$XIAOMUSIC_COOKIE
XIAOMUSIC_MI_DID=$XIAOMUSIC_MI_DID
XIAOMUSIC_DEVICE_ID=$XIAOMUSIC_DEVICE_ID
EOF

cat > compose.yaml <<'EOF'
services:
  mvp-backend:
    image: ghcr.io/odysseusi/temporis:${VERSION:-latest}
    container_name: temporis
    restart: unless-stopped
    ports:
      - "${HTTP_PORT:-8899}:8899"
    volumes:
      - ./data:/app/data
      - ./xiaomusic-conf:/app/conf
      - ./xiaomusic-music:/app/music
      - "${MEDIA_DIR}:/vol00/HGST HTS541010A9E680/kids:ro"
    environment:
      TZ: Asia/Shanghai
      MEDIA_ROOT: /vol00/HGST HTS541010A9E680/kids
      VIDEO_ROOTS: /vol00/HGST HTS541010A9E680/kids/1.0 Video
      VIDEO_ROOTS_EXTRA: /vol00/HGST HTS541010A9E680/kids/video
      AUDIO_ROOTS: /vol00/HGST HTS541010A9E680/kids/2.0 Audio
      BOOK_ROOTS: /vol00/HGST HTS541010A9E680/kids/3.0 Book
      EXTRA_VIDEO_ROOTS: /vol00/HGST HTS541010A9E680/kids/1.0 Video,/vol00/HGST HTS541010A9E680/kids/4.0 Movie
      XIAOMUSIC_DISABLE: ${XIAOMUSIC_DISABLE:-1}
      XIAOMUSIC_BASE: http://127.0.0.1:58091
      XIAOMUSIC_PORT: 58091
      XIAOMUSIC_DISABLE_HTTPAUTH: 1
      XIAOMUSIC_ACCOUNT: ${XIAOMUSIC_ACCOUNT:-}
      XIAOMUSIC_PASSWORD: ${XIAOMUSIC_PASSWORD:-}
      XIAOMUSIC_COOKIE: ${XIAOMUSIC_COOKIE:-}
      XIAOMUSIC_MI_DID: ${XIAOMUSIC_MI_DID:-}
      XIAOMUSIC_DEVICE_ID: ${XIAOMUSIC_DEVICE_ID:-}
      XIAOMUSIC_CONF_DIR: /app/conf
      XIAOMUSIC_MUSIC_DIR: /app/music
      XIAOMUSIC_STOP_SETTLE_SEC: 0.5
    labels:
      - "com.docker.compose.project=temporis"
      - "com.docker.compose.service=mvp-backend"
    logging:
      driver: json-file
      options:
        max-size: "10m"
        max-file: "3"
EOF

echo "配置已写入: $(pwd)/.env, $(pwd)/compose.yaml"
echo "正在拉取镜像 ghcr.io/odysseusi/temporis:${VERSION} ..."
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d

echo "等待后端就绪 ..."
ok=0
for _ in $(seq 1 30); do
  if curl -fsS "http://127.0.0.1:${HTTP_PORT}/api/admin/health" 2>/dev/null | grep -q '"version"'; then
    ok=1; break
  fi
  sleep 2
done
if [ "$ok" -ne 1 ]; then
  echo "健康检查未通过，请执行: docker compose -f $(pwd)/compose.yaml logs -f" >&2
  exit 1
fi

echo
echo "================================================"
echo " 安装完成。"
echo " 后端: http://127.0.0.1:${HTTP_PORT}/api/admin/health"
echo " 管理台: http://<本机IP>:${HTTP_PORT}/admin/"
echo " 安装目录: $(pwd)"
echo " 下一步：双端 App 填服务地址，管理台导入课表。"
echo "================================================"
