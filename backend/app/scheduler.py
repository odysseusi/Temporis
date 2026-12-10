import ast
import json
import re
from datetime import date, timedelta

from . import calendar_cn, db

_TIER_RE = re.compile(r"T[123]", re.IGNORECASE)


def parse_word_token(token):
    """解析词包条目为 (word, tier)。

    兼容三种写法：
      - 短格式 'banana·T1' / 'bean·T1·复现'
      - 字典对象 {'word': 'banana', 'tier': 'T1'}
      - 字典字符串 "{'word': 'banana', 'tier': 'T1', 'cam': 'S'}"（课表 JSON 里实际存的形式）

    以前只按 · 切分，字典字符串没有 ·，整段被当成一个词显示（词包卡片被撑长、
    播报念出整段字典）。这里先尝试还原字典，取其中的 word/tier。
    """
    if isinstance(token, dict):
        return str(token.get("word") or "").strip(), str(token.get("tier") or "").upper()
    text = str(token or "").strip()
    if text.startswith("{") and text.endswith("}"):
        for loader in (json.loads, ast.literal_eval):
            try:
                obj = loader(text)
            except (ValueError, SyntaxError, TypeError):
                continue
            if isinstance(obj, dict):
                return str(obj.get("word") or "").strip(), str(obj.get("tier") or "").upper()
    parts = [p.strip() for p in text.split("·") if p.strip()]
    word = parts[0] if parts else ""
    tier = ""
    for part in parts[1:]:
        if _TIER_RE.fullmatch(part):
            tier = part.upper()
            break
    return word, tier


# 兼容原有内部调用名
_parse_token = parse_word_token


def _word_key(word: str) -> str:
    return re.sub(r"\s+", " ", str(word or "").strip()).lower()

INTERVALS = [1, 2, 4, 7, 15, 30, 60, 120]
# 复习按「有效复习耗时」估时，而非源任务整集时长。
# 3 条复习各 3min = 复习预算 30% 上限（日预算 30min）。
# 若沿用整集时长（如 10min），40min 预算下一天只装得下 1 条，
# 而每天新增 2 条复习 → 永久积压，D+16/D+35 档永远走不到。
REVIEW_DURATION_MIN = 3

# A1：复习池与日预算解耦。历史实现按 daily_budget_min * 0.3 切分，
# 40min 预算只有 12min → 3min 一条只装 4 条。改用独立池（默认 15min），
# 可从 app_settings.review_pool_min 覆盖；0 表示当天不排复习。
REVIEW_POOL_MIN = 15
REVIEW_CAP_SOURCE = "pool"

# A2：history 只保留最近 8 条明细；累计次数写进 reviews 的独立计数列，
# 避免 stats 依赖整串 JSON（老库统计在迁移脚本回填计数前不受影响）。
REVIEW_HISTORY_KEEP = 8

# A3：同源任务 3 天内到期的多条复习合并展示为一条，避免今日列表被同一素材
# 刷屏、把别的复习挤出去。只在 build_today 的展示层合并，不写库，
# 保证 GET /api/plan/today 仍然只读（P0-4）。
REVIEW_MERGE_WINDOW_DAYS = 3


def _setting_int(conn, key: str, default: int, low: int = 0, high: int = 240) -> int:
    row = conn.execute("SELECT value FROM app_settings WHERE key=?", (key,)).fetchone()
    if not row:
        return default
    try:
        return max(low, min(high, int(row["value"])))
    except (TypeError, ValueError):
        return default


def get_review_pool_min(conn) -> int:
    """复习池容量（分钟）：独立配置，不再从日预算乘 30%。"""
    return _setting_int(conn, "review_pool_min", REVIEW_POOL_MIN)


def _rest_set(plan_row):
    return set(json.loads(plan_row.get("rest_dates") or "[]"))


def _validate_dependencies(plan):
    """P5：校验 depends_on 引用存在性与无环（DFS 三色标记）。

    依赖用任务在课表内的 id（字符串）。引用不存在的任务、或形成环，
    都抛 ValueError（路由层转 400），避免顺延时打乱课程顺序或死循环。
    """
    ids = {t.id for day in plan.days for t in day.tasks}
    deps = {t.id: list(t.depends_on or []) for day in plan.days for t in day.tasks}
    for tid, ds in deps.items():
        for d in ds:
            if d not in ids:
                raise ValueError(f"任务 {tid} 依赖不存在的任务 {d}")
    WHITE, GRAY, BLACK = 0, 1, 2
    color = {tid: WHITE for tid in ids}

    def visit(node):
        if color.get(node) == GRAY:
            raise ValueError(f"depends_on 存在循环依赖：{node}")
        if color.get(node) == BLACK:
            return
        color[node] = GRAY
        for dep in deps.get(node, []):
            visit(dep)
        color[node] = BLACK

    for tid in ids:
        if color[tid] == WHITE:
            visit(tid)


def expand_plan(plan):
    """导入课表：整份 plan + 全部 tasks 单事务落库，中途失败整体回滚。

    B1：原实现 insert_plan / 每条 insert_task 各自 commit，导入到第 N 条失败时
    plans 与部分 tasks 已经落库，形成永远无法用同版本号重试的半份课表。
    """
    # P5：导入阶段校验 depends_on —— 引用不存在 / 循环依赖直接拒绝（400）
    _validate_dependencies(plan)

    # 相对排程：把 day 顺序映射到从导入当天起的连续工作日，
    # 自动跳过周末与法定假日（含调休补班判定），结果写回 plan 再落库。
    if getattr(plan, "is_relative", False):
        calendar_cn.apply_relative_schedule(plan, date.today())

    conn = db.connect()
    try:
        # 去重键 profile+plan_id+version：同版本重复导入不再拒绝，直接覆盖重建。
        # 旧任务归档并腾出 task_key（保留行与 id，复习/日志引用不失效），
        # plan 行用新内容替换；word_mastery 与复习链完全不动。
        existing = db.get_plan(conn, plan.plan_id, plan.plan_version, plan.profile_id)
        replacing = bool(existing)

        created = 0
        conn.execute("BEGIN IMMEDIATE")
        try:
            if replacing:
                replaced = db.archive_same_version_tasks(
                    conn, plan.profile_id, plan.plan_id, plan.plan_version)
                db.replace_plan(conn, plan, commit=False)
            else:
                replaced = 0
                db.insert_plan(conn, plan, commit=False)
            # 新版本落库后，同档案的旧版本任务整体归档：保留历史引用，
            # 但今日计划、词包、统计和日历都只认当前版本。
            archived = db.archive_superseded_tasks(
                conn, plan.profile_id, plan.plan_id, plan.plan_version)
            for day in plan.days:
                for task in day.tasks:
                    # 日级主题/单词下放到任务 meta：复习记录只有 source_task_id，
                    # 没有日级外键，放在任务上才能反查到当天要复习的词。
                    enriched = dict(task.meta)
                    for key, value in (
                        ("theme", getattr(day, "theme", None)),
                        ("words", getattr(day, "words", None)),
                        ("review_words", getattr(day, "review_words", None)),
                    ):
                        if value and not enriched.get(key):
                            enriched[key] = value
                    # 任务自带的词包优先于日级词包（词级复习按 meta.words 派生）
                    if getattr(task, "words", None):
                        enriched["words"] = list(task.words)
                    if getattr(task, "review_words", None):
                        enriched["review_words"] = list(task.review_words)
                    task.meta = enriched
                    db.insert_task(conn, plan.plan_id, plan.plan_version,
                                   plan.profile_id, task, day.date, commit=False)
                    created += 1
            # v8：同集绑定回填——听力任务绑定同一个 mp4 的视频任务，
            # 供「看两遍视频 / 小爱播一遍」完成判定使用。幂等，只填未绑定的。
            bindings = db._backfill_listen_bindings(conn)
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        return {"created": created, "duplicate": False, "replaced": replacing,
                "replaced_tasks_archived": replaced,
                "plan_id": plan.plan_id, "version": plan.plan_version,
                "superseded_tasks_archived": archived}
    finally:
        conn.close()


MASTERY_INTERVAL = {"hard": (1, 0), "normal": (2, 1), "easy": (4, 2)}

# 「已会跳过」走独立的长周期复习档：1 周 / 1 个月 / 4 个月。
# 不复用 MASTERY_INTERVAL（1/2/4 天）——那是学完后才用的短档。
# interval_index 取 INTERVALS 中对应档位，保证后续 review_done 的升降档连续。
KNOWN_REVIEW_PLAN = [(7, 3), (30, 5), (120, 7)]


def _pull_forward_one_day(conn, task, when: date):
    """已会跳过后，把后面日期的新学任务整体前移一天。

    规则：
    - 只动 task_date 晚于被跳过任务的 pending 任务；当天其他项、in_progress/done 不动；
    - 目标日若为休息日，继续往前找最近的非休息日；
    - 前移后不得早于它所依赖的任务日期（依赖链不倒序）；
    - 每条变动写 adjustment 留痕，课表 plans 本身不改。
    """
    plan = db.get_plan(conn, task["plan_id"], task["version"], task["profile_id"])
    rest = _rest_set(plan) if plan else set()
    rows = db.get_tasks(conn, task["profile_id"], statuses=("pending",),
                        plan_id=task["plan_id"], version=task["version"])
    moved = []
    for t in rows:
        old = t["task_date"]
        if not old or old <= task["task_date"]:
            continue
        old_date = date.fromisoformat(old)
        target = old_date - timedelta(days=1)
        while target.isoformat() in rest:
            target -= timedelta(days=1)
        target = _deps_not_before(conn, t, target)
        if target >= old_date:
            continue  # 依赖链卡住，本次不前移
        db.update_task_date(conn, t["id"], target.isoformat(), commit=False)
        db.insert_adjustment(
            conn, task["profile_id"], t["id"], None,
            "已会跳过后新学任务整体前移一天", "L1",
            old, target.isoformat(), commit=False,
        )
        moved.append(t["id"])
    return moved


def _mark_words_known(conn, task, when: date):
    """把任务词包里的每个词标为已会，并各排 7/30/120 三条长周期复习。

    复习只挂在词上（word_key），不再为任务本身派生复习项。
    """
    try:
        meta = json.loads(task["meta"] or "{}")
    except (ValueError, TypeError):
        meta = {}
    if not isinstance(meta, dict):
        meta = {}
    tokens = list(meta.get("words") or []) + list(meta.get("review_words") or [])

    seen = set()
    due_dates = []
    for token in tokens:
        word, tier = _parse_token(token)
        key = _word_key(word)
        if not key or key in seen:
            continue
        seen.add(key)
        row = db.get_word_mastery(conn, task["profile_id"], key)
        if row and row["status"] == "known":
            continue
        conn.execute(
            "DELETE FROM reviews WHERE profile_id=? AND word_key=? AND status='pending'",
            (task["profile_id"], key),
        )
        conn.execute(
            "INSERT INTO word_mastery "
            "(profile_id, word_key, word, tier, status, known_at, next_due_at, "
            " source_task_id, created_at, updated_at) "
            "VALUES (?,?,?,?, 'known', ?, ?, ?, datetime('now'), datetime('now')) "
            "ON CONFLICT(profile_id, word_key) DO UPDATE SET "
            "word=excluded.word, tier=excluded.tier, status='known', "
            "known_at=excluded.known_at, next_due_at=excluded.next_due_at, "
            "source_task_id=excluded.source_task_id, updated_at=datetime('now')",
            (task["profile_id"], key, word, tier, when.isoformat(),
             (when + timedelta(days=KNOWN_REVIEW_PLAN[0][0])).isoformat(), task["id"]),
        )
        for interval, idx in KNOWN_REVIEW_PLAN:
            due = when + timedelta(days=interval)
            db.insert_review(
                conn, task["plan_id"], task["profile_id"], task["id"],
                due, interval, idx, REVIEW_DURATION_MIN, [], commit=False,
                word_key=key,
            )
            due_dates.append(due.isoformat())
    return due_dates


def mark_known(task_id: int, when: date, note: str = ""):
    """标记「已会」并跳过：任务消失、词包整组记已会。

    复习只按词派生（每词 7/30/120 三条），不再为任务本身派生复习项；
    后续新学任务也不再整体前移——课表日期保持固定，节奏由词级复习自行决定。
    """
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        task = db.get_task(conn, task_id)
        if not task:
            raise ValueError(f"任务不存在：{task_id}")
        # 幂等：重复点「已会」不重复派生复习、不重复前移
        if task["status"] in ("skipped", "done"):
            conn.commit()
            return {"ok": True, "task_id": task_id, "status": task["status"],
                    "review_due": [], "moved_task_ids": [], "already": True}

        db.update_task_status(conn, task_id, "skipped", commit=False)
        due_dates = _mark_words_known(conn, task, when)
        db.insert_log(conn, task["profile_id"], when.isoformat(), task_id, None,
                      "skip", "known", note or task["resource_ref"], commit=False)
        # 词级模型下不再整体前移后续任务：跳过只影响任务状态与词包，
        # 课表日期固定，避免一次跳过把上千条 pending 任务搬日期。
        moved = []
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {"ok": True, "task_id": task_id, "status": "skipped",
            "review_due": due_dates, "moved_task_ids": moved}


def _seed_word_reviews(conn, task, when: date):
    """完成任务后按词派生复习：一个词一条，替代原来的任务级复习。

    - 词已「已会」（word_mastery.status='known'）不再派生学习复习，
      它走 7/30/120 长周期池；
    - 同一个词已有未完成复习时不重复派生（当天多个任务挂同一词包）；
    - 复习记录带 word_key，反馈时累计逐词 review_count。
    """
    try:
        meta = json.loads(task["meta"] or "{}")
    except (ValueError, TypeError):
        meta = {}
    if not isinstance(meta, dict):
        meta = {}
    tokens = list(meta.get("words") or []) + list(meta.get("review_words") or [])

    due = when + timedelta(days=INTERVALS[0])
    seen = set()
    seeded = []
    for token in tokens:
        word, tier = _parse_token(token)
        key = _word_key(word)
        if not key or key in seen:
            continue
        seen.add(key)
        row = db.get_word_mastery(conn, task["profile_id"], key)
        if row and row["status"] == "known":
            continue
        if db.word_has_pending_review(conn, task["profile_id"], key):
            continue
        db.insert_review(
            conn, task["plan_id"], task["profile_id"], task["id"],
            due, INTERVALS[0], 0, REVIEW_DURATION_MIN, [], commit=False,
            word_key=key,
        )
        db.upsert_learning_word(conn, task["profile_id"], key, word, tier,
                                task["id"], due.isoformat(), commit=False)
        seeded.append(key)
    return seeded


def complete_task(task_id: int, when: date, mastery: str = None):
    """完成任务：状态、派生词级复习、学习日志必须在同一事务内。

    复习单位为「词」：完成视频/听力/绘本不再派生任务级复习，
    而是把当天词包里的每个词各派生一条（已会的词不派生）。
    mastery 仅保留在日志里记录，不再影响任务级间隔。
    """
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        task = db.get_task(conn, task_id)
        if not task:
            raise ValueError(f"任务不存在：{task_id}")
        seeded = []
        if task["status"] != "done":
            db.update_task_status(conn, task_id, "done", commit=False)
            seeded = _seed_word_reviews(conn, task, when)
            db.insert_log(conn, task["profile_id"], when.isoformat(), task_id, None,
                          "complete", mastery, task["resource_ref"], commit=False)
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {"ok": True, "task_id": task_id,
            "review_due": (when + timedelta(days=INTERVALS[0])).isoformat() if seeded else None,
            "word_reviews": seeded}


# ---- v8：听力任务由「看两遍视频 / 小爱播一遍」驱动完成 ----
# 听力不再是独立播放的媒体，而是视频的同集音频替代。完成判定来自服务端可验证信号：
#   1) 绑定视频被完整看完 2 遍（手机/TV 播放器上报 ended）；
#   2) 该听力音频被成功推送到小爱播放 1 次（下发即记）。
# 两个信号任一达标即完成听力任务，走与手动完成相同的 complete_task 链路
# （派生词级复习 + 学习日志），保证统计口径一致。

LISTEN_VIDEO_VIEWS_TARGET = 2
LISTEN_SPEAKER_PLAYS_TARGET = 1


def on_video_ended(video_task_id: int, when: date):
    """视频完整看完一遍（ended 事件）时调用。达到 2 遍则完成其绑定的听力任务。"""
    conn = db.connect()
    listening_task_id = None
    completed_listening = False
    views = 0
    try:
        conn.execute("BEGIN IMMEDIATE")
        listening = db.find_listening_task_for_video(conn, video_task_id)
        if listening:
            listening_task_id = listening["id"]
            db.add_listen_video_view(
                conn, listening["profile_id"], video_task_id,
                listening_task_id, when.isoformat())
            views = db.count_listen_video_views(conn, listening["profile_id"], listening_task_id)
            if (views >= LISTEN_VIDEO_VIEWS_TARGET
                    and listening["status"] != "done"):
                # 完成动作放到事务外（complete_task 自己开连接），避免嵌套事务。
                completed_listening = True
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    if completed_listening:
        complete_task(listening_task_id, when)
    return {"ok": True, "video_task_id": video_task_id,
            "listening_task_id": listening_task_id,
            "video_views": views, "video_target": LISTEN_VIDEO_VIEWS_TARGET,
            "listening_completed": completed_listening}


def on_speaker_play(listening_task_id: int, when: date):
    """听力音频被成功推送到小爱时调用。下发 1 次即完成该听力任务。"""
    conn = db.connect()
    task = db.get_task(conn, listening_task_id)
    if not task or task["kind"] != "audio":
        conn.close()
        return {"ok": False, "reason": "not_listening_audio",
                "listening_task_id": listening_task_id}
    plays_changed = False
    plays = 0
    completed = False
    try:
        conn.execute("BEGIN IMMEDIATE")
        plays_changed = db.add_listen_speaker_play(
            conn, task["profile_id"], listening_task_id, when.isoformat())
        plays = db.count_listen_speaker_plays(conn, task["profile_id"], listening_task_id)
        if (plays >= LISTEN_SPEAKER_PLAYS_TARGET
                and task["status"] != "done"):
            completed = True
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    if completed:
        complete_task(listening_task_id, when)
    return {"ok": True, "listening_task_id": listening_task_id,
            "speaker_plays": plays, "speaker_target": LISTEN_SPEAKER_PLAYS_TARGET,
            "first_play": plays_changed, "listening_completed": completed}


def review_done(review_id: int, result: str, when: date):
    """复习反馈：状态推进与学习日志同一事务，避免半完成写入。

    幂等保护（不改前端契约，返回体额外带 already_graduated / duplicate）：
    - 已毕业（status=done）的复习拒绝反馈，防止 fuzzy/forgot 把状态打回 pending；
    - 同一天同一结果视为重复提交（双击、网络重试、双端并发），直接返回当前状态，
      不重复推进间隔也不重复累计次数。同日不同结果仍允许（用户纠正上一档反馈）。
    """
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        review = db.get_review(conn, review_id)
        if not review:
            raise ValueError(f"复习项不存在：{review_id}")

        # 已毕业项：拒绝再次反馈，状态/间隔/计数全部保持不变
        if review["status"] == "done":
            conn.commit()
            return {
                "ok": True, "review_id": review_id, "status": "done",
                "graduated": True, "already_graduated": True,
                "next_due": review["due_date"], "interval_days": review["interval_days"],
                "interval_index": review["interval_index"],
            }

        history = json.loads(review["history"] or "[]")
        # 同日同结果：重复提交，不推进、不计数、不写日志
        if history and history[-1].get("date") == when.isoformat() \
                and history[-1].get("result") == result:
            conn.commit()
            return {
                "ok": True, "review_id": review_id, "status": review["status"],
                "graduated": review["status"] == "done", "duplicate": True,
                "next_due": review["due_date"], "interval_days": review["interval_days"],
                "interval_index": review["interval_index"],
            }

        history.append({"date": when.isoformat(), "result": result})
        # A2：明细只保留最近 8 条；累计次数独立成列，供统计使用
        history = history[-REVIEW_HISTORY_KEEP:]
        bucket = result if result in ("remember", "fuzzy") else "forgot"
        counts = {
            "remember": int(review.get("remember_cnt") or 0),
            "fuzzy": int(review.get("fuzzy_cnt") or 0),
            "forgot": int(review.get("forgot_cnt") or 0),
        }
        counts[bucket] += 1

        idx = review["interval_index"]
        status = "pending"
        if result == "remember":
            recent = [h.get("result") for h in history[-2:]]
            consecutive_remember = len(recent) == 2 and all(x == "remember" for x in recent)
            if (idx >= 5 and consecutive_remember) or idx >= len(INTERVALS) - 1:
                # A4：30 天档（idx=5）起连续两次「记得」即毕业；最高档兜底。
                # 修复前无论结果都写回 pending，reviews_done 恒为 0。
                status = "done"
                interval = INTERVALS[idx]
            else:
                idx += 1
                interval = INTERVALS[idx]
        elif result == "fuzzy":
            # 模糊：回退一档，档位与间隔同步，避免「30→15 再记得直接跳 60」。
            # 规格 F3-04 只说「间隔减半」，未定义档位；这里以回退一档近似减半，
            # 保证 interval_days 恒等于 INTERVALS[interval_index]。
            idx = max(0, idx - 1)
            interval = INTERVALS[idx]
        else:  # forget
            idx = 0
            interval = 1

        due = when + timedelta(days=interval)
        db.update_review(
            conn, review_id, due.isoformat(), interval, idx, history, status,
            counts=(counts["remember"], counts["fuzzy"], counts["forgot"]),
            commit=False,
        )
        db.insert_log(conn, review["profile_id"], when.isoformat(), None, review_id,
                      "review", result, "", commit=False)
        # 词级复习：带 word_key 的复习项反馈时同步累计逐词复习计数。
        # 任务级复习 word_key 为空，不受影响。
        word_key = (review.get("word_key") or "").strip()
        if word_key:
            conn.execute(
                "UPDATE word_mastery SET review_count=review_count+1, last_review_at=?, "
                "next_due_at=?, updated_at=datetime('now') "
                "WHERE profile_id=? AND word_key=?",
                (when.isoformat(), None if status == "done" else due.isoformat(),
                 review["profile_id"], word_key),
            )
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()
    return {
        "ok": True, "review_id": review_id, "next_due": due.isoformat(),
        "interval_days": interval, "interval_index": idx, "status": status,
        "graduated": status == "done",
    }


def _cascade_dependents(conn, task_id: int, new_date: str, task_key: str, profile_id: str):
    """P5：任务被顺延后，其后继（depends_on 含它的任务）日期不得早于它。

    在同一事务内联动，保证依赖链顺序。只调整日期早于新日期的后继。
    """
    rows = conn.execute(
        "SELECT id, task_date, depends_on FROM tasks WHERE profile_id=? AND status IN ('pending','in_progress')",
        (profile_id,),
    ).fetchall()
    for r in rows:
        try:
            deps = json.loads(r["depends_on"] or "[]")
        except (ValueError, TypeError):
            continue
        if task_key in deps and r["task_date"] and r["task_date"] < new_date:
            db.update_task_date(conn, r["id"], new_date, commit=False)
            db.insert_adjustment(conn, profile_id, r["id"], None,
                                 "依赖任务顺延联动", "L2", r["task_date"], new_date, commit=False)


def _deps_not_before(conn, task, target: date) -> date:
    """P5：顺延目标不得早于任何依赖任务的日期（依赖链顺序保持）。"""
    try:
        deps = json.loads(task.get("depends_on") or "[]")
    except (ValueError, TypeError):
        return target
    if not deps:
        return target
    rows = conn.execute(
        f"SELECT task_date FROM tasks WHERE profile_id=? AND task_key IN "
        f"({','.join('?' for _ in deps)})",
        [task["profile_id"], *deps],
    ).fetchall()
    dates = [date.fromisoformat(r["task_date"]) for r in rows if r["task_date"]]
    return max([target] + dates)


def defer_task(task_id: int, from_date: date, conn=None):
    """顺延任务。传入 conn 时由调用方管事务（recalculate 整体事务）；
    未传时自建连接并开事务，保证「改期 + 调整记录 + L3 改课表末日」原子。
    """
    own = conn is None
    conn = conn or db.connect()
    try:
        if own:
            conn.execute("BEGIN IMMEDIATE")
        task = db.get_task(conn, task_id)
        if not task:
            raise ValueError(f"任务不存在：{task_id}")

        plan = db.get_plan(conn, task["plan_id"], task["version"], task["profile_id"])
        rest = _rest_set(plan)
        duration = task["duration_min"]
        new_cap = int(plan["daily_budget_min"] * 0.7)

        for i in range(1, 8):
            target = from_date + timedelta(days=i)
            if target.isoformat() in rest:
                continue
            target = _deps_not_before(conn, task, target)
            load = sum(t["duration_min"] for t in db.get_tasks(
                conn, task["profile_id"], target.isoformat(), ("pending", "in_progress"),
                plan_id=task["plan_id"], version=task["version"],
            ))
            if load + duration <= new_cap:
                db.update_task_date(conn, task_id, target.isoformat(), commit=False)
                db.insert_adjustment(conn, task["profile_id"], task_id, None,
                                     "L1 容量顺延", "L1", from_date.isoformat(), target.isoformat(),
                                     commit=False)
                _cascade_dependents(conn, task_id, target.isoformat(),
                                    task["task_key"], task["profile_id"])
                if own:
                    conn.commit()
                return target.isoformat()

        buffer_days = plan["buffer_days"] or 0
        max_budget = plan["max_budget_min"] or plan["daily_budget_min"]
        l2_cap = int(max_budget * 0.7)
        for i in range(1, buffer_days + 1):
            target = from_date + timedelta(days=7 + i)
            if target.isoformat() in rest:
                continue
            target = _deps_not_before(conn, task, target)
            load = sum(t["duration_min"] for t in db.get_tasks(
                conn, task["profile_id"], target.isoformat(), ("pending", "in_progress"),
                plan_id=task["plan_id"], version=task["version"],
            ))
            if load + duration <= l2_cap:
                db.update_task_date(conn, task_id, target.isoformat(), commit=False)
                db.insert_adjustment(conn, task["profile_id"], task_id, None,
                                     "L2 机动日/弹性容量", "L2", from_date.isoformat(), target.isoformat(),
                                     commit=False)
                _cascade_dependents(conn, task_id, target.isoformat(),
                                    task["task_key"], task["profile_id"])
                if own:
                    conn.commit()
                return target.isoformat()

        # P5：L3 从计划末日 +1 起按天找有容量的日子，不再无条件每天推一个任务。
        # 3 个 9 分钟任务（日容量 28）应落在同一天，而不是拉长 3 天计划。
        target = date.fromisoformat(plan["end_date"]) + timedelta(days=1)
        for _ in range(365):  # 防御性上限，避免死循环
            while target.isoformat() in rest:
                target += timedelta(days=1)
            target = _deps_not_before(conn, task, target)
            load = sum(t["duration_min"] for t in db.get_tasks(
                conn, task["profile_id"], target.isoformat(), ("pending", "in_progress"),
                plan_id=task["plan_id"], version=task["version"],
            ))
            if load + duration <= max_budget:
                break
            target += timedelta(days=1)
        db.update_task_date(conn, task_id, target.isoformat(), commit=False)
        # P5：不修改课表末日——L3 任务排在计划之外；若改末日，下一次 defer 会从
        # 上次落点再 +1，导致 3 个可同日的任务被拉到 3 天。保持末日不变即可按容量复用同一天。
        db.insert_adjustment(conn, task["profile_id"], task_id, None,
                             "L3 自动延期（按容量填充）", "L3",
                             from_date.isoformat(), target.isoformat(), commit=False)
        _cascade_dependents(conn, task_id, target.isoformat(),
                            task["task_key"], task["profile_id"])
        if own:
            conn.commit()
        return target.isoformat()
    except Exception:
        if own:
            conn.rollback()
        raise
    finally:
        if own:
            conn.close()


def defer_review(review_id: int, from_date: date, conn=None):
    """顺延复习一天。conn 可选：main.py 单条顺延不传（自建事务）；
    recalculate 整体重算时传入连接（由调用方统一提交）。
    """
    own = conn is None
    conn = conn or db.connect()
    try:
        if own:
            conn.execute("BEGIN IMMEDIATE")
        review = db.get_review(conn, review_id)
        if not review:
            if own:
                conn.rollback()
            return None
        target = from_date + timedelta(days=1)
        db.update_review(
            conn, review_id, target.isoformat(), review["interval_days"],
            review["interval_index"], json.loads(review["history"] or "[]"), "pending",
            commit=False,
        )
        db.insert_adjustment(conn, review["profile_id"], None, review_id,
                             "复习超出独立复习池，顺延次日", "L1",
                             from_date.isoformat(), target.isoformat(), commit=False)
        if own:
            conn.commit()
        return target.isoformat()
    except Exception:
        if own:
            conn.rollback()
        raise
    finally:
        if own:
            conn.close()


def _merge_same_source(reviews, when: date):
    """把同源任务、到期日相距不超过 3 天的 pending 复习合并为一条展示项。

    返回 [(主复习行, [被合并的复习行...]), ...]，顺序保持输入顺序
    （db.get_reviews 已是 due_date 升序＝逾期最久优先）。
    合并只发生在展示层：被合并的行仍留在库里、仍可单独完成/复习，
    只是今日列表不重复展示，也不重复占用复习池。
    """
    groups = {}
    for r in reviews:
        # 词级复习按 (源任务, 词键) 分组：同一天同一个词包派生的 3 个词
        # 各自独立展示，不能像任务级复习那样被合并掉。
        groups.setdefault((r["source_task_id"], (r.get("word_key") or "")), []).append(r)
    merged = set()
    result = []
    for r in reviews:  # 依赖输入已按 due_date 升序
        if r["id"] in merged:
            continue
        bucket = groups[(r["source_task_id"], (r.get("word_key") or ""))]
        base = date.fromisoformat(r["due_date"])
        absorbed = []
        for other in bucket:
            if other["id"] == r["id"] or other["id"] in merged:
                continue
            # 只向后合并：到期日差值 <= 3 天；未来太远的仍可单独排期
            delta = (date.fromisoformat(other["due_date"]) - base).days
            if 0 <= delta <= REVIEW_MERGE_WINDOW_DAYS:
                absorbed.append(other)
                merged.add(other["id"])
        result.append((r, absorbed))
    return result


def _task_item(t, p, reason, conn=None):
    progress = None
    if p and p.get("duration_sec"):
        progress = {
            "position_sec": round(p["position_sec"], 1),
            "duration_sec": round(p["duration_sec"], 1),
            "effective_sec": round(p["effective_sec"], 1),
            "percent": round(min(1.0, p["effective_sec"] / p["duration_sec"]), 3),
        }
    # v8：已绑定视频的听力任务不可在端上播放，带完成条件状态给卡片展示。
    playable = True
    listen_state = None
    if t["kind"] == "audio" and conn is not None:
        listen_state = db.listening_status(conn, t)
        playable = listen_state.get("mode") != "video_or_speaker"
    return {
        "type": "task", "id": t["id"], "title": t["title"],
        "kind": t["kind"], "duration_min": t["duration_min"],
        "resource_ref": t["resource_ref"],
        "meta": json.loads(t["meta"] or "{}"),
        "status": t["status"],
        "progress": progress,
        "reason": reason,
        "playable": playable,
        "listen_status": listen_state,
    }


def _task_mastery_skip(conn, profile_id, task):
    """判断新学任务是否可以按「词包全已会」跳过媒体播放。

    规则（纯词级、动态计算，不改库、不动课表日期）：
      - 只看 meta.words（新学词包）；带 review_words 的复习任务不参与；
      - 词包必须非空，且其中每个词的 word_mastery.status 都是 known；
      - 满足则返回 True。撤销某个已会后词状态变回 learning，下次计算自动恢复。
    媒体不可分割：混编词包里只要还有未会词就返回 False，任务照播，
    只是不派生已会词的复习（由 _seed_word_reviews 负责）。
    """
    try:
        meta = json.loads(task.get("meta") or "{}")
    except (ValueError, TypeError):
        meta = {}
    if not isinstance(meta, dict):
        return False
    tokens = list(meta.get("words") or [])
    if not tokens:
        return False
    seen = set()
    for token in tokens:
        word, _tier = parse_word_token(token)
        key = _word_key(word)
        if not key or key in seen:
            continue
        seen.add(key)
        row = db.get_word_mastery(conn, profile_id, key)
        if not row or row["status"] != "known":
            return False
    return bool(seen)


def _review_source(conn, profile_id, r):
    """复习项展示信息：词级复习显示单词本身，任务级复习显示源任务标题。"""
    key = (r.get("word_key") or "").strip()
    if key:
        row = db.get_word_mastery(conn, profile_id, key)
        word = (row or {}).get("word") or key
        return f"复习单词 · {word}", "word", "", False
    src = db.get_task(conn, r["source_task_id"]) or {}
    demo = False
    try:
        demo = bool(json.loads(src.get("meta") or "{}").get("demo"))
    except (ValueError, TypeError):
        pass
    return (src.get("title") or f"任务 #{r['source_task_id']}",
            src.get("kind") or "audio", src.get("resource_ref") or "", demo)


def build_today(profile_id: str, when: date):
    """只读：计算今日计划，绝不写库。

    修复：原实现在这里直接调 defer_task/defer_review 写库，而
    GET /api/plan/today 与晨间播报都会调用本函数——家长只看一眼今日页，
    任务和复习就可能被改期。现在超预算项只是不进 items，
    真正的顺延交给显式的 POST /api/plan/recalculate。
    """
    conn = db.connect()
    plan = db.get_active_plan(conn, profile_id)
    if not plan:
        conn.close()
        return {"profile_id": profile_id, "date": when.isoformat(), "items": [],
                "error": "尚未导入课表"}

    rest = _rest_set(plan)
    if when.isoformat() in rest:
        conn.close()
        return {"profile_id": profile_id, "date": when.isoformat(), "items": [],
                "reason": "休息日不排任务"}

    budget = plan["daily_budget_min"]
    review_cap = get_review_pool_min(conn)
    new_cap = int(budget * 0.7)
    items = []
    done_today = []  # 当天已完成的内容：保留展示，不占预算，次日随新任务替换
    today_str = when.isoformat()

    # A3：get_reviews 按 due_date 升序＝逾期最久优先；同源 3 天内多条合并展示。
    reviews = db.get_reviews(conn, profile_id, statuses=("pending",))
    review_load = 0
    for r, absorbed in _merge_same_source(reviews, when):
        merged_ids = [x["id"] for x in absorbed]
        merge_note = f"（同源合并 {len(merged_ids)} 条）" if merged_ids else ""
        # 当天已复习过的项：保留在今日列表，不计预算、不再顺延
        try:
            hist = json.loads(r["history"] or "[]")
        except (ValueError, TypeError):
            hist = []
        if hist and hist[-1].get("date") == today_str:
            src_title, src_kind, src_ref, src_demo = _review_source(conn, profile_id, r)
            done_today.append({
                "type": "review", "id": r["id"],
                "title": src_title,
                "kind": src_kind,
                "duration_min": r["duration_min"], "due_date": r["due_date"],
                "interval_index": r["interval_index"],
                "interval_days": r["interval_days"],
                "source_task_id": r["source_task_id"],
                "word_key": r.get("word_key") or "",
                "resource_ref": src_ref,
                "demo": src_demo,
                "status": "done",
                "merged_review_ids": merged_ids,
                "reason": "今天已复习，保留展示到次日" + merge_note,
            })
            continue
        if r["due_date"] > today_str:
            continue  # 未来日期的复习今天不排
        dur = r["duration_min"]
        if review_load + dur <= review_cap:
            src_title, src_kind, src_ref, src_demo = _review_source(conn, profile_id, r)
            items.append({
                "type": "review", "id": r["id"],
                "title": src_title,
                "kind": src_kind,
                "duration_min": dur, "due_date": r["due_date"],
                "interval_index": r["interval_index"],
                "interval_days": r["interval_days"],
                "source_task_id": r["source_task_id"],
                "word_key": r.get("word_key") or "",
                "resource_ref": src_ref,
                "demo": src_demo,
                "status": r["status"],
                "merged_review_ids": merged_ids,
                "reason": "复习优先，占用独立复习池" + merge_note,
            })
            review_load += dur
        # 超预算的复习不再在这里写库顺延，只读跳过；由 recalculate 统一处理

    tasks = db.get_tasks(conn, profile_id, when.isoformat(),
                         ("pending", "in_progress", "done"),
                         plan_id=plan["plan_id"], version=plan["version"])
    prog_map = db.latest_progress_map(conn, [t["id"] for t in tasks])
    task_load = 0
    seen_task_ids = set()
    mastery_skipped = []
    for t in tasks:
        seen_task_ids.add(t["id"])
        if t["status"] == "done":
            # 当天学完的任务：不消失，保留到次日新任务替换
            done_today.append(_task_item(t, prog_map.get(t["id"]), "今天已学完，保留展示到次日", conn))
            continue
        # 词包全已会：媒体任务整体跳过，不进今日列表、不占预算。
        # 纯动态判断，不改任务状态、不动课表日期；撤销已会后下次计算自动恢复。
        if _task_mastery_skip(conn, profile_id, t):
            mastery_skipped.append(t["id"])
            continue
        if task_load + t["duration_min"] <= new_cap:
            items.append(_task_item(t, prog_map.get(t["id"]), "课表新学任务，占用 70% 预算", conn))
            task_load += t["duration_min"]
        # 超预算的任务同样只读跳过，不改期

    # 之前几天到期、今天才学完的任务（如顺延后完成）也保留在今天展示
    # P9：只取当天日志，不拉全量
    for lg in db.get_logs(conn, profile_id, date_str=today_str):
        tid = lg.get("task_id")
        if (lg.get("action") != "complete" or not tid
                or lg.get("date") != today_str or tid in seen_task_ids):
            continue
        t = db.get_task(conn, tid)
        if not t or t["status"] != "done":
            continue
        seen_task_ids.add(tid)
        extra_prog = db.latest_progress_map(conn, [tid])
        done_today.append(_task_item(t, extra_prog.get(tid), "今天已学完，保留展示到次日", conn))

    # 当天已完成的内容排在列表末尾，保留展示（次日新任务出来后自然被替换）
    items.extend(done_today)

    conn.close()
    return {
        "profile_id": profile_id,
        "date": when.isoformat(),
        "plan_id": plan["plan_id"],
        "version": plan["version"],
        "budget": {
            "total_min": budget, "review_cap_min": review_cap, "new_cap_min": new_cap,
            "review_used_min": review_load, "new_used_min": task_load,
            "review_pool_min": review_cap, "review_cap_source": REVIEW_CAP_SOURCE,
        },
        "items": items,
        "mastery_skipped": mastery_skipped,
    }


def recalculate(profile_id: str, when: date):
    """显式重排逾期与超量任务：所有顺延在同一事务内，失败整体回滚。

    P1：原实现只处理当天任务且无条件顺延，导致
    ① 漏学任务（task_date < 今天）永远不显示也不顺延，永久丢失；
    ② 容量内的当天任务被误全部推走。
    新逻辑：
    第一步 - 逾期未完成任务，逐条从「昨天」起找容量（defer_task 从 when-1 起算，
            使 when 当天成为第一个候选日）；
    第二步 - 当天任务按累计时长判断，未超 new_cap 的保持不动，仅超出部分顺延；
    第三步 - 复习沿用独立复习池逻辑（不变）。
    """
    conn = db.connect()
    try:
        conn.execute("BEGIN IMMEDIATE")
        plan = db.get_active_plan(conn, profile_id)
        if not plan:
            conn.rollback()
            return {"date": when.isoformat(), "deferred": [], "adjustment_count": 0, "error": "尚未导入课表"}
        new_cap = int(plan["daily_budget_min"] * 0.7)
        deferred = []

        # 第一步：逾期任务（P1）。从 when-1 起算，让 today 成为第一个可落点。
        overdue = db.get_overdue_tasks(conn, profile_id, when.isoformat(),
                                       plan_id=plan["plan_id"], version=plan["version"])
        for t in overdue:
            new_date = defer_task(t["id"], when - timedelta(days=1), conn)
            deferred.append({"task_id": t["id"], "new_date": new_date, "reason": "overdue"})

        # 第二步：当天任务仅在累计超容量时顺延超出的部分（P1）。
        # 逾期任务落回今天后也计入当天负载，避免再次超量。
        today_tasks = db.get_tasks(conn, profile_id, when.isoformat(), ("pending", "in_progress"),
                                   plan_id=plan["plan_id"], version=plan["version"])
        task_load = 0
        for t in today_tasks:
            if task_load + t["duration_min"] <= new_cap:
                task_load += t["duration_min"]
                continue
            new_date = defer_task(t["id"], when, conn)
            deferred.append({"task_id": t["id"], "new_date": new_date, "reason": "over_capacity"})

        # 复习顺延也从只读的 build_today 迁到这里：
        # 当天到期、超出独立复习池的 pending 复习，显式重算时才改期到次日。
        review_cap = get_review_pool_min(conn)
        due_reviews = [
            r for r in db.get_reviews(conn, profile_id, due_before=when.isoformat(), statuses=("pending",))
            if (not (r.get("history") and json.loads(r["history"] or "[]")[-1].get("date") == when.isoformat()))
        ]
        review_load = 0
        # A3：合并后的被吸收项也标记为已处理，避免同一素材的重复复习各写一次顺延
        handled = set()
        for r, absorbed in _merge_same_source(due_reviews, when):
            handled.add(r["id"])
            handled.update(x["id"] for x in absorbed)
            if review_load + r["duration_min"] <= review_cap:
                review_load += r["duration_min"]
            else:
                new_date = defer_review(r["id"], when, conn)
                deferred.append({"review_id": r["id"], "new_date": new_date,
                                 "merged_review_ids": [x["id"] for x in absorbed]})
        # 被合并项不单独顺延：它们跟随主项；这里只确保循环外不会漏处理
        for r in due_reviews:
            if r["id"] not in handled:
                handled.add(r["id"])
                if review_load + r["duration_min"] <= review_cap:
                    review_load += r["duration_min"]
                else:
                    new_date = defer_review(r["id"], when, conn)
                    deferred.append({"review_id": r["id"], "new_date": new_date})

        adjustments = db.get_adjustments(conn, profile_id)
        conn.commit()
        return {"date": when.isoformat(), "deferred": deferred, "adjustment_count": len(adjustments)}
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def calendar(profile_id: str, start: date, end: date):
    conn = db.connect()
    plan = db.get_active_plan(conn, profile_id)
    result = {}
    tasks = db.get_tasks(conn, profile_id, plan_id=plan["plan_id"], version=plan["version"]) if plan else []
    for t in tasks:
        if start.isoformat() <= t["task_date"] <= end.isoformat():
            result.setdefault(t["task_date"], []).append({
                "type": "task", "id": t["id"], "title": t["title"],
                "kind": t["kind"],
                "status": t["status"], "duration_min": t["duration_min"],
            })
    for r in db.get_reviews(conn, profile_id):
        if start.isoformat() <= r["due_date"] <= end.isoformat():
            # 复习项要能直接打开源任务的内容：带上 kind 与 source_task_id
            src = db.get_task(conn, r["source_task_id"]) if r.get("source_task_id") else None
            result.setdefault(r["due_date"], []).append({
                "type": "review", "id": r["id"],
                "title": (src["title"] if src and src.get("title") else f"复习任务 #{r['source_task_id']}"),
                "kind": (src["kind"] if src else "video"),
                "source_task_id": r["source_task_id"] or 0,
                "status": r["status"], "duration_min": r["duration_min"],
            })
    conn.close()
    return {"profile_id": profile_id, "start": start.isoformat(), "end": end.isoformat(), "days": result}


def progress(profile_id: str, media_id: str):
    conn = db.connect()
    tasks = [t for t in db.get_tasks(conn, profile_id) if media_id in (t["resource_ref"] or "")]
    logs = [l for l in db.get_logs(conn, profile_id) if media_id in (l["note"] or "")]
    conn.close()
    done = any(t["status"] == "done" for t in tasks)
    return {"profile_id": profile_id, "media_id": media_id,
            "completed": done, "task_count": len(tasks), "logs": logs}
