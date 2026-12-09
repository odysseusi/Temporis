package com.temporis.tv.data

/* 与冻结契约 contracts/openapi.json 一一对应；全部字段带默认值，容忍后端增删字段。 */

@kotlinx.serialization.Serializable
data class BackendHealth(
    val ok: Boolean = false,
    val service: String = "",
    val version: String = "",
)

@kotlinx.serialization.Serializable
data class Budget(
    val total_min: Int = 0,
    val review_cap_min: Int = 0,
    val new_cap_min: Int = 0,
    val review_used_min: Int = 0,
    val new_used_min: Int = 0,
)

@kotlinx.serialization.Serializable
data class TaskProgress(
    val percent: Double = 0.0,
    val position_sec: Double = 0.0,
    val effective_sec: Double = 0.0,
)

/** v8：听力任务的完成条件状态——看两遍视频 / 小爱播一遍。 */
@kotlinx.serialization.Serializable
data class ListenStatus(
    val mode: String = "play", // video_or_speaker | play
    val video_task_id: Int = 0,
    val video_views: Int = 0,
    val video_target: Int = 0,
    val speaker_plays: Int = 0,
    val speaker_target: Int = 0,
)

@kotlinx.serialization.Serializable
data class TodayItem(
    val id: Int = 0,
    val type: String = "task", // task | review
    val kind: String = "video", // video | audio | document
    val title: String = "",
    val duration_min: Int = 0,
    val status: String = "pending", // pending | done
    val reason: String = "",
    val interval_index: Int = 0,
    val review_id: Int = 0,
    val source_task_id: Int = 0,  // 复习项的源任务 id：封面/详情/内容都要用它
    val resource_ref: String = "",  // 任务资源路径：绘本封面走 /api/books/cover?path=
    val progress: TaskProgress? = null,
    val playable: Boolean = true,  // v8：已绑定视频的听力任务不可在端上播放
    val listen_status: ListenStatus? = null,
)

@kotlinx.serialization.Serializable
data class TodayResponse(
    val profile_id: String = "",
    val date: String = "",
    val plan_id: String = "",
    val version: Int = 0,
    val budget: Budget = Budget(),
    val items: List<TodayItem> = emptyList(),
    val error: String = "",
)

/** 词级掌握：单个词在当天词包里的状态，与任务粒度解耦。 */
@kotlinx.serialization.Serializable
data class WordItem(
    val word: String = "",
    val word_key: String = "",
    val tier: String = "",
    val group: String = "learn", // learn | review
    val status: String = "learning", // learning | known
    val known_at: String? = null,
    val review_count: Int = 0,
    val next_due_at: String? = null,
    val source_task_id: Int = 0,
)

@kotlinx.serialization.Serializable
data class WordsResponse(
    val profile_id: String = "",
    val date: String = "",
    val items: List<WordItem> = emptyList(),
    val known_count: Int = 0,
    val learning_count: Int = 0,
)

@kotlinx.serialization.Serializable
data class WordKnownBody(
    val profile_id: String = "",
    val word: String = "",
    val tier: String = "",
    val date: String = "",
    val source_task_id: Int = 0,
    val note: String = "",
)

@kotlinx.serialization.Serializable
data class WordUnmarkBody(
    val profile_id: String = "",
    val word: String = "",
)

@kotlinx.serialization.Serializable
data class TaskDetail(
    val id: Int = 0,
    val title: String = "",
    val kind: String = "video",
    val status: String = "",
    val duration_min: Int = 0,
    val resource_ref: String = "",
    val stream_url: String? = null,
    val document_url: String? = null,
    val document_path: String? = null,
    val playable: Boolean = true,  // v8：绑定视频的听力任务不可播放
    val listen_status: ListenStatus? = null,
)

@kotlinx.serialization.Serializable
data class ProgressItem(
    val position_sec: Double = 0.0,
    val effective_sec: Double = 0.0,
    val duration_sec: Double = 0.0,
)

@kotlinx.serialization.Serializable
data class ProgressResp(val items: List<ProgressItem> = emptyList())

@kotlinx.serialization.Serializable
data class PlaybackProgressBody(
    val profile_id: String,
    val task_id: Int,
    val date: String,
    val position_sec: Double,
    val duration_sec: Double,
    val effective_sec: Double,
    val playback_rate: Double = 1.0,
    val event: String = "progress",
    val mastery: String? = null,
)

@kotlinx.serialization.Serializable
data class DocumentProgressBody(
    val profile_id: String,
    val task_id: Int,
    val date: String,
    val page: Int,
    val total_pages: Int,
    val page_ms: Map<String, Int>,
    val event: String = "progress",
)

@kotlinx.serialization.Serializable
data class StudyLogBody(
    val profile_id: String,
    val date: String,
    val task_id: Int? = null,
    val review_id: Int? = null,
    val action: String, // complete | partial | skip | review
    val result: String? = null, // remember | fuzzy | forgot
    val mastery: String? = null, // hard | normal | easy
    val note: String = "",
)

@kotlinx.serialization.Serializable
data class BasicResp(
    val ok: Boolean? = null,
    val completed: Boolean = false,
    val detail: String = "",
    val error: String = "",
)

/* ---------------- 书架（M2 绘本 Tab） ---------------- */

@kotlinx.serialization.Serializable
data class SampleBook(val path: String = "", val name: String = "")

@kotlinx.serialization.Serializable
data class FolderItem(
    val name: String = "",
    val prefix: String = "",
    val count: Int = 0,      // 递归 PDF 数
    val subdirs: Int = 0,    // 子文件夹数
    val custom: Boolean = false, // 是否设置了自定义封面
    val sample: SampleBook? = null, // 代表书（封面来源）
)

@kotlinx.serialization.Serializable
data class FoldersResponse(
    val items: List<FolderItem> = emptyList(),
    val matched: Int = 0,
)

@kotlinx.serialization.Serializable
data class BookItem(
    val path: String = "",
    val rel: String = "",
    val name: String = "",
    val size: Long = 0,
    val mtime: Long = 0,
    // 服务端按当前档案返回的真实阅读进度：0 未开始 / 1 读到一半 / 2 已读完
    val progress: Int = 0,
    val progress_page: Int = 0,
    val progress_pages: Int = 0,
    val progress_percent: Int = 0,
)

@kotlinx.serialization.Serializable
data class BooksResponse(
    val items: List<BookItem> = emptyList(),
    val matched: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

/* ---------------- 课外视频（video 目录） ---------------- */

/** 层级浏览项：folder=子文件夹（prefix 可继续下钻），video=直属视频文件。 */
@kotlinx.serialization.Serializable
data class VideoBrowseItem(
    val kind: String = "folder",
    val name: String = "",
    val display: String = "",
    val prefix: String = "",
    val path: String = "",
    val size: Long = 0,
    val mtime: Double = 0.0,
    val count: Int = 0,
    val sample: String = "",
)

@kotlinx.serialization.Serializable
data class VideoBrowseResponse(
    val items: List<VideoBrowseItem> = emptyList(),
    val matched: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
    val prefix: String = "",
    val parent: String = "",
)

@kotlinx.serialization.Serializable
data class VideoFolderItem(
    val name: String = "",
    val display: String = "",
    val prefix: String = "",
    val count: Int = 0,
    val sample: String = "",
)

@kotlinx.serialization.Serializable
data class VideoFoldersResponse(
    val items: List<VideoFolderItem> = emptyList(),
    val matched: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

@kotlinx.serialization.Serializable
data class VideoFileItem(
    val path: String = "",
    val name: String = "",
    val size: Long = 0,
    val mtime: Double = 0.0,
)

@kotlinx.serialization.Serializable
data class VideoFilesResponse(
    val items: List<VideoFileItem> = emptyList(),
    val matched: Int = 0,
    val limit: Int = 0,
    val offset: Int = 0,
)

/** 阅读续读进度（/api/study/progress/document/task/{id}） */
@kotlinx.serialization.Serializable
data class DocProgressResp(
    val task_id: Int = 0,
    val page: Int = 1,
    val total_pages: Int = 0,
    val page_ms: Map<String, Int> = emptyMap(),
)

/** 复习三选一 / 顺延的返回（study/log 与 plan/slot 两种响应合并字段） */
@kotlinx.serialization.Serializable
data class ReviewLogResp(
    val ok: Boolean? = null,
    val review_id: Int = 0,
    val next_due: String = "",   // 三选一后的下次复习日期
    val interval_days: Int = 0,  // 新间隔天数
    val new_date: String = "",   // 顺延后的新日期
    val status: String = "",
)

@kotlinx.serialization.Serializable
data class SlotPatchBody(val action: String = "defer")

/* ---------------- 小爱音箱（M2 推送播放） ---------------- */

@kotlinx.serialization.Serializable
data class SpeakerItem(
    val device_id: String = "",
    val name: String = "",
    val selected: Boolean = false,
)

@kotlinx.serialization.Serializable
data class SpeakersResp(
    val devices: List<SpeakerItem> = emptyList(),
    val selected: List<String> = emptyList(),
)

@kotlinx.serialization.Serializable
data class SpeakerPlayBody(
    val volume: Int = 60,
    val device_ids: List<String>? = null,
)

@kotlinx.serialization.Serializable
data class SpeakerConfigBody(val selected: List<String> = emptyList())

@kotlinx.serialization.Serializable
data class SpeakerConfigResp(val ok: Boolean = false, val selected: List<String> = emptyList())

@kotlinx.serialization.Serializable
data class SpeakerTestBody(val device_id: String = "", val volume: Int = 25)

@kotlinx.serialization.Serializable
data class SpeakerTestResp(val ok: Boolean = false, val device_id: String = "")

@kotlinx.serialization.Serializable
data class SpeakerDeviceResult(
    val device_id: String = "",
    val ok: Boolean = false,
    val error: String = "",
)

@kotlinx.serialization.Serializable
data class SpeakerPlayResp(
    val ok: Boolean = false,
    val device_ids: List<String> = emptyList(),
    val devices: List<SpeakerDeviceResult> = emptyList(),
    val detail: String = "",
)

@kotlinx.serialization.Serializable
data class SpeakerQueueItem(
    val key: String = "",
    val title: String = "",
    val path: String = "",
    val source: String = "auto",
    val locked: Boolean = true,
    val duration_min: Int = 0,
)

@kotlinx.serialization.Serializable
data class SpeakerQueueResp(
    val profile_id: String = "",
    val date: String = "",
    val items: List<SpeakerQueueItem> = emptyList(),
    val auto_count: Int = 0,
    val manual_count: Int = 0,
)

@kotlinx.serialization.Serializable
data class SpeakerQueueAddBody(
    val profile_id: String = "default",
    val date: String = "",
    val path: String = "",
    val title: String = "",
)

@kotlinx.serialization.Serializable
data class SpeakerQueueAddResp(
    val ok: Boolean = false,
    val added: Boolean = false,
    val reason: String = "",
)

@kotlinx.serialization.Serializable
data class AudioLibItem(
    val path: String = "",
    val name: String = "",
    val size: Long = 0,
)

@kotlinx.serialization.Serializable
data class AudioLibResp(
    val items: List<AudioLibItem> = emptyList(),
    val matched: Int = 0,
)

/** 音频文件夹钻取（与绘本 FolderItem 同链路，count 为递归音频数） */
@kotlinx.serialization.Serializable
data class AudioFolderItem(
    val name: String = "",
    val prefix: String = "",
    val count: Int = 0,
    val subdirs: Int = 0,
)

@kotlinx.serialization.Serializable
data class AudioFoldersResp(
    val items: List<AudioFolderItem> = emptyList(),
    val matched: Int = 0,
)

@kotlinx.serialization.Serializable
data class SpeakerQueuePlayBody(
    val path: String = "",
    val volume: Int = 60,
    val device_ids: List<String> = emptyList(),
)

@kotlinx.serialization.Serializable
data class SpeakerStatusItem(
    val device_id: String = "",
    val name: String = "",
    val ok: Boolean = false,
    val status: kotlinx.serialization.json.JsonElement? = null,
    val error: String = "",
)

@kotlinx.serialization.Serializable
data class SpeakerStatusResp(
    val devices: List<SpeakerStatusItem> = emptyList(),
)

/* ---------------- M3：计划 / 记录 / 设置 ---------------- */

@kotlinx.serialization.Serializable
data class CalendarItem(
    val type: String = "task", // task | review
    val id: Int = 0,
    val title: String = "",
    val kind: String = "video",
    val status: String = "pending", // pending | done | skipped
    val duration_min: Int = 0,
    val source_task_id: Int = 0, // 复习项的源任务 id：点开内容时用它
)

@kotlinx.serialization.Serializable
data class CalendarResp(
    val profile_id: String = "",
    val start: String = "",
    val end: String = "",
    val days: Map<String, List<CalendarItem>> = emptyMap(),
)

@kotlinx.serialization.Serializable
data class PlanInfo(
    val profile_id: String = "",
    val plan_id: String = "",
    val version: Int = 0,
    val start_date: String = "",
    val end_date: String = "",
    val daily_budget_min: Int = 0,
    val max_budget_min: Int = 0,
    val buffer_days: Int = 0,
    // 后端无截止日期时返回 JSON null，必须可空否则整包反序列化失败
    val hard_deadline: String? = null,
    val rest_dates: List<String> = emptyList(),
    val error: String = "",
)

@kotlinx.serialization.Serializable
data class StatsSummary(
    val plans: Int = 0,
    val tasks: Int = 0,
    val tasks_done: Int = 0,
    val reviews: Int = 0,
    val reviews_done: Int = 0,
    val adjustments: Int = 0,
)

@kotlinx.serialization.Serializable
data class WeekStat(
    val planned: Int = 0,
    val done: Int = 0,
    val study_min: Int = 0,
    // 后端无任务时返回 JSON null，必须可空否则整包反序列化失败
    val completion_rate: Double? = null,
    val study_days: Int = 0,
)

@kotlinx.serialization.Serializable
data class DailyStat(
    val date: String = "",
    val weekday: String = "",
    val minutes: Int = 0,
    val planned: Int = 0,
    val done: Int = 0,
    val reviews: Int = 0,
    val is_today: Boolean = false,
    val is_rest: Boolean = false,
)

@kotlinx.serialization.Serializable
data class StreakStat(
    val current: Int = 0,
    val best: Int = 0,
)

@kotlinx.serialization.Serializable
data class RecentStat(
    val date: String = "",
    val action: String = "",
    val result: String? = null,
    val task_title: String? = null,
    val task_kind: String? = null,
    val label: String = "",
)

@kotlinx.serialization.Serializable
data class StatsReport(
    val this_week: WeekStat = WeekStat(),
    val daily: List<DailyStat> = emptyList(),
    val streak: StreakStat = StreakStat(),
    val recent: List<RecentStat> = emptyList(),
)

@kotlinx.serialization.Serializable
data class ProfileItem(
    val id: String = "",
    val name: String = "",
    val color: String = "violet",
    val avatar: String = "",
)

@kotlinx.serialization.Serializable
data class ProfilesResp(val profiles: List<ProfileItem> = emptyList())

@kotlinx.serialization.Serializable
data class AvatarsResp(
    val builtin: List<String> = emptyList(),
    val custom: List<String> = emptyList(),
)

@kotlinx.serialization.Serializable
data class AvatarSetBody(
    val avatar: String = "",
    val image: String? = null,
)

@kotlinx.serialization.Serializable
data class AvatarSetResp(
    val ok: Boolean = false,
    val avatar: String = "",
    val profile: ProfileItem = ProfileItem(),
)

@kotlinx.serialization.Serializable
data class ProfileCreateBody(val name: String = "", val color: String = "amber")

@kotlinx.serialization.Serializable
data class ProfileCreateResp(val ok: Boolean = false, val profile: ProfileItem = ProfileItem())

@kotlinx.serialization.Serializable
data class BroadcastConfigBody(
    val enabled: Boolean = false,
    val time: String = "07:30",
    val profile: String = "",
    val speaker: String = "",
    val volume: Int = 60,
)

@kotlinx.serialization.Serializable
data class BroadcastInfo(
    val enabled: Boolean = false,
    val time: String = "",
    val profile: String = "",
    val speaker: String = "",
    val volume: Int = 0,
    val last_date: String = "",
    val last_text: String = "",
    val last_error: String = "",
)

/* ---------------- 账号登录（AuthGate） ---------------- */

@kotlinx.serialization.Serializable
data class AuthUser(
    val id: Int = 0,
    val username: String = "",
    val role: String = "client",
    val profile_id: String = "",
)

@kotlinx.serialization.Serializable
data class AuthResp(val ok: Boolean = false, val user: AuthUser = AuthUser())

@kotlinx.serialization.Serializable
data class MeResp(
    val ok: Boolean = false,
    val username: String = "",
    val role: String = "client",
    val profile_id: String = "",
)

@kotlinx.serialization.Serializable
data class LoginBody(
    val username: String = "",
    val password: String = "",
    val surface: String = "client",
)

@kotlinx.serialization.Serializable
data class RegisterBody(
    val username: String = "",
    val password: String = "",
    val password2: String = "",
)
