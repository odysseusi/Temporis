import json
import os
import sqlite3
from contextlib import contextmanager
from pathlib import Path

# 默认库路径可用 TEMPORIS_DB_PATH 覆盖（测试/迁移用，生产不设置）。
DB_PATH = Path(os.environ.get("TEMPORIS_DB_PATH") or
               Path(__file__).resolve().parent.parent / "data" / "learning.db")

# B4：最小 schema 迁移框架。每次加列只需追加一个版本号步骤，幂等可重跑。
SCHEMA_VERSION = 8  # v8：听力任务改为「看两遍视频 / 小爱播一遍」驱动完成，新增计数明细表与同集绑定


# 词级掌握状态：一个档案下一个词一行，与任务粒度完全解耦。
# 任务级「跳过」仍走 tasks.status；逐词「已会」只动这张表。
# tasks.status='archived' 表示被新版课表取代的历史任务：保留行与引用，
# 但所有常规查询都排除，避免重复导入后旧词包/旧任务重新冒出来。

_WORD_MASTERY_DDL = """
CREATE TABLE IF NOT EXISTS word_mastery (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    profile_id TEXT NOT NULL,
    word_key TEXT NOT NULL,
    word TEXT NOT NULL,
    tier TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'learning',
    known_at TEXT,
    review_count INTEGER NOT NULL DEFAULT 0,
    next_due_at TEXT,
    last_review_at TEXT,
    source_task_id INTEGER,
    created_at TEXT NOT NULL DEFAULT (datetime('now')),
    updated_at TEXT NOT NULL DEFAULT (datetime('now')),
    UNIQUE (profile_id, word_key)
)
"""


def _plan_key_migrated(conn):
    """课表去重键是否已含 profile_id（v3 迁移标记）。

    用建表 SQL 判断而非 schema_version：即使版本号被外部改动，只要主键形状不对
    就仍需迁移，保证幂等可重跑。
    """
    row = conn.execute(
        "SELECT sql FROM sqlite_master WHERE type='table' AND name='plans'"
    ).fetchone()
    if not row or not row["sql"]:
        return False
    sql = row["sql"].replace('"', "").replace("`", "").lower()
    return "primary key (profile_id, plan_id, version)" in sql


def _rebuild_plan_key_tables(conn):
    """重建 plans/tasks，把 profile_id 纳入去重键。

    背景：旧主键 (plan_id, version) 令同一份课表无法导入给第二个用户。
    新键：plans (profile_id, plan_id, version)、tasks UNIQUE(profile_id, plan_id, version, task_key)。

    注意：
    - tasks.id 被 reviews/study_logs/progress 等表按 ID 引用，必须原样保留；
    - 全表数据在单事务内复制，失败整体回滚；
    - 复制用显式列名，避免列顺序变化引发错位。
    """
    conn.execute("ALTER TABLE plans RENAME TO plans_old_v3")
    conn.execute(
        """CREATE TABLE plans (
            plan_id TEXT NOT NULL,
            version INTEGER NOT NULL,
            profile_id TEXT NOT NULL,
            start_date TEXT NOT NULL,
            end_date TEXT NOT NULL,
            daily_budget_min INTEGER NOT NULL,
            max_budget_min INTEGER,
            buffer_days INTEGER NOT NULL DEFAULT 0,
            hard_deadline TEXT,
            rest_dates TEXT NOT NULL DEFAULT '[]',
            raw_json TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now')),
            PRIMARY KEY (profile_id, plan_id, version)
        )"""
    )
    conn.execute(
        """INSERT INTO plans
           (plan_id, version, profile_id, start_date, end_date, daily_budget_min,
            max_budget_min, buffer_days, hard_deadline, rest_dates, raw_json, created_at)
           SELECT plan_id, version, profile_id, start_date, end_date, daily_budget_min,
            max_budget_min, buffer_days, hard_deadline, rest_dates, raw_json, created_at
           FROM plans_old_v3"""
    )
    conn.execute("DROP TABLE plans_old_v3")

    conn.execute("ALTER TABLE tasks RENAME TO tasks_old_v3")
    conn.execute(
        """CREATE TABLE tasks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            plan_id TEXT NOT NULL,
            version INTEGER NOT NULL,
            profile_id TEXT NOT NULL,
            task_key TEXT NOT NULL,
            task_date TEXT NOT NULL,
            kind TEXT NOT NULL,
            title TEXT NOT NULL,
            resource_ref TEXT NOT NULL DEFAULT '',
            duration_min INTEGER NOT NULL DEFAULT 0,
            sequence_group TEXT,
            depends_on TEXT NOT NULL DEFAULT '[]',
            meta TEXT NOT NULL DEFAULT '{}',
            status TEXT NOT NULL DEFAULT 'pending',
            UNIQUE (profile_id, plan_id, version, task_key)
        )"""
    )
    conn.execute(
        """INSERT INTO tasks
           (id, plan_id, version, profile_id, task_key, task_date, kind, title,
            resource_ref, duration_min, sequence_group, depends_on, meta, status)
           SELECT id, plan_id, version, profile_id, task_key, task_date, kind, title,
            resource_ref, duration_min, sequence_group, depends_on, meta, status
           FROM tasks_old_v3"""
    )
    conn.execute("DROP TABLE tasks_old_v3")


def _episode_key_from_meta(meta):
    """从任务 meta 里取「同集」配对键：优先 episode_paths/episode_path 指向的视频文件。

    听力 meta.episode_path 与视频 meta.episode_paths[0] 都是同一个 mp4 路径，
    归一化（去掉盘符大小写差异、统一分隔符）后相等即视为同集。
    取不到时用 series + 集号（SxxExx）兜底。返回 None 表示无法配对。
    """
    if not isinstance(meta, dict):
        return None

    def norm(path):
        if not isinstance(path, str) or not path:
            return ""
        p = path.replace("\\", "/").rstrip("/")
        # 去掉盘符大小写（C: vs c:），保留相对路径主体
        if len(p) >= 2 and p[1] == ":":
            p = p[2:]
        return p.lower()

    paths = meta.get("episode_paths") or []
    if isinstance(paths, str):
        paths = [paths]
    candidates = [norm(x) for x in ([meta.get("episode_path")] + list(paths))]
    candidates = [c for c in candidates if c]
    if candidates:
        return ("path", candidates[0])

    series = meta.get("series")
    ref = meta.get("resource_ref") or meta.get("episode_path") or ""
    import re
    m = re.search(r"S(\d{1,2})E(\d{1,3})", str(ref), re.I)
    if series and m:
        return ("ep", (str(series).strip().lower(),
                       f"S{int(m.group(1)):02d}E{int(m.group(2)):02d}"))
    return None


def _backfill_listen_bindings(conn):
    """存量回填：把每条听力任务绑定到同档案、同生效课表下的同集视频任务。

    只写 meta.listen_video_task = 视频任务的整数 id；找不到配对就跳过，
    保持原样仍可在端上播放（兜底不误伤）。
    """
    rows = conn.execute(
        "SELECT id, profile_id, plan_id, version, task_key, kind, resource_ref, meta "
        "FROM tasks WHERE kind IN ('video','audio') AND status!='archived'"
    ).fetchall()
    # 按 (profile, plan, version) 分组，组内配对，避免跨档案/跨课表误绑
    groups = {}
    for r in rows:
        groups.setdefault((r["profile_id"], r["plan_id"], r["version"]), []).append(r)

    updated = 0
    for tasks in groups.values():
        videos = {}
        for t in tasks:
            if t["kind"] != "video":
                continue
            try:
                meta = json.loads(t["meta"] or "{}")
            except (ValueError, TypeError):
                meta = {}
            meta = dict(meta) if isinstance(meta, dict) else {}
            meta["resource_ref"] = t["resource_ref"]
            key = _episode_key_from_meta(meta)
            if key:
                videos.setdefault(key, t["id"])
        for t in tasks:
            if t["kind"] != "audio":
                continue
            try:
                meta = json.loads(t["meta"] or "{}")
            except (ValueError, TypeError):
                meta = {}
            meta = dict(meta) if isinstance(meta, dict) else {}
            if meta.get("listen_video_task"):
                continue  # 已有绑定，不覆盖
            meta["resource_ref"] = t["resource_ref"]
            key = _episode_key_from_meta(meta)
            video_id = videos.get(key) if key else None
            if video_id:
                meta["listen_video_task"] = video_id
                conn.execute("UPDATE tasks SET meta=? WHERE id=?",
                             (json.dumps(meta, ensure_ascii=False), t["id"]))
                updated += 1
    return updated


def add_listen_video_view(conn, profile_id, video_task_id, listening_task_id, view_date):
    """记一次视频完整看完（ended）。

    播放器到结尾会每 300ms 连续上报 ended，用 30 秒时间窗口去重：
    同一遍的连发只记一条；孩子重开播放器从头看第二遍（间隔数分钟）会记为新的一条。
    """
    cur = conn.execute(
        "SELECT 1 FROM listen_video_views WHERE profile_id=? AND video_task_id=? "
        "AND listening_task_id=? "
        "AND julianday('now') - julianday(created_at) < 30.0/86400.0 LIMIT 1",
        (profile_id, video_task_id, listening_task_id),
    )
    if cur.fetchone():
        return False
    conn.execute(
        "INSERT INTO listen_video_views "
        "(profile_id, video_task_id, listening_task_id, view_date) VALUES (?,?,?,?)",
        (profile_id, video_task_id, listening_task_id, view_date),
    )
    return True


def count_listen_video_views(conn, profile_id, listening_task_id):
    return conn.execute(
        "SELECT COUNT(*) AS n FROM listen_video_views WHERE profile_id=? AND listening_task_id=?",
        (profile_id, listening_task_id),
    ).fetchone()["n"]


def add_listen_speaker_play(conn, profile_id, listening_task_id, play_date):
    """记一次小爱成功下发。当日只记一次（下发即算，重复下发不重复计）。"""
    cur = conn.execute(
        "SELECT 1 FROM listen_speaker_plays WHERE profile_id=? AND listening_task_id=? "
        "AND play_date=? LIMIT 1",
        (profile_id, listening_task_id, play_date),
    )
    if cur.fetchone():
        return False
    conn.execute(
        "INSERT INTO listen_speaker_plays (profile_id, listening_task_id, play_date) "
        "VALUES (?,?,?)", (profile_id, listening_task_id, play_date),
    )
    return True


def count_listen_speaker_plays(conn, profile_id, listening_task_id):
    return conn.execute(
        "SELECT COUNT(*) AS n FROM listen_speaker_plays WHERE profile_id=? AND listening_task_id=?",
        (profile_id, listening_task_id),
    ).fetchone()["n"]


def find_listening_task_for_video(conn, video_task_id):
    """反查绑定到该视频任务的听力任务（听力 meta.listen_video_task = 视频 id）。

    一个视频在同集课表里只对应一条听力；取第一条未归档的即可。
    """
    rows = conn.execute(
        "SELECT id, profile_id, status, meta FROM tasks "
        "WHERE kind='audio' AND status!='archived' ORDER BY id"
    ).fetchall()
    for r in rows:
        try:
            meta = json.loads(r["meta"] or "{}")
        except (ValueError, TypeError):
            continue
        if isinstance(meta, dict) and meta.get("listen_video_task") == video_task_id:
            return r
    return None


def listening_status(conn, listening_task):
    """给端上展示的听力完成条件状态：视频 x/2、小爱 x/1。"""
    meta = json.loads(listening_task["meta"] or "{}")
    profile_id = listening_task["profile_id"]
    tid = listening_task["id"]
    bound = meta.get("listen_video_task") if isinstance(meta, dict) else None
    return {
        "mode": "video_or_speaker" if bound else "play",
        "video_task_id": bound or 0,
        "video_views": count_listen_video_views(conn, profile_id, tid) if bound else 0,
        "video_target": 2 if bound else 0,
        "speaker_plays": count_listen_speaker_plays(conn, profile_id, tid),
        "speaker_target": 1,
    }


def _migrate(conn):
    """顺序执行迁移，所有步骤幂等；老库缺列会自动补上。"""
    conn.execute("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)")
    row = conn.execute("SELECT MAX(version) AS v FROM schema_version").fetchone()
    current = row["v"] if row and row["v"] is not None else 0

    if current < 1:
        cols = {r["name"] for r in conn.execute("PRAGMA table_info(reviews)").fetchall()}
        for name in ("remember_cnt", "fuzzy_cnt", "forgot_cnt"):
            if name not in cols:
                conn.execute(f"ALTER TABLE reviews ADD COLUMN {name} INTEGER NOT NULL DEFAULT 0")
        conn.execute("INSERT INTO schema_version (version) VALUES (1)")
        current = 1
    if current < 2:
        # 头像：档案表补列；空值表示未设置，端侧回退到名字首字。
        cols = {r["name"] for r in conn.execute("PRAGMA table_info(profiles)").fetchall()}
        if "avatar" not in cols:
            conn.execute("ALTER TABLE profiles ADD COLUMN avatar TEXT NOT NULL DEFAULT ''")
        conn.execute("INSERT INTO schema_version (version) VALUES (2)")
        current = 2
    if current < 3:
        # 多用户课表：去重键加入 profile_id，同一 plan_id+version 可导入给不同用户。
        # 建表 SQL 未改造时才重建，保证幂等可重跑（版本号被外部改动也不误伤）。
        if not _plan_key_migrated(conn):
            _rebuild_plan_key_tables(conn)
        conn.execute("INSERT INTO schema_version (version) VALUES (3)")
        current = 3
    if current < 4:
        # P9：常用查询索引（按 (表,列) 判存在，幂等可重跑）
        wanted = {
            "idx_tasks_profile_date": ("tasks", "profile_id, task_date"),
            "idx_tasks_profile_status": ("tasks", "profile_id, status"),
            "idx_reviews_profile_due": ("reviews", "profile_id, due_date"),
            "idx_reviews_source": ("reviews", "source_task_id"),
            "idx_logs_profile_date": ("study_logs", "profile_id, date"),
            "idx_logs_task": ("study_logs", "task_id"),
            "idx_playback_task": ("playback_progress", "task_id, id"),
            "idx_docprog_task": ("document_progress", "task_id, id"),
        }
        for name, (table, cols) in wanted.items():
            exists = conn.execute(
                "SELECT 1 FROM sqlite_master WHERE type='index' AND name=?", (name,)).fetchone()
            if not exists:
                # 表和列必须存在，避免老库缺列时建索引报错
                tbl_cols = {r["name"] for r in conn.execute(
                    f"PRAGMA table_info({table})").fetchall()}
                if tbl_cols and all(c.strip() in tbl_cols for c in cols.split(",")):
                    conn.execute(f"CREATE INDEX {name} ON {table} ({cols})")
        conn.execute("INSERT INTO schema_version (version) VALUES (4)")
        current = 4
    if current < 5:
        # 相对排程标记：1=从导入当天按工作日排程，0=固定日期导入。
        cols = {r["name"] for r in conn.execute("PRAGMA table_info(plans)").fetchall()}
        if "relative_schedule" not in cols:
            conn.execute(
                "ALTER TABLE plans ADD COLUMN relative_schedule INTEGER NOT NULL DEFAULT 0")
        conn.execute("INSERT INTO schema_version (version) VALUES (5)")
        current = 5
    if current < 6:
        # 词级掌握：逐词 known / 复习计数；reviews 加 word_key 让词级复习复用原调度。
        cols = {r["name"] for r in conn.execute("PRAGMA table_info(reviews)").fetchall()}
        if "word_key" not in cols:
            conn.execute("ALTER TABLE reviews ADD COLUMN word_key TEXT NOT NULL DEFAULT ''")
        conn.execute(_WORD_MASTERY_DDL)
        conn.execute("CREATE INDEX IF NOT EXISTS idx_word_mastery_profile_status "
                     "ON word_mastery (profile_id, status)")
        conn.execute("CREATE INDEX IF NOT EXISTS idx_word_mastery_due "
                     "ON word_mastery (profile_id, next_due_at)")
        conn.execute("INSERT INTO schema_version (version) VALUES (6)")
        current = 6
    if current < 7:
        # 数据迁移：重复导入课表会在同 date 留下多个版本的任务。
        # 老数据不物理删除（reviews / logs / progress 按 task_id 引用），
        # 只把每个档案中「非当前生效课表」的任务标为 archived。
        # 词级掌握 word_mastery 与词级复习不动，已会词跨课表保留。
        for row in conn.execute("SELECT DISTINCT profile_id FROM tasks").fetchall():
            profile_id = row["profile_id"]
            active = conn.execute(
                "SELECT plan_id, version FROM plans WHERE profile_id=? "
                "ORDER BY created_at DESC, version DESC LIMIT 1", (profile_id,)
            ).fetchone()
            if active:
                conn.execute(
                    "UPDATE tasks SET status='archived' "
                    "WHERE profile_id=? AND status!='archived' "
                    "AND NOT (plan_id=? AND version=?)",
                    (profile_id, active["plan_id"], active["version"]),
                )
            else:
                conn.execute(
                    "UPDATE tasks SET status='archived' "
                    "WHERE profile_id=? AND status!='archived'", (profile_id,)
                )
        conn.execute("INSERT INTO schema_version (version) VALUES (7)")
        current = 7
    if current < 8:
        # v8：听力任务「看两遍视频 / 小爱播一遍」驱动完成。
        # 新表由 init_db 的 executescript 建好；这里回填存量同集绑定：
        # 听力 meta.episode_path == 视频 meta.episode_paths[0]（同一 mp4），
        # 配对成功的听力任务 meta 写入 listen_video_task = 视频 task id。
        conn.execute(
            "CREATE TABLE IF NOT EXISTS listen_video_views ("
            "id INTEGER PRIMARY KEY AUTOINCREMENT, profile_id TEXT NOT NULL, "
            "video_task_id INTEGER NOT NULL, listening_task_id INTEGER NOT NULL, "
            "view_date TEXT NOT NULL, created_at TEXT NOT NULL DEFAULT (datetime('now')))")
        conn.execute(
            "CREATE TABLE IF NOT EXISTS listen_speaker_plays ("
            "id INTEGER PRIMARY KEY AUTOINCREMENT, profile_id TEXT NOT NULL, "
            "listening_task_id INTEGER NOT NULL, play_date TEXT NOT NULL, "
            "created_at TEXT NOT NULL DEFAULT (datetime('now')))")
        try:
            _backfill_listen_bindings(conn)
        except Exception:
            # 回填失败不阻断启动：导入新课时会重新计算绑定。
            pass
        conn.execute("INSERT INTO schema_version (version) VALUES (8)")
        current = 8
    return current


def connect():
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(DB_PATH, check_same_thread=False, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys=ON")
    # B1：busy_timeout 吸收短时并发写冲突。
    # journal_mode 是库级持久属性，只在 init_db() 建库时切换一次——并发建连
    # 时若每个连接都尝试切换会争抢独占锁，偶发 readonly/locked。
    conn.execute("PRAGMA busy_timeout=5000")
    return conn


@contextmanager
def session():
    """P9：统一连接生命周期——正常提交、异常回滚、始终关闭。

    新代码优先用 `with db.session() as conn:`；老的 connect()/close() 调用
    保持兼容，逐步迁移。
    """
    conn = connect()
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_db():
    conn = connect()
    # B1：WAL 只在初始化时切换一次；切换要独占锁，不能放到每次 connect。
    try:
        conn.execute("PRAGMA journal_mode=WAL")
    except sqlite3.DatabaseError:
        pass
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS plans (
            plan_id TEXT NOT NULL,
            version INTEGER NOT NULL,
            profile_id TEXT NOT NULL,
            start_date TEXT NOT NULL,
            end_date TEXT NOT NULL,
            daily_budget_min INTEGER NOT NULL,
            max_budget_min INTEGER,
            buffer_days INTEGER NOT NULL DEFAULT 0,
            hard_deadline TEXT,
            rest_dates TEXT NOT NULL DEFAULT '[]',
            raw_json TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now')),
            PRIMARY KEY (profile_id, plan_id, version)
        );

        CREATE TABLE IF NOT EXISTS tasks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            plan_id TEXT NOT NULL,
            version INTEGER NOT NULL,
            profile_id TEXT NOT NULL,
            task_key TEXT NOT NULL,
            task_date TEXT NOT NULL,
            kind TEXT NOT NULL,
            title TEXT NOT NULL,
            resource_ref TEXT NOT NULL DEFAULT '',
            duration_min INTEGER NOT NULL DEFAULT 0,
            sequence_group TEXT,
            depends_on TEXT NOT NULL DEFAULT '[]',
            meta TEXT NOT NULL DEFAULT '{}',
            status TEXT NOT NULL DEFAULT 'pending',
            UNIQUE (profile_id, plan_id, version, task_key)
        );

        CREATE TABLE IF NOT EXISTS reviews (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            plan_id TEXT NOT NULL,
            profile_id TEXT NOT NULL,
            source_task_id INTEGER NOT NULL,
            due_date TEXT NOT NULL,
            interval_days INTEGER NOT NULL DEFAULT 1,
            interval_index INTEGER NOT NULL DEFAULT 0,
            duration_min INTEGER NOT NULL DEFAULT 0,
            status TEXT NOT NULL DEFAULT 'pending',
            history TEXT NOT NULL DEFAULT '[]',
            remember_cnt INTEGER NOT NULL DEFAULT 0,
            fuzzy_cnt INTEGER NOT NULL DEFAULT 0,
            forgot_cnt INTEGER NOT NULL DEFAULT 0,
            word_key TEXT NOT NULL DEFAULT '',
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS study_logs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            date TEXT NOT NULL,
            task_id INTEGER,
            review_id INTEGER,
            action TEXT NOT NULL,
            result TEXT,
            note TEXT NOT NULL DEFAULT '',
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS adjustments (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            task_id INTEGER,
            review_id INTEGER,
            reason TEXT NOT NULL,
            level TEXT NOT NULL,
            from_date TEXT,
            to_date TEXT,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS playback_progress (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            task_id INTEGER NOT NULL,
            position_sec REAL NOT NULL DEFAULT 0,
            duration_sec REAL NOT NULL DEFAULT 0,
            effective_sec REAL NOT NULL DEFAULT 0,
            playback_rate REAL NOT NULL DEFAULT 1.0,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS document_progress (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            task_id INTEGER NOT NULL,
            page INTEGER NOT NULL DEFAULT 1,
            total_pages INTEGER NOT NULL DEFAULT 0,
            max_page INTEGER NOT NULL DEFAULT 1,
            effective_pages INTEGER NOT NULL DEFAULT 0,
            page_ms TEXT NOT NULL DEFAULT '{}',
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        -- v8：听力任务的两种完成信号明细。每条是一次「完整看完 / 成功下发」，
        -- 明细保留便于审计与撤销重算；计数由 SQL COUNT 得到，不单独存汇总列。
        CREATE TABLE IF NOT EXISTS listen_video_views (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            video_task_id INTEGER NOT NULL,
            listening_task_id INTEGER NOT NULL,
            view_date TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS listen_speaker_plays (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            profile_id TEXT NOT NULL,
            listening_task_id INTEGER NOT NULL,
            play_date TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS app_settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL,
            updated_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        CREATE TABLE IF NOT EXISTS profiles (
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            color TEXT NOT NULL DEFAULT 'violet',
            avatar TEXT NOT NULL DEFAULT '',
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        -- 账号体系：注册即用（role=client）与不公开注册的管理员（role=admin）。
        -- username_key 存小写账号，作唯一键，避免大小写重复；密码只存 PBKDF2 派生值。
        CREATE TABLE IF NOT EXISTS users (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            username TEXT NOT NULL,
            username_key TEXT NOT NULL UNIQUE,
            password_hash TEXT NOT NULL,
            role TEXT NOT NULL DEFAULT 'client' CHECK(role IN ('client', 'admin')),
            profile_id TEXT,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );

        -- 会话只存 token 哈希；cookie 里是原始随机 token，库泄露也不能直接冒充登录。
        CREATE TABLE IF NOT EXISTS auth_sessions (
            token_hash TEXT PRIMARY KEY,
            user_id INTEGER NOT NULL,
            role TEXT NOT NULL,
            profile_id TEXT,
            expires_at TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now'))
        );
        CREATE INDEX IF NOT EXISTS idx_auth_sessions_user ON auth_sessions (user_id);
        """
    )
    conn.execute(_WORD_MASTERY_DDL)
    conn.execute("CREATE INDEX IF NOT EXISTS idx_word_mastery_profile_status "
                 "ON word_mastery (profile_id, status)")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_word_mastery_due "
                 "ON word_mastery (profile_id, next_due_at)")
    # 管理员最多一个：首启引导设置和初始化脚本都受这道数据库级约束兜底。
    # 老库若已有多个管理员则跳过建索引，不阻断启动。
    try:
        conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_users_single_admin "
                     "ON users(role) WHERE role = 'admin'")
    except sqlite3.IntegrityError:
        pass
    # B4：建表后顺序补列（老库升级不炸），再落种子数据
    _migrate(conn)
    # 首次初始化：种子档案 p-kids（兼容已有数据）
    if not conn.execute("SELECT 1 FROM profiles LIMIT 1").fetchone():
        conn.execute(
            "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?)",
            ("p-kids", "可可", "violet"),
        )
    conn.commit()
    conn.close()


def get_setting(key: str, default=None):
    conn = connect()
    row = conn.execute("SELECT value FROM app_settings WHERE key = ?", (key,)).fetchone()
    conn.close()
    return row["value"] if row else default


def set_setting(key: str, value: str):
    conn = connect()
    conn.execute(
        "INSERT INTO app_settings (key, value) VALUES (?, ?) "
        "ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = datetime('now')",
        (key, value),
    )
    conn.commit()
    conn.close()


PLAN_LOCK_PREFIX = "plan_lock:"


class PlanLockedError(RuntimeError):
    """课表 / 复习计划已锁定，禁止任何变更。"""


def is_plan_locked(profile_id: str) -> bool:
    """按档案读取锁定状态；缺省为未锁定。"""
    return str(get_setting(PLAN_LOCK_PREFIX + profile_id, "0")) == "1"


def set_plan_lock(profile_id: str, locked: bool):
    """按档案设置锁定状态。"""
    set_setting(PLAN_LOCK_PREFIX + profile_id, "1" if locked else "0")


def ensure_plan_unlocked(profile_id: str):
    """变更课表 / 复习前的统一守卫，锁定时抛 PlanLockedError。"""
    if is_plan_locked(profile_id):
        raise PlanLockedError("课表和复习计划已锁定，请先在后台解锁后再变更")


def delete_setting(key: str):
    """P9：删除单个设置项（清理过期 speaker_queue_manual:* 等）。"""
    conn = connect()
    try:
        conn.execute("DELETE FROM app_settings WHERE key=?", (key,))
        conn.commit()
    finally:
        conn.close()


def default_profile_id() -> str:
    """P6：解析默认档案——先读 app_settings.default_profile，否则取最早创建的档案。

    路由与模型统一用 Optional[str]=None + 入口处调用本函数，消除
    "default"（不存在）与 "p-kids"（实际种子）默认值不一致的隐患。
    """
    configured = get_setting("default_profile", "")
    if configured:
        return configured
    conn = connect()
    try:
        row = conn.execute(
            "SELECT id FROM profiles ORDER BY created_at, id LIMIT 1").fetchone()
        return row["id"] if row else "p-kids"
    finally:
        conn.close()


def list_profiles():
    conn = connect()
    rows = conn.execute("SELECT * FROM profiles ORDER BY created_at, id").fetchall()
    conn.close()
    return [dict(r) for r in rows]


def get_profile(profile_id: str):
    conn = connect()
    row = conn.execute("SELECT * FROM profiles WHERE id = ?", (profile_id,)).fetchone()
    conn.close()
    return dict(row) if row else None


def upsert_profile(profile_id: str, name: str, color: str = "violet", avatar: str = None):
    conn = connect()
    if avatar is None:
        # 兼容旧调用：更新名称/颜色时保留已设置的头像。
        conn.execute(
            "INSERT INTO profiles (id, name, color) VALUES (?, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET name = excluded.name, color = excluded.color",
            (profile_id, name, color),
        )
    else:
        conn.execute(
            "INSERT INTO profiles (id, name, color, avatar) VALUES (?, ?, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET name = excluded.name, color = excluded.color, "
            "avatar = excluded.avatar",
            (profile_id, name, color, avatar),
        )
    conn.commit()
    conn.close()


def set_profile_avatar(profile_id: str, avatar: str):
    conn = connect()
    conn.execute("UPDATE profiles SET avatar = ? WHERE id = ?", (avatar, profile_id))
    conn.commit()
    conn.close()


def delete_profile(profile_id: str):
    """删除档案及其全部学习数据（课表/任务/复习/日志/进度）。"""
    conn = connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        for table in ("plans", "tasks", "reviews", "study_logs",
                      "adjustments", "playback_progress", "document_progress"):
            conn.execute(f"DELETE FROM {table} WHERE profile_id = ?", (profile_id,))
        conn.execute("DELETE FROM profiles WHERE id = ?", (profile_id,))
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def row_to_dict(row):
    return dict(row) if row is not None else None


def get_plan(conn, plan_id: str, version: int, profile_id: str = None):
    """按计划键取计划。多用户课表：同一 plan_id+version 属于不同用户时，
    必须传 profile_id 才能取到对应用户的那一份；不传则退回旧的全局匹配（兼容旧调用）。"""
    if profile_id is not None:
        return row_to_dict(conn.execute(
            "SELECT * FROM plans WHERE plan_id=? AND version=? AND profile_id=?",
            (plan_id, version, profile_id),
        ).fetchone())
    return row_to_dict(conn.execute(
        "SELECT * FROM plans WHERE plan_id=? AND version=?", (plan_id, version)
    ).fetchone())


def get_active_plan(conn, profile_id: str):
    return row_to_dict(conn.execute(
        "SELECT * FROM plans WHERE profile_id=? ORDER BY created_at DESC, version DESC LIMIT 1",
        (profile_id,),
    ).fetchone())


def archive_superseded_tasks(conn, profile_id: str, plan_id: str, version: int):
    """把该档案下不属于指定课表的任务标为 archived。

    重复导入时在同一事务里调用；只改 tasks.status，不删行，
    reviews / study_logs / progress / word_mastery 的历史引用保持有效。
    """
    cur = conn.execute(
        "UPDATE tasks SET status='archived' "
        "WHERE profile_id=? AND status!='archived' "
        "AND NOT (plan_id=? AND version=?)",
        (profile_id, plan_id, version),
    )
    return cur.rowcount


def archive_same_version_tasks(conn, profile_id: str, plan_id: str, version: int):
    """同版本覆盖导入：把该课表的旧任务归档，并腾出 task_key 供新任务落库。

    tasks 唯一键含 (profile_id, plan_id, version, task_key)，若只改 status 会让
    新任务的 INSERT OR IGNORE 被静默跳过。这里把旧任务的 task_key 追加归档后缀，
    行与 id 全部保留，reviews / study_logs / progress / word_mastery 引用不失效。
    """
    cur = conn.execute(
        "UPDATE tasks SET status='archived', "
        "task_key = task_key || '__archived_' || id "
        "WHERE profile_id=? AND plan_id=? AND version=? AND status!='archived'",
        (profile_id, plan_id, version),
    )
    return cur.rowcount


def insert_plan(conn, plan, commit=True):
    conn.execute(
        """INSERT OR IGNORE INTO plans
           (plan_id, version, profile_id, start_date, end_date, daily_budget_min,
            max_budget_min, buffer_days, hard_deadline, rest_dates, relative_schedule, raw_json)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""",
        (
            plan.plan_id, plan.plan_version, plan.profile_id,
            plan.start_date.isoformat(), plan.end_date.isoformat(),
            plan.daily_budget_min, plan.max_budget_min, plan.buffer_days,
            plan.hard_deadline.isoformat() if plan.hard_deadline else None,
            json.dumps([d.isoformat() for d in plan.rest_dates]),
            1 if getattr(plan, "relative_schedule", False) else 0,
            plan.model_dump_json(),
        ),
    )
    if commit:
        conn.commit()


def replace_plan(conn, plan, commit=True):
    """同版本覆盖：用新导入内容替换 plan 行。

    INSERT OR REPLACE 会按主键 (profile_id, plan_id, version) 替换旧行，
    created_at 刷新为当前时间，覆盖后的课表自然成为当前生效课表。
    """
    conn.execute(
        """INSERT OR REPLACE INTO plans
           (plan_id, version, profile_id, start_date, end_date, daily_budget_min,
            max_budget_min, buffer_days, hard_deadline, rest_dates, relative_schedule, raw_json)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""",
        (
            plan.plan_id, plan.plan_version, plan.profile_id,
            plan.start_date.isoformat(), plan.end_date.isoformat(),
            plan.daily_budget_min, plan.max_budget_min, plan.buffer_days,
            plan.hard_deadline.isoformat() if plan.hard_deadline else None,
            json.dumps([d.isoformat() for d in plan.rest_dates]),
            1 if getattr(plan, "relative_schedule", False) else 0,
            plan.model_dump_json(),
        ),
    )
    if commit:
        conn.commit()


def update_plan_end_date(conn, plan_id: str, version: int, end_date: str,
                         profile_id: str = None, commit=True):
    """延期时同步延长计划区间；多用户下按 profile_id 锁定对应用户的计划。"""
    if profile_id is not None:
        conn.execute(
            "UPDATE plans SET end_date=? WHERE plan_id=? AND version=? AND profile_id=?",
            (end_date, plan_id, version, profile_id),
        )
    else:
        conn.execute(
            "UPDATE plans SET end_date=? WHERE plan_id=? AND version=?",
            (end_date, plan_id, version),
        )
    if commit:
        conn.commit()


def insert_task(conn, plan_id, version, profile_id, task, task_date, commit=True):
    conn.execute(
        """INSERT OR IGNORE INTO tasks
           (plan_id, version, profile_id, task_key, task_date, kind, title,
            resource_ref, duration_min, sequence_group, depends_on, meta)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?)""",
        (
            plan_id, version, profile_id, task.id, task_date.isoformat(),
            task.kind, task.title, task.resource_ref, task.duration_min,
            task.sequence_group, json.dumps(task.depends_on),
            json.dumps(task.meta, ensure_ascii=False),
        ),
    )
    if commit:
        conn.commit()


def get_task(conn, task_id: int):
    return row_to_dict(conn.execute("SELECT * FROM tasks WHERE id=?", (task_id,)).fetchone())


def get_tasks(conn, profile_id: str, task_date: str = None, statuses: tuple = None,
              plan_id: str = None, version: int = None, include_archived: bool = False):
    """常规查询默认排除已归档的历史任务。

    statuses 显式包含 'archived' 或 include_archived=True 时才读归档行，
    供诊断/迁移脚本使用。
    """
    sql = "SELECT * FROM tasks WHERE profile_id=?"
    args = [profile_id]
    if not include_archived and "archived" not in (statuses or ()):
        sql += " AND status!='archived'"
    if task_date:
        sql += " AND task_date=?"
        args.append(task_date)
    if statuses:
        placeholders = ",".join("?" for _ in statuses)
        sql += f" AND status IN ({placeholders})"
        args.extend(statuses)
    if plan_id:
        sql += " AND plan_id=?"
        args.append(plan_id)
    if version is not None:
        sql += " AND version=?"
        args.append(version)
    sql += " ORDER BY task_date, id"
    return [dict(r) for r in conn.execute(sql, args).fetchall()]


def get_overdue_tasks(conn, profile_id: str, before_date: str,
                      plan_id: str = None, version: int = None):
    """P1：查询逾期未完成的任务（task_date < before_date）。

    供 recalculate 把漏学任务拉回今天之后重新排容量；只认
    pending / in_progress，已完成的不动。
    """
    sql = ("SELECT * FROM tasks WHERE profile_id=? AND task_date<? "
           "AND status IN ('pending','in_progress')")
    args = [profile_id, before_date]
    if plan_id:
        sql += " AND plan_id=?"
        args.append(plan_id)
    if version is not None:
        sql += " AND version=?"
        args.append(version)
    sql += " ORDER BY task_date, id"
    return [dict(r) for r in conn.execute(sql, args).fetchall()]


def update_task_date(conn, task_id: int, new_date: str, commit=True):
    conn.execute("UPDATE tasks SET task_date=? WHERE id=?", (new_date, task_id))
    if commit:
        conn.commit()


def update_task_status(conn, task_id: int, status: str, commit=True):
    conn.execute("UPDATE tasks SET status=? WHERE id=?", (status, task_id))
    if commit:
        conn.commit()


def get_word_mastery(conn, profile_id: str, word_key: str):
    """按 (档案, 词键) 取词级掌握行；没有返回 None。"""
    return row_to_dict(conn.execute(
        "SELECT * FROM word_mastery WHERE profile_id=? AND word_key=?",
        (profile_id, word_key)).fetchone())


def list_word_mastery(conn, profile_id: str):
    """列该档案全部词级掌握行（按词键排序）。"""
    return [row_to_dict(r) for r in conn.execute(
        "SELECT * FROM word_mastery WHERE profile_id=? ORDER BY word_key",
        (profile_id,))]


def word_has_pending_review(conn, profile_id: str, word_key: str) -> bool:
    """该词是否已有未完成的复习项（避免多个任务挂同一词包时重复派生）。"""
    row = conn.execute(
        "SELECT 1 FROM reviews WHERE profile_id=? AND word_key=? AND status='pending' LIMIT 1",
        (profile_id, word_key)).fetchone()
    return row is not None


def upsert_learning_word(conn, profile_id: str, word_key: str, word: str,
                         tier: str = "", source_task_id: int = 0,
                         next_due_at: str = None, commit=True):
    """把词登记为学习态；已 known 的词保持已会不变。"""
    conn.execute(
        """INSERT INTO word_mastery
           (profile_id, word_key, word, tier, status, next_due_at, source_task_id,
            created_at, updated_at)
           VALUES (?,?,?,?, 'learning', ?, ?, datetime('now'), datetime('now'))
           ON CONFLICT(profile_id, word_key) DO UPDATE SET
             word=excluded.word,
             tier=CASE WHEN excluded.tier<>'' THEN excluded.tier
                       ELSE word_mastery.tier END,
             next_due_at=excluded.next_due_at,
             source_task_id=CASE WHEN excluded.source_task_id>0
                                 THEN excluded.source_task_id
                                 ELSE word_mastery.source_task_id END,
             updated_at=datetime('now')
           WHERE word_mastery.status<>'known'""",
        (profile_id, word_key, word, tier, next_due_at, source_task_id),
    )
    if commit:
        conn.commit()


def clear_task_reviews(conn, profile_id: str):
    """删除任务级复习（word_key 为空）的未完成项，只留词级复习。

    已完成（done）的历史记录保留；返回删除条数。
    """
    cur = conn.execute(
        "DELETE FROM reviews WHERE profile_id=? AND status='pending' "
        "AND COALESCE(word_key,'')=''",
        (profile_id,),
    )
    conn.commit()
    return cur.rowcount


def insert_review(conn, plan_id, profile_id, source_task_id, due_date,
                  interval_days, interval_index, duration_min, history, commit=True,
                  word_key=""):
    conn.execute(
        """INSERT INTO reviews
           (plan_id, profile_id, source_task_id, due_date, interval_days,
            interval_index, duration_min, history, word_key)
           VALUES (?,?,?,?,?,?,?,?,?)""",
        (
            plan_id, profile_id, source_task_id, due_date.isoformat(),
            interval_days, interval_index, duration_min,
            json.dumps(history, ensure_ascii=False), word_key,
        ),
    )
    if commit:
        conn.commit()


def get_reviews(conn, profile_id: str, due_before: str = None, statuses: tuple = None,
                order: str = "due"):
    """查询复习项。

    order='due'（默认）：按到期日升序，即逾期最久的排最前——L1 容量有限时
    先还最老的账，避免新到期项永远排不上（A3）。
    order='overdue'：显式按逾期天数降序；SQL 侧用 due_date ASC 表达同一语义，
    保留该别名便于调用方与验收脚本表达意图。
    """
    sql = "SELECT * FROM reviews WHERE profile_id=?"
    args = [profile_id]
    if due_before:
        sql += " AND due_date<=?"
        args.append(due_before)
    if statuses:
        placeholders = ",".join("?" for _ in statuses)
        sql += f" AND status IN ({placeholders})"
        args.extend(statuses)
    sql += " ORDER BY due_date ASC, id ASC"
    return [dict(r) for r in conn.execute(sql, args).fetchall()]


def get_review(conn, review_id: int):
    return row_to_dict(conn.execute("SELECT * FROM reviews WHERE id=?", (review_id,)).fetchone())


def update_review(conn, review_id: int, due_date: str, interval_days: int,
                  interval_index: int, history, status: str = "pending", counts=None,
                  commit=True):
    """counts=(remember_cnt, fuzzy_cnt, forgot_cnt)；不传则保持原计数（顺延场景）。"""
    if counts is None:
        conn.execute(
            """UPDATE reviews SET due_date=?, interval_days=?, interval_index=?,
               history=?, status=? WHERE id=?""",
            (
                due_date, interval_days, interval_index,
                json.dumps(history, ensure_ascii=False), status, review_id,
            ),
        )
    else:
        remember_cnt, fuzzy_cnt, forgot_cnt = counts
        conn.execute(
            """UPDATE reviews SET due_date=?, interval_days=?, interval_index=?,
               history=?, status=?, remember_cnt=?, fuzzy_cnt=?, forgot_cnt=?
               WHERE id=?""",
            (
                due_date, interval_days, interval_index,
                json.dumps(history, ensure_ascii=False), status,
                remember_cnt, fuzzy_cnt, forgot_cnt, review_id,
            ),
        )
    if commit:
        conn.commit()


def insert_log(conn, profile_id, date, task_id, review_id, action, result, note, commit=True):
    conn.execute(
        """INSERT INTO study_logs
           (profile_id, date, task_id, review_id, action, result, note)
           VALUES (?,?,?,?,?,?,?)""",
        (profile_id, date, task_id, review_id, action, result, note),
    )
    if commit:
        conn.commit()


def get_logs(conn, profile_id: str, media_id: str = None, date_str: str = None):
    """P9：支持按日期过滤，避免 build_today 每次拉取该档案全部学习日志。"""
    sql = "SELECT * FROM study_logs WHERE profile_id=?"
    args = [profile_id]
    if media_id:
        sql += " AND note LIKE ?"
        args.append(f"%{media_id}%")
    if date_str:
        sql += " AND date=?"
        args.append(date_str)
    sql += " ORDER BY id DESC"
    return [dict(r) for r in conn.execute(sql, args).fetchall()]


def insert_adjustment(conn, profile_id, task_id, review_id, reason, level, from_date, to_date,
                      commit=True):
    conn.execute(
        """INSERT INTO adjustments
           (profile_id, task_id, review_id, reason, level, from_date, to_date)
           VALUES (?,?,?,?,?,?,?)""",
        (profile_id, task_id, review_id, reason, level, from_date, to_date),
    )
    if commit:
        conn.commit()


def get_adjustments(conn, profile_id: str):
    return [dict(r) for r in conn.execute(
        "SELECT * FROM adjustments WHERE profile_id=? ORDER BY id DESC", (profile_id,)
    ).fetchall()]


def stats(conn, profile_id: str):
    def one(sql, args=()):
        return conn.execute(sql, args).fetchone()[0]
    return {
        "plans": one("SELECT COUNT(*) FROM plans WHERE profile_id=?", (profile_id,)),
        "tasks": one("SELECT COUNT(*) FROM tasks WHERE profile_id=?", (profile_id,)),
        "tasks_done": one("SELECT COUNT(*) FROM tasks WHERE profile_id=? AND status='done'", (profile_id,)),
        "reviews": one("SELECT COUNT(*) FROM reviews WHERE profile_id=?", (profile_id,)),
        "reviews_done": one("SELECT COUNT(*) FROM reviews WHERE profile_id=? AND status='done'", (profile_id,)),
        "adjustments": one("SELECT COUNT(*) FROM adjustments WHERE profile_id=?", (profile_id,)),
    }


def insert_progress(conn, profile_id, task_id, position_sec, duration_sec,
                    effective_sec, playback_rate):
    conn.execute(
        """INSERT INTO playback_progress
           (profile_id, task_id, position_sec, duration_sec, effective_sec, playback_rate)
           VALUES (?,?,?,?,?,?)""",
        (profile_id, task_id, position_sec, duration_sec, effective_sec, playback_rate),
    )
    conn.commit()


def get_progress(conn, task_id: int):
    return [dict(r) for r in conn.execute(
        "SELECT * FROM playback_progress WHERE task_id=? ORDER BY id DESC", (task_id,)
    ).fetchall()]


def latest_progress_map(conn, task_ids):
    """批量取每个任务最新一条播放进度，避免前端逐个请求。"""
    if not task_ids:
        return {}
    placeholders = ",".join("?" for _ in task_ids)
    rows = conn.execute(
        f"""SELECT p.* FROM playback_progress p
            JOIN (SELECT task_id, MAX(id) AS mid FROM playback_progress
                  WHERE task_id IN ({placeholders}) GROUP BY task_id) m
              ON p.id = m.mid""",
        list(task_ids),
    ).fetchall()
    return {r["task_id"]: dict(r) for r in rows}


def insert_document_progress(conn, profile_id, task_id, page, total_pages,
                             max_page, effective_pages, page_ms):
    """写入一条文档阅读进度。page_ms 为 {页码字符串: 累计停留毫秒}。"""
    conn.execute(
        """INSERT INTO document_progress
           (profile_id, task_id, page, total_pages, max_page, effective_pages, page_ms)
           VALUES (?,?,?,?,?,?,?)""",
        (profile_id, task_id, page, total_pages, max_page, effective_pages,
         json.dumps(page_ms, ensure_ascii=False)),
    )
    conn.commit()


def get_document_progress(conn, task_id: int):
    row = conn.execute(
        "SELECT * FROM document_progress WHERE task_id=? ORDER BY id DESC LIMIT 1",
        (task_id,),
    ).fetchone()
    if not row:
        return None
    result = dict(row)
    result["page_ms"] = json.loads(result["page_ms"] or "{}")
    return result


def get_document_progress_map(conn, task_ids, profile_id: str = ""):
    """批量取每个 task 最新一条 document_progress，供书架按档案回显阅读进度。"""
    task_ids = list(task_ids)
    if not task_ids:
        return {}
    placeholders = ",".join("?" for _ in task_ids)
    args = list(task_ids)
    sql = f"""SELECT p.* FROM document_progress p
              JOIN (SELECT task_id, MAX(id) AS mid FROM document_progress
                    WHERE task_id IN ({placeholders}) GROUP BY task_id) m
                ON p.id = m.mid"""
    if profile_id:
        sql += " WHERE p.profile_id = ?"
        args.append(profile_id)
    rows = conn.execute(sql, args).fetchall()
    result = {}
    for r in rows:
        item = dict(r)
        item["page_ms"] = json.loads(item.get("page_ms") or "{}")
        result[item["task_id"]] = item
    return result
