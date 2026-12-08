#!/usr/bin/env bash
# Docker 模式：用分发包里的 compose.yaml 起后端镜像（源码在 source/mvp-backend）
set -euo pipefail
cd "$(dirname "$0")"

command -v docker >/dev/null 2>&1 || { echo "未安装 Docker，请先安装或改用 ./install.sh --mode local" >&2; exit 1; }
docker compose version >/dev/null 2>&1 || { echo "需要 docker compose 插件（docker compose version）" >&2; exit 1; }
[ -f .env ] || { echo "缺少 .env，请先运行 ./install.sh" >&2; exit 1; }
[ -d source/mvp-backend ] || { echo "缺少 source/mvp-backend，分发包不完整" >&2; exit 1; }

echo "构建并启动 Temporis 镜像（首次约几分钟）..."
DOCKER_BUILDKIT=0 docker compose up -d --build

echo "等待服务就绪..."
for i in $(seq 1 60); do
  if curl -fsS "http://127.0.0.1:${HTTP_PORT:-8899}/api/admin/health" >/tmp/temporis-health.json 2>/dev/null; then
    cat /tmp/temporis-health.json; echo
    echo "Docker 模式安装成功。"
    exit 0
  fi
  sleep 2
done
echo "服务 120 秒内未就绪，请执行: docker logs --tail 100 temporis" >&2
exit 1
