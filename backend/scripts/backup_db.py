#!/usr/bin/env python3
"""SQLite 每日备份（F4 / P0）：用 sqlite3 backup API 做一致性快照，保留最近 BACKUP_KEEP 份。

用法（CT107 容器内）：
  docker exec mvp-backend python /app/scripts/backup_db.py
备份输出到 /app/data/backups/（bind mount，宿主机可见）。
"""
import os
import sqlite3
import time

DB = os.environ.get("TEMPORIS_DB", "/app/data/learning.db")
OUT_DIR = os.environ.get("TEMPORIS_BACKUP_DIR", "/app/data/backups")
KEEP = int(os.environ.get("TEMPORIS_BACKUP_KEEP", "14"))

os.makedirs(OUT_DIR, exist_ok=True)
dest = os.path.join(OUT_DIR, f"learning_{time.strftime('%Y%m%d_%H%M%S')}.db")

src = sqlite3.connect(f"file:{DB}?mode=ro", uri=True)
dst = sqlite3.connect(dest)
with dst:
    src.backup(dst)  # 一致性快照，不锁写
dst.close()
src.close()

# 只保留最近 KEEP 份
snaps = sorted(
    f for f in os.listdir(OUT_DIR)
    if f.startswith("learning_") and f.endswith(".db")
)
for old in snaps[:-KEEP]:
    try:
        os.unlink(os.path.join(OUT_DIR, old))
    except OSError:
        pass

print(f"backup ok: {dest} ({os.path.getsize(dest)} bytes), kept {min(len(snaps), KEEP)}")
