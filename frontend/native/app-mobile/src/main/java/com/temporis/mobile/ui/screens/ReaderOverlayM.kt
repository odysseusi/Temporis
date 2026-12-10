package com.temporis.mobile.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.ui.theme.skin
import com.temporis.tv.data.Api
import com.temporis.tv.data.DocumentProgressBody
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.todayLocal
import com.temporis.tv.domain.PageDwellTracker
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 服务端页图阅读器（手机触屏版）· 对齐 clay-keep.html 第 16 屏（黏土暖橙）：
 * 顶栏返回圆钮 + 「绘本 · 第 N/M 页」胶囊 → 书名/副标 → 圆角 stage 页卡（页码角标 + ⤢ 全屏）
 * → 有效页进度轨（★ 旋钮 + 🌱）→ 「翻到下一页」CTA → 底部 dock；点画面右上角进整屏全屏阅读。
 *
 * 保留原链路：页图 /api/books/page（X-Total-Pages）、预取下 2 页、PageDwellTracker（≥3s/页计有效页）、
 * 翻页与退出都上报 page_ms 快照、续读恢复页码并合并历史；自由阅读（taskId=null）只本地统计不上报。
 */
private const val PAGE_W = 1080

/* 阅读层是固定深色层：浅色皮肤（paper）仍用暖棕底 + 浅字；深色皮肤跟随肤色。 */
private val InkWhite: Color @Composable get() = if (skin.isLight) Color(0xFFFFFBF2) else skin.white
private val WarmSub: Color @Composable get() = if (skin.isLight) Color(0xFFE7C9A3) else skin.sub
private val WarmDim: Color @Composable get() = if (skin.isLight) Color(0xFFC9A17A) else skin.dim
private val ChipBg: Color @Composable get() = skin.orange.copy(alpha = 0.16f)
private val ChipLine: Color @Composable get() = skin.orangeHi.copy(alpha = 0.30f)
private val ChipInk: Color @Composable get() = if (skin.isLight) Color(0xFFFFE6C6) else skin.orangeHi
private val StageBg: Color @Composable get() = if (skin.isLight) Color(0xFF24120A) else skin.panelB
private val TrackBg: Color @Composable get() = Color.Black.copy(alpha = 0.55f)
private val CtaBrush: Brush @Composable get() =
    Brush.verticalGradient(listOf(skin.orangeHi, skin.orange))
private val TrackBrush: Brush @Composable get() =
    Brush.horizontalGradient(listOf(skin.orange, skin.orangeHi))

@Composable
fun ReaderOverlay(path: String, title: String, taskId: Int?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(1) }
    var total by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var completedUi by remember { mutableStateOf(false) }
    var effective by remember { mutableIntStateOf(0) }
    var fullscreen by remember { mutableStateOf(false) }
    val cache = remember { LinkedHashMap<Int, android.graphics.Bitmap>() }
    val tracker = remember(path) { PageDwellTracker() }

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
            } catch (_: Exception) { /* 翻页/退出再补 */ }
        }
    }

    fun goto(n: Int) {
        if (total <= 0) return
        val t = n.coerceIn(1, total)
        if (t == page) return
        page = t
        tracker.onPage(t)
        report()
        val next = cache[t]
        bitmap = next
        loading = next == null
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
                        tracker.merge(p.page_ms.mapKeys { (k, _) -> k.toIntOrNull() ?: 0 }
                            .mapValues { (_, v) -> v.toLong() })
                    }
                } catch (_: Exception) { /* 无历史从头读 */ }
            }
            val first = Api.fetchPage(path, start, PAGE_W)
            total = first.totalPages
            page = start
            tracker.onPage(start)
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

    // 当前页补载 + 预取下两页
    LaunchedEffect(page, total) {
        if (total <= 0) return@LaunchedEffect
        if (cache[page] == null) {
            try {
                val r = Api.fetchPage(path, page, PAGE_W)
                BitmapFactory.decodeByteArray(r.bytes, 0, r.bytes.size)?.let {
                    cache[page] = it
                    bitmap = it
                }
            } catch (e: Exception) {
                error = e.message
            }
            loading = false
        }
        for (nxt in page + 1..page + 2) {
            if (nxt <= total && cache[nxt] == null) {
                try {
                    val r = Api.fetchPage(path, nxt, PAGE_W)
                    BitmapFactory.decodeByteArray(r.bytes, 0, r.bytes.size)?.let { cache[nxt] = it }
                } catch (_: Exception) { /* 预取静默 */ }
            }
        }
    }

    // 有效页计数实时刷新（≥3s/页，与上报同口径）
    LaunchedEffect(Unit) {
        while (true) {
            effective = tracker.effectivePages()
            delay(1000)
        }
    }

    DisposableEffect(path) { onDispose { report() } }
    BackHandler {
        if (fullscreen) fullscreen = false else onClose()
    }

    // 阅读层是沉浸深色层：深色皮肤跟随肤色氛围，浅色皮肤保持暖棕（保证书页对比）
    val readerBg = if (skin.isLight) {
        listOf(Color(0xFF6B3A1C), Color(0xFF40220F), Color(0xFF2A150A))
    } else {
        listOf(skin.bg2, skin.bg1, skin.bg0)
    }
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(
                Brush.radialGradient(
                    colors = readerBg,
                    center = Offset(size.width * 0.6f, 0f),
                    radius = size.height * 0.95f,
                )
            )
        }
    ) {
        if (fullscreen) {
            FullscreenReader(
                bitmap = bitmap,
                loading = loading,
                error = error,
                page = page,
                total = total,
                effective = effective,
                title = title,
                onBack = { fullscreen = false },
                onPrev = { goto(page - 1) },
                onNext = { goto(page + 1) },
            )
        } else {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Column(Modifier.weight(1f).padding(start = 19.dp, end = 19.dp)) {
                    // ── 顶栏：返回圆钮 + 绘本页码胶囊 ──
                    Row(
                        Modifier.fillMaxWidth().padding(top = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).background(ChipBg)
                                .border(1.dp, ChipLine, CircleShape).clickable { onClose() },
                            contentAlignment = Alignment.Center,
                        ) { Text("←", color = ChipInk, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.weight(1f))
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp)).background(ChipBg)
                                .border(1.dp, ChipLine, RoundedCornerShape(999.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BookGlyph(Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "绘本 · 第 $page/${if (total > 0) "$total" else "–"} 页",
                                color = ChipInk, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // ── 书名 + 副标 ──
                    Text(
                        title.ifBlank { "绘本" }, color = InkWhite, fontSize = 23.sp,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        "$page / ${if (total > 0) "$total" else "–"} 页 · 已读 $effective 页有效 · "
                            + "每页停留 >3s 计入有效页" + if (completedUi) " · 已完成" else "",
                        color = if (completedUi) Color(0xFFA9D48E) else WarmSub,
                        fontSize = 13.sp, modifier = Modifier.padding(top = 5.dp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )

                    // ── stage：圆角页卡（点左 3/10 上一页、右 7/10 下一页，横滑 60px 翻页）──
                    Box(
                        Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)
                            .clip(RoundedCornerShape(23.dp)).background(StageBg),
                    ) {
                        val bmp = bitmap
                        when {
                            bmp != null -> Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "第 $page 页",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            error != null -> Text(
                                "加载失败：$error", color = Color(0xFFF2685A), fontSize = 14.sp,
                                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                            )
                            loading -> CircularProgressIndicator(
                                color = ChipInk, modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        var dragX by remember { mutableFloatStateOf(0f) }
                        Row(
                            Modifier.fillMaxSize().pointerInput(Unit) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        if (dragX < -60f) goto(page + 1) else if (dragX > 60f) goto(page - 1)
                                        dragX = 0f
                                    },
                                    onHorizontalDrag = { _, dx -> dragX += dx },
                                )
                            },
                        ) {
                            Box(Modifier.weight(0.3f).fillMaxSize().clickable { goto(page - 1) })
                            Box(Modifier.weight(0.7f).fillMaxSize().clickable { goto(page + 1) })
                        }

                        // 左下页码角标
                        if (total > 0) {
                            Text(
                                "第 $page 页", color = ChipInk, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)
                                    .clip(RoundedCornerShape(999.dp)).background(Color(0x992A1709))
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                        // 右上全屏钮
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(12.dp).size(38.dp).clip(CircleShape)
                                .background(Color(0x80281A10))
                                .border(1.dp, Color(0x4DFFE1BE), CircleShape)
                                .clickable { fullscreen = true },
                            contentAlignment = Alignment.Center,
                        ) { Text("⤢", color = ChipInk, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                    }

                    // ── 有效页进度轨：大数字 + 金橙轨道 + ★ 旋钮 + 🌱 ──
                    ProgressTrack(
                        page = page, total = total, effective = effective,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )

                    // ── CTA：翻到下一页 ──
                    Box(
                        Modifier.fillMaxWidth().padding(top = 12.dp).height(51.dp)
                            .clip(RoundedCornerShape(999.dp)).background(CtaBrush)
                            .clickable { if (page < total || total == 0) goto(page + 1) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (total > 0 && page >= total) "已是最后一页" else "翻到下一页",
                            color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                        )
                        Box(
                            Modifier.align(Alignment.CenterEnd).padding(end = 9.dp).size(38.dp)
                                .clip(CircleShape).background(Color(0x59FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) { Text("›", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                DemoDock(selected = 1, onSelect = { onClose() })
            }
        }
    }
}

/** 有效页进度轨：左侧「已读有效页/总页数」，轨道按当前页铺满，★ 金旋钮跟随，右侧 🌱。 */
@Composable
private fun ProgressTrack(page: Int, total: Int, effective: Int, modifier: Modifier = Modifier) {
    val frac = if (total > 0) (page.toFloat() / total).coerceIn(0f, 1f) else 0f
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text("$effective", color = InkWhite, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(
            "/${if (total > 0) "$total" else "–"} 有效", color = WarmDim, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, maxLines = 1,
        )
        Spacer(Modifier.width(14.dp))
        BoxWithConstraints(Modifier.weight(1f).height(30.dp), contentAlignment = Alignment.CenterStart) {
            val knobSize = 30.dp
            val knobX = (maxWidth - knobSize) * frac
            Box(
                Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(999.dp))
                    .background(TrackBg).border(1.dp, skin.orangeHi.copy(alpha = 0.22f), RoundedCornerShape(999.dp)),
            ) {
                if (frac > 0f) {
                    Box(
                        Modifier.fillMaxWidth(frac).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp)).background(TrackBrush),
                    )
                }
            }
            Box(
                Modifier.offset(x = knobX).size(knobSize).clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFD34E), Color(0xFFE89A18))))
                    .border(1.dp, Color(0x66FFF3D2), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("★", color = Color(0xFF7A4A0B), fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(ChipBg)
                .border(1.dp, Color(0x40FFE1BE), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("🌱", fontSize = 17.sp) }
    }
}

/** 整屏全屏阅读（demo #fsReader）：竖屏 contain 铺满，顶部返回/标题/「竖屏」标，底部有效页进度。 */
@Composable
private fun FullscreenReader(
    bitmap: android.graphics.Bitmap?,
    loading: Boolean,
    error: String?,
    page: Int,
    total: Int,
    effective: Int,
    title: String,
    onBack: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color(0xFF160B05))) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "第 $page 页（全屏）",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            error != null -> Text(
                "加载失败：$error", color = Color(0xFFF2685A), fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center).padding(20.dp),
            )
            loading -> CircularProgressIndicator(
                color = ChipInk, modifier = Modifier.align(Alignment.Center),
            )
        }

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(0.3f).fillMaxSize().clickable { onPrev() })
            Box(Modifier.weight(0.7f).fillMaxSize().clickable { onNext() })
        }

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(ChipBg)
                    .border(1.dp, ChipLine, CircleShape).clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) { Text("←", color = ChipInk, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Text(
                "$title · 第 $page/${if (total > 0) "$total" else "–"} 页", color = InkWhite,
                fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.clip(RoundedCornerShape(999.dp)).background(ChipBg)
                    .border(1.dp, ChipLine, RoundedCornerShape(999.dp))
                    .padding(horizontal = 13.dp, vertical = 7.dp),
            ) { Text("竖屏", color = ChipInk, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .padding(start = 19.dp, end = 19.dp, bottom = 16.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(999.dp))
                    .background(Color(0x38FFFFFF)),
            ) {
                if (total > 0) {
                    Box(
                        Modifier.fillMaxWidth((page.toFloat() / total).coerceIn(0f, 1f))
                            .fillMaxHeight().clip(RoundedCornerShape(999.dp)).background(TrackBrush),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 7.dp)) {
                Text("$effective/$total 有效", color = WarmSub, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text("第 $page 页", color = WarmSub, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** 绘本线性小图标（clay-keep.html `.unit svg` 的两页书）。 */
@Composable
private fun BookGlyph(modifier: Modifier) {
    val ink = ChipInk
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val w = 2f * s
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color = ink,
            start = Offset(x1 * s, y1 * s),
            end = Offset(x2 * s, y2 * s),
            strokeWidth = w,
        )
        line(4f, 5f, 4f, 19f); line(4f, 19f, 11f, 19f)
        line(11f, 19f, 11f, 5f); line(11f, 5f, 4f, 5f)
        line(13f, 5f, 13f, 19f); line(13f, 19f, 20f, 19f)
        line(20f, 19f, 20f, 5f); line(20f, 5f, 13f, 5f)
    }
}
