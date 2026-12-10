package com.temporis.tv.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.temporis.tv.R
import com.temporis.tv.data.Api
import com.temporis.tv.data.DailyStat
import com.temporis.tv.data.PlanInfo
import com.temporis.tv.data.RecentStat
import com.temporis.tv.data.StatsReport
import com.temporis.tv.data.StatsSummary
import com.temporis.tv.ui.components.TvCard
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvOfflineBanner
import com.temporis.tv.ui.components.TvHead
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.skin
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import java.time.LocalDate

/** 学习记录（TV 只读）：本周柱图 / 完成率 / 系统调整日志 / 素材消耗。 */
@Composable
fun StatsScreen() {
    var report by remember { mutableStateOf<StatsReport?>(null) }
    var summary by remember { mutableStateOf<StatsSummary?>(null) }
    var info by remember { mutableStateOf<PlanInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        try {
            report = Api.statsReport()
            summary = Api.statsSummary()
            info = Api.planInfo()
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(start = d(96), end = d(96), top = d(54), bottom = d(176)),
    ) {
        // 连不上服务器时用空报表兜底，页头与框架保留，只在数据区顶部插离线提示条
        val r = report ?: StatsReport()
        val s = summary ?: StatsSummary()
        when {
            report == null && error == null ->
                CircularProgressIndicator(color = Violet, modifier = Modifier.align(Alignment.Center))
            r.daily.isEmpty() && r.recent.isEmpty() && error == null -> TvStateBox("暂无学习记录")
            else -> {
                val week = r.this_week
                val first = r.daily.firstOrNull()?.date.orEmpty()
                val last = r.daily.lastOrNull()?.date.orEmpty()
                val range = if (first.isNotBlank() && last.isNotBlank()) {
                    "${first.takeLast(5).replace('-', '/')} ~ ${last.takeLast(5).replace('-', '/')}"
                } else "本周"
                val percent = completionPercent(week.completion_rate ?: 0.0)

                Column(Modifier.fillMaxSize()) {
                    TvOfflineBanner(error = error, onRetry = { reload++ })
                    TvHead(
                        hi = "🐻 小小学习者 ›",
                        title = "我的学习记录",
                        sub = "$range · 本周 ${week.done}/${week.planned} 项 · 连续 ${r.streak.current} 天 · ${week.study_min} 分钟",
                        trailing = { TvChip(if (error != null && report == null) "未连接" else "↻ 刷新") { reload++ } },
                    )

                    Row(
                        Modifier.fillMaxWidth().padding(top = d(28)),
                        horizontalArrangement = Arrangement.spacedBy(d(36)),
                    ) {
                        TvCard(Modifier.weight(1.4f).height(d(330))) {
                            BarsCard(r.daily)
                        }
                        TvCard(Modifier.weight(1f).height(d(330))) {
                            TrophyCard(r, s, percent)
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = d(36)),
                        horizontalArrangement = Arrangement.spacedBy(d(36)),
                    ) {
                        TvCard(Modifier.weight(1.4f).height(d(300))) {
                            LogCard(r, info)
                        }
                        TvCard(Modifier.weight(1f).height(d(300))) {
                            BadgeCard(r, s, percent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarsCard(daily: List<DailyStat>) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(d(12)),
        ) {
            Text("📊", fontSize = t(28))
            Text("每日学习时长", color = TextPrimary, fontSize = t(28), fontWeight = FontWeight.Bold)
            Text(
                "峰值 ${daily.maxOfOrNull { it.minutes } ?: 0} 分钟",
                color = Txt3, fontSize = t(22),
                modifier = Modifier.weight(1f).padding(start = d(8)),
            )
        }

        // 柱子槽与标签行彻底分离：柱子只在固定高度的槽内生长，
        // 标签放在独立固定高度的行里，任何峰值都不会把星期文字挤掉。
        val maxMinutes = (daily.maxOfOrNull { it.minutes } ?: 0).coerceAtLeast(1)
        val slotHeight = d(168)          // 柱子槽固定高度（含顶部数值）
        val barMaxHeight = d(126)        // 柱子本身最大高度，留空间给数值与标签
        Row(
            Modifier.fillMaxWidth().padding(top = d(14)),
            horizontalArrangement = Arrangement.spacedBy(d(20)),
        ) {
            daily.take(7).forEach { day ->
                val ratio = if (day.minutes <= 0) 0.06f
                            else (day.minutes.toFloat() / maxMinutes).coerceIn(0.12f, 1f)
                val barHeight = barMaxHeight * ratio
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 柱子槽：内容贴底，数值在柱子上方
                    Box(
                        Modifier.fillMaxWidth().height(slotHeight),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(d(4), Alignment.Bottom),
                        ) {
                            val ocean = skin().id == com.temporis.tv.ui.theme.Skins.OCEAN
                            val hotColor = if (ocean) Color(0xFFFFC248) else Color(0xFFFFD34E)
                            Text(
                                if (day.minutes > 0) "${day.minutes} 分" else "—",
                                color = if (day.is_today) hotColor else Txt3,
                                fontSize = t(18), maxLines = 1,
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth(0.66f)
                                    .height(barHeight)
                                    .clip(RoundedCornerShape(d(10), d(10), d(3), d(3)))
                                    .background(
                                        if (day.is_today) {
                                            Brush.verticalGradient(
                                                if (ocean) listOf(hotColor, hotColor.copy(alpha = 0.72f))
                                                else listOf(Color(0xFFFFD34E), Color(0xFFF08A2C))
                                            )
                                        } else {
                                            Brush.verticalGradient(
                                                if (ocean) listOf(Color(0xFF4FE3D0), Color(0xFF6FB3D9))
                                                else listOf(Color(0x57FFEBD2), Color(0x33FFEBD2))
                                            )
                                        },
                                    ),
                            )
                        }
                    }
                    // 标签行：固定高度，永远显示，今天高亮
                    Box(
                        Modifier.fillMaxWidth().height(d(42)),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Text(
                            weekdayOf(day),
                            color = if (day.is_today) Color(0xFFFFD34E) else Txt3,
                            fontSize = t(24), maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrophyCard(r: StatsReport, s: StatsSummary, percent: Int) {
    Row(
        Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d(24)),
    ) {
        Image(
            painterResource(R.drawable.trophy), null,
            Modifier.size(d(110)), contentScale = ContentScale.Fit,
        )
        Column(Modifier.weight(1f)) {
            Text("本周完成", color = Txt3, fontSize = t(22))
            Text(
                "$percent%", color = TextPrimary, fontSize = t(36), fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = d(4)),
            )
            val recent = r.recent
            val hasReview = recent.any { it.result != null }
            Text(
                if (hasReview) {
                    "复习：记得 ${recent.count { it.result == "remember" }} · 模糊 ${recent.count { it.result == "fuzzy" }} · 忘记 ${recent.count { it.result == "forgot" }}"
                } else {
                    "累计 ${s.tasks_done}/${s.tasks} 任务 · ${s.reviews_done}/${s.reviews} 复习"
                },
                color = TextSecondary, fontSize = t(22), maxLines = 1,
                modifier = Modifier.padding(top = d(6)),
            )
            if (hasReview) {
                Text(
                    "累计 ${s.tasks_done}/${s.tasks} 任务 · ${s.reviews_done}/${s.reviews} 复习",
                    color = Txt3, fontSize = t(18), maxLines = 1,
                    modifier = Modifier.padding(top = d(4)),
                )
            }
        }
    }
}

@Composable
private fun LogCard(r: StatsReport, info: PlanInfo?) {
    Column(Modifier.fillMaxSize()) {
        Text("⏱ 系统调整日志", color = TextPrimary, fontSize = t(28), fontWeight = FontWeight.Bold)
        val logs = r.recent.take(3)
        if (logs.isEmpty()) {
            Text("本周没有调整记录", color = Txt3, fontSize = t(22), modifier = Modifier.padding(top = d(20)))
        } else {
            Column(
                Modifier.fillMaxWidth().padding(top = d(18)),
                verticalArrangement = Arrangement.spacedBy(d(8)),
            ) {
                logs.forEach { LogLine(it) }
            }
        }
        if (info != null) {
            Text(
                if (info.error.isNotBlank()) info.error
                else "课表 ${info.plan_id} v${info.version} · ${info.start_date} ~ ${info.end_date}",
                color = Txt3, fontSize = t(18), maxLines = 1,
                modifier = Modifier.padding(top = d(12)),
            )
        }
    }
}

@Composable
private fun LogLine(item: RecentStat) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = d(4)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d(12)),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                buildString {
                    if (item.date.isNotBlank()) append(item.date.takeLast(5).replace('-', '/')).append(' ')
                    append(item.label.ifBlank { item.action })
                    if (!item.task_title.isNullOrBlank()) append(" · 《${item.task_title}》")
                },
                color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold, maxLines = 1,
            )
            Text(
                buildString {
                    if (!item.task_kind.isNullOrBlank()) append("${item.task_kind} · ")
                    if (!item.result.isNullOrBlank()) append("结果 ${item.result} · ")
                    append("→ ${item.action}")
                },
                color = Txt3, fontSize = t(20), maxLines = 1,
            )
        }
        Text(
            when (item.action) {
                "defer" -> "顺延"
                "postpone" -> "延期"
                "skip" -> "跳过"
                "review" -> "复习"
                "complete" -> "完成"
                "mastery" -> "掌握度"
                "progress" -> "进度"
                else -> item.action
            },
            color = TextSecondary, fontSize = t(24), fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun BadgeCard(r: StatsReport, s: StatsSummary, percent: Int) {
    Column(Modifier.fillMaxSize()) {
        Text("📦 素材消耗", color = TextPrimary, fontSize = t(28), fontWeight = FontWeight.Bold)
        val byKind = r.recent.groupBy { it.task_kind.orEmpty() }
        Row(
            Modifier.fillMaxWidth().padding(top = d(18)),
            horizontalArrangement = Arrangement.spacedBy(d(14)),
        ) {
            Badge(
                icon = R.drawable.badge_star, name = "视频",
                done = byKind["video"].orEmpty().size, total = s.tasks, percent = percent,
                modifier = Modifier.weight(1f),
            )
            Badge(
                icon = R.drawable.badge_reader, name = "听力",
                done = byKind["audio"].orEmpty().size, total = s.reviews, percent = percent,
                modifier = Modifier.weight(1f),
            )
            Badge(
                icon = R.drawable.badge_rocket, name = "文档",
                done = byKind["document"].orEmpty().size, total = s.tasks_done + s.reviews_done, percent = percent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Badge(icon: Int, name: String, done: Int, total: Int, percent: Int, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(d(20)))
            .background(Panel2)
            .padding(vertical = d(16), horizontal = d(10)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(painterResource(icon), null, Modifier.size(d(72)), contentScale = ContentScale.Fit)
        Text(
            "$name $done/$total", color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold,
            maxLines = 1, modifier = Modifier.padding(top = d(10)),
        )
        Text("$percent% 完成", color = Txt3, fontSize = t(20), maxLines = 1)
    }
}

private fun completionPercent(rate: Double): Int {
    val raw = if (rate <= 1.0) rate * 100.0 else rate
    return raw.toInt().coerceIn(0, 100)
}

private fun weekdayOf(day: DailyStat): String {
    val w = day.weekday.trim()
    if (w.length == 1 && w[0] in '0'..'6') {
        return listOf("日", "一", "二", "三", "四", "五", "六")[w[0] - '0']
    }
    if (w.isNotBlank()) return w.take(3)
    return runCatching {
        listOf("日", "一", "二", "三", "四", "五", "六")[LocalDate.parse(day.date).dayOfWeek.value % 7]
    }.getOrDefault(day.date.takeLast(2))
}
