package com.temporis.mobile.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.WarmProgressGradient
import com.temporis.tv.data.Api
import com.temporis.tv.data.PlaybackProgressBody
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.StudyLogBody
import com.temporis.tv.data.todayLocal
import com.temporis.tv.domain.EffectiveTracker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** 按 clay-keep.html 第 17 屏「播放 · 完整面板」重建；数据/播放逻辑保持原样。 */
private const val REPORT_EVERY_MS = 5000L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerOverlay(
    taskId: Int = 0,
    queue: List<Int> = emptyList(),
    onSwitch: (Int) -> Unit = {},
    onClose: () -> Unit,
    // 课外视频（自由观看）模式：复用本页视觉与播放器，但不写学习记录
    videoPath: String? = null,
    videoLabel: String = "",
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isFree = videoPath != null
    // 每次打开播放页读取最新偏好；设置页关掉后不再自动续播
    val autoNext = Prefs.autoNext
    val queueIndex = queue.indexOf(taskId)
    val hasNext = queueIndex >= 0 && queueIndex < queue.size - 1
    var error by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    var completedUi by remember { mutableStateOf(false) }
    var advancePending by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var isAudio by remember { mutableStateOf(false) }
    var showSpeaker by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var landscape by remember { mutableStateOf(false) }
    var positionMs by remember { mutableFloatStateOf(0f) }
    var durationMs by remember { mutableFloatStateOf(0f) }
    var fallbackDurationMs by remember { mutableFloatStateOf(0f) }
    var feeling by remember { mutableStateOf<String?>(null) }
    var effectiveSec by remember { mutableFloatStateOf(0f) }
    var durationMin by remember { mutableStateOf(5) }
    var endedReported by remember { mutableStateOf(false) }  // v8：视频看完一遍只报一次 ended

    // 连播切 taskId / 课外视频切 path：播放器必须随标识重建，避免释放后继续复用
    val player = remember(taskId, videoPath) { ExoPlayer.Builder(ctx).build().apply { playWhenReady = false } }
    val tracker = remember(taskId, videoPath) { EffectiveTracker() }

    fun setSystemBars(visible: Boolean) {
        val activity = ctx as? Activity ?: return
        WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
            if (visible) {
                show(WindowInsetsCompat.Type.statusBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            } else {
                // 全屏播放隐藏状态栏：一是避免时间/电量盖在画面上，
                // 二是横屏时状态栏占据左上角，会拦截返回按钮的点击。
                hide(WindowInsetsCompat.Type.statusBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    fun setLandscape(on: Boolean) {
        landscape = on
        (ctx as? Activity)?.requestedOrientation =
            if (on) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        setSystemBars(visible = !on)
    }

    fun report(event: String) {
        // 课外视频是自由观看，不写学习记录/进度
        if (isFree) return
        scope.launch {
            try {
                val resp = Api.reportPlayback(
                    PlaybackProgressBody(
                        profile_id = Prefs.profileId, task_id = taskId, date = todayLocal(),
                        position_sec = player.currentPosition / 1000.0,
                        duration_sec = if (player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0,
                        effective_sec = tracker.totalSec, event = event,
                    ),
                )
                if (resp.completed) {
                    completedUi = true
                    if (hasNext && autoNext) advancePending = true
                }
            } catch (_: Exception) { }
        }
    }

    fun submitFeeling(mastery: String) {
        feeling = mastery
        if (isFree) {
            android.widget.Toast.makeText(ctx, "自由观看已选择：$mastery", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            try {
                Api.studyLog(
                    StudyLogBody(
                        profile_id = Prefs.profileId, date = todayLocal(), task_id = taskId,
                        action = "mastery", mastery = mastery, note = "播放页掌握度：$mastery",
                    ),
                )
                android.widget.Toast.makeText(ctx, "已记录本次掌握度", android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(ctx, "记录失败：${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun togglePlay() {
        if (error != null || !ready) {
            // 无媒体时同样进入全屏界面，界面内会显示失败原因
            if (!landscape) setLandscape(true)
            android.widget.Toast.makeText(ctx, "当前任务没有可播放的媒体", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (player.isPlaying) player.pause() else {
            player.playWhenReady = true
            player.play()
            // 点播放即进入全屏横屏播放（退出全屏不停止播放）
            if (!landscape) setLandscape(true)
        }
        playing = player.isPlaying
    }

    fun seekBySec(sec: Long) {
        if (error != null || !ready) {
            android.widget.Toast.makeText(ctx, "当前任务没有可播放的媒体", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val dur = if (player.duration == C.TIME_UNSET) Long.MAX_VALUE else player.duration
        val target = (player.currentPosition + sec * 1000L).coerceIn(0L, dur)
        player.seekTo(target)
        positionMs = target.toFloat()
    }

    // 连播：后端判定有效完成后，留 2 秒显示完成态，再切下一个任务。
    // 关掉开关会取消待续播，播完停在当前条目。
    LaunchedEffect(advancePending, autoNext) {
        if (advancePending && hasNext && autoNext) {
            delay(2_000)
            onSwitch(queue[queueIndex + 1])
        }
    }

    LaunchedEffect(taskId, videoPath) {
        try {
            error = null
            completedUi = false
            advancePending = false
            endedReported = false
            if (isFree) {
                // ── 课外视频：直接按文件路径播放，不读任务详情、不续播、不上报 ──
                val vp = videoPath!!
                title = vp.substringAfterLast('/').substringAfterLast('\\')
                    .substringBeforeLast('.').ifBlank { videoLabel }
                isAudio = false
                durationMin = 5
                fallbackDurationMs = 0f
                player.setMediaItem(MediaItem.fromUri(Api.videoStreamUrl(vp)))
                player.prepare()
                ready = true
                val ticker = CoroutinesTicker()
                while (true) {
                    kotlinx.coroutines.delay(300)
                    positionMs = player.currentPosition.toFloat()
                    durationMs = if (player.duration == C.TIME_UNSET) 0f else player.duration.toFloat()
                    if (durationMs > 0f) durationMin = (durationMs / 60000f).toInt().coerceAtLeast(1)
                    playing = player.isPlaying
                    effectiveSec = tracker.totalSec.toFloat()
                    if (player.isPlaying) {
                        tracker.onTick(
                            player.currentPosition / 1000.0,
                            player.playbackParameters.speed.toFloat(), false,
                        )
                        if (ticker.shouldReport()) { /* 自由观看：不上报 */ }
                    }
                }
            } else {
                val d = Api.taskDetail(taskId)
                title = d.title
                isAudio = d.kind == "audio"
                durationMin = d.duration_min.coerceAtLeast(1)
                fallbackDurationMs = d.duration_min * 60_000f
                // 后端老版本对音频不返回 stream_url；与 TV 端保持一致，按 resource_ref 兜底。
                val url = if (!d.stream_url.isNullOrBlank()) d.stream_url
                    else if (d.kind == "audio" && d.resource_ref.isNotBlank())
                        "/api/audio?path=" + java.net.URLEncoder.encode(d.resource_ref, "UTF-8")
                    else null
                if (url.isNullOrBlank()) {
                    error = "该任务没有可播放的媒体"; ready = false; return@LaunchedEffect
                }
                var startMs = 0L
                try {
                    val p = Api.resumeOf(taskId)
                    if (p.position_sec > 5) startMs = (p.position_sec * 1000).toLong() - 3000
                    tracker.reset(p.position_sec, p.effective_sec)
                } catch (_: Exception) { }
                player.setMediaItem(MediaItem.fromUri(Api.url(url)), startMs.coerceAtLeast(0L))
                player.prepare()
                ready = true
                val ticker = CoroutinesTicker()
                while (true) {
                    kotlinx.coroutines.delay(300)
                    positionMs = player.currentPosition.toFloat()
                    durationMs = if (player.duration == C.TIME_UNSET) 0f else player.duration.toFloat()
                    playing = player.isPlaying
                    effectiveSec = tracker.totalSec.toFloat()
                    if (player.isPlaying) {
                        val durSec = durationMs / 1000.0
                        tracker.onTick(player.currentPosition / 1000.0, player.playbackParameters.speed.toFloat(), false)
                        if (ticker.shouldReport()) report("progress")
                        // v8：视频看到结尾只上报一次 ended，服务端据此累计「看两遍」。
                        if (d.kind == "video" && !endedReported && durSec > 0
                                && player.currentPosition / 1000.0 >= durSec - 0.8) {
                            endedReported = true
                            report("ended")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        }
    }

    DisposableEffect(taskId) {
        onDispose {
            player.release()
            (ctx as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            setSystemBars(visible = true)
        }
    }
    BackHandler {
        if (landscape) {
            // 横屏全屏时，返回键只退出全屏，不关闭播放页
            setLandscape(false)
        } else {
            report("exit")
            (ctx as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            onClose()
        }
    }

    val totalMs = if (durationMs > 0f) durationMs else fallbackDurationMs
    val frac = if (totalMs > 0f) (positionMs / totalMs).coerceIn(0f, 1f) else 0f
    val orange = Brush.verticalGradient(listOf(Color(0xFFFFC173), Color(0xFFF0801E)))

    Box(Modifier.fillMaxSize().background(Color(0xFF050403))) {
        if (landscape) {
            // ── 全屏横屏播放：视频铺满整个屏幕，不显示标题/感受/dock ──
            FullscreenVideo(
                player = player,
                ready = error == null && ready,
                error = error,
                playing = playing,
                title = title,
                onTogglePlay = { togglePlay() },
                onExit = { setLandscape(false) },
            )
        } else {
        NightSkyBackground(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // 内容区可滚动，dock 固定底部，避免 dock 被挤压变形
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), enabled = true)) {

            // ── 标题 + 副标题（在视频上方） ──
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                Text(
                    title.ifBlank { "播放中" }, color = Color(0xFFFFFBF2),
                    fontSize = 27.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                )
                Text(
                    "▶ ${if (isAudio) "听力" else "视频"} · ${if (isFree) "自由观看" else "展示"} · ${durationMin} 分 0 秒",
                    color = Color(0xFFE7C9A3), fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp),
                )
            }

            // ── 视频区（标题下方）：真实 PlayerView + 播放暂停居中 + 横竖屏切换 ──
            Box(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp)
                    .height(260.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Color(0xFF050403)),
            ) {
                if (error == null && ready) {
                    AndroidView(
                        factory = { c ->
                            PlayerView(c).apply {
                                this.player = player
                                useController = false
                                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            }
                        },
                        // 连播切 taskId 会重建 player，重新绑定视图，避免只剩声音
                        update = { view ->
                            if (view.player != player) {
                                view.player = null
                                view.player = player
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // 返回
                Box(
                    Modifier.align(Alignment.TopStart).padding(12.dp).size(40.dp).clip(CircleShape)
                        .background(Color(0x99000000)).clickable {
                            report("exit")
                            setLandscape(false)
                            onClose()
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("‹", color = Color.White, fontSize = 24.sp) }
                // 播放/暂停：视频正中央
                Box(
                    Modifier.align(Alignment.Center).size(72.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color(0xFFFFE08A), Color(0xFFF7B134), Color(0xFFEF8C1E))))
                        .clickable { togglePlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (playing) "❚❚" else "▶", color = Color.White,
                        fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    )
                }
                // 横竖屏切换：视频右下角，点它进入全屏横屏播放
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(12.dp).size(40.dp).clip(RoundedCornerShape(10.dp))
                        .background(Color(0x99000000)).clickable { setLandscape(true) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("⤢", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                if (error != null) {
                    Text(
                        "播放失败：$error", color = Color(0xFFF2685A),
                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.Center).padding(top = 92.dp),
                    )
                }
            }

            // ── 进度条 + 两端时间 ──
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(10.dp))
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { },
                                onHorizontalDrag = { change, _ ->
                                    val f = (change.position.x / size.width).coerceIn(0f, 1f)
                                    positionMs = f * totalMs
                                },
                                onDragEnd = {
                                    if (error == null && ready) player.seekTo(positionMs.toLong())
                                },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { off ->
                                val ms = (off.x / size.width).coerceIn(0f, 1f) * totalMs
                                positionMs = ms
                                if (error == null && ready) player.seekTo(ms.toLong())
                            })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x992A1709)))
                    Box(Modifier.fillMaxWidth(frac).height(7.dp).clip(RoundedCornerShape(4.dp)).background(WarmProgressGradient))
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtClock(positionMs / 1000f), color = Color(0xFFD8B894), fontSize = 12.sp)
                    Text(fmtClock(totalMs / 1000f), color = Color(0xFFD8B894), fontSize = 12.sp)
                }
            }

            // ── 这次的感受 ──
            Text(
                "这次的感受", color = Color(0xFFFFFBF2), fontSize = 19.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FeelingButton("⊙", "太难", "hard", feeling, Modifier.weight(1f)) { submitFeeling(it) }
                FeelingButton("😊", "刚好", "normal", feeling, Modifier.weight(1f)) { submitFeeling(it) }
                FeelingButton("😄", "太简单", "easy", feeling, Modifier.weight(1f)) { submitFeeling(it) }
            }

            // ── 有效时长统计卡 ──
            Box(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Color(0x33FFFFFF))
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape).background(orange),
                        contentAlignment = Alignment.Center,
                    ) { Text("◷", color = Color.White, fontSize = 21.sp) }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            "本次已看 ${effectiveSec.toLong()} 秒 · ${if (isFree) "自由观看" else "计为有效"}",
                            color = Color(0xFFFFFBF2), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "♥ 继续保持，每天进步一点点！",
                            color = Color(0xFFE7C9A3), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(orange)
                            .clickable {
                                report("ended")
                                android.widget.Toast.makeText(
                                    ctx,
                                    if (isFree) "自由观看已结束" else "本次学习已记录",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                                onClose()
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("›", color = Color.White, fontSize = 22.sp) }
                }
            }

                Spacer(Modifier.height(16.dp))
            } // 内容 Column 结束

            // ── 底部 dock（固定贴底，与主页同款组件） ──
            DemoDock(selected = 0, onSelect = {
                report("exit")
                setLandscape(false)
                onClose()
            })
        }
        } // 竖屏分支结束
    }

    if (showSpeaker) {
        SpeakerPanelM(
            taskId = taskId,
            onToast = { msg -> android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() },
            onClose = { showSpeaker = false },
        )
    }
}

/** 全屏横屏播放：视频铺满屏幕；播放中 4 秒无操作自动隐藏上下控件，点击屏幕唤出，暂停时常显。 */
@Composable
private fun FullscreenVideo(
    player: ExoPlayer,
    ready: Boolean,
    error: String?,
    playing: Boolean,
    title: String,
    onTogglePlay: () -> Unit,
    onExit: () -> Unit,
) {
    var controlVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    val controlAlpha by animateFloatAsState(
        targetValue = if (controlVisible) 1f else 0f,
        label = "controlAlpha",
    )

    LaunchedEffect(controlVisible, playing, lastInteraction) {
        if (controlVisible && playing) {
            kotlinx.coroutines.delay(4_000)
            controlVisible = false
        }
    }

    fun poke() {
        controlVisible = true
        lastInteraction++
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF000000))
            .pointerInput(Unit) {
                detectTapGestures { poke() }
            },
    ) {
        if (ready) {
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        this.player = player
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                // 全屏横屏播放：连播切 taskId 后同样要重绑新 player
                update = { view ->
                    if (view.player != player) {
                        view.player = null
                        view.player = player
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(100.dp)
                .alpha(controlAlpha)
                .background(Brush.verticalGradient(listOf(Color(0xB3000000), Color(0x00000000)))),
        )
        Row(
            Modifier.align(Alignment.TopStart).padding(12.dp).alpha(controlAlpha),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Color(0x66000000)).clickable {
                    poke()
                    onExit()
                },
                contentAlignment = Alignment.Center,
            ) { Text("‹", color = Color.White, fontSize = 26.sp) }
            Spacer(Modifier.width(10.dp))
            Text(
                title.ifBlank { "播放中" }, color = Color.White,
                fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp).clip(RoundedCornerShape(10.dp))
                .alpha(controlAlpha)
                .background(Color(0x66000000)).clickable {
                    poke()
                    onExit()
                },
            contentAlignment = Alignment.Center,
        ) { Text("⤡", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        Box(
            Modifier.align(Alignment.Center).size(76.dp).clip(CircleShape)
                .alpha(controlAlpha)
                .background(Color(0x66000000)).clickable {
                    poke()
                    onTogglePlay()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (playing) "❚❚" else "▶", color = Color.White,
                fontSize = 30.sp, fontWeight = FontWeight.Bold,
            )
        }
        if (error != null) {
            Text(
                "播放失败：$error", color = Color(0xFFF2685A),
                fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center).padding(top = 96.dp),
            )
        }
    }
}

/** 后退/前进 15 秒：圆形暗钮 + 文案（贴合参考图布局）。 */
@Composable
private fun SeekButton(symbol: String, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(Color(0x4D3B2A70))
                .border(1.dp, Color(0x33FFE0B4), CircleShape).clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(symbol, color = Color(0xFFFFF3E6), fontSize = 22.sp, lineHeight = 18.sp)
                Text("15", color = Color(0xFFFFF3E6), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(label, color = Color(0xFFD8B894), fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

/** 这次的感受：三档（太难/刚好/太简单），选中橙色描边。 */
@Composable
private fun FeelingButton(
    icon: String, label: String, mastery: String, current: String?, mod: Modifier, onClick: (String) -> Unit,
) {
    val selected = current == mastery
    Row(
        mod.clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF4A2A16))
            .then(if (selected) Modifier.border(2.dp, Color(0xFFF2921F), RoundedCornerShape(14.dp)) else Modifier)
            .clickable { onClick(mastery) }
            .padding(vertical = 12.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(icon, fontSize = 17.sp)
        Spacer(Modifier.width(5.dp))
        Text(label, color = Color(0xFFFFF3E6), fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

private fun fmtClock(sec: Float): String {
    val s = sec.toLong().coerceAtLeast(0)
    return String.format("%02d:%02d", s / 60, s % 60)
}

private class CoroutinesTicker {
    private var last = 0L
    fun shouldReport(): Boolean {
        val now = System.currentTimeMillis()
        return if (now - last >= TimeUnit.SECONDS.toMillis(5)) { last = now; true } else false
    }
}
