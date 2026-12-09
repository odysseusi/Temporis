package com.temporis.tv.data

import java.net.URLEncoder
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 轻量 API 客户端：OkHttp + kotlinx-serialization 手写封装，不生成全套 client。 */
object Api {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    val http = OkHttpClient.Builder()
        // 登录会话：持久化 Cookie，重启 App 后仍保持登录；换服务器地址自动失效。
        .cookieJar(Prefs.SessionCookieJar)
        // 连接超时 5s：后端关机/地址错时快速失败，避免每个标签页转 30s；
        // 读取超时保持 90s，绘本封面/页图首次生成较慢。
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
    val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    fun url(path: String): String {
        if (path.startsWith("http")) return path
        return Prefs.serverUrl.trimEnd('/') + path
    }

    fun todayPath(): String =
        "/api/plan/today?profile_id=" + enc(Prefs.profileId)

    fun thumbUrl(taskId: Int): String = url("/api/thumb/$taskId")

    fun documentCoverUrl(path: String, w: Int): String =
        url("/api/books/cover?path=" + enc(path) + "&w=$w")

    fun prefixCoverUrl(prefix: String, w: Int): String =
        url("/api/books/cover?prefix=" + enc(prefix) + "&w=$w")

    fun folderImageUrl(prefix: String): String =
        url("/api/books/folder-image?prefix=" + enc(prefix))

    fun pageUrl(path: String, n: Int, w: Int): String =
        url("/api/books/page?path=" + enc(path) + "&n=$n&w=$w")

    private fun enc(v: String): String =
        URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    /** 后台健康检查；TV 侧栏读取后台版本号。 */
    suspend fun backendHealth(): BackendHealth = get("/api/admin/health")

    /* ---------------- 账号登录 ---------------- */

    /** 启动门禁：401 表示未登录，角色必须是 client（管理员不能进客户端）。 */
    suspend fun me(): MeResp = get("/api/auth/me")

    suspend fun login(username: String, password: String): AuthResp =
        post("/api/auth/login", LoginBody(username, password, "client"))

    /** 注册即用：账号 / 密码 / 重新输入密码，无需管理员审核。 */
    suspend fun register(username: String, password: String, password2: String): AuthResp =
        post("/api/auth/register", RegisterBody(username, password, password2))

    suspend fun logout(): BasicResp = post("/api/auth/logout", emptyMap<String, String>())

    suspend fun today(): TodayResponse =
        get(todayPath())

    /* ---------------- 词级掌握（逐词已会，不动任务） ---------------- */

    fun wordsPath(date: String = todayLocal()): String =
        "/api/words?profile_id=" + enc(Prefs.profileId) + "&date=" + enc(date)

    suspend fun words(date: String = todayLocal()): WordsResponse =
        get(wordsPath(date))

    suspend fun markWordKnown(body: WordKnownBody): BasicResp =
        post("/api/words/known", body)

    suspend fun unmarkWordKnown(body: WordUnmarkBody): BasicResp =
        deleteBody("/api/words/known", body)

    suspend fun taskDetail(taskId: Int): TaskDetail = get("/api/tasks/$taskId")

    suspend fun resumeOf(taskId: Int): ProgressItem {
        val r = get<ProgressResp>("/api/study/progress/task/$taskId")
        return r.items.firstOrNull() ?: ProgressItem()
    }

    suspend fun reportPlayback(body: PlaybackProgressBody): BasicResp =
        post("/api/study/progress", body)

    suspend fun reportDocument(body: DocumentProgressBody): BasicResp =
        post("/api/study/progress/document", body)

    suspend fun studyLog(body: StudyLogBody): BasicResp = post("/api/study/log", body)

    /* ---------------- 书架（M2） ---------------- */

    suspend fun folders(prefix: String, q: String = ""): FoldersResponse {
        val sb = StringBuilder("/api/books/folders?prefix=").append(enc(prefix))
        if (q.isNotBlank()) sb.append("&q=").append(enc(q))
        return get(sb.toString())
    }

    suspend fun books(
        prefix: String,
        q: String = "",
        direct: Boolean = false,
        limit: Int = 60,
        offset: Int = 0,
    ): BooksResponse {
        val sb = StringBuilder("/api/books?prefix=").append(enc(prefix))
        if (q.isNotBlank()) sb.append("&q=").append(enc(q))
        if (direct) sb.append("&direct=1")
        sb.append("&limit=").append(limit).append("&offset=").append(offset)
        // 当前档案的真实阅读进度由服务端 join document_progress 返回
        sb.append("&profile_id=").append(enc(Prefs.profileId))
        return get(sb.toString())
    }

    suspend fun docProgressOf(taskId: Int): DocProgressResp =
        get("/api/study/progress/document/task/$taskId")

    /* ---------------- 课外视频（video 目录） ---------------- */

    fun videoCoverUrl(prefix: String): String =
        url("/api/video/cover?prefix=" + enc(prefix) + "&descend=1")

    suspend fun videoBrowse(
        prefix: String = "", q: String = "", limit: Int = 120, offset: Int = 0, refresh: Int = 0,
    ): VideoBrowseResponse {
        val sb = StringBuilder("/api/video/browse?prefix=").append(enc(prefix))
        sb.append("&q=").append(enc(q))
        sb.append("&limit=").append(limit).append("&offset=").append(offset)
        sb.append("&refresh=").append(refresh)
        return get(sb.toString())
    }

    fun videoStreamUrl(path: String): String =
        url("/api/video/stream?path=" + enc(path))

    suspend fun videoFolders(limit: Int = 60, offset: Int = 0): VideoFoldersResponse =
        get("/api/video/folders?limit=$limit&offset=$offset")

    suspend fun videoFiles(prefix: String, limit: Int = 120, offset: Int = 0): VideoFilesResponse {
        val sb = StringBuilder("/api/video/files?prefix=").append(enc(prefix))
        sb.append("&limit=").append(limit).append("&offset=").append(offset)
        return get(sb.toString())
    }

    /* ---------------- 复习（M2 三选一） ---------------- */

    suspend fun reviewLog(reviewId: Int, result: String): ReviewLogResp =
        post(
            "/api/study/log",
            StudyLogBody(
                profile_id = Prefs.profileId,
                date = todayLocal(),
                review_id = reviewId,
                action = "review",
                result = result,
            ),
        )

    /** 复习顺延一天：用专用接口，复习 id 与任务 id 命名空间独立，避免撞号顺延错对象。 */
    suspend fun deferReview(reviewId: Int): ReviewLogResp =
        post("/api/reviews/$reviewId/defer", emptyMap<String, String>())

    /* ---------------- 小爱音箱（M2） ---------------- */

    suspend fun speakers(): SpeakersResp = get("/api/speakers")

    /** 保存默认播放组（手机端勾选后调用，下次默认这几台发声）。 */
    suspend fun saveSpeakerConfig(body: SpeakerConfigBody): SpeakerConfigResp =
        post("/api/speakers/config", body)

    /** 单台试听，帮助确认音箱对应关系。*/
    suspend fun speakerTest(body: SpeakerTestBody): SpeakerTestResp =
        post("/api/speaker/test", body)

    /** 把音频任务推到小爱播放（device_ids 空则用已保存播放组）。 */
    suspend fun playTaskOnSpeaker(taskId: Int, body: SpeakerPlayBody): SpeakerPlayResp =
        post("/api/speaker/play-task/$taskId", body)

    /** 停止音箱（all=true 停全部设备）。后端不校验 body，塞一个占位 DTO 即可。 */
    suspend fun stopSpeaker(all: Boolean = false): SpeakerPlayResp =
        post("/api/speaker/stop?all=$all", SlotPatchBody(action = "stop"))

    /** 今日课表自动生成的播放队列（含已手动追加的曲目）。 */
    suspend fun speakerQueue(day: String = todayLocal()): SpeakerQueueResp =
        get("/api/speaker/queue?profile_id=" + enc(Prefs.profileId) + "&date=$day")

    /** 手动追加一首听力到队列（只增不减；课表项锁定）。 */
    suspend fun speakerQueueAdd(day: String, path: String, title: String): SpeakerQueueAddResp =
        post("/api/speaker/queue/add", SpeakerQueueAddBody(Prefs.profileId, day, path, title))

    /** 删除手动追加的曲目；课表项会被后端拒绝。 */
    suspend fun speakerQueueRemove(key: String, day: String = todayLocal()): SpeakerQueueAddResp =
        delete("/api/speaker/queue/" + enc(key) + "?profile_id=" + enc(Prefs.profileId) + "&date=$day")

    /** 推送指定本地音频文件到音箱（队列里的任意一首）。 */
    suspend fun speakerPlayPath(path: String, volume: Int, deviceIds: List<String>): SpeakerPlayResp =
        post("/api/speaker/play-path", SpeakerQueuePlayBody(path, volume, deviceIds))

    /** 列出可添加的本地音频文件。prefix/direct 用于只列当前目录直属文件；q 为全库关键词搜索。 */
    suspend fun audioLibrary(q: String = "", prefix: String = "", direct: Boolean = false): AudioLibResp {
        val sb = StringBuilder("/api/audio/library?q=").append(enc(q))
        if (prefix.isNotBlank()) sb.append("&prefix=").append(enc(prefix))
        if (direct) sb.append("&direct=1")
        return get(sb.append("&limit=400").toString())
    }

    /** 列出音频子目录 + 递归音频数，供文件夹钻取。 */
    suspend fun audioFolders(prefix: String, q: String = ""): AudioFoldersResp {
        val sb = StringBuilder("/api/audio/folders?prefix=").append(enc(prefix))
        if (q.isNotBlank()) sb.append("&q=").append(enc(q))
        return get(sb.toString())
    }

    /* ---------------- M3：计划 / 记录 / 设置 ---------------- */

    suspend fun calendar(start: String, end: String): CalendarResp =
        get("/api/plan/calendar?profile_id=" + enc(Prefs.profileId) + "&start=$start&end=$end")

    suspend fun planInfo(): PlanInfo =
        get("/api/plan/info?profile_id=" + enc(Prefs.profileId))

    suspend fun statsSummary(): StatsSummary =
        get("/api/stats/summary?profile_id=" + enc(Prefs.profileId))

    suspend fun statsReport(): StatsReport =
        get("/api/stats/report?profile_id=" + enc(Prefs.profileId))

    suspend fun profiles(): ProfilesResp = get("/api/profiles")

    suspend fun createProfile(name: String, color: String = "amber"): ProfileCreateResp =
        post("/api/profiles", ProfileCreateBody(name = name, color = color))

    /** 头像库：内置素材 key（如 0001）+ 用户自定义头像文件名。 */
    suspend fun avatars(): AvatarsResp = get("/api/avatars")

    /** 头像图片地址；key 由后端白名单校验，这里只做 URL 编码。 */
    fun avatarUrl(key: String): String = url("/api/avatars/" + enc(key))

    /** 选内置/已有头像；传空串清除头像（回退名字首字）。 */
    suspend fun setAvatar(profileId: String, key: String): AvatarSetResp =
        post("/api/profiles/" + enc(profileId) + "/avatar", AvatarSetBody(avatar = key))

    /** 上传自定义头像（dataURL），后端落持久卷并设为当前头像。 */
    suspend fun uploadAvatar(profileId: String, dataUrl: String): AvatarSetResp =
        post("/api/profiles/" + enc(profileId) + "/avatar", AvatarSetBody(image = dataUrl))

    suspend fun broadcastInfo(): BroadcastInfo = get("/api/broadcast")

    /** 保存晨间播报开关/时间/档案/音箱/音量；后端已有 /api/broadcast/config。 */
    suspend fun saveBroadcastConfig(body: BroadcastConfigBody): BroadcastInfo =
        post("/api/broadcast/config", body)

    suspend inline fun <reified T> patch(path: String, payload: Any): T =
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(
                kotlinx.serialization.serializer(payload.javaClass), payload
            ).toRequestBody(JSON_TYPE)
            val req = Request.Builder().url(url(path)).patch(body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, text)
                if (text.isBlank()) return@use json.decodeFromString("{}")
                json.decodeFromString(text)
            }
        }

    class PageImg(val bytes: ByteArray, val totalPages: Int)

    /** 取第 n 页 JPG，同时读 X-Total-Pages 响应头（n 从 1 开始）。 */
    suspend fun fetchPage(path: String, n: Int, w: Int): PageImg =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(pageUrl(path, n, w)).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException(resp.code, resp.body?.string().orEmpty())
                PageImg(resp.body?.bytes() ?: ByteArray(0), resp.header("X-Total-Pages")?.toIntOrNull() ?: 0)
            }
        }

    suspend inline fun <reified T> get(path: String): T = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url(path)).build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, text)
            json.decodeFromString(text)
        }
    }

    suspend inline fun <reified T> delete(path: String): T = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url(path)).delete().build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, text)
            if (text.isBlank()) return@use json.decodeFromString("{}")
            json.decodeFromString(text)
        }
    }

    /** 带 JSON body 的 DELETE：逐词取消已会接口需要在 body 里传 profile_id 与 word。 */
    suspend inline fun <reified T> deleteBody(path: String, payload: Any): T =
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(
                kotlinx.serialization.serializer(payload.javaClass), payload
            ).toRequestBody(JSON_TYPE)
            val req = Request.Builder().url(url(path)).delete(body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, text)
                if (text.isBlank()) return@use json.decodeFromString("{}")
                json.decodeFromString(text)
            }
        }

    suspend inline fun <reified T> post(path: String, payload: Any): T =
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(
                kotlinx.serialization.serializer(payload.javaClass), payload
            ).toRequestBody(JSON_TYPE)
            val req = Request.Builder().url(url(path)).post(body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, text)
                if (text.isBlank()) return@use json.decodeFromString("{}")
                json.decodeFromString(text)
            }
        }
}

class ApiException(val code: Int, val body: String) : Exception("HTTP $code: $body")

fun todayLocal(): String = LocalDate.now().toString()
