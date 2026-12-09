package com.temporis.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.ui.screens.BooksScreenM
import com.temporis.mobile.ui.screens.DemoDock
import com.temporis.mobile.ui.screens.MeScreenM
import com.temporis.mobile.ui.screens.PlanScreenM
import com.temporis.mobile.ui.screens.PlayerOverlay
import com.temporis.mobile.ui.screens.ReaderOverlay
import com.temporis.mobile.ui.screens.StatsScreenM
import com.temporis.mobile.ui.screens.TodayScreenM
import com.temporis.mobile.ui.screens.VideosScreenM
import com.temporis.mobile.ui.theme.CurrentSkin
import com.temporis.mobile.ui.theme.MobileTheme
import com.temporis.mobile.ui.theme.Paper
import com.temporis.tv.auth.AuthGate
import com.temporis.tv.data.Prefs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        // 本机模拟器调试：debug 构建默认连宿主机后端；release 连用户设置的地址。
        // 用户手动设置过 server_url（非默认占位）时不覆盖。
        if (BuildConfig.DEBUG && Prefs.serverUrl == Prefs.DEFAULT_SERVER_URL) {
            Prefs.serverUrl = "http://10.0.2.2:8899"
        }
        // 皮肤包：四套（黏土故事 / 晨光纸感 / 森林薄荷 / 星空夜话），选择持久化。
        CurrentSkin.init(this)
        setContent {
            MobileTheme {
                AuthGate(tv = false) { onLogout ->
                    RootApp(onToggleTheme = { CurrentSkin.next() }, onLogout = onLogout)
                }
            }
        }
    }
}

private enum class Tab(val label: String) {
    Today("今日"), Books("绘本"), Videos("视频"), Plan("计划"), Stats("记录"), Me("我的"),
}

/** 全屏覆盖层：播放器 / 阅读器 / 课外视频（盖住底部 Tab）。
 *  用字符串编码以便 rememberSaveable（旋转/进程恢复不丢）。格式：
 *  "none" | "player␁<taskId>␁<queue csv>" | "reader␁<path>␁<title>␁<taskId|->"
 *  | "video␁<label>␁<path>␁<queue paths…>" */
sealed class Overlay {
    data object None : Overlay()
    data class Player(val taskId: Int, val queue: List<Int> = emptyList()) : Overlay()
    data class Reader(val path: String, val title: String, val taskId: Int?) : Overlay()
    data class Video(val label: String, val path: String, val queue: List<String> = emptyList()) : Overlay()

    companion object {
        private const val SEP = "\u0001"
        fun encode(o: Overlay): String = when (o) {
            None -> "none"
            is Player -> "player${SEP}${o.taskId}${SEP}${o.queue.joinToString(",")}"
            is Reader -> "reader${SEP}${o.path}${SEP}${o.title}${SEP}${o.taskId ?: -1}"
            is Video -> listOf("video", o.label, o.path, *o.queue.toTypedArray()).joinToString(SEP)
        }
        fun decode(s: String): Overlay {
            val p = s.split(SEP)
            return when {
                p.firstOrNull() == "player" && p.size > 1 ->
                    Player(
                        p[1].toIntOrNull() ?: 0,
                        p.getOrNull(2)?.takeIf { it.isNotBlank() }
                            ?.split(",")?.mapNotNull { it.toIntOrNull() } ?: emptyList(),
                    )
                p.firstOrNull() == "reader" && p.size > 3 ->
                    Reader(p[1], p[2], p[3].toIntOrNull()?.takeIf { it > 0 })
                p.firstOrNull() == "video" && p.size > 2 ->
                    Video(p[1], p[2], p.drop(3))
                else -> None
            }
        }
    }
}

@Composable
fun RootApp(onToggleTheme: () -> Unit, onLogout: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.Today.name) }
    var overlayStr by rememberSaveable { mutableStateOf("none") }
    // 档案切换后通知各屏刷新
    var dataVersion by rememberSaveable { mutableStateOf(0) }

    val current = Tab.valueOf(tab)

    // 覆盖层结构：Scaffold 常驻底层，浮层盖在上面。这样从播放器/阅读器返回后，
    // 底层页面（含课外视频的选片页钻取状态）不会被移出 composition 而丢失。
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Paper,
            bottomBar = { MobileDock(current = current, onSelect = { tab = it.name }) },
        ) { pad ->
            androidx.compose.foundation.layout.Box(Modifier.padding(pad)) {
                when (current) {
                    Tab.Today -> TodayScreenM(
                        dataVersion = dataVersion,
                        onOpenMe = { tab = Tab.Me.name },
                        onPlay = { taskId, queue -> overlayStr = Overlay.encode(Overlay.Player(taskId, queue)) },
                        onRead = { path, title, tid ->
                            overlayStr = Overlay.encode(Overlay.Reader(path, title, tid))
                        },
                    )
                    Tab.Books -> BooksScreenM(
                        onRead = { path, title ->
                            overlayStr = Overlay.encode(Overlay.Reader(path, title, null))
                        },
                    )
                    Tab.Videos -> VideosScreenM(
                        onPlayVideo = { label, video, queue ->
                            overlayStr = Overlay.encode(
                                Overlay.Video(label, video.path, queue.map { it.path })
                            )
                        },
                    )
                    Tab.Plan -> PlanScreenM(
                        onPlay = { taskId, queue -> overlayStr = Overlay.encode(Overlay.Player(taskId, queue)) },
                        onRead = { path, title, tid ->
                            overlayStr = Overlay.encode(Overlay.Reader(path, title, tid))
                        },
                    )
                    Tab.Stats -> StatsScreenM(dataVersion = dataVersion)
                    Tab.Me -> MeScreenM(
                        onProfileSwitched = { dataVersion++ },
                        onToggleTheme = onToggleTheme,
                        onLogout = onLogout,
                    )
                }
            }
        }

        when (val o = Overlay.decode(overlayStr)) {
            is Overlay.Player -> PlayerOverlay(
                taskId = o.taskId,
                queue = o.queue,
                onSwitch = { nextId -> overlayStr = Overlay.encode(Overlay.Player(nextId, o.queue)) },
                onClose = { overlayStr = "none" },
            )
            is Overlay.Reader -> ReaderOverlay(
                path = o.path, title = o.title, taskId = o.taskId,
                onClose = { overlayStr = "none"; dataVersion++ },
            )
            is Overlay.Video -> {
                // 课外视频复用学习视频播放详情页：同样有标题/封面卡片/进度/感受/计时卡，
                // 但走自由观看模式，不读任务详情、不写学习记录。
                PlayerOverlay(
                    videoPath = o.path,
                    videoLabel = o.label,
                    onClose = { overlayStr = "none" },
                )
            }
            Overlay.None -> {}
        }
    }
}

/** 锁定版 dock：焦糖通宽贴底，五栏图标居中，选中态橙胶囊（对齐 clay-keep.html）。 */
@Composable
private fun MobileDock(current: Tab, onSelect: (Tab) -> Unit) {
    DemoDock(selected = current.ordinal, onSelect = { onSelect(Tab.entries[it]) })
}
