# 构建上下文为仓库根目录：docker build -f backend/Dockerfile .
# 后端服务代码在 backend/，前台 Web 页面在 frontend/web/，构建时组装进同一镜像。
# xiaomusic 0.6.1 源码已内化到 backend/vendor/，不再从 PyPI 安装其源码。
FROM python:3.13-slim

ENV PYTHONUNBUFFERED=1 \
    TZ=Asia/Shanghai \
    PYTHONPATH=/app/vendor

RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata ffmpeg supervisor patch \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# 依赖：主程序 + xiaomusic 第三方依赖（不含 xiaomusic 源码本身）
COPY backend/requirements.txt backend/requirements-xiaomusic.txt ./
RUN pip install --no-cache-dir -r requirements.txt -r requirements-xiaomusic.txt

COPY backend/app ./app
COPY backend/scripts ./scripts
COPY backend/xiaomusic_config.example.json /app/xiaomusic_config.example.json

# 内化的 xiaomusic 0.6.1 源码（original）+ 构建期应用本项目补丁。
# PYTHONPATH=/app/vendor 使 import xiaomusic 命中 vendor 源码而非任何已安装包。
COPY backend/vendor /app/vendor
RUN sh /app/vendor/apply_patches.sh

# 前台 Web（管理页 + 主题 + 头像 + 字体 + TV 网页）组装到后端静态目录，
# 页面 URL 保持 /admin/、/theme/ 等同源路径不变。
COPY frontend/web ./app/static
COPY backend/supervisord.conf /etc/supervisord.conf
RUN mkdir -p /app/data /app/conf /app/music

# 仅对外暴露 8899；xiaomusic 58091 为容器内内部端口，经 /xm/ 反向代理访问。
EXPOSE 8899

CMD ["/usr/bin/supervisord", "-c", "/etc/supervisord.conf"]
