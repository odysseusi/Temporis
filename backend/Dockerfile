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
RUN pip install --no-cache-dir -r requirements.txt

COPY backend/app ./app
COPY backend/scripts ./scripts
# 前台 Web（管理页 + 主题 + 头像 + 字体 + TV 网页）组装到后端静态目录，
# 页面 URL 保持 /admin/、/theme/ 等同源路径不变。
COPY frontend/web ./app/static
RUN mkdir -p /app/data

# ---- Songloft：静态二进制 + 独立数据目录（主程序用 /app/data，互不干扰）----
COPY backend/songloft-bin/songloft /opt/songloft/songloft
COPY backend/supervisord.conf /etc/supervisord.conf
RUN chmod +x /opt/songloft/songloft \
 && mkdir -p /opt/songloft/data /opt/songloft/music

EXPOSE 8899 58091

CMD ["/usr/bin/supervisord", "-c", "/etc/supervisord.conf"]
