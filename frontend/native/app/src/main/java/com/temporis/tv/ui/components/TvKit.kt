package com.temporis.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.temporis.tv.BuildConfig
import com.temporis.tv.R
import com.temporis.tv.data.Api
import com.temporis.tv.data.Prefs
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.Bg
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.CtaLo
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.OrangeHi
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.Panel3
import com.temporis.tv.ui.theme.RailBg
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Txt4
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.VioletDeep
import com.temporis.tv.ui.theme.skin
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t

enum class Tab(val label: String) {
    Today("今日学习"), Books("绘本阅读"), Videos("课外视频"), Plan("学习计划"), Stats("学习记录"), Me("系统设置"),
}

/* ------------------------- 背景 / 焦点 ------------------------- */

@Composable
fun TvBackdrop() {
    val p = skin()
    Box(Modifier.fillMaxSize().background(p.bg)) {
        Image(
            painterResource(p.wallpaperRes),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // 遮罩：减轻到 0.10/0.18/0.52，让 4K 壁纸细节透出、整体更通透锐利；
        // 底部仍是深色调保证 dock/文字可读（深色皮肤 bgDeep 本身够深）。
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to p.bg.copy(alpha = 0.10f),
                    0.45f to p.bg.copy(alpha = 0.18f),
                    1f to p.bgDeep.copy(alpha = 0.52f),
                )
            )
        )
    }
}

/**
 * 内容区焦点：6px #FFAB5E 环 + 环外 8px 空隙 + 放大感，无 ripple（规范 §13.3）。
 * 放大感通过 drawBehind 绘制外扩的描边环实现，**不对组件本身做 graphicsLayer scale**——
 * scaleX/scaleY 会把整棵子树（含文字）栅格化成位图再放大，4K 屏上文字边缘发虚；
 * 只画外扩环可以让文字/图标始终保持原生矢量渲染，锐利不糊。
 */
@Composable
fun Modifier.tvFocusable(
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    shape: RoundedCornerShape? = null,
    focusRequester: FocusRequester? = null,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    val noRipple = remember { MutableInteractionSource() }
    val clipShape = shape ?: RoundedCornerShape(d(22))
    val focusColor = FocusOrange
    val ringGap = d(8)
    val ringStroke = d(6)
    val ringRadius = d(22)
    return this
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { focused = it.isFocused && enabled }
        .then(
            if (onClick != null) Modifier.clickable(
                interactionSource = noRipple,
                indication = null,
                onClick = onClick,
            ) else Modifier
        )
        .drawBehind {
            if (focused) {
                val gap = ringGap.toPx()
                val stroke = ringStroke.toPx()
                val radius = ringRadius.toPx()
                // 外扩 2× gap，视觉上等同卡片放大约 8%，但内容不缩放、文字保持锐利
                drawRoundRect(
                    color = focusColor,
                    topLeft = Offset(-gap, -gap),
                    size = Size(size.width + gap * 2, size.height + gap * 2),
                    cornerRadius = CornerRadius(radius + gap),
                    style = Stroke(width = stroke),
                )
            }
        }
        .clip(clipShape)
}

/* ------------------------- 左侧常驻竖栏 ------------------------- */

@Composable
fun TvRail(current: Tab, onSelect: (Tab) -> Unit) {
    var backendVersion by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        backendVersion = runCatching { Api.backendHealth().version }
            .getOrDefault("")
            .ifBlank { "未连接" }
    }
    Column(
        Modifier
            .width(d(261))
            .fillMaxHeight()
            // 侧栏自成一个焦点组，与右侧内容区隔离，避免焦点在两者间反复回跳
            .focusGroup()
            .background(RailBg)
            .padding(start = d(24), end = d(24), top = d(40), bottom = d(32)),
    ) {
        // logo 组合：按参考图叠放——T 图形放大压在 emporis 左上方，副标题对齐 T 竖笔
        Box(Modifier.fillMaxWidth().height(d(118))) {
            Image(
                painterResource(R.drawable.logo_temporis),
                contentDescription = null,
                modifier = Modifier.size(d(86)).offset(x = d(-4), y = d(0)),
                contentScale = ContentScale.Fit,
            )
            Text(
                "emporis",
                color = TextPrimary,
                fontSize = t(40),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.offset(x = d(56), y = d(24)),
            )
            Text(
                "LEARN IN RHYTHM",
                color = Txt3,
                fontSize = t(14),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.offset(x = d(22), y = d(92)),
            )
        }
        Spacer(Modifier.height(d(32)))
        Column(verticalArrangement = Arrangement.spacedBy(d(10))) {
            Tab.entries.forEach { tab ->
                var focused by remember { mutableStateOf(false) }
                val selected = tab == current
                // 焦点环参数在 Composable 上下文先算好，drawBehind 的 DrawScope lambda 里不能调用 d()/FocusOrange
                val focusRingColor = FocusOrange
                val ringStrokePx = d(5)
                val ringGapPx = d(4)
                val ringRadiusPx = d(20)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(tab) }
                        .drawBehind {
                            if (focused) {
                                val stroke = ringStrokePx.toPx()
                                val gap = ringGapPx.toPx()
                                val radius = ringRadiusPx.toPx()
                                drawRoundRect(
                                    color = focusRingColor,
                                    topLeft = Offset(-gap, -gap),
                                    size = Size(size.width + gap * 2, size.height + gap * 2),
                                    cornerRadius = CornerRadius(radius + gap),
                                    style = Stroke(width = stroke),
                                )
                            }
                        }
                        .background(
                            color = if (selected) Panel2 else if (focused) Panel3 else Color.Transparent,
                            shape = RoundedCornerShape(d(20)),
                        )
                        .padding(horizontal = d(16), vertical = d(18)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(14)),
                ) {
                    RailIcon(tab, if (selected) TextPrimary else Txt3)
                    Text(
                        tab.label,
                        color = if (selected || focused) TextPrimary else Txt3,
                        fontSize = t(26),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = d(12)),
            verticalArrangement = Arrangement.spacedBy(d(14)),
        ) {
            Text("局域网", color = Txt3, fontSize = t(24))
            Text(
                Prefs.serverUrl.removePrefix("http://").substringBefore(":"),
                color = TextSecondary, fontSize = t(24),
            )
            Text("TV 端 ${BuildConfig.VERSION_NAME}", color = Txt3, fontSize = t(20))
            Text("后台 $backendVersion", color = Txt3, fontSize = t(20))
        }
    }
}

@Composable
private fun RailIcon(tab: Tab, color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(d(32))) {
        val u = size.minDimension / 24f
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u),
            strokeWidth = 1.9f * u, cap = StrokeCap.Round,
        )
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float = 2f) = drawRoundRect(
            color = color,
            topLeft = Offset(x * u, y * u),
            size = Size(w * u, h * u),
            cornerRadius = CornerRadius(r * u),
            style = Stroke(1.9f * u),
        )
        when (tab) {
            Tab.Today -> {
                line(4f, 11f, 12f, 4f); line(12f, 4f, 20f, 11f)
                line(4f, 11f, 4f, 20f); line(20f, 11f, 20f, 20f); line(4f, 20f, 20f, 20f)
                line(10f, 20f, 10f, 14f); line(14f, 20f, 14f, 14f); line(10f, 14f, 14f, 14f)
            }
            Tab.Books -> { box(4f, 5f, 7f, 15f, 1f); box(13f, 5f, 7f, 15f, 1f) }
            Tab.Videos -> {
                box(2f, 6f, 20f, 12f, 3f)
                line(10f, 6f, 10f, 18f); line(10f, 6f, 14f, 9f); line(10f, 6f, 6f, 9f)
            }
            Tab.Plan -> {
                box(3f, 5f, 18f, 16f, 2f); line(8f, 3f, 8f, 7f); line(16f, 3f, 16f, 7f)
                line(3f, 10f, 21f, 10f)
            }
            Tab.Stats -> {
                line(2f, 20f, 22f, 20f)
                line(4f, 20f, 4f, 13f); line(10f, 20f, 10f, 5f)
                line(16f, 20f, 16f, 10f); line(22f, 20f, 22f, 15f)
            }
            Tab.Me -> {
                drawCircle(color, radius = 3.6f * u, center = Offset(12f * u, 8f * u), style = Stroke(1.9f * u))
                drawArc(
                    color = color,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(5f * u, 13f * u),
                    size = Size(14f * u, 12f * u),
                    style = Stroke(1.9f * u),
                )
            }
        }
    }
}

/* ------------------------- 页头 / 分组 / 卡片 ------------------------- */

@Composable
fun TvHead(
    hi: String,
    title: String,
    sub: String,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Column {
            Text(hi, color = Txt3, fontSize = t(24), modifier = Modifier.padding(bottom = d(6)))
            Box {
                Text(title, color = TextPrimary, fontSize = t(56), fontWeight = FontWeight.Bold, lineHeight = t(62))
            }
            HandUnderline(Modifier.padding(top = d(6)))
            if (sub.isNotBlank()) {
                Text(sub, color = TextSecondary, fontSize = t(24), modifier = Modifier.padding(top = d(10)))
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun HandUnderline(modifier: Modifier = Modifier) {
    val lineWidth = d(5)
    val underlineColor = OrangeHi
    androidx.compose.foundation.Canvas(
        modifier.size(width = d(360), height = d(10)),
    ) {
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(4f * size.width / 240f, 9f * size.height / 14f)
            cubicTo(
                50f * size.width / 240f, 4f * size.height / 14f,
                100f * size.width / 240f, 2f * size.height / 14f,
                154f * size.width / 240f, 3f * size.height / 14f,
            )
            cubicTo(
                184f * size.width / 240f, 3.5f * size.height / 14f,
                212f * size.width / 240f, 5f * size.height / 14f,
                236f * size.width / 240f, 7f * size.height / 14f,
            )
        }
        drawPath(p, underlineColor, style = Stroke(width = lineWidth.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun TvCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(d(24)))
            .background(
                CardBg,
                shape = RoundedCornerShape(d(24)),
            )
            .border(d(1), CardBorder, RoundedCornerShape(d(24)))
            .padding(d(28)),
    ) { content() }
}

@Composable
fun TvSection(title: String, sub: String = "") {
    Row(
        Modifier.fillMaxWidth().padding(start = d(2), top = d(36), bottom = d(18)),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(d(16)),
    ) {
        Text(title, color = TextPrimary, fontSize = t(40), fontWeight = FontWeight.Bold)
        if (sub.isNotBlank()) Text(sub, color = Txt3, fontSize = t(24))
    }
}

@Composable
fun TvChip(text: String, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val mod = Modifier
        .then(if (onClick != null) Modifier.tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(999))) else Modifier)
        .background(
            if (selected) Brush.verticalGradient(listOf(OrangeHi, VioletDeep))
            else Brush.verticalGradient(listOf(Panel2, Panel2)),
            RoundedCornerShape(d(999)),
        )
        .border(d(1), if (selected) Color.Transparent else CardBorder, RoundedCornerShape(d(999)))
        .padding(horizontal = d(22), vertical = d(10))
    Text(
        text,
        color = if (selected) Ink else TextSecondary,
        fontSize = t(22),
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = mod,
    )
}

/* ------------------------- 今日页专用 ------------------------- */

@Composable
fun TvRing(percent: Float, caption: String = "任务") {
    val ringStroke = d(6)
    val ringPad = d(4)
    val ringColor = Amber
    Box(Modifier.size(d(128)), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val stroke = ringStroke.toPx()
            val pad = stroke / 2 + ringPad.toPx()
            val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
            val topLeft = Offset(pad, pad)
            drawArc(
                color = Color(0x24FFFFFF), startAngle = -90f, sweepAngle = 360f,
                useCenter = false, topLeft = topLeft, size = arcSize, style = Stroke(stroke),
            )
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = percent.coerceIn(0f, 1f) * 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${(percent * 100).toInt()}%",
                color = TextPrimary, fontSize = t(32), fontWeight = FontWeight.Bold,
            )
            Text(caption, color = Txt3, fontSize = t(20))
        }
    }
}

@Composable
fun TvStreakCard(
    streak: Int,
    usedMin: Int,
    totalMin: Int,
    review: String,
    newLearn: String,
    done: String,
    percent: Float,
) {
    TvCard(
        Modifier
            .fillMaxWidth()
            .padding(end = d(340))
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(24))) {
            Box(
                Modifier.size(d(56)).clip(RoundedCornerShape(d(18))).background(Panel2),
                contentAlignment = Alignment.Center,
            ) { Text("🔥", fontSize = t(30)) }
            Column(Modifier.weight(1f)) {
                Text(
                    "连续 $streak 天 · 已学 $usedMin/$totalMin 分钟",
                    color = TextPrimary, fontSize = t(32), fontWeight = FontWeight.Bold,
                )
                Row(
                    Modifier.padding(top = d(10)),
                    horizontalArrangement = Arrangement.spacedBy(d(28)),
                ) {
                    Legend(Amber, review)
                    Legend(Violet, newLearn)
                    Legend(Green, done)
                }
            }
            TvRing(percent)
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(8))) {
        Box(Modifier.size(width = d(14), height = d(8)).clip(RoundedCornerShape(d(3))).background(color))
        Text(text, color = TextSecondary, fontSize = t(24))
    }
}

@Composable
fun TvPill(
    accent: Color,
    icon: Int,
    title: String,
    sub: String,
    done: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(CardBg, RoundedCornerShape(d(22)))
            .border(d(1), CardBorder, RoundedCornerShape(d(22)))
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(22))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(d(4)).height(d(66)).background(accent))
        Row(
            Modifier
                .weight(1f)
                .padding(start = d(22), top = d(22), bottom = d(22), end = d(26)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(d(18)),
        ) {
            Box(
                Modifier.size(d(52)).clip(RoundedCornerShape(d(16))).background(Panel2),
                contentAlignment = Alignment.Center,
            ) {
                Image(painterResource(icon), null, Modifier.size(d(32)))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title, color = TextPrimary, fontSize = t(28), fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sub, color = Txt3, fontSize = t(22),
                    modifier = Modifier.padding(top = d(6)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.size(d(44)).clip(RoundedCornerShape(d(999)))
                    .background(if (done) Green else Panel2),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (done) "✓" else "›",
                    color = if (done) Color.White else TextSecondary,
                    fontSize = t(26),
                )
            }
        }
    }
}

/* ------------------------- 键位提示 ------------------------- */

@Composable
fun BoxScope.TvHints() {
    Row(
        Modifier
            .align(Alignment.BottomEnd)
            .fillMaxWidth()
            .padding(bottom = d(24), start = d(261)),
        horizontalArrangement = Arrangement.Center,
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(d(999)))
                .background(CardBg)
                .border(d(1), CardBorder, RoundedCornerShape(d(999)))
                .padding(horizontal = d(32), vertical = d(16)),
            horizontalArrangement = Arrangement.spacedBy(d(32)),
        ) {
            Hint("◀ ▶", "左右移动")
            Hint("OK", "打开")
            Hint("▲ ▼", "上下切换")
            Hint("返回", "上一步")
        }
    }
}

@Composable
private fun Hint(key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d(10))) {
        Text(key, color = FocusOrange, fontSize = t(24), fontWeight = FontWeight.Bold)
        Text(label, color = TextSecondary, fontSize = t(24))
    }
}

/**
 * 离线提示条：服务器连不上时页面框架仍完整显示，只在数据区顶部插一条提示。
 * TV 用 tvFocusable 可聚焦，按 OK 重试。
 */
@Composable
fun TvOfflineBanner(error: String?, onRetry: () -> Unit) {
    if (error == null) return
    Box(
        Modifier.fillMaxWidth()
            .tvFocusable(onClick = onRetry, shape = RoundedCornerShape(d(20)))
            .background(Panel2, RoundedCornerShape(d(20)))
            .padding(horizontal = d(24), vertical = d(16)),
    ) {
        Column {
            Text("⚠ 连不上服务器", color = TextPrimary, fontSize = t(28), fontWeight = FontWeight.Bold)
            Text("当前显示的是页面框架 · 按 OK 重试", color = TextSecondary, fontSize = t(22))
        }
    }
}

/** 断网 / 空数据 / 加载中共用占位，黏土配色 */
@Composable
fun TvStateBox(text: String, onRetry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(d(20))) {
            Text(text, color = TextSecondary, fontSize = t(28))
            if (onRetry != null) {
                Box(
                    Modifier
                        .tvFocusable(onClick = onRetry, shape = RoundedCornerShape(d(999)))
                        .background(Panel2, RoundedCornerShape(d(999)))
                        .padding(horizontal = d(28), vertical = d(14)),
                ) {
                    Text("重试", color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

