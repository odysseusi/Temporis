package com.temporis.tv.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.temporis.tv.data.Api
import com.temporis.tv.data.DocumentProgressBody
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.todayLocal
import com.temporis.tv.domain.PageDwellTracker
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 服务端页图阅读器（唯一阅读链路）。
 * TV 4K 横屏「一次只看一页 + 全屏」，遥控器 ◀▶ 逐页翻，▲▼/OK 切换全屏，返回退出。
 * 页图 /api/books/page + 预取下一页；PageDwellTracker ≥3s 有效页；续读合并历史 page_ms。
 */
private const val PAGE_W = 1920 // 服务端上限 1920
private const val SPREAD = 1

@Composable
fun ReaderScreen(
    path: String,
    title: String,
    taskId: Int?,
    onClose: () -> Unit,
    /** RootNav 顶层的按键入口：即使焦点被内容区抢走，遥控器也能翻页。 */
    keyBridge: androidx.compose.runtime.MutableState<(androidx.compose.ui.input.key.KeyEvent) -> Boolean>? = null,
) {
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    var page by remember { mutableIntStateOf(1) }
    var total by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completedUi by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var fullscreen by remember { mutableStateOf(true) }
    var keyHint by remember { mutableStateOf<String?>(null) }
    val cache = remember { HashMap<Int, android.graphics.Bitmap>() }
    val tracker = remember(path) { PageDwellTracker() }

    /** 单页模式：当前可见页就是 page。 */
    fun visiblePages(p: Int = page): List<Int> = listOf(p)

    fun report() {
        val tid = taskId ?: return
        scope.launch {
            try {
                val resp = Api.reportDocument(
                    DocumentProgressBody(
                        profile_id = Prefs.profileId,
                        task_id = tid,
                        date = todayLocal(),
                        page = page,
                        total_pages = total,
                        page_ms = tracker.snapshot().mapKeys { it.key.toString() }
                            .mapValues { (_, v) -> v.toInt() },
                        event = "progress",
                    ),
                )
                if (resp.completed) completedUi = true
            } catch (_: Exception) { }
        }
    }

    /** 单页模式：页码直接落在目标页。 */
    fun normalize(p: Int): Int = p.coerceIn(1, total.coerceAtLeast(1))

    fun goto(n: Int) {
        if (total <= 0) return
        val t = normalize(n)
        if (t == page) return
        page = t
        tracker.onPages(listOf(t))
        report()
        bitmap = cache[t]
        if (bitmap == null) loading = true
    }

    /** 阅读器按键统一入口：左右翻页、上下/OK 切全屏、返回退出。 */
    fun handleReaderKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        return when (e.key) {
            Key.DirectionLeft -> { goto(page - SPREAD); keyHint = "上一页"; true }
            Key.DirectionRight -> { goto(page + SPREAD); keyHint = "下一页"; true }
            Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter, Key.Enter -> {
                fullscreen = !fullscreen
                keyHint = if (fullscreen) "全屏" else "退出全屏"
                true
            }
            else -> false
        }
    }

    // 把按键处理器注册到 RootNav 顶层；退出时注销，避免影响其它页面。
    // rememberUpdatedState 保证顶层拿到的 lambda 始终看到最新 page/fullscreen。
    val latestKeyHandler = rememberUpdatedState({ e: androidx.compose.ui.input.key.KeyEvent -> handleReaderKey(e) })
    DisposableEffect(keyBridge) {
        keyBridge?.value = { latestKeyHandler.value(it) }
        onDispose { keyBridge?.value = { false } }
    }

    suspend fun ensurePage(p: Int) {
        if (p < 1 || p > total || cache[p] != null) return
        try {
            val r = Api.fetchPage(path, p, PAGE_W)
            BitmapFactory.decodeByteArray(r.bytes, 0, r.bytes.size)?.let { cache[p] = it }
        } catch (e: Exception) {
            error = e.message ?: "页面加载失败"
        }
    }

    // 覆盖层必须自己拿焦点：否则 D-pad 事件只会送给背后的侧栏，阅读器收不到左右键。
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    LaunchedEffect(keyHint) {
        if (keyHint != null) {
            delay(1600)
            keyHint = null
        }
    }

    LaunchedEffect(path) {
        loading = true
        try {
            var start = 1
            if (taskId != null) {
                try {
                    val p = Api.docProgressOf(taskId)
                    if (p.page > 1) start = p.page
                    if (p.page_ms.isNotEmpty()) {
                        val merged = p.page_ms.mapKeys { (k, _) -> k.toIntOrNull() ?: 0 }
                            .mapValues { (_, v) -> v.toLong() }
                        tracker.merge(merged)
                    }
                } catch (_: Exception) { }
            }
            val first = Api.fetchPage(path, start, PAGE_W)
            total = first.totalPages
            start = normalize(start)
            page = start
            tracker.onPages(listOf(start))
            BitmapFactory.decodeByteArray(first.bytes, 0, first.bytes.size)?.let {
                cache[start] = it
                bitmap = it
            }
            loading = false
        } catch (e: Exception) {
            error = e.message ?: "页面加载失败"
            loading = false
        }
    }

    LaunchedEffect(page, total) {
        if (total <= 0) return@LaunchedEffect
        val views = visiblePages(page)
        loading = true
        views.forEach { ensurePage(it) }
        bitmap = cache[page]
        loading = false
        // 预取下一跨页：翻页时立即出图
        ensurePage(page + SPREAD)
        ensurePage(page + SPREAD + 1)
    }

    DisposableEffect(path) { onDispose { report() } }
    BackHandler { onClose() }

    val effective = tracker.effectivePages()
    val progress = if (total > 0) effective.toFloat() / total else 0f

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable(true)
            .background(
                Brush.radialGradient(
                    0f to Color(0xFF3A2013),
                    0.6f to Color(0xFF1E1008),
                    1f to Color(0xFF140A05),
                )
            )
            .onPreviewKeyEvent { handleReaderKey(it) },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (!fullscreen) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = d(48), vertical = d(28)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(18)),
                ) {
                    OvIconButton("‹") { onClose() }
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            color = TextPrimary, fontSize = t(30), fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "绘本 · 第 $page / $total 页 · 已读 $effective 页有效",
                            color = Txt3, fontSize = t(22),
                        )
                    }
                    OvIconButton("＋") {
                        zoom = when (zoom) {
                            1f -> 1.25f
                            1.25f -> 1.5f
                            else -> 1f
                        }
                    }
                    OvIconButton("⤢") { fullscreen = !fullscreen }
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (fullscreen) Modifier else Modifier.padding(horizontal = d(48))),
                contentAlignment = Alignment.Center,
            ) {
                val current = bitmap
                when {
                    error != null && current == null -> Text(
                        "加载失败：$error", color = Color(0xFFF2685A), fontSize = t(28),
                    )
                    current != null -> Image(
                        bitmap = current.asImageBitmap(),
                        contentDescription = "第 $page 页",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (fullscreen) Modifier else Modifier.clip(RoundedCornerShape(d(24))))
                            .graphicsLayer(scaleX = zoom, scaleY = zoom),
                    )
                    loading -> CircularProgressIndicator(color = Amber)
                }
            }

            if (!fullscreen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = d(48), end = d(48), top = d(24), bottom = d(36)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(32)),
                ) {
                    Text("有效 $effective / $total 页", color = TextSecondary, fontSize = t(22))
                    Box(
                        Modifier
                            .weight(1f)
                            .height(d(12))
                            .clip(RoundedCornerShape(d(999)))
                            .background(Color(0x55140A04)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress.coerceIn(0f, 1f))
                                .height(d(12))
                                .clip(RoundedCornerShape(d(999)))
                                .background(Brush.horizontalGradient(listOf(CtaHi, Violet))),
                        )
                    }
                    Text("第 $page / $total 页", color = TextSecondary, fontSize = t(22))
                    Row(horizontalArrangement = Arrangement.spacedBy(d(16))) {
                        OvIconButton("‹") { goto(page - SPREAD) }
                        OvIconButton("›") { goto(page + SPREAD) }
                    }
                    Text(
                        "◀ ▶ 翻一页 · ▲▼/OK 全屏 · 返回退出",
                        color = Txt3, fontSize = t(20),
                    )
                }
            }
        }

        if (completedUi) {
            Text(
                "已完成（后端判定）",
                color = Green, fontSize = t(22),
                modifier = Modifier.align(Alignment.TopEnd).padding(d(48), d(120)),
            )
        }
        keyHint?.let { msg ->
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = d(36))
                    .clip(RoundedCornerShape(d(999)))
                    .background(Color(0x99000000))
                    .padding(horizontal = d(28), vertical = d(12)),
            ) {
                Text(msg, color = TextPrimary, fontSize = t(24))
            }
        }
    }
}

@Composable
private fun OvIconButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(d(56))
            .clip(RoundedCornerShape(d(18)))
            .background(Panel2, RoundedCornerShape(d(18)))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = TextSecondary, fontSize = t(30), fontWeight = FontWeight.Bold)
    }
}
