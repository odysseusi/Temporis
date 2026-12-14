# 构建上下文为仓库根目录：docker build -f backend/Dockerfile .
# 后端服务代码在 backend/，前台 Web 页面在 frontend/web/，构建时组装进同一镜像。
FROM python:3.13-slim

ENV PYTHONUNBUFFERED=1 \
    TZ=Asia/Shanghai

RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata ffmpeg supervisor \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY backend/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt \
 && pip install --no-cache-dir "xiaomusic==0.6.1"

COPY backend/app ./app
COPY backend/scripts ./scripts
COPY backend/xiaomusic_config.example.json /app/xiaomusic_config.example.json

# 覆盖 xiaomusic 0.6.1 的前端/性能补丁（大曲库防卡，详见 backend/xiaomusic-overrides/README.md）
COPY backend/xiaomusic-overrides/md.js /usr/local/lib/python3.13/site-packages/xiaomusic/static/default/md.js
COPY backend/xiaomusic-overrides/default-index.html /usr/local/lib/python3.13/site-packages/xiaomusic/static/default/index.html
COPY backend/xiaomusic-overrides/tailwind-index.html /usr/local/lib/python3.13/site-packages/xiaomusic/static/tailwind/index.html
COPY backend/xiaomusic-overrides/tailwind-api.js /usr/local/lib/python3.13/site-packages/xiaomusic/static/tailwind/api.js
COPY backend/xiaomusic-overrides/music_library.py /usr/local/lib/python3.13/site-packages/xiaomusic/music_library.py
# 前台 Web（管理页 + 主题 + 头像 + 字体 + TV 网页）组装到后端静态目录，
# 页面 URL 保持 /admin/、/theme/ 等同源路径不变。
COPY frontend/web ./app/static
COPY backend/supervisord.conf /etc/supervisord.conf
RUN mkdir -p /app/data /app/conf /app/music

EXPOSE 8899 58091

CMD ["/usr/bin/supervisord", "-c", "/etc/supervisord.conf"]
