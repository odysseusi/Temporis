#!/usr/bin/env python3
"""创建 / 改密管理员账号。管理员不开放公开注册，只能由部署侧执行本脚本。

用法（在后端容器或能访问同一 learning.db 的机器上）：
  TEMPORIS_ADMIN_USER=admin TEMPORIS_ADMIN_PASSWORD='强密码' python3 scripts/create_admin.py
  python3 scripts/create_admin.py --username admin --password '强密码'

数据库路径沿用 app.db 的规则：默认 ../data/learning.db，可用 TEMPORIS_DB_PATH 覆盖。
"""
import argparse
import os
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(BASE))

from app import auth, db  # noqa: E402


def main() -> int:
    parser = argparse.ArgumentParser(description="创建或改密 Temporis 管理员账号")
    parser.add_argument("--username", default=os.environ.get("TEMPORIS_ADMIN_USER", ""),
                        help="管理员账号（默认读 TEMPORIS_ADMIN_USER）")
    parser.add_argument("--password", default=os.environ.get("TEMPORIS_ADMIN_PASSWORD", ""),
                        help="密码（默认读 TEMPORIS_ADMIN_PASSWORD，至少 6 位）")
    args = parser.parse_args()

    db.init_db()
    try:
        user, created = auth.upsert_admin(args.username, args.password)
    except ValueError as exc:
        print(f"[失败] {exc}", file=sys.stderr)
        return 1
    action = "已创建" if created else "已改密"
    print(f"[成功] 管理员账号 {user['username']} {action}。请到 /admin/login-admin.html 登录。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
