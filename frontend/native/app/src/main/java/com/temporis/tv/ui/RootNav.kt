package com.temporis.tv.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.temporis.tv.data.Api
import com.temporis.tv.data.BookItem
import com.temporis.tv.data.TaskDetail
import com.temporis.tv.data.VideoFileItem
import com.temporis.tv.ui.components.Tab
import com.temporis.tv.ui.components.TvBackdrop
import com.temporis.tv.ui.components.TvHints
import com.temporis.tv.ui.components.TvRail
import com.temporis.tv.ui.screens.BooksScreen
import com.temporis.tv.ui.screens.PlanScreen
import com.temporis.tv.ui.screens.PlayerScreen
import com.temporis.tv.ui.screens.ReaderScreen
import com.temporis.tv.ui.screens.SettingsScreen
import com.temporis.tv.ui.screens.StatsScreen
import com.temporis.tv.ui.screens.TodayScreen
import com.temporis.tv.ui.screens.VideoFullScreen
import com.temporis.tv.ui.screens.VideosScreen
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** 阅读器打开参数：path=PDF 绝对路径，taskId=关联任务（自由阅读为 null） */
data class ReaderOpen(val path: String, val title: String, val taskId: Int?)

/** 课外视频全屏参数：path=视频绝对路径，title=显示标题，queue=当前文件夹已加载的视频列表 */
data class FullVideo(val path: String, val title: String, val queue: List<VideoFileItem> = emptyList())

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RootNav(onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    var playing by remember { mutableStateOf<TaskDetail?>(null) }
    // 今日任务连播队列：当前播放项在队列中的游标，-1 表示不在队列（单任务打开）
    var playQueue by remember { mutableStateOf<List<Int>>(emptyList()) }
    var playIndex by remember { mutableIntStateOf(-1) }
    var reading by remember { mutableStateOf<ReaderOpen?>(null) }
    var fullVideo by remember { mutableStateOf<FullVideo?>(null) }
    // 阅读器按键桥：阅读器注册处理器，顶层优先转发，避开内容区焦点争抢
    val readerKeyBridge = remember { mutableStateOf<(KeyEvent) -> Boolean>({ false }) }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e -> if (reading != null) readerKeyBridge.value(e) else false }
    ) {
        TvBackdrop()
        Row(Modifier.fillMaxSize()) {
            TvRail(current = tab, onSelect = { tab = it })
            // 内容区自成一个焦点组：D-pad 优先在组内移动。
            // exit 只允许向左离开（回侧栏），阻止上/下/右方向回跳到侧栏。
            Box(
                Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .focusGroup()
                    .focusProperties { exit = { direction ->
                        if (direction == FocusDirection.Left) FocusRequester.Default
                        else FocusRequester.Cancel
                    } },
            ) {
                when (tab) {
                    Tab.Today -> TodayScreen(
                        onOpenMe = { tab = Tab.Me },
                        onPlay = { detail, queue ->
                            if (detail.kind == "document" && !detail.document_path.isNullOrBlank()) {
                                reading = ReaderOpen(detail.document_path, detail.title, detail.id)
                            } else {
                                playQueue = queue
                                playIndex = queue.indexOf(detail.id)
                                playing = detail
                            }
                        },
                    )
                    Tab.Books -> BooksScreen(
                        onOpenBook = { b: BookItem -> reading = ReaderOpen(b.path, b.name, null) },
                    )
                    Tab.Videos -> VideosScreen(
                        onPlayVideo = { v: VideoFileItem, folderTitle: String, loaded: List<VideoFileItem> ->
                            fullVideo = FullVideo(v.path, "$folderTitle · ${v.name.substringBeforeLast('.')}", loaded)
                        },
                    )
                    Tab.Plan -> PlanScreen()
                    Tab.Stats -> StatsScreen()
                    Tab.Me -> SettingsScreen(onLogout = onLogout)
                }
            }
        }
        // 时间置于屏幕最顶部右侧（占原系统状态栏位置，状态栏已在 MainActivity 隐藏）
        Text(
            LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
            color = TextPrimary,
            fontSize = t(32),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = d(6), end = d(54)),
        )
        TvHints()
        fullVideo?.let { v ->
            VideoFullScreen(
                path = v.path,
                title = v.title,
                onNext = {
                    val idx = v.queue.indexOfFirst { it.path == v.path }
                    val next = v.queue.getOrNull(idx + 1)
                    if (next != null) {
                        fullVideo = FullVideo(next.path, "${v.title.substringBefore(" · ")} · ${next.name.substringBeforeLast('.')}", v.queue)
                    } else {
                        fullVideo = null
                    }
                },
                onClose = { fullVideo = null },
            )
        }
        playing?.let { task ->
            PlayerScreen(
                task = task,
                hasNext = playIndex >= 0 && playIndex < playQueue.size - 1,
                onNext = {
                    val next = playIndex + 1
                    if (next in playQueue.indices) {
                        val nextId = playQueue[next]
                        playIndex = next
                        scope.launch {
                            runCatching { Api.taskDetail(nextId) }.onSuccess { playing = it }
                        }
                    }
                },
                onClose = { playing = null; playQueue = emptyList(); playIndex = -1 },
            )
        }
        reading?.let { r ->
            ReaderScreen(
                path = r.path,
                title = r.title,
                taskId = r.taskId,
                onClose = { reading = null },
                keyBridge = readerKeyBridge,
            )
        }
    }
}
