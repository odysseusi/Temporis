FROM python:3.13-slim

ENV PYTHONUNBUFFERED=1 \
    TZ=Asia/Shanghai

RUN apt-get update \
 && apt-get install -y --no-install-recommends tzdata ffmpeg supervisor \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY scripts ./scripts
RUN mkdir -p /app/data

# ---- Songloft：静态二进制 + 独立数据目录（主程序用 /app/data，互不干扰）----
COPY songloft-bin/songloft /opt/songloft/songloft
COPY supervisord.conf /etc/supervisord.conf
RUN chmod +x /opt/songloft/songloft \
 && mkdir -p /opt/songloft/data /opt/songloft/music

EXPOSE 8899 58091

CMD ["/usr/bin/supervisord", "-c", "/etc/supervisord.conf"]
