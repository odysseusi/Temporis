package com.temporis.mobile.ui.screens

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.R
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.Violet
import com.temporis.tv.data.Api
import com.temporis.tv.data.CalendarItem
import com.temporis.tv.data.CalendarResp
import com.temporis.tv.data.PlanInfo
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 学习计划（手机版）· 对齐 clay-keep.html 第 18 屏：
 * 页头 + 月历三色（新学橙/复习金/完成绿/休息灰）+ 图例 + 当日任务胶囊。
 */
private val WEEK = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
fun PlanScreenM(
    onPlay: (Int, List<Int>) -> Unit,
    onRead: (path: String, title: String, taskId: Int?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var monthOffset by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(LocalDate.now()) }
    var days by remember { mutableStateOf(CalendarResp()) }
    var info by remember { mutableStateOf<PlanInfo?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    fun contentTaskId(item: CalendarItem): Int =
        if (item.type == "review" && item.source_task_id > 0) item.source_task_id else item.id

    /** 连播队列：所选日期的日历项中视频/音频任务；复习项用源任务 id。 */
    fun playQueue(): List<Int> = (days.days[selected.toString()] ?: emptyList())
        .filter { item ->
            val k = if (item.type == "review") item.kind.ifBlank { "video" } else item.kind
            k == "video" || k == "audio"
        }
        .map { contentTaskId(it) }

    /** 点击任务胶囊：绘本进阅读器，视频/听力进播放页；复习项用源任务 id。 */
    fun open(item: CalendarItem) {
        val tid = contentTaskId(item)
        if (item.kind == "document") {
            scope.launch {
                try {
                    val t = Api.taskDetail(tid)
                    val path = t.document_path ?: t.document_url
                    if (path.isNullOrBlank()) {
                        Toast.makeText(ctx, "没有绘本文件", Toast.LENGTH_SHORT).show()
                    } else {
                        onRead(path, t.title, tid)
                    }
                } catch (e: Exception) {
                    Toast.makeText(ctx, "打开失败：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            onPlay(tid, playQueue())
        }
    }

    val monthStart = remember(monthOffset) {
        LocalDate.now().withDayOfMonth(1).plusMonths(monthOffset.toLong())
    }
    val monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth())

    LaunchedEffect(monthOffset, reload) {
        loading = true
        error = null
        try {
            days = Api.calendar(monthStart.toString(), monthEnd.toString())
            info = Api.planInfo()
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
            refreshing = false
        }
    }

    PullRefreshM(
        refreshing = refreshing,
        onRefresh = { refreshing = true; reload++ },
        modifier = Modifier.fillMaxSize(),
    ) {
        NightSkyBackground(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            when {
                loading && days.days.isEmpty() && error == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                else -> {
                    val list = days.days[selected.toString()].orEmpty()
                    LazyColumn(Modifier.fillMaxSize()) {
                        item { OfflineBannerM(error = error, onRetry = { reload++ }) }
                        item {
                            DemoHead(
                                hi = "课表由人定，执行交给系统",
                                hiInSub = true,
                                underline = false,
                                compact = true,
                                title = "学习计划",
                                // 移除计划 id（kids-en-pilot），只保留日期区间与每日预算
                                sub = "${info?.start_date ?: monthStart} – "
                                    + "${info?.end_date ?: monthEnd} · ${info?.daily_budget_min ?: 30} 分钟/日",
                            )
                        }
                        item {
                            Spacer(Modifier.height(12.dp))
                            DemoCard {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 12.dp)) {
                                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))
                                        .background(DemoC.coralBrush), contentAlignment = Alignment.Center) {
                                        Text("◷", color = Color.White, fontSize = 13.sp)
                                    }
                                    Spacer(Modifier.size(width = 8.dp, height = 1.dp))
                                    Text("${monthStart.year} 年 ${monthStart.monthValue} 月",
                                        color = DemoC.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    MonthChip("‹") { monthOffset-- }
                                    MonthChip("›") { monthOffset++ }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    WEEK.forEach {
                                        Box(Modifier.weight(1f).height(18.dp), contentAlignment = Alignment.Center) {
                                            Text(it, color = DemoC.Dim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                val lead = monthStart.dayOfWeek.value - 1
                                val totalCells = lead + monthEnd.dayOfMonth
                                val rows = (totalCells + 6) / 7
                                repeat(rows) { r ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier.padding(top = 3.dp)) {
                                        repeat(7) { c ->
                                            val dayNum = r * 7 + c - lead + 1
                                            if (dayNum in 1..monthEnd.dayOfMonth) {
                                                val d = monthStart.withDayOfMonth(dayNum)
                                                DayCellM(
                                                    d = d,
                                                    items = days.days[d.toString()].orEmpty(),
                                                    isToday = d == LocalDate.now(),
                                                    isSelected = d == selected,
                                                    isRest = d.toString() in info?.rest_dates.orEmpty(),
                                                    onClick = { selected = d },
                                                )
                                            } else {
                                                Box(Modifier.weight(1f).height(28.dp))
                                            }
                                        }
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                ) {
                                    Legend(DemoC.Orange, "新学")
                                    Legend(DemoC.Gold, "复习")
                                    Legend(DemoC.Sage, "已完成")
                                    Legend(DemoC.White.copy(alpha = 0.16f), "休息")
                                }
                            }
                        }
                        item {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "${selected.monthValue}月${selected.dayOfMonth}日 · ${if (list.isEmpty()) "没有安排" else "${list.size} 项"}",
                                color = DemoC.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        items(list, key = { "${it.type}-${it.id}" }) { item ->
                            // 四色沿用今日页：桃=复习 / 金=视频 / 蓝=听力 / 粉=绘本，已完成回桃
                            val pillType = when {
                                item.status == "done" -> 0
                                item.type == "review" -> 0
                                item.kind == "audio" -> 2
                                item.kind == "document" -> 3
                                else -> 1
                            }
                            val icon = when (item.kind) {
                                "audio" -> R.drawable.ic_numbers
                                "document" -> R.drawable.ic_story
                                else -> R.drawable.ic_phonics
                            }
                            DemoPill(
                                title = (if (item.type == "review") "复习 · " else "") + item.title,
                                sub = "◷ ${item.duration_min} 分钟 · " + when (item.status) {
                                    "done" -> "已完成"
                                    "skipped" -> "已跳过"
                                    else -> "待开始"
                                },
                                type = pillType,
                                icon = {
                                    Image(painter = painterResource(icon), contentDescription = null,
                                        modifier = Modifier.size(46.dp))
                                },
                                done = item.status == "done",
                                onClick = { open(item) },
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthChip(label: String, onClick: () -> Unit) {
    Text(label, color = DemoC.Sub, fontSize = 14.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 3.dp))
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 16.dp, height = 8.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Spacer(Modifier.width(4.dp))
        Text(label, color = DemoC.Dim, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun DayCellM(
    d: LocalDate,
    items: List<CalendarItem>,
    isToday: Boolean,
    isSelected: Boolean,
    isRest: Boolean,
    onClick: () -> Unit,
) {
    val hasTask = items.any { it.type == "task" }
    val hasReview = items.any { it.type == "review" }
    val allDone = items.isNotEmpty() && items.all { it.status == "done" }
    val bg = when {
        allDone -> Brush.horizontalGradient(listOf(DemoC.Sage, DemoC.Sage))
        hasTask && hasReview -> Brush.horizontalGradient(listOf(DemoC.Orange, DemoC.Gold))
        hasTask -> Brush.horizontalGradient(listOf(DemoC.Orange, DemoC.Orange))
        hasReview -> Brush.horizontalGradient(listOf(DemoC.Gold, DemoC.Gold))
        isRest -> Brush.horizontalGradient(listOf(DemoC.White.copy(alpha = 0.16f), DemoC.White.copy(alpha = 0.16f)))
        else -> Brush.horizontalGradient(listOf(DemoC.White.copy(alpha = 0.05f), DemoC.White.copy(alpha = 0.05f)))
    }
    Box(
        Modifier.width(56.dp).height(30.dp).clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(
                width = if (isToday || isSelected) 2.dp else 0.dp,
                color = if (isToday) DemoC.Cream else DemoC.Orange2,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "${d.dayOfMonth}",
            color = if (hasTask || hasReview || allDone) DemoC.Ink else DemoC.Dim,
            fontSize = 11.sp, fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Clip,
        )
    }
}
