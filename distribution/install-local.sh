#!/usr/bin/env bash
# Linux 本地模式：不装 Docker，用 Python venv + uvicorn 直接跑，systemd 托管
set -euo pipefail
cd "$(dirname "$0")"

[ -f .env ] || { echo "缺少 .env，请先运行 ./install.sh" >&2; exit 1; }
[ -d source/mvp-backend ] || { echo "缺少 source/mvp-backend，分发包不完整" >&2; exit 1; }
# shellcheck disable=SC1091
. ./.env

PY_BIN="${PYTHON_BIN:-python3}"
command -v "$PY_BIN" >/dev/null 2>&1 || { echo "未找到 $PY_BIN，请安装 Python 3.11+" >&2; exit 1; }
"$PY_BIN" -c 'import sys; sys.exit(0 if sys.version_info >= (3,11) else 1)' \
  || { echo "需要 Python 3.11 或更高版本" >&2; exit 1; }

# ffmpeg：封面抽帧需要
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "未找到 ffmpeg，尝试安装（需要 sudo）..."
  (sudo apt-get update -y && sudo apt-get install -y ffmpeg) \
    || echo "警告: ffmpeg 安装失败，封面抽帧将不可用（媒体播放不受影响）"
fi

SRC="source/mvp-backend"
VENV="$SRC/.venv"
echo "创建 Python 虚拟环境..."
"$PY_BIN" -m venv "$VENV"
"$VENV/bin/pip" install --upgrade pip >/dev/null
"$VENV/bin/pip" install -r "$SRC/requirements.txt"

mkdir -p data

# 生成启动脚本：把容器内路径映射到对方真实媒体目录（本地模式直接用真实路径，不做挂载）
cat > start.sh <<EOF
#!/usr/bin/env bash
cd "\$(dirname "\$0")"
export MEDIA_ROOT="$MEDIA_DIR"
export VIDEO_ROOTS="$MEDIA_DIR/1.0 Video,$MEDIA_DIR/video,$MEDIA_DIR"
export AUDIO_ROOTS="$MEDIA_DIR/2.0 Audio,$MEDIA_DIR/audio"
export BOOK_ROOTS="$MEDIA_DIR/3.0 Book,$MEDIA_DIR/books"
export EXTRA_VIDEO_ROOTS="$MEDIA_DIR/1.0 Video,$MEDIA_DIR/4.0 Movie"
export SONGLOFT_DISABLE="$SONGLOFT_DISABLE"
export TEMPORIS_ADMIN_TOKEN="$TEMPORIS_ADMIN_TOKEN"
export TEMPORIS_DB_PATH="\$(pwd)/data/learning.db"
export THUMB_DIR="\$(pwd)/data/thumbs"
export TZ="Asia/Shanghai"
[ -f "\$(dirname "\$0")/.env" ] && set -a && . "\$(dirname "\$0")/.env" && set +a
exec "$VENV/bin/python" -m uvicorn app.main:app --app-dir "$SRC" --host 0.0.0.0 --port "$HTTP_PORT"
EOF
chmod +x start.sh

# systemd 服务（可选，需要 sudo）
if command -v systemctl >/dev/null 2>&1; then
  UNIT=/etc/systemd/system/temporis.service
  read -r -p "注册为 systemd 服务开机自启？[Y/n]: " ans || ans=y
  case "$ans" in
    n|N) echo "跳过 systemd，可手动 ./start.sh 启动" ;;
    *)
      HERE="$(pwd)"
      sudo tee "$UNIT" >/dev/null <<EOF
[Unit]
Description=Temporis Backend
After=network-online.target

[Service]
Type=simple
WorkingDirectory=$HERE
ExecStart=$HERE/start.sh
Restart=unless-stopped

[Install]
WantedBy=multi-user.target
EOF
      sudo systemctl daemon-reload
      sudo systemctl enable --now temporis
      echo "systemd 服务已启用: systemctl status temporis"
      ;;
  esac
else
  echo "没有 systemd，请用 ./start.sh 手动启动（或自行 nohup）"
fi

# 非 systemd 时尝试后台拉起
if ! systemctl is-active --quiet temporis 2>/dev/null; then
  echo "后台启动..."
  nohup ./start.sh >data/backend.log 2>&1 &
  echo $! >data/backend.pid
fi

echo "等待服务就绪..."
for i in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:${HTTP_PORT:-8899}/api/admin/health" >/dev/null 2>&1; then
    echo "本地模式安装成功。"
    exit 0
  fi
  sleep 2
done
echo "服务未就绪，请检查 data/backend.log 或 journalctl -u temporis" >&2
exit 1
