"""中国工作日 / 节假日工具。

「从导入当天排程」模式用本模块把课表的 day 顺序映射到连续工作日：
自动跳过周六日与国家法定假日，并按国务院调休安排把补班周末算作工作日。

数据源：chinese-calendar（覆盖 2004-2027，含调休补班，随 requirements 安装）。
库缺失或年份超出数据范围时降级为「周一至周五」，保证导入流程不被阻断。
"""

from datetime import date, timedelta

try:
    from chinese_calendar import is_workday as _cc_is_workday
except ImportError:  # pragma: no cover - 仅在未装依赖的本地环境触发
    _cc_is_workday = None


def is_workday(d: date) -> bool:
    """是否排课日：按国家规定（含调休补班），失败时回退到周一至周五。"""
    if _cc_is_workday is not None:
        try:
            return bool(_cc_is_workday(d))
        except (ValueError, NotImplementedError, KeyError):
            pass
    return d.weekday() < 5


def is_rest_day(d: date) -> bool:
    return not is_workday(d)


def next_workday(d: date) -> date:
    """返回 d 当天（若工作日）或之后最近的工作日。"""
    cur = d
    while not is_workday(cur):
        cur += timedelta(days=1)
    return cur


def apply_relative_schedule(plan, import_date: date = None):
    """把课表 days 顺序重排为「从导入当天起」的连续工作日。

    规则：
    - 第一个学习日 = 导入当天起第一个工作日（当天是周末/假日则顺延）；
    - 后续每个 day 依次取下一个工作日；
    - 跳过的日期统一写入 rest_dates，供日历显示、任务顺延/前移复用；
    - start_date / end_date 用实际排程结果覆盖（原 JSON 里的日期不再生效）；
    - hard_deadline 清空：相对排程下固定截止日没有意义。

    就地修改并返回同一个 plan 对象，方便路由层直接继续走 expand_plan。
    """
    import_date = import_date or date.today()
    cursor = import_date
    skipped = set()
    first = last = None

    for day in plan.days:
        while not is_workday(cursor):
            skipped.add(cursor)
            cursor += timedelta(days=1)
        day.date = cursor
        if first is None:
            first = cursor
        last = cursor
        cursor += timedelta(days=1)

    plan.start_date = first or import_date
    plan.end_date = last or import_date
    # 相对排程由程序决定休息日；忽略 JSON 里手写的 rest_dates，避免与排程冲突。
    plan.rest_dates = sorted(skipped)
    plan.hard_deadline = None
    plan.relative_schedule = True
    return plan
