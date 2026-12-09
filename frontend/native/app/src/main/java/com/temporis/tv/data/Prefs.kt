package com.temporis.tv.data

import android.content.Context
import android.content.SharedPreferences
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** 本地偏好：后端地址、当前档案。地址可在两端设置页修改（B3）。 */
object Prefs {
    // 家庭内网后端地址；设置页可改。P7 曾误改为占位 IP 导致新装客户端连不上，已还原。
    const val DEFAULT_SERVER_URL = "http://192.168.91.130:8899"

    /** 校验并归一用户输入的后端地址；非法返回 null，避免写坏 Api.url()。 */
    fun normalizeServerUrl(input: String): String? {
        val v = input.trim().trimEnd('/')
        if (!v.matches(Regex("^https?://[^\\s/]+(?::\\d+)?$"))) return null
        return v
    }
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("temporis", Context.MODE_PRIVATE)
    }

    var serverUrl: String
        get() = sp.getString("server_url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        set(v) = sp.edit().putString("server_url", v).apply()

    var profileId: String
        get() = sp.getString("profile_id", "p-kids") ?: "p-kids"
        set(v) = sp.edit().putString("profile_id", v).apply()

    /** P3：管理台令牌；后端开启鉴权时写接口必须携带，GET 拉流不需要。 */
    var apiToken: String
        get() = sp.getString("api_token", "") ?: ""
        set(v) = sp.edit().putString("api_token", v.trim()).apply()

    /** 登录会话：只持久化 HttpOnly Cookie 的值，前端拿不到也不保存密码。 */
    var displayName: String
        get() = sp.getString("auth_user", "") ?: ""
        set(v) = sp.edit().putString("auth_user", v).apply()

    private var sessionValue: String
        get() = sp.getString("auth_cookie", "") ?: ""
        set(v) = sp.edit().putString("auth_cookie", v).apply()

    private var sessionHost: String
        get() = sp.getString("auth_host", "") ?: ""
        set(v) = sp.edit().putString("auth_host", v).apply()

    private var sessionExpiresAt: Long
        get() = sp.getLong("auth_expiry", 0L)
        set(v) = sp.edit().putLong("auth_expiry", v).apply()

    /** 退出登录：清会话与当前档案，设置页/皮肤/服务器地址等偏好保留。 */
    fun clearSession() {
        sp.edit()
            .putString("auth_cookie", "")
            .putString("auth_host", "")
            .putLong("auth_expiry", 0L)
            .putString("auth_user", "")
            .putString("profile_id", "p-kids")
            .apply()
    }

    /** OkHttp CookieJar：跨进程重启保留登录态，换服务器地址后旧 Cookie 自动失效。 */
    object SessionCookieJar : CookieJar {
        private const val NAME = "temporis_session"

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val c = cookies.firstOrNull { it.name == NAME } ?: return
            if (c.value.isBlank() || c.expiresAt <= System.currentTimeMillis()) {
                clearSession()
                return
            }
            sessionHost = url.host
            sessionValue = c.value
            sessionExpiresAt = c.expiresAt
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val value = sessionValue
            if (value.isBlank() || sessionHost != url.host || sessionExpiresAt <= System.currentTimeMillis()) {
                return emptyList()
            }
            return listOf(
                Cookie.Builder()
                    .name(NAME)
                    .value(value)
                    .domain(url.host)
                    .path("/")
                    .expiresAt(sessionExpiresAt)
                    .httpOnly()
                    .build(),
            )
        }
    }

    /** 小爱推送音量（面板记忆，默认 60 与后端一致） */
    var speakerVolume: Int
        get() = sp.getInt("speaker_volume", 60)
        set(v) = sp.edit().putInt("speaker_volume", v).apply()

    /** 当前皮肤 id（storybook/paper/forest/night），默认黏土故事 */
    var skinId: String
        get() = sp.getString("skin_id", "storybook") ?: "storybook"
        set(v) = sp.edit().putString("skin_id", v).apply()

    /** 完成/播完后自动续播下一条（今日计划与课外视频共用），默认开启 */
    var autoNext: Boolean
        get() = sp.getBoolean("auto_next", true)
        set(v) = sp.edit().putBoolean("auto_next", v).apply()
}
