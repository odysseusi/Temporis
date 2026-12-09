import datetime
from datetime import date
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, Field, model_validator

from . import scheduler  # ReviewPoolIn 的默认值取自 scheduler.REVIEW_POOL_MIN
from . import db  # P6：profile_id 默认值统一由 db.default_profile_id() 解析


class TaskIn(BaseModel):
    id: str
    kind: Literal["video", "audio", "document"]
    title: str
    resource_ref: str = ""
    duration_min: int = Field(default=0, ge=0)
    sequence_group: Optional[str] = None
    depends_on: List[str] = Field(default_factory=list)
    meta: Dict[str, Any] = Field(default_factory=dict)


class PlanDayIn(BaseModel):
    # 相对排程模式下日期可缺省，由后端按导入当天起的工作日顺序分配。
    # Python 3.13 + Pydantic 2.x 下字段名与类型同名会被解析成 NoneType，用模块限定名规避。
    date: Optional[datetime.date] = None
    tasks: List[TaskIn] = Field(default_factory=list)
    # 晨间播报用词：导入时下放到当天每条任务的 meta，复习记录可通过 source_task_id 反查。
    theme: Optional[str] = None
    words: List[str] = Field(default_factory=list)
    review_words: List[str] = Field(default_factory=list)


class PlanIn(BaseModel):
    plan_id: str
    plan_version: int = 1
    profile_id: str = Field(default_factory=db.default_profile_id)
    # 相对排程模式下 start/end 可缺省，由后端根据实际排程结果覆盖。
    start_date: Optional[date] = None
    end_date: Optional[date] = None
    daily_budget_min: int = Field(..., gt=0)
    max_budget_min: Optional[int] = None
    buffer_days: int = Field(default=0, ge=0)
    hard_deadline: Optional[date] = None
    rest_dates: List[date] = Field(default_factory=list)
    days: List[PlanDayIn] = Field(default_factory=list)
    # True：忽略 JSON 里的固定日期，从导入当天起按工作日排程（默认，见导入页开关）。
    relative_schedule: bool = False

    @property
    def is_relative(self) -> bool:
        return self.relative_schedule or any(d.date is None for d in self.days)

    @model_validator(mode="after")
    def validate_plan(self):
        if self.is_relative:
            # 日期由 calendar_cn.apply_relative_schedule 在导入时分配，跳过区间校验。
            # 任务时长 / ID 重复仍要校验，避免写库后才发现脏数据。
            new_cap = self.daily_budget_min * 0.7
            seen_task_ids = set()
            for day in self.days:
                total = sum(t.duration_min for t in day.tasks)
                if total > self.daily_budget_min:
                    raise ValueError(f"单日任务总时长 {total} 超过日预算 {self.daily_budget_min}")
                if total > new_cap + 1e-6:
                    raise ValueError(f"新学任务 {total} 分钟超过 70% 预算 {new_cap:.1f} 分钟")
                for task in day.tasks:
                    if task.id in seen_task_ids:
                        raise ValueError(f"任务 ID 重复：{task.id}")
                    seen_task_ids.add(task.id)
            return self
        if self.start_date is None or self.end_date is None:
            raise ValueError("固定日期导入需要填写 start_date 与 end_date")
        if self.end_date < self.start_date:
            raise ValueError("end_date 不能早于 start_date")
        if self.max_budget_min is not None and self.max_budget_min < self.daily_budget_min:
            raise ValueError("max_budget_min 不能小于 daily_budget_min")

        rest = set(self.rest_dates)
        new_cap = self.daily_budget_min * 0.7
        seen_task_ids = set()
        for day in self.days:
            if day.date is None:
                raise ValueError("固定日期导入时每一天都需要 date")
            if not (self.start_date <= day.date <= self.end_date):
                raise ValueError(f"日期 {day.date} 不在计划区间内")
            if day.date in rest and day.tasks:
                raise ValueError(f"休息日 {day.date} 不应排任务")
            total = sum(t.duration_min for t in day.tasks)
            if total > self.daily_budget_min:
                raise ValueError(f"{day.date} 任务总时长 {total} 超过日预算 {self.daily_budget_min}")
            if total > new_cap + 1e-6:
                raise ValueError(f"{day.date} 新学任务 {total} 分钟超过 70% 预算 {new_cap:.1f} 分钟")
            for task in day.tasks:
                if task.id in seen_task_ids:
                    raise ValueError(f"任务 ID 重复：{task.id}")
                seen_task_ids.add(task.id)
        return self


class DocumentProgressIn(BaseModel):
    """文档/绘本阅读进度：page_ms 记录每页累计停留毫秒，>3000ms 才算有效页。"""
    profile_id: str = Field(default_factory=db.default_profile_id)
    task_id: int
    date: date
    page: int = Field(default=1, ge=1)
    total_pages: int = Field(default=0, ge=0)
    page_ms: Dict[str, int] = Field(default_factory=dict)
    event: str = "progress"


class StudyLogIn(BaseModel):
    profile_id: str = Field(default_factory=db.default_profile_id)
    date: date
    task_id: Optional[int] = None
    review_id: Optional[int] = None
    action: Literal["complete", "partial", "skip", "review"]
    result: Optional[Literal["remember", "fuzzy", "forgot"]] = None
    mastery: Optional[Literal["hard", "normal", "easy"]] = None
    note: str = ""


# ---- 从 main.py 迁入的请求模型 ----

class SlotPatch(BaseModel):
    # P2：type 显式区分 task/review，避免复习 id 与任务 id 撞号时顺延错对象。
    # 旧客户端不带 type 时按 task 处理，保持向后兼容。
    type: Literal["task", "review"] = "task"
    action: Literal["complete", "skip", "defer"]
    note: str = ""
    # Python 3.13 + Pydantic 2.x 下，字段名与类型同名会把 Optional[date] 解析成 NoneType，
    # 用模块限定名规避（否则带 date 的 skip/complete/defer 请求会被 422 拒绝）。
    date: Optional[datetime.date] = None


class WordKnownIn(BaseModel):
    """逐词「已会」：只改词级掌握状态，不动任务。"""
    profile_id: str = Field(default_factory=db.default_profile_id)
    word: str
    tier: str = ""
    date: datetime.date = Field(default_factory=date.today)
    source_task_id: int = 0
    note: str = ""


class WordUnmarkIn(BaseModel):
    profile_id: str = Field(default_factory=db.default_profile_id)
    word: str


class SpeakerPlayIn(BaseModel):
    url: str
    volume: int = Field(default=60, ge=0, le=100)
    device_ids: Optional[List[str]] = None


class PlayTaskIn(BaseModel):
    volume: int = Field(default=60, ge=0, le=100)
    device_ids: Optional[List[str]] = None


class SpeakerConfigIn(BaseModel):
    selected: List[str]


class SpeakerRenameIn(BaseModel):
    device_id: str
    name: str = ""


class SpeakerQueueAddIn(BaseModel):
    profile_id: str = Field(default_factory=db.default_profile_id)
    date: str = ""  # 用 str 避开 Pydantic 2.14 对 Optional[date] 的解析问题
    path: str
    title: str = ""


class SpeakerQueuePlayIn(BaseModel):
    path: str
    volume: int = Field(default=60, ge=0, le=100)
    device_ids: Optional[List[str]] = None


class SpeakerTestIn(BaseModel):
    device_id: str
    volume: int = Field(default=25, ge=0, le=100)


class SpeakerControlIn(BaseModel):
    device_ids: Optional[List[str]] = None


class SpeakerVolumeIn(BaseModel):
    volume: int = Field(default=40, ge=0, le=100)
    device_ids: Optional[List[str]] = None


class BroadcastConfigIn(BaseModel):
    enabled: bool
    time: str  # "HH:MM"
    profile: str = "p-kids"
    speaker: str = ""
    volume: int = Field(default=40, ge=0, le=100)
    # 不传表示保持原模板（TV 端保存配置时不覆盖后台自定义模板）
    template: Optional[str] = None


class BroadcastPreviewIn(BaseModel):
    speaker: Optional[str] = None
    volume: Optional[int] = None
    profile: Optional[str] = None


class PlaybackProgressIn(BaseModel):
    profile_id: str = Field(default_factory=db.default_profile_id)
    task_id: int
    date: date
    position_sec: float = Field(default=0, ge=0)
    duration_sec: float = Field(default=0, ge=0)
    effective_sec: float = Field(default=0, ge=0)
    playback_rate: float = Field(default=1.0, ge=0.25, le=4.0)
    event: str = "progress"
    mastery: Optional[Literal["hard", "normal", "easy"]] = None


class ReviewPoolIn(BaseModel):
    review_pool_min: int = scheduler.REVIEW_POOL_MIN


class PlanLockIn(BaseModel):
    """按档案锁定 / 解锁课表与复习计划。"""
    profile_id: str
    locked: bool


class PlanFormatIn(BaseModel):
    """格式化课表：需显式确认，且档案未锁定。"""
    profile_id: str
    confirm: bool = False


class MediaPathsIn(BaseModel):
    media_root: Optional[str] = None
    learn_video: Optional[str] = None
    learn_audio: Optional[str] = None
    learn_book: Optional[str] = None
    extra_video: Optional[str] = None


class ProfileIn(BaseModel):
    name: str
    color: str = "violet"


class AvatarSetIn(BaseModel):
    """二选一：avatar=内置/已有 key；image=dataURL（用户自定义上传）。"""
    avatar: str = ""
    image: Optional[str] = None


class FolderCoverIn(BaseModel):
    prefix: str
    image: Optional[str] = None  # data:image/...;base64,...
    remove: bool = False

