package com.temporis.mobile.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.ui.theme.skin
import com.temporis.mobile.ui.theme.taskTone

/**
 * clay-keep.html 通用组件。
 * demo 视口 390px 对应真机 457dp，换算系数约 1.17；下列 dp/sp 已按此换算。
 *
 * 颜色全部委托当前皮肤包：改 Theme.kt 的 SkinPalette 即可换肤，组件不用动。
 */
internal object DemoC {
    val Cream: Color @Composable get() = skin.cream
    val Cream2: Color @Composable get() = skin.cream2
    val Peach: Color @Composable get() = skin.peach
    val Coral2: Color @Composable get() = skin.coral2
    val Orange: Color @Composable get() = skin.orange
    val Orange2: Color @Composable get() = skin.orangeHi
    val Gold: Color @Composable get() = skin.gold
    val Sky: Color @Composable get() = skin.sky
    val Sage: Color @Composable get() = skin.sage
    val Ink: Color @Composable get() = skin.ink
    val White: Color @Composable get() = skin.white
    val Sub: Color @Composable get() = skin.sub
    val Dim: Color @Composable get() = skin.dim
    val Foot: Color @Composable get() = skin.foot
    val PanelA: Color @Composable get() = skin.panelA
    val PanelB: Color @Composable get() = skin.panelB
    val StreakA: Color @Composable get() = skin.streakA
    val StreakB: Color @Composable get() = skin.streakB
    val Line: Color @Composable get() = skin.line

    val panelBrush: Brush @Composable get() = Brush.linearGradient(listOf(skin.panelA, skin.panelB))
    /** 今日词包卡片：加深暖桃底，随皮肤走；比原奶油桃深一档，仍保持浅底深字可读。 */
    val warmCardBrush: Brush @Composable get() = Brush.linearGradient(
        listOf(skin.peach, skin.orangeHi.copy(alpha = 0.42f))
    )
    val streakBrush: Brush @Composable get() = Brush.linearGradient(listOf(skin.streakA, skin.streakB))
    val orangeBrush: Brush @Composable get() = Brush.linearGradient(listOf(skin.orangeHi, skin.orange))
    val coralBrush: Brush @Composable get() = Brush.linearGradient(listOf(skin.coral2, skin.coral))
    val goldBrush: Brush @Composable get() = Brush.linearGradient(listOf(skin.gold, skin.orange))
}

/** 页头：Hi 行 + 大标题 + 手绘下划线 + 副标（demo head 组件；头像仅保留在「我的」页）。 */
@Composable
internal fun DemoHead(
    hi: String,
    title: String,
    sub: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    /** Hi 行放到标题行右侧，淡色常规字重（保留兼容，旧绘本 / 视频 / 计划页行为）。 */
    hiRight: Boolean = false,
    /** 完全隐藏 Hi 行，其余内容整体上移；trailing 浮到标题行右上角（今日页）。 */
    hideHi: Boolean = false,
    /** Hi 文案移到副标行右侧、与底部对齐；取消 Hi 行占位使标题块与今日页齐平（对齐模式）。 */
    hiInSub: Boolean = false,
    /** 是否显示手绘下划线；绘本 / 视频 / 计划页按标注关闭。 */
    underline: Boolean = true,
    /** 压缩顶部间距，让标题区整体上移。 */
    compact: Boolean = false,
) {
    Column(modifier.fillMaxWidth().padding(top = if (compact) 8.dp else 14.dp)) {
        if (!hideHi && !hiInSub) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (hiRight) Arrangement.End else Arrangement.Start,
            ) {
                if (hiRight) {
                    if (trailing != null) trailing()
                    Spacer(Modifier.weight(1f))
                    Text(hi, color = DemoC.Dim, fontSize = 11.5.sp, fontWeight = FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                } else {
                    Text(hi, color = DemoC.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (trailing != null) trailing()
                }
            }
            Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
        }
        Box(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = if ((hideHi || hiInSub) && trailing != null) 96.dp else 0.dp),
            ) {
                Text(title, color = DemoC.White, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 隐藏 Hi 行 / Hi 移入副标时，trailing 浮到标题行右上角，位置随标题整体上移
            if ((hideHi || hiInSub) && trailing != null) Box(Modifier.align(Alignment.TopEnd)) { trailing() }
        }
        // demo 的手绘下划线：宽 66%、粗 9px、橙色圆头
        if (underline) {
            Box(
                Modifier.width(150.dp).height(10.dp).clip(RoundedCornerShape(5.dp))
                    .background(Brush.horizontalGradient(listOf(DemoC.Orange2, DemoC.Orange)))
            )
        }
        // hiInSub：副标占左侧，Hi 文案右置淡色、与副标底部对齐，不占独立一行
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(sub, color = DemoC.Sub, fontSize = 12.5.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(top = 5.dp))
            if (hiInSub && hi.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(hi, color = DemoC.Dim, fontSize = 11.5.sp, fontWeight = FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * 离线提示条：服务器连不上时页面框架仍完整显示，只在数据区顶部插一条提示。
 * 文案统一为「连不上服务器」，不暴露英文异常细节；点击整条即重试。
 */
@Composable
internal fun OfflineBannerM(
    error: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (error == null) return
    Row(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DemoC.coralBrush)
            .clickable(onClick = onRetry)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("⚠", color = DemoC.White, fontSize = 16.sp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("连不上服务器", color = DemoC.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("当前显示的是页面框架 · 点击重试或下拉刷新", color = DemoC.Sub, fontSize = 10.5.sp)
        }
        Text("重试 ›", color = DemoC.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** 分组标题（demo .grp > span）。 */
@Composable
internal fun DemoGroupTitle(text: String) {
    Text(text, color = DemoC.Dim, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp, modifier = Modifier.padding(start = 5.dp, top = 12.dp, bottom = 7.dp))
}

/** 半透明棕色分组卡（demo .grp .box）。 */
@Composable
internal fun DemoCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(DemoC.panelBrush)
            .border(1.dp, DemoC.Orange2.copy(alpha = 0.22f), RoundedCornerShape(24.dp))
            .padding(horizontal = 15.dp),
        content = content,
    )
}

/** 设置行（demo .line）：图标 + 主标题 + 副标题 + 右值 / 开关 / 可选箭头。 */
@Composable
internal fun DemoLine(
    glyph: String,
    label: String,
    sub: String = "",
    value: String = "",
    valueColor: Color = Color.Unspecified,
    showDivider: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    showArrow: Boolean = true,
    interactive: Boolean = true,
    onClick: () -> Unit,
) {
    val dim = DemoC.Dim
    val vc = if (valueColor == Color.Unspecified) DemoC.Sub else valueColor
    Column(Modifier.fillMaxWidth()) {
        var rowModifier = Modifier.fillMaxWidth().padding(vertical = 11.dp)
        if (interactive) rowModifier = rowModifier.clickable(onClick = onClick)
        Row(
            rowModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(DemoC.Orange2.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center,
            ) { Text(glyph, color = DemoC.Orange2, fontSize = 14.sp) }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(label, color = DemoC.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub.isNotBlank()) Text(sub, color = dim, fontSize = 10.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (trailing != null) trailing()
            else if (value.isNotBlank()) Text(value, color = vc, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (showArrow) Text("›", color = dim, fontSize = 17.sp, modifier = Modifier.padding(start = 7.dp))
        }
        if (showDivider) Box(Modifier.fillMaxWidth().height(1.dp).background(DemoC.Line))
    }
}

/** 四色任务胶囊（demo .pill），type: peach/gold/pink/mint。 */
@Composable
internal fun DemoPill(
    title: String,
    sub: String,
    type: Int,
    icon: @Composable (() -> Unit)? = null,
    done: Boolean = false,
    onClick: () -> Unit,
) {
    val t = taskTone(type)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(t.from, t.to)))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(50.dp).clip(CircleShape).background(t.bubble),
            contentAlignment = Alignment.Center) {
            if (icon != null) icon()
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = t.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = t.ink.copy(alpha = 0.72f), fontSize = 10.5.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(32.dp).clip(CircleShape)
                .background(if (done) DemoC.Sage else t.bubble),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (done) "✓" else "›",
                color = if (done) (if (skin.isLight) Color.White else skin.bg0) else t.ink,
                fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** 胶囊式小标签（demo .chip / .sel）。 */
@Composable
internal fun DemoChip(text: String, modifier: Modifier = Modifier) {
    val ocean = skin.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    Box(
        modifier.clip(RoundedCornerShape(999.dp))
            .background(if (ocean) DemoC.orangeBrush else DemoC.coralBrush)
            .padding(horizontal = 15.dp, vertical = 7.dp),
    ) {
        Text(text, color = if (ocean) skin.bg0 else DemoC.Cream,
            fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** 页脚（demo .foot）：通宽、居中、焦糖底。 */
@Composable
internal fun DemoFoot(text: String = "用心为好奇的小朋友做 ♥") {
    Box(Modifier.fillMaxWidth().background(DemoC.PanelB.copy(alpha = 0.96f)).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = DemoC.Foot, fontSize = 10.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 底部 dock 线性图标（clay-keep.html `.tabbar .pill svg` 原 path），viewBox 24×24，
 * 统一白色 stroke 1.9。index: 0 今日 / 1 绘本 / 2 课外视频 / 3 计划 / 4 记录 / 5 我的。
 */
@Composable
internal fun DemoDockIcon(index: Int, modifier: Modifier, color: Color = Color.White) {
    Canvas(modifier) {
        val s = size.minDimension / 24f
        val w = 1.9f * s
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, androidx.compose.ui.geometry.Offset(x1 * s, y1 * s),
                androidx.compose.ui.geometry.Offset(x2 * s, y2 * s), w)
        when (index) {
            0 -> { // 房子
                line(4f, 11f, 12f, 4f); line(12f, 4f, 20f, 11f)
                line(4f, 11f, 4f, 20f); line(4f, 20f, 20f, 20f); line(20f, 20f, 20f, 11f)
                line(10f, 20f, 10f, 14f); line(10f, 14f, 14f, 14f); line(14f, 14f, 14f, 20f)
            }
            1 -> { // 两页书
                line(4f, 4.5f, 4f, 19.5f); line(4f, 19.5f, 11f, 19.5f)
                line(11f, 19.5f, 11f, 4.5f); line(11f, 4.5f, 4f, 4.5f)
                line(13f, 4.5f, 13f, 19.5f); line(13f, 19.5f, 20f, 19.5f)
                line(20f, 19.5f, 20f, 4.5f); line(20f, 4.5f, 13f, 4.5f)
            }
            2 -> { // 播放（课外视频）：圆角方框 + 三角
                drawRoundRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(3f * s, 4f * s),
                    size = Size(18f * s, 16f * s),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * s),
                    style = Stroke(w),
                )
                drawLine(color, androidx.compose.ui.geometry.Offset(10f * s, 9f * s),
                    androidx.compose.ui.geometry.Offset(10f * s, 15f * s), w)
                drawLine(color, androidx.compose.ui.geometry.Offset(10f * s, 9f * s),
                    androidx.compose.ui.geometry.Offset(15f * s, 12f * s), w)
                drawLine(color, androidx.compose.ui.geometry.Offset(15f * s, 12f * s),
                    androidx.compose.ui.geometry.Offset(10f * s, 15f * s), w)
            }
            3 -> { // 日历
                drawRoundRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(3f * s, 5f * s),
                    size = Size(18f * s, 16f * s),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * s),
                    style = Stroke(w),
                )
                line(8f, 3f, 8f, 9f); line(16f, 3f, 16f, 9f); line(3f, 10f, 21f, 10f)
            }
            4 -> { // 柱图
                line(4f, 20f, 4f, 10f); line(10f, 20f, 10f, 4f)
                line(16f, 20f, 16f, 13f); line(2f, 20f, 22f, 20f)
            }
            else -> { // 人像
                drawCircle(color, 3.6f * s,
                    androidx.compose.ui.geometry.Offset(12f * s, 5f * s), style = Stroke(w))
                drawArc(
                    color = color, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(5f * s, 11f * s),
                    size = Size(14f * s, 12f * s), style = Stroke(w),
                )
            }
        }
    }
}

/** 锁定版 dock：皮肤底色通宽贴底、六栏图标居中、选中橙胶囊（无文字、无 ripple）。 */
@Composable
internal fun DemoDock(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val p = skin
    val idleInk = if (p.isLight) p.dockInk else Color.White
    Box(modifier.fillMaxWidth().background(p.dockBg).navigationBarsPadding()) {
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(1.dp)
                .background(p.line),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            repeat(6) { i ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(width = 56.dp, height = 40.dp).clip(RoundedCornerShape(999.dp))
                            .then(
                                if (on) Modifier.background(
                                    Brush.verticalGradient(listOf(p.orangeHi, p.orange))
                                ) else Modifier.border(
                                    1.dp, p.line, RoundedCornerShape(999.dp)
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        DemoDockIcon(i, Modifier.size(25.dp), if (on) Color.White else idleInk)
                    }
                }
            }
        }
    }
}
