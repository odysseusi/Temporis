package com.temporis.tv.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.temporis.tv.data.Api
import com.temporis.tv.data.PlaybackProgressBody
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.StudyLogBody
import com.temporis.tv.data.TaskDetail
import com.temporis.tv.data.todayLocal
import com.temporis.tv.domain.EffectiveTracker
import com.temporis.tv.ui.components.SpeakerPanel
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.CtaLo
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.OrangeHi
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import java.net.URLEncoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 播放器（视频/音频共用）。交互与课外视频 VideoFullScreen 统一：
 * 视频进入即全屏、控件自动淡出、任意键唤出、渐变遮罩 + 按键提示；音频无画面保持窗口态。
 * 保留机制：断点续播、有效时长、5s 上报、退出补报、倍速/掌握度、连播；D-pad ±10s / OK 播放暂停。
 */
@Composable
fun PlayerScreen(
    task: TaskDetail,
    hasNext: Boolean = false,
    onNext: () -> Unit = {},
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 每次打开播放器读取最新偏好：设置页关掉后不再自动续播
    val autoNext = Prefs.autoNext
    val tracker = remember(task.id) { EffectiveTracker() }
    var seekedFlag by remember { mutableStateOf(false) }
    var endedReported by remember { mutableStateOf(false) }  // v8：视频看完一遍只报一次 ended
    var completedUi by remember { mutableStateOf(false) }
    var advancePending by remember { mutableStateOf(false) }
    var showSpeakerPanel by remember { mutableStateOf(false) }
    var speakerToast by remember { mutableStateOf<String?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    var mastery by remember { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    // 与课外视频一致：视频进入即全屏，音频无画面保持窗口态
    var fullscreen by remember(task.id) { mutableStateOf(task.kind == "video") }
    // 全屏控件：播放中 5 秒无操作自动淡出，暂停时常显，任意键唤出（与课外视频一致）
    var controlVisible by remember(task.id) { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    val controlAlpha by animateFloatAsState(
        targetValue = if (controlVisible) 1f else 0f,
        label = "controlAlpha",
    )

    val mediaUrl: String? = remember(task.id) {
        when {
            !task.stream_url.isNullOrBlank() -> Api.url(task.stream_url)
            task.kind == "audio" && task.resource_ref.isNotBlank() ->
                Api.url("/api/audio?path=" + URLEncoder.encode(task.resource_ref, "UTF-8"))
            else -> null
        }
    }

    val player = remember(task.id) {
        ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
        }
    }

    fun report(event: String, selected: String? = mastery) {
        val dur = if (player.duration == C.TIME_UNSET) 0.0 else player.duration / 1000.0
        val pos = player.currentPosition / 1000.0
        scope.launch {
            try {
                val resp = Api.reportPlayback(
                    PlaybackProgressBody(
                        profile_id = Prefs.profileId,
                        task_id = task.id,
                        date = todayLocal(),
                        position_sec = pos,
                        duration_sec = dur,
                        effective_sec = tracker.totalSec,
                        playback_rate = player.playbackParameters.speed.toDouble(),
                        event = event,
                        mastery = selected,
                    ),
                )
                if (resp.completed) {
                    completedUi = true
                    // 后端判定有效完成后，开关开启且有下一个任务才自动续播
                    if (hasNext && autoNext) advancePending = true
                }
            } catch (_: Exception) { }
        }
    }

    fun togglePlay() {
        if (mediaUrl == null) {
            speakerToast = "当前环境没有可播放的媒体"
            return
        }
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seekBy(sec: Long) {
        if (mediaUrl == null) {
            speakerToast = "当前环境没有可播放的媒体"
            return
        }
        val target = player.currentPosition + sec * 1000
        player.seekTo(if (sec < 0) target.coerceAtLeast(0) else target)
        seekedFlag = true
    }

    fun submitMastery(value: String) {
        mastery = value
        scope.launch {
            runCatching {
                Api.studyLog(
                    StudyLogBody(
                        profile_id = Prefs.profileId,
                        date = todayLocal(),
                        task_id = task.id,
                        action = "mastery",
                        mastery = value,
                        note = "TV 播放器掌握度：$value",
                    ),
                )
            }
        }
    }

    DisposableEffect(task.id) {
        endedReported = false
        if (mediaUrl != null) {
            player.setMediaItem(MediaItem.fromUri(mediaUrl))
            player.prepare()
        }
        scope.launch {
            try {
                val last = Api.resumeOf(task.id)
                if (last.position_sec > 20 && mediaUrl != null) {
                    val resumeAt = (last.position_sec - 3).coerceAtLeast(0.0)
                    player.seekTo((resumeAt * 1000).toLong())
                    tracker.reset(resumeAt, last.effective_sec)
                }
            } catch (_: Exception) { }
            player.play()
        }
        onDispose {
            if (mediaUrl != null) report("pause")
            player.release()
        }
    }

    LaunchedEffect(task.id) {
        while (isActive) {
            delay(5_000)
            if (mediaUrl != null && player.isPlaying) {
                if (seekedFlag) tracker.reset(player.currentPosition / 1000.0, tracker.totalSec)
                report("progress")
                seekedFlag = false
            }
        }
    }

    // v8：视频完整看到结尾上报一次 ended，服务端据此累计「看两遍」。
    // 每 1 秒检测，不依赖 isPlaying（播完会停），只报一次避免连发。
    LaunchedEffect(task.id) {
        while (isActive) {
            delay(1_000)
            if (task.kind == "video" && mediaUrl != null && !endedReported
                    && player.duration != C.TIME_UNSET && player.duration > 0
                    && player.currentPosition >= player.duration - 1_000L) {
                endedReported = true
                report("ended")
            }
        }
    }

    LaunchedEffect(task.id) {
        while (isActive) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = if (player.duration == C.TIME_UNSET) 0L else player.duration
            isPlaying = player.isPlaying
            delay(250)
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) report("pause")
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // 连播：后端判定有效完成后，留 2 秒显示"已完成"，再切下一个任务。
    // 用户在这段时间按返回退出时，该协程随组合销毁自动取消；关掉开关也会取消待续播。
    LaunchedEffect(advancePending, autoNext) {
        if (advancePending && hasNext && autoNext) {
            delay(2_000)
            onNext()
        }
    }

    LaunchedEffect(speakerToast) {
        if (speakerToast != null) {
            delay(3500)
            speakerToast = null
        }
    }

    // 全屏播放中 5 秒无操作自动隐藏控件；暂停时常显；任意键重新唤出并重新计时
    LaunchedEffect(controlVisible, isPlaying, lastInteraction, fullscreen) {
        if (fullscreen && controlVisible && isPlaying) {
            delay(5_000)
            controlVisible = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    0f to Color(0xFF3A2013),
                    0.6f to Color(0xFF1E1008),
                    1f to Color(0xFF140A05),
                )
            )
            .onPreviewKeyEvent { e ->
                if (showSpeakerPanel) return@onPreviewKeyEvent false
                // 任意键唤出全屏控件并重新计时（与课外视频一致）
                if (e.type == KeyEventType.KeyDown) {
                    controlVisible = true
                    lastInteraction++
                }
                when (e.key) {
                    Key.DirectionLeft -> { seekBy(-10); true }
                    Key.DirectionRight -> { seekBy(10); true }
                    Key.DirectionUp -> {
                        if (task.kind == "audio") {
                            if (!showSpeakerPanel) {
                                if (player.isPlaying) player.pause()
                                showSpeakerPanel = true
                            }
                            true
                        } else { fullscreen = true; controlVisible = true; true }  // 视频：上键进全屏
                    }
                    Key.DirectionDown -> {
                        if (task.kind == "audio") {
                            if (!showSpeakerPanel) {
                                if (player.isPlaying) player.pause()
                                showSpeakerPanel = true
                            }
                            true
                        } else { fullscreen = false; controlVisible = true; true }  // 视频：下键退全屏
                    }
                    Key.DirectionCenter, Key.Enter, Key.Spacebar -> { togglePlay(); true }
                    Key.Back -> {
                        if (fullscreen) { fullscreen = false; controlVisible = true }  // 全屏时返回先退出全屏
                        else onClose()
                        true
                    }
                    else -> false
                }
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            // 全屏时隐藏窗口态顶栏与控制区，画面铺满；退出全屏后恢复
            if (!fullscreen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = d(48), vertical = d(20)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(18)),
                ) {
                    OvButton("‹", d(56)) { onClose() }
                    Column(Modifier.weight(1f)) {
                        Text(
                            task.title,
                            color = TextPrimary, fontSize = t(30), fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${if (task.kind == "audio") "听力" else "视频"} · ${task.duration_min} 分钟" +
                                if (position > 0 && duration > 0) " · 已看 ${(position * 100 / duration)}%" else "",
                            color = Txt3, fontSize = t(22),
                        )
                    }
                    // 设计稿 #ov-player 的全屏按钮：进入全屏播放（音频无画面，保持窗口态不提供）
                    if (task.kind != "audio") {
                        OvButton("⤢", d(56)) { fullscreen = true; controlVisible = true }
                    }
                }
            }

            Box(
                Modifier
                    .then(
                        if (fullscreen) Modifier.fillMaxSize()
                        else Modifier
                            .fillMaxWidth()
                            .height(d(360))
                            .padding(horizontal = d(48))
                            .clip(RoundedCornerShape(d(26)))
                    )
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (mediaUrl == null) {
                    Text(
                        "播放失败：当前环境没有可播放的媒体地址",
                        color = Rose, fontSize = t(28), textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = d(40)),
                    )
                } else {
                    AndroidView(
                        factory = { c ->
                            PlayerView(c).apply {
                                useController = false
                                this.player = player
                            }
                        },
                        // 连播切换 taskId 后 player 会重建，必须把新实例重新绑到同一个 PlayerView，
                        // 否则画面仍指向已释放的旧 player：声音正常但没有画面。
                        update = { view ->
                            if (view.player != player) {
                                view.player = null
                                view.player = player
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // 窗口态角标：全屏时由顶部遮罩的标题代替
                if (!fullscreen) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(d(24))
                            .clip(RoundedCornerShape(d(999)))
                            .background(Color(0x990F0704))
                            .padding(horizontal = d(22), vertical = d(10)),
                    ) {
                        Text(
                            if (task.kind == "audio") "听力" else "视频",
                            color = TextPrimary, fontSize = t(22), fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // 全屏态浮层：与课外视频 VideoFullScreen 同款——渐变遮罩 + 控件自动淡出 + 按键提示
                if (fullscreen) {
                    // 顶部：退出提示（可点）+ 关闭按钮 + 标题 + 时间，随控件淡出
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .alpha(controlAlpha)
                            .background(
                                Brush.verticalGradient(
                                    0f to Color(0xCC000000),
                                    1f to Color.Transparent,
                                )
                            )
                            .padding(horizontal = d(48), vertical = d(36)),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(d(999)))
                                    .background(Color(0x99211510))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { fullscreen = false; controlVisible = true },
                            ) {
                                Text(
                                    "退出全屏 · 按返回键",
                                    color = TextPrimary, fontSize = t(24),
                                    modifier = Modifier.padding(horizontal = d(20), vertical = d(10)),
                                )
                            }
                            SpacerW(d(20))
                            OvButton("‹", d(52)) { onClose() }  // 关闭播放器
                        }
                        SpacerH(d(20))
                        Text(
                            task.title,
                            color = TextPrimary, fontSize = t(46), fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            mmss(position) + " / " + mmss(duration),
                            color = TextPrimary, fontSize = t(26),
                            modifier = Modifier.padding(top = d(8)),
                        )
                    }

                    // 底部：播放状态 + 按键提示，随控件淡出
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .alpha(controlAlpha)
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to Color(0xCC000000),
                                )
                            )
                            .padding(horizontal = d(48), vertical = d(32)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            (if (isPlaying) "⏸ 播放中" else "▶ 已暂停") +
                                "    左右键 ±10 秒    确定键 播放/暂停    返回键 退出全屏" +
                                (if (autoNext) "" else "    · 连播已关"),
                            color = TextPrimary, fontSize = t(24),
                        )
                    }
                }
            }

            if (!fullscreen) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = d(48), end = d(48), top = d(18), bottom = d(24)),
                verticalArrangement = Arrangement.spacedBy(d(16)),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(18)),
                ) {
                    Text(mmss(position), color = TextSecondary, fontSize = t(22))
                    Slider(
                        value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                        onValueChange = { frac ->
                            if (duration > 0) {
                                player.seekTo((duration * frac).toLong())
                                seekedFlag = true
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = Amber,
                            activeTrackColor = OrangeHi,
                            inactiveTrackColor = Color(0x33FFE7C8),
                        ),
                    )
                    Text(mmss(duration), color = TextSecondary, fontSize = t(22))
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OvButton("↺", d(64)) { seekBy(-10) }
                    SpacerW(d(22))
                    Box(
                        Modifier
                            .size(d(84))
                            .clip(RoundedCornerShape(d(999)))
                            .background(
                                Brush.verticalGradient(listOf(CtaHi, CtaLo))
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { togglePlay() },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isPlaying) "❚❚" else "▶",
                            color = Ink, fontSize = t(34), fontWeight = FontWeight.Bold,
                        )
                    }
                    SpacerW(d(22))
                    OvButton("↻", d(64)) { seekBy(10) }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("倍速", color = Txt3, fontSize = t(22), modifier = Modifier.width(d(260)))
                    Row(horizontalArrangement = Arrangement.spacedBy(d(14))) {
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { rate ->
                            TvChip(
                                text = "${rate}x",
                                selected = speed == rate,
                            ) {
                                speed = rate
                                player.playbackParameters = PlaybackParameters(rate)
                                speakerToast = if (rate > 1.5f) "超过 1.5x 不计入有效时长" else "倍速 ${rate}x"
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        "这段学得怎么样？\n（影响下次复习间隔）",
                        color = Txt3, fontSize = t(22), modifier = Modifier.width(d(260)),
                    )
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(d(18)),
                    ) {
                        MasteryCard("不熟悉", "明天再复习", "hard", mastery) { submitMastery(it) }
                        MasteryCard("一般", "2 天后复习", "normal", mastery) { submitMastery(it) }
                        MasteryCard("熟练", "4 天后复习", "easy", mastery) { submitMastery(it) }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(d(18)),
                ) {
                    ActionButton("停止小爱") {
                        scope.launch {
                            val r = runCatching { Api.stopSpeaker(all = false) }.getOrNull()
                            speakerToast = if (r?.ok == true) "已停止小爱播放" else "停止失败或设备不在线"
                        }
                    }
                    ActionButton("完成本次学习", primary = true) {
                        scope.launch {
                            runCatching {
                                Api.studyLog(
                                    StudyLogBody(
                                        profile_id = Prefs.profileId,
                                        date = todayLocal(),
                                        task_id = task.id,
                                        action = "complete",
                                        mastery = mastery,
                                    ),
                                )
                            }
                            report("complete")
                        }
                        completedUi = true
                        speakerToast = "已记录本次学习"
                    }
                }
                Text(
                    "视频有效播放 ≥90% 自动完成，拖动与 >1.5x 倍速不计入",
                    color = Txt3, fontSize = t(20), textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            } // if (!fullscreen) 控制区
        }

        if (completedUi) {
            Text(
                "已完成（后端判定）",
                color = Green, fontSize = t(22),
                modifier = Modifier.align(Alignment.TopEnd).padding(d(48), d(120)),
            )
        }
        if (showSpeakerPanel) {
            SpeakerPanel(
                taskId = task.id,
                onToast = { speakerToast = it },
                onClose = { showSpeakerPanel = false },
            )
        }
        speakerToast?.let { msg ->
            Text(
                msg,
                color = TextPrimary,
                fontSize = t(22),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = d(64))
                    .clip(RoundedCornerShape(d(999)))
                    .background(Green)
                    .padding(horizontal = d(28), vertical = d(14)),
            )
        }
    }
}

@Composable
private fun OvButton(text: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(d(18)))
            .background(Panel2)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = TextSecondary, fontSize = t(28), fontWeight = FontWeight.Bold) }
}

@Composable
private fun SpacerW(width: androidx.compose.ui.unit.Dp) = Box(Modifier.width(width))

@Composable
private fun SpacerH(height: androidx.compose.ui.unit.Dp) = Box(Modifier.height(height))

@Composable
private fun RowScope.MasteryCard(
    title: String,
    sub: String,
    value: String,
    current: String?,
    onClick: (String) -> Unit,
) {
    val selected = current == value
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(d(20)))
            .background(if (selected) Color(0x24FFAB5E) else Panel2)
            .then(
                if (selected) Modifier.background(
                    FocusOrange.copy(alpha = 0.2f), RoundedCornerShape(d(20)),
                ) else Modifier
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onClick(value) },
            )
            .padding(horizontal = d(22), vertical = d(18)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(d(4)),
    ) {
        Text(title, color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold)
        Text(sub, color = Txt3, fontSize = t(19))
    }
}

@Composable
private fun RowScope.ActionButton(text: String, primary: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .weight(1f)
            .height(d(64))
            .clip(RoundedCornerShape(d(18)))
            .background(if (primary) Brush.verticalGradient(listOf(CtaHi, CtaLo)) else Brush.verticalGradient(listOf(Panel2, Panel2)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (primary) Ink else TextSecondary,
            fontSize = t(24),
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun mmss(ms: Long): String {
    val sec = ms / 1000
    return "%02d:%02d".format(sec / 60, sec % 60)
}
