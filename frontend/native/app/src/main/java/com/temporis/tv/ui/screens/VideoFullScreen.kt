package com.temporis.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.temporis.tv.data.Api
import com.temporis.tv.data.Prefs
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * 课外视频全屏播放器：点击视频直接全屏，返回键退出全屏回到文件夹。
 * D-pad 左右 ±10 秒，OK 播放/暂停。不写学习记录（自由观看，不属于课表任务）。
 */
@Composable
fun VideoFullScreen(
    path: String,
    title: String,
    onNext: () -> Unit = {},
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    // 每次打开全屏播放器读取最新偏好；关掉开关后播完停在本条，不自动下一集
    val autoNext = Prefs.autoNext
    var isPlaying by remember { mutableStateOf(true) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }
    var controlVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    val controlAlpha by animateFloatAsState(
        targetValue = if (controlVisible) 1f else 0f,
        label = "controlAlpha",
    )

    val player = remember(path) {
        ExoPlayer.Builder(ctx).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            setMediaItem(MediaItem.fromUri(Api.videoStreamUrl(path)))
            playWhenReady = true
            prepare()
        }
    }

    // 连播：开关开启时，监听播放结束自动切到当前文件夹的下一个视频
    DisposableEffect(path, autoNext) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (autoNext && playbackState == Player.STATE_ENDED) onNext()
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(path) {
        while (isActive) {
            position = if (player.duration == C.TIME_UNSET) 0L else player.currentPosition
            duration = if (player.duration == C.TIME_UNSET) 0L else player.duration
            isPlaying = player.isPlaying
            delay(500)
        }
    }

    // 播放中 5 秒无操作自动隐藏控件；暂停时常显；任意键重新唤出并重新计时
    LaunchedEffect(controlVisible, isPlaying, lastInteraction) {
        if (controlVisible && isPlaying) {
            delay(5_000)
            controlVisible = false
        }
    }

    BackHandler { onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black)
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown) {
                    controlVisible = true
                    lastInteraction++
                }
                when (e.key) {
                    Key.DirectionLeft -> {
                        player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                        controlVisible = true
                        true
                    }
                    Key.DirectionRight -> {
                        val d = if (player.duration == C.TIME_UNSET) Long.MAX_VALUE else player.duration
                        player.seekTo((player.currentPosition + 10_000).coerceAtMost(d))
                        controlVisible = true
                        true
                    }
                    Key.Enter, Key.DirectionCenter -> {
                        if (player.isPlaying) player.pause() else player.play()
                        controlVisible = true
                        true
                    }
                    else -> false
                }
            },
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                }
            },
            // 下一集时 path 变化会重建 player，需重新绑定到现有 PlayerView，否则只剩声音
            update = { view ->
                if (view.player != player) {
                    view.player = null
                    view.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            Modifier
                .fillMaxWidth()
                .alpha(controlAlpha)
                .background(
                    Brush.verticalGradient(
                        0f to androidx.compose.ui.graphics.Color(0xCC000000),
                        1f to androidx.compose.ui.graphics.Color.Transparent,
                    ),
                )
                .padding(horizontal = d(48), vertical = d(36)),
        ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "退出全屏 · 按返回键",
                        color = TextPrimary,
                        fontSize = t(24),
                        modifier = Modifier
                            .background(
                                androidx.compose.ui.graphics.Color(0x99211510),
                                RoundedCornerShape(d(999)),
                            )
                            .padding(horizontal = d(20), vertical = d(10)),
                    )
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(d(20)))
                Text(
                    title,
                    color = TextPrimary,
                    fontSize = t(46),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            Text(
                formatTime(position) + " / " + formatTime(duration),
                color = TextPrimary,
                fontSize = t(26),
                modifier = Modifier.padding(top = d(8)),
            )
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .alpha(controlAlpha)
                .background(
                    Brush.verticalGradient(
                        0f to androidx.compose.ui.graphics.Color.Transparent,
                        1f to androidx.compose.ui.graphics.Color(0xCC000000),
                    ),
                )
                .padding(horizontal = d(48), vertical = d(32)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (if (isPlaying) "⏸ 播放中" else "▶ 已暂停") + "    左右键 ±10 秒    确定键 播放/暂停    返回键 退出全屏" +
                    (if (autoNext) "" else "    · 连播已关"),
                color = TextPrimary,
                fontSize = t(24),
            )
        }
    }
}

private fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format("%02d:%02d", s / 60, s % 60)
}
