package com.temporis.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.temporis.tv.R
import com.temporis.tv.data.Api
import com.temporis.tv.data.CalendarItem
import com.temporis.tv.data.CalendarResp
import com.temporis.tv.data.PlanInfo
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvOfflineBanner
import com.temporis.tv.ui.components.TvHead
import com.temporis.tv.ui.components.TvPill
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.Blue
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Txt4
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 学习计划屏（锁定版黏土暖橙 TV 风格，排版对齐 tv-pages-demo.html #v-plan）。
 * 日历数据真接 Api.calendar(start,end)，年月取 Api.planInfo().start_date，
 * 周一起首 7 列；新学/复习/完成组合色 + 休息灰；当日任务用 TvPill 列表。
 */
private val WEEK_LABELS = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
fun PlanScreen() {
    var days by remember { mutableStateOf(CalendarResp()) }
    var info by remember { mutableStateOf<PlanInfo?>(null) }
    var monthOffset by remember { mutableIntStateOf(0) } // 相对课表起始月的偏移
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    // 年月以课表 start_date 为准，读取前先回落到本地当月
    val planStart = remember(info?.start_date) {
        info?.start_date?.takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        }
    }
    val base = planStart ?: LocalDate.now()
    val monthStart = remember(base, monthOffset) {
        base.withDayOfMonth(1).plusMonths(monthOffset.toLong())
    }
    val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())

    LaunchedEffect(monthStart, reload) {
        loading = true
        error = null
        try {
            days = Api.calendar(monthStart.toString(), monthEnd.toString())
            info = Api.planInfo()
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    // 切月时把选中日落到当月（月内有今天则选今天，否则选当月首日）
    LaunchedEffect(monthStart) {
        val cur = selected
        if (cur == null || cur.year != monthStart.year || cur.monthValue != monthStart.monthValue) {
            val today = LocalDate.now()
            selected = if (today.year == monthStart.year && today.monthValue == monthStart.monthValue) {
                today
            } else {
                monthStart
            }
        }
    }

    val restDates = info?.rest_dates.orEmpty()
    val i = info
    val sub = when {
        i == null -> "正在读取课表…"
        i.error.isNotBlank() -> i.error
        else -> "${i.plan_id} · ${i.start_date} – ${i.end_date} · 每日 ${i.daily_budget_min} 分钟"
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(start = d(96), end = d(96), top = d(54), bottom = d(176)),
    ) {
        when {
            error == null && loading && days.days.isEmpty() ->
                CircularProgressIndicator(color = Violet, modifier = Modifier.align(Alignment.Center))
            else -> Column(Modifier.fillMaxSize()) {
                TvOfflineBanner(error = error, onRetry = { reload++ })
                // 左列（页头+日历卡）1.25fr / 右列当日任务 1fr。
                // 页头只占左列，右侧任务列从内容区顶部起，占满整列高度（蓝框范围）。
                Row(
                    Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(d(36)),
                ) {
                    Column(Modifier.weight(1.25f)) {
                        TvHead(
                            hi = "课表由人定，执行交给系统",
                            title = "学习计划",
                            sub = sub,
                            trailing = { TvChip(if (loading) "刷新中…" else "↻ 刷新") { reload++ } },
                        )
                        // .cal-card
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clip(RoundedCornerShape(d(24)))
                                .background(CardBg, RoundedCornerShape(d(24)))
                                .border(d(1), CardBorder, RoundedCornerShape(d(24)))
                                .padding(horizontal = d(32), vertical = d(28)),
                        ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("📅", fontSize = t(28))
                                Text(
                                    "${monthStart.year} 年 ${monthStart.monthValue} 月",
                                    color = TextPrimary,
                                    fontSize = t(28),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = d(12)),
                                )
                                Spacer(Modifier.weight(1f))
                                MonthArrow("‹") { monthOffset-- }
                                MonthArrow("›") { monthOffset++ }
                            }

                            // .calx.h
                            Row(
                                Modifier.fillMaxWidth().padding(top = d(20)),
                                horizontalArrangement = Arrangement.spacedBy(d(10)),
                            ) {
                                WEEK_LABELS.forEach { label ->
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                        Text(label, color = Txt3, fontSize = t(22))
                                    }
                                }
                            }

                            // .calx.days
                            val lead = monthStart.dayOfWeek.value - 1 // 周一=0
                            val rows = (lead + monthEnd.dayOfMonth + 6) / 7
                            Column(Modifier.fillMaxWidth().padding(top = d(10))) {
                                repeat(rows) { r ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(d(10)),
                                    ) {
                                        repeat(7) { c ->
                                            val dayNum = r * 7 + c - lead + 1
                                            if (dayNum in 1..monthEnd.dayOfMonth) {
                                                val date = monthStart.withDayOfMonth(dayNum)
                                                DayCell(
                                                    date = date,
                                                    items = days.days[date.toString()].orEmpty(),
                                                    isRest = date.toString() in restDates,
                                                    isToday = date == LocalDate.now(),
                                                    isSelected = date == selected,
                                                    onClick = { selected = date },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            } else {
                                                Box(
                                                    Modifier
                                                        .weight(1f)
                                                        .height(d(64))
                                                        .clip(RoundedCornerShape(d(14)))
                                                        .background(Color(0x0AFFFFFF), RoundedCornerShape(d(14))),
                                                )
                                            }
                                        }
                                    }
                                    if (r < rows - 1) Spacer(Modifier.height(d(10)))
                                }
                            }

                            // .legend-row
                            Row(
                                Modifier.fillMaxWidth().padding(top = d(20)),
                                horizontalArrangement = Arrangement.spacedBy(d(28)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LegendItem(Violet, "新学")
                                LegendItem(Amber, "复习")
                                LegendItem(Green, "已完成")
                                LegendItem(Color(0x29FFFFFF), "休息")
                            }
                        }
                        }
                    }

                    // .plan-tasks
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(d(16)),
                        ) {
                            Text("当日任务", color = TextPrimary, fontSize = t(40), fontWeight = FontWeight.Bold)
                            Text(
                                selected?.format(DateTimeFormatter.ofPattern("MM/dd")) ?: "",
                                color = Txt3,
                                fontSize = t(24),
                            )
                        }
                        val list = selected?.let { days.days[it.toString()].orEmpty() }.orEmpty()
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(d(22)),
                            modifier = Modifier.fillMaxSize().padding(top = d(18)),
                        ) {
                            if (list.isEmpty()) {
                                item {
                                    Text(
                                        "当日没有安排，休息一下",
                                        color = Txt3, fontSize = t(24),
                                        modifier = Modifier.padding(top = d(24)),
                                    )
                                }
                            } else {
                                items(list, key = { "${it.type}-${it.id}" }) { task ->
                                    TaskPill(task)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthArrow(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = TextSecondary,
        fontSize = t(28),
        modifier = Modifier
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(12)))
            .padding(horizontal = d(16), vertical = d(4)),
    )
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d(8)),
    ) {
        Box(
            Modifier
                .size(width = d(16), height = d(10))
                .clip(RoundedCornerShape(d(3)))
                .background(color),
        )
        Text(label, color = Txt3, fontSize = t(22))
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    items: List<CalendarItem>,
    isRest: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = dayStyle(items, isRest)
    Box(
        modifier
            .height(d(64))
            .clip(RoundedCornerShape(d(14)))
            .background(style.brush, RoundedCornerShape(d(14)))
            .border(
                width = if (isToday || isSelected) d(3) else d(0),
                color = when {
                    isSelected -> FocusOrange
                    isToday -> Violet
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(d(14)),
            )
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(14))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "${date.dayOfMonth}",
            color = style.fg,
            fontSize = t(24),
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TaskPill(item: CalendarItem) {
    val (accent, icon) = when {
        item.status == "done" -> Green to R.drawable.ic_phonics
        item.type == "review" -> Amber to R.drawable.ic_phonics
        item.kind == "audio" -> Blue to R.drawable.ic_numbers
        item.kind == "video" -> Violet to R.drawable.ic_story
        else -> Violet to R.drawable.ic_phonics
    }
    val done = item.status == "done"
    val statusText = when (item.status) {
        "done" -> "已完成"
        "skipped" -> "已顺延"
        else -> if (item.type == "review") "待复习" else "待开始"
    }
    TvPill(
        accent = accent,
        icon = icon,
        title = (if (item.type == "review") "复习 · " else "") + item.title,
        sub = "◷ ${item.duration_min} 分钟 · $statusText",
        done = done,
        onClick = {}, // 电视端只读，任务详情在家长端 Web 编辑
    )
}

/* -------------------- 日历格子配色（纯函数，无 composable 作用域） -------------------- */

private data class DayBg(val brush: Brush, val fg: Color)

private fun solid(c: Color): Brush = Brush.linearGradient(listOf(c, c))

private fun split(a: Color, b: Color): Brush = Brush.horizontalGradient(
    0f to a, 0.5f to a, 0.5f to b, 1f to b,
)

private fun split3(a: Color, b: Color, c: Color): Brush = Brush.horizontalGradient(
    0f to a, 1f / 3f to a, 1f / 3f to b, 2f / 3f to b, 2f / 3f to c, 1f to c,
)

/** 新学橙 / 复习金 / 完成绿；同日多类型按组合做硬分割；休息日与无安排为灰。 */
@Composable
private fun dayStyle(items: List<CalendarItem>, isRest: Boolean): DayBg {
    val emptyBg = DayBg(solid(Color(0x0AFFFFFF)), Txt4)
    val effective = items.filter { it.status != "skipped" }
    if (isRest || effective.isEmpty()) return emptyBg
    val hasNew = effective.any { it.type == "task" && it.status != "done" }
    val hasReview = effective.any { it.type == "review" && it.status != "done" }
    val hasDone = effective.any { it.status == "done" }
    val dark = Color(0xFF41230F)
    return when {
        hasNew && hasReview && hasDone -> DayBg(split3(Violet, Amber, Green), dark)
        hasNew && hasReview -> DayBg(split(Violet, Amber), dark)
        hasNew && hasDone -> DayBg(split(Violet, Green), Color.White)
        hasReview && hasDone -> DayBg(split(Amber, Green), dark)
        hasNew -> DayBg(solid(Violet), dark)
        hasReview -> DayBg(solid(Amber), dark)
        hasDone -> DayBg(solid(Green), Color.White)
        else -> emptyBg
    }
}
