#!/usr/bin/env python3
"""Rust 灰度三方逐字节对拍工具（绞杀式迁移的安全网）。

把同一份脱敏语料依次打到三路服务，逐字节比对响应，并比对每步之后的库状态：

  python  = 纯 Python 基准（TEMPORIS_RUST_CANARY=0）
  canary  = 灰度入口（TEMPORIS_RUST_CANARY=1 → 透传给 Rust）
  rust    = Rust 内核（直连）

随机档案 ID（p-xxxxxxxx）与时间戳统一归一化成占位符后比对——Python 用
uuid4().hex[:8]、Rust 用 rand_hex8()，原值必然不同，归一化后才可比。

用法：
  # 本地一键：自己起三方服务（需先 cargo build 出 rust-core 二进制）
  python scripts/replay_diff.py

  # 指定 rust 二进制 / Python 解释器
  python scripts/replay_diff.py --rust-bin /usr/local/bin/temporis-rust-core \
      --python-exe /opt/temporis-test-venv/bin/python

  # 连接已运行的三方（CT107 生产容器验证），只比响应
  python scripts/replay_diff.py --mode attach \
      --python-base http://127.0.0.1:18997 \
      --canary-base http://127.0.0.1:18998 \
      --rust-base http://127.0.0.1:158101

退出码：0=全部一致；1=有差异；2=环境/启动失败。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import date, timedelta
from pathlib import Path

BACKEND = Path(__file__).resolve().parent.parent
CORPUS_PATH = Path(__file__).with_name("replay_corpus.json")

# p-<8位十六进制>：两侧随机档案 ID
_PID_RE = re.compile(r"\bp-[0-9a-f]{8}\b")
# 备份路径含时间戳/随机串，且分隔符（POSIX / vs Windows \）与时间基准
# （Python UTC vs Rust 本地）两侧都可能不同，整段归一为占位符只比结构。
# CI 的 POSIX 路径与旧正则等效；本地 Windows 靠它消除分隔符/时间戳噪声。
_BACKUP_RE = re.compile(r"[^/\\\"'\s]+[/\\]backups[/\\][^/\\\"'\s]+")
# YYYY-MM-DD[ T]HH:MM:SS[.fff][Z|+08:00]
_TS_RE = re.compile(
    r"\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})?"
)


def _norm_str(text: str) -> str:
    text = _PID_RE.sub("<PID>", text)
    text = _BACKUP_RE.sub("<BACKUP>", text)
    return _TS_RE.sub("<TS>", text)


def normalize(obj):
    """递归归一化随机 ID 与时间戳。"""
    if isinstance(obj, str):
        return _norm_str(obj)
    if isinstance(obj, dict):
        return {k: normalize(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [normalize(v) for v in obj]
    return obj


def normalize_body(raw: bytes) -> str:
    """JSON 响应归一化后按紧凑序列化比对（保留字段顺序）。"""
    try:
        return json.dumps(
            normalize(json.loads(raw)), ensure_ascii=False, separators=(",", ":")
        )
    except (ValueError, UnicodeDecodeError):
        return _norm_str(raw.decode("utf-8", "replace"))


def apply_substs(obj, substs):
    """替换语料里的 {{TODAY}} 等占位符。"""
    if isinstance(obj, str):
        for key, val in substs.items():
            obj = obj.replace(key, val)
        return obj
    if isinstance(obj, dict):
        return {k: apply_substs(v, substs) for k, v in obj.items()}
    if isinstance(obj, list):
        return [apply_substs(v, substs) for v in obj]
    return obj


def dump_db(path) -> str:
    """导出整库快照（所有业务表、按 rowid 排序、值归一化）。"""
    if not Path(path).is_file():
        return "<missing>"
    conn = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    try:
        tables = [
            r[0]
            for r in conn.execute(
                "SELECT name FROM sqlite_master WHERE type='table' "
                "AND name NOT LIKE 'sqlite_%' AND name!='schema_version' ORDER BY name"
            )
        ]
        out = {}
        for table in tables:
            cols = [r[1] for r in conn.execute(f'PRAGMA table_info("{table}")')]
            rows = conn.execute(f'SELECT * FROM "{table}" ORDER BY rowid').fetchall()
            if table == "app_settings":
                # recalc_last_date 由 recalc_daily 后台线程写，不属对拍路由产物；
                # Python 侧有该线程、Rust 侧没有，纳入比对会恒定误报。
                rows = [row for row in rows if row[0] != "recalc_last_date"]
            out[table] = [
                {col: normalize(val) for col, val in zip(cols, row)} for row in rows
            ]
        return json.dumps(out, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    finally:
        conn.close()


def wait_port(host: str, port: int, timeout: float) -> bool:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.settimeout(0.5)
            if sock.connect_ex((host, port)) == 0:
                return True
        time.sleep(0.2)
    return False


def build_seed_db(path: Path, corpus: dict, substs: dict, python_exe: str) -> None:
    """用 app.db.init_db() 建 schema，再灌入语料种子。"""
    env = os.environ.copy()
    env.update({
        "TEMPORIS_DB_PATH": str(path),
        "TEMPORIS_AUTH_DISABLED": "1",
        "XIAOMUSIC_DISABLE": "1",
        "TZ": "Asia/Shanghai",
    })
    stmts = [apply_substs(sql, substs) for sql in corpus["seed_sql"]]
    code = (
        f"import sys; sys.path.insert(0, {str(BACKEND)!r}); "
        "from app import db; db.init_db(); "
        "conn = db.connect(); "
        + "".join(f"conn.execute({stmt!r}); " for stmt in stmts)
        + "conn.commit(); conn.close()"
    )
    proc = subprocess.run(
        [python_exe, "-c", code], env=env, capture_output=True, text=True,
        cwd=str(BACKEND),
    )
    if proc.returncode != 0:
        raise RuntimeError(f"建种子库失败: {proc.stderr.strip()}")


class Service:
    """管理一路被测服务的子进程与日志。"""

    def __init__(self, name, cmd, env, log_path, port, health_path):
        self.name = name
        self.cmd = cmd
        self.env = env
        self.log_path = log_path
        self.port = port
        self.health_path = health_path
        self.proc = None
        self._log = None

    def start(self, timeout=40):
        self._log = open(self.log_path, "w", encoding="utf-8")
        self.proc = subprocess.Popen(
            self.cmd, cwd=str(BACKEND), env=self.env,
            stdout=self._log, stderr=subprocess.STDOUT,
        )
        if not wait_port("127.0.0.1", self.port, timeout):
            self.stop()
            raise RuntimeError(f"{self.name} 启动超时/退出，见 {self.log_path}")

    def stop(self):
        if self.proc is not None and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                self.proc.wait()
        if self._log is not None:
            self._log.close()
            self._log = None


def send_request(base: str, case: dict, substs: dict, timeout: int = 15):
    url = base.rstrip("/") + case["path"]
    params = apply_substs(case.get("params") or {}, substs)
    if params:
        url += "?" + urllib.parse.urlencode(params)
    body = None
    headers = {}
    if "body" in case:
        body = json.dumps(
            apply_substs(case["body"], substs), ensure_ascii=False
        ).encode("utf-8")
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=body, headers=headers, method=case["method"])
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, normalize_body(resp.read())
    except urllib.error.HTTPError as exc:
        # 4xx/5xx 是正常业务响应，同样参与比对（修复后不能被灰度吞掉）
        return exc.code, normalize_body(exc.read())


def replay(bases: dict, dbpaths: dict, corpus: dict, substs: dict, verbose: bool):
    """逐条回放并比对；返回 (case, 差异类型, 详情) 列表。"""
    failures = []
    divergences = []
    for case in corpus["cases"]:
        name = case["name"]
        known = case.get("known_divergence")
        results = {}
        for side, base in bases.items():
            try:
                results[side] = send_request(base, case, substs)
            except Exception as exc:  # noqa: BLE001 - 对拍工具需捕获所有失败并报告
                results[side] = ("ERR", f"{type(exc).__name__}: {exc}")

        ref = results["python"]
        bad = [side for side, val in results.items() if val != ref]
        if bad:
            target = divergences if known else failures
            target.append((name, "响应:" + ",".join(bad), results, known))
        elif verbose:
            print(f"  OK  {name:36s} {ref[0]}")

        # 写请求后比对库状态（attach 模式无 dbpaths 时跳过）
        if case["method"] in {"POST", "PATCH", "DELETE"} and dbpaths:
            snaps = {side: dump_db(path) for side, path in dbpaths.items()}
            refdb = snaps["python"]
            baddb = [side for side, val in snaps.items() if val != refdb]
            if baddb:
                target = divergences if known else failures
                target.append((name, "库状态:" + ",".join(baddb), snaps, known))
            elif verbose:
                print(f"  OK  {name:36s} [库状态一致]")
    return failures, divergences


def find_rust_bin() -> str | None:
    for profile in ("release", "debug"):
        for name in ("temporis-rust-core.exe", "temporis-rust-core"):
            path = BACKEND / "rust-core" / "target" / profile / name
            if path.is_file():
                return str(path)
    for path in ("/usr/local/bin/temporis-rust-core",):
        if Path(path).is_file():
            return path
    return None


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("local", "attach"), default="local")
    parser.add_argument("--corpus", default=str(CORPUS_PATH))
    parser.add_argument("--rust-bin", default=None)
    parser.add_argument("--python-exe", default=sys.executable)
    parser.add_argument("--python-port", type=int, default=18997)
    parser.add_argument("--canary-port", type=int, default=18998)
    parser.add_argument("--rust-port", type=int, default=15810)
    parser.add_argument("--rust-proxy-port", type=int, default=15811)
    parser.add_argument("--python-base", default=None)
    parser.add_argument("--canary-base", default=None)
    parser.add_argument("--rust-base", default=None)
    parser.add_argument("--db-python", default=None)
    parser.add_argument("--db-canary", default=None)
    parser.add_argument("--db-rust", default=None)
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args(argv)

    corpus = json.loads(Path(args.corpus).read_text(encoding="utf-8"))
    today = date.today()
    substs = {
        "{{TODAY}}": today.isoformat(),
        "{{TOMORROW}}": (today + timedelta(days=1)).isoformat(),
        "{{YESTERDAY}}": (today - timedelta(days=1)).isoformat(),
        "{{DAY3}}": (today + timedelta(days=2)).isoformat(),
    }

    services = []
    tmp = None
    try:
        if args.mode == "local":
            rust_bin = args.rust_bin or find_rust_bin()
            if not rust_bin or not Path(rust_bin).is_file():
                print("找不到 rust-core 二进制：请先 cargo build，或用 --rust-bin 指定。", file=sys.stderr)
                return 2
            tmp = tempfile.mkdtemp(prefix="temporis-replay-")
            # 三份独立库，每份只被写一次，才能逐字节比对库状态。
            # 关键：canary 路径的写由「其上游 Rust」（rust-proxy）落到 canary.db，
            # 与直连 rust.db 必须分开——共用会让同一写请求执行两次（重复插入）。
            dbpaths = {
                side: Path(tmp) / f"{side}.db" for side in ("python", "canary", "rust")
            }
            for path in dbpaths.values():
                build_seed_db(path, corpus, substs, args.python_exe)

            common_env = os.environ.copy()
            common_env.update({
                "TEMPORIS_AUTH_DISABLED": "1",
                "XIAOMUSIC_DISABLE": "1",
                "TZ": "Asia/Shanghai",
                "PYTHONUNBUFFERED": "1",
            })
            uvicorn_cmd = [args.python_exe, "-m", "uvicorn", "app.main:app",
                           "--host", "127.0.0.1", "--log-level", "warning"]
            py_env = dict(common_env, TEMPORIS_DB_PATH=str(dbpaths["python"]),
                          TEMPORIS_RUST_CANARY="0")
            # canary 服务的上游是 rust-proxy（独占 canary.db），非直连 rust
            can_env = dict(common_env, TEMPORIS_DB_PATH=str(dbpaths["canary"]),
                           TEMPORIS_RUST_CANARY="1",
                           TEMPORIS_RUST_CORE_BASE=f"http://127.0.0.1:{args.rust_proxy_port}")
            proxy_env = dict(common_env, TEMPORIS_DB_PATH=str(dbpaths["canary"]),
                             RUST_CORE_PORT=str(args.rust_proxy_port))
            rust_env = dict(common_env, TEMPORIS_DB_PATH=str(dbpaths["rust"]),
                            RUST_CORE_PORT=str(args.rust_port))

            specs = [
                ("python", uvicorn_cmd + ["--port", str(args.python_port)], py_env,
                 args.python_port, "/api/admin/health"),
                ("canary", uvicorn_cmd + ["--port", str(args.canary_port)], can_env,
                 args.canary_port, "/api/admin/health"),
                ("rust-proxy", [rust_bin], proxy_env,
                 args.rust_proxy_port, "/__rustcore/health"),
                ("rust", [rust_bin], rust_env, args.rust_port, "/__rustcore/health"),
            ]
            for name, cmd, env, port, health in specs:
                svc = Service(name, cmd, env, str(Path(tmp) / f"{name}.log"), port, health)
                svc.start()
                services.append(svc)

            bases = {
                "python": f"http://127.0.0.1:{args.python_port}",
                "canary": f"http://127.0.0.1:{args.canary_port}",
                "rust": f"http://127.0.0.1:{args.rust_port}",
            }
        else:
            if not all((args.python_base, args.canary_base, args.rust_base)):
                print("attach 模式需 --python-base / --canary-base / --rust-base", file=sys.stderr)
                return 2
            bases = {
                "python": args.python_base, "canary": args.canary_base,
                "rust": args.rust_base,
            }
            dbpaths = {}
            for side, val in (("python", args.db_python), ("canary", args.db_canary),
                              ("rust", args.db_rust)):
                if val:
                    dbpaths[side] = val

        print(f"三方对拍：{len(corpus['cases'])} 条语料，模式={args.mode}")
        failures, divergences = replay(bases, dbpaths, corpus, substs, verbose=not args.quiet)
        if divergences:
            print(f"\n已知差异 {len(divergences)} 项（不计入失败，需单独修复）：")
            for name, kind, detail, known in divergences:
                print(f"  - {name} [{kind}] {known}")
        if failures:
            print(f"\n失败 {len(failures)} 项：")
            for name, kind, detail, _ in failures:
                print(f"  - {name} [{kind}]")
                for side, val in detail.items():
                    text = json.dumps(val, ensure_ascii=False) if not isinstance(val, str) else val
                    print(f"      {side}: {text[:400]}")
            return 1
        print("\n除已知差异外全部一致：响应逐字节 + 写后库状态（随机 ID/时间戳/备份路径已归一化）。")
        return 0
    finally:
        for svc in reversed(services):
            svc.stop()
        if tmp is not None:
            shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
