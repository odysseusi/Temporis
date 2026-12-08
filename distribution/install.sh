#!/usr/bin/env bash
# Temporis 一键安装入口：填媒体路径 → 生成 .env → 起后端 → 自检
# 用法：
#   ./install.sh                       # 交互安装（自动选 docker / 本地）
#   ./install.sh --mode docker         # 指定 Docker 模式
#   ./install.sh --mode local          # 指定 Linux 本地模式（无 Docker）
#   MEDIA_DIR=/srv/media ./install.sh --mode docker   # 免交互（其余用默认值）
set -euo pipefail
cd "$(dirname "$0")"

MODE="${MODE:-}"
while [ $# -gt 0 ]; do
  case "$1" in
    --mode) MODE="${2:-}"; shift 2 ;;
    -h|--help)
      echo "用法: ./install.sh [--mode docker|local]"; exit 0 ;;
    *) echo "未知参数: $1" >&2; exit 1 ;;
  esac
done

echo "================================================"
echo " Temporis v0.1.0 一键安装"
echo "================================================"

# ---- 1. 选模式 ----
if [ -z "$MODE" ]; then
  if command -v docker >/dev/null 2>&1 && docker compose version >/dev/null 2>&1; then
    DEFAULT=docker
  else
    DEFAULT=local
  fi
  read -r -p "安装模式 [docker/local，默认 $DEFAULT]: " MODE
  MODE="${MODE:-$DEFAULT}"
fi
case "$MODE" in
  docker|local) ;;
  *) echo "模式只能是 docker 或 local" >&2; exit 1 ;;
esac
echo "选定模式: $MODE"

# ---- 2. 媒体目录 ----
if [ -z "${MEDIA_DIR:-}" ]; then
  read -r -p "输入你的媒体根目录绝对路径（含 1.0 Video / 2.0 Audio / 3.0 Book / 4.0 Movie）: " MEDIA_DIR
fi
[ -n "${MEDIA_DIR:-}" ] || { echo "媒体目录不能为空" >&2; exit 1; }
case "$MEDIA_DIR" in
  /*) ;;
  *) echo "请用绝对路径（以 / 开头），例如 /srv/temporis/media" >&2; exit 1 ;;
esac
# 展开 ~ 与变量（仅当非交互传入时）
MEDIA_DIR="${MEDIA_DIR/#\~/$HOME}"
if [ ! -d "$MEDIA_DIR" ]; then
  echo "警告: 目录 $MEDIA_DIR 不存在，将创建它（请先准备好媒体子目录）"
  mkdir -p "$MEDIA_DIR"
fi

# ---- 3. 端口 / 令牌 / 音箱 ----
HTTP_PORT="${HTTP_PORT:-8899}"
SONGLOFT_PORT="${SONGLOFT_PORT:-58091}"
TEMPORIS_ADMIN_TOKEN="${TEMPORIS_ADMIN_TOKEN:-}"
SONGLOFT_DISABLE="${SONGLOFT_DISABLE:-1}"
SONGLOFT_ADMIN_USER="${SONGLOFT_ADMIN_USER:-admin}"
SONGLOFT_ADMIN_PASSWORD="${SONGLOFT_ADMIN_PASSWORD:-}"
SONGLOFT_ACCOUNT_ID="${SONGLOFT_ACCOUNT_ID:-}"
SONGLOFT_DEVICE_ID="${SONGLOFT_DEVICE_ID:-}"

if [ -z "${QUIET:-}" ]; then
  read -r -p "HTTP 端口 [默认 $HTTP_PORT]: " ans; HTTP_PORT="${ans:-$HTTP_PORT}"
  read -r -p "管理台令牌（回车=不启用，仅内网可信时留空）: " ans; TEMPORIS_ADMIN_TOKEN="${ans:-$TEMPORIS_ADMIN_TOKEN}"
  read -r -p "要用小爱音箱联动吗？[y/N]: " ans
  case "$ans" in
    y|Y)
      SONGLOFT_DISABLE=0
      read -r -p "Songloft 管理员密码: " SONGLOFT_ADMIN_PASSWORD
      read -r -p "小米账号 ID: " SONGLOFT_ACCOUNT_ID
      read -r -p "音箱设备 ID: " SONGLOFT_DEVICE_ID
      ;;
    *) SONGLOFT_DISABLE=1 ;;
  esac
fi

# ---- 4. 写 .env ----
cat > .env <<EOF
MEDIA_DIR=$MEDIA_DIR
HTTP_PORT=$HTTP_PORT
SONGLOFT_PORT=$SONGLOFT_PORT
TEMPORIS_ADMIN_TOKEN=$TEMPORIS_ADMIN_TOKEN
SONGLOFT_DISABLE=$SONGLOFT_DISABLE
SONGLOFT_ADMIN_USER=$SONGLOFT_ADMIN_USER
SONGLOFT_ADMIN_PASSWORD=$SONGLOFT_ADMIN_PASSWORD
SONGLOFT_ACCOUNT_ID=$SONGLOFT_ACCOUNT_ID
SONGLOFT_DEVICE_ID=$SONGLOFT_DEVICE_ID
EOF
echo "已生成 .env"

# ---- 5. 建媒体子目录骨架（已有则不覆盖）----
for d in "1.0 Video" "2.0 Audio" "3.0 Book" "4.0 Movie"; do
  mkdir -p "$MEDIA_DIR/$d"
done
echo "媒体目录骨架已就绪: $MEDIA_DIR"

# ---- 6. 起后端 ----
if [ "$MODE" = docker ]; then
  bash ./install-docker.sh
else
  bash ./install-local.sh
fi

echo
echo "================================================"
echo " 安装完成。管理台: http://$(hostname -I 2>/dev/null | awk '{print $1}' || echo '<本机IP>'):$HTTP_PORT/admin/"
echo " 下一步（在双端 App 的「设置 / 我的」里填服务地址，导课表）见 README.md"
echo "================================================"
