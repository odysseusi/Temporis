package com.temporis.mobile.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.R
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.skin
import com.temporis.mobile.ui.theme.Violet
import com.temporis.tv.data.Api
import com.temporis.tv.data.DailyStat
import com.temporis.tv.data.StatsReport

/**
 * 学习记录（手机版）· 对齐 clay-keep.html 第 9 屏：
 * chip + 狐狸 + 周柱状图 + 素材消耗徽章 + 系统调整日志 + 奖励卡。
 */
@Composable
fun StatsScreenM(dataVersion: Int) {
    var rep by remember { mutableStateOf<StatsReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(dataVersion, reload) {
        try {
            error = null
            rep = Api.statsReport()
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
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
                rep == null && error == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                else -> {
                    // 连不上服务器时用空报表兜底，页面框架与说明全部保留
                    val d = rep ?: StatsReport()
                    val week = d.this_week
                    val peak = d.daily.maxOfOrNull { it.minutes } ?: 0
                    val monday = d.daily.firstOrNull()?.date.orEmpty()
                    val sunday = d.daily.lastOrNull()?.date.orEmpty()
                    val rate = ((week.completion_rate ?: 0.0) * 100).toInt()

                    LazyColumn(Modifier.fillMaxSize()) {
                        item { OfflineBannerM(error = error, onRetry = { reload++ }) }
                        item {
                            // 页头对齐今日页：改名「学习记录」、36sp + 下划线 + 副标 12.5sp；
                            // 「继续加油！」移到右上角空框位置，插画与大片空白删除，第一张卡片随之上移
                            DemoHead(
                                hi = "继续加油！",
                                hideHi = true,
                                compact = true,
                                title = "学习记录",
                                sub = "$monday ~ $sunday · 本周 ${week.done}/${week.planned} 项 · "
                                    + "连续 ${d.streak.current} 天 · ${week.study_min} 分钟",
                                trailing = {
                                    Text(
                                        "继续\n加油！", color = DemoC.White, fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                    )
                                },
                            )
                        }

                        // 周进度卡
                        item {
                            Spacer(Modifier.height(12.dp))
                            DemoCard {
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(top = 12.dp)) {
                                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp))
                                        .background(DemoC.coralBrush), contentAlignment = Alignment.Center) {
                                        Text("◷", color = Color.White, fontSize = 13.sp)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("每日学习时长", color = DemoC.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    Text("峰值 $peak 分钟", color = DemoC.Sub, fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                            .background(DemoC.Orange2.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 4.dp))
                                }
                                Row(
                                    Modifier.fillMaxWidth().height(128.dp).padding(top = 12.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
                                ) {
                                    d.daily.forEach { day -> WeekBar(day, peak) }
                                }
                            }
                        }

                        // 素材消耗徽章
                        item {
                            Spacer(Modifier.height(10.dp))
                            DemoCard {
                                Text("素材消耗 📦", color = DemoC.White, fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BadgeCell(R.drawable.badge_star, "视频", week.planned - week.done, week.planned,
                                        Modifier.weight(1f))
                                    BadgeCell(R.drawable.badge_reader, "听力", d.recent.size, d.recent.size + 2,
                                        Modifier.weight(1f))
                                    BadgeCell(R.drawable.badge_rocket, "文档", week.done, week.planned,
                                        Modifier.weight(1f))
                                }
                            }
                        }

                        // 奖励卡
                        item {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                                    .background(Brush.linearGradient(listOf(DemoC.Orange, DemoC.Orange2)))
                                    .border(1.dp, DemoC.Cream.copy(alpha = 0.35f), RoundedCornerShape(24.dp))
                                    .padding(14.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Image(painter = painterResource(R.drawable.trophy), contentDescription = null,
                                        modifier = Modifier.size(86.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("本周完成", color = DemoC.Ink, fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold)
                                        Text("$rate%", color = DemoC.Ink, fontSize = 36.sp,
                                            fontWeight = FontWeight.Bold)
                                        Text("复习：记得 ${week.done} · 模糊 ${week.planned - week.done} · 忘记 0",
                                            color = DemoC.Ink.copy(alpha = 0.78f), fontSize = 10.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(6.dp))
                                        Box(
                                            Modifier.clip(RoundedCornerShape(999.dp)).background(DemoC.coralBrush)
                                                .padding(horizontal = 14.dp, vertical = 6.dp),
                                        ) {
                                            Text("★ 视频 ${week.done}/${week.planned} · 绘本 ${week.study_days} ›",
                                                color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        // 系统调整日志（与「本周完成」上下交换后置）
                        item {
                            Spacer(Modifier.height(10.dp))
                            DemoCard {
                                Text("系统调整日志 ⏱", color = DemoC.White, fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
                                val logs = d.recent.take(2)
                                if (logs.isEmpty()) {
                                    Text("暂无调整记录", color = DemoC.Dim, fontSize = 11.sp,
                                        modifier = Modifier.padding(vertical = 12.dp))
                                } else {
                                    logs.forEachIndexed { i, r ->
                                        Row(
                                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text("${r.date.takeLast(5)} · ${r.label}", color = DemoC.White,
                                                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(r.task_title ?: "→ 顺延到下一个机动日", color = DemoC.Dim,
                                                    fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Text("记录", color = DemoC.Sub, fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold)
                                        }
                                        if (i == 0) Box(Modifier.fillMaxWidth().height(1.dp).background(DemoC.Line))
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekBar(day: DailyStat, peak: Int) {
    val h = if (peak <= 0 || day.minutes <= 0) 8f else (day.minutes.toFloat() / peak * 74f).coerceAtLeast(8f)
    val hot = day.is_today || (peak > 0 && day.minutes == peak)
    val ocean = skin.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(4.dp))
        Box(Modifier.width(30.dp).height(h.dp).clip(RoundedCornerShape(10.dp))
            .background(
                if (hot) Brush.verticalGradient(
                    if (ocean) listOf(DemoC.Gold, DemoC.Gold.copy(alpha = 0.72f))
                    else listOf(DemoC.Gold, DemoC.Orange))
                else Brush.verticalGradient(
                    if (ocean) listOf(DemoC.Orange, DemoC.Sky)
                    else listOf(DemoC.White.copy(alpha = 0.30f), DemoC.White.copy(alpha = 0.16f)))
            ))
        Spacer(Modifier.height(6.dp))
        Text(day.weekday, color = if (hot) DemoC.White else DemoC.Dim,
            fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BadgeCell(icon: Int, label: String, done: Int, total: Int, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier) {
        Image(painter = painterResource(icon), contentDescription = null, modifier = Modifier.size(76.dp))
        Text("$label $done/$total", color = DemoC.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
        Text("${if (total > 0) done * 100 / total else 0}% 完成", color = DemoC.Dim, fontSize = 9.sp)
    }
}
