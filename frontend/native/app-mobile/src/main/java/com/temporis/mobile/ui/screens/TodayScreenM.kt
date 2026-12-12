package com.temporis.mobile.ui.screens

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.temporis.mobile.R
import com.temporis.mobile.ui.theme.Coral
import com.temporis.mobile.ui.theme.Cream
import com.temporis.mobile.ui.theme.GoldOrangeGradient
import com.temporis.mobile.ui.theme.Green
import com.temporis.mobile.ui.theme.Ink
import com.temporis.mobile.ui.theme.Ink2
import com.temporis.mobile.ui.theme.InkOnCream
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.skin
import com.temporis.mobile.ui.theme.Violet
import com.temporis.mobile.ui.theme.OrangeHi
import com.temporis.mobile.ui.theme.Txt3
import com.temporis.mobile.ui.theme.Violet
import com.temporis.mobile.ui.theme.VioletPinkGradient
import com.temporis.tv.data.Api
import com.temporis.tv.data.ListenStatus
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.StatsReport
import com.temporis.tv.data.TodayItem
import com.temporis.tv.data.TodayResponse
import com.temporis.tv.data.WordItem
import com.temporis.tv.data.WordKnownBody
import com.temporis.tv.data.WordUnmarkBody
import com.temporis.tv.data.WordsResponse
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 今日学习（手机版）· 锁定版 storybook 黏土暖橙。
 * 对齐 clay-keep.html 第 8 屏：页头问候 + 狐狸太阳 hero + streak 环 + 四色任务胶囊。
 */
private val WD = listOf("日", "一", "二", "三", "四", "五", "六")

@Composable
fun TodayScreenM(
    dataVersion: Int,
    onPlay: (Int, List<Int>) -> Unit,
    onRead: (path: String, title: String, taskId: Int?) -> Unit,
    onOpenMe: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var data by remember { mutableStateOf<TodayResponse?>(null) }
    var wordsData by remember { mutableStateOf<WordsResponse?>(null) }
    var streak by remember { mutableStateOf<StatsReport?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var reviewTarget by remember { mutableStateOf<TodayItem?>(null) }
    var listenTarget by remember { mutableStateOf<Pair<String, ListenStatus>?>(null) }
    var showDone by remember { mutableStateOf(false) }
    var profileName by remember { mutableStateOf("可") }

    LaunchedEffect(Unit) { showDone = false }

    fun contentTaskId(item: TodayItem): Int =
        if (item.type == "review" && item.source_task_id > 0) item.source_task_id else item.id

    /** 连播队列：今日列表中未完成的视频/音频，按当前显示顺序；复习项用源任务 id。 */
    fun playQueue(): List<Int> = (data?.items ?: emptyList())
        .filter { it.status != "done" }
        .filter { item ->
            val k = if (item.type == "review") item.kind.ifBlank { "video" } else item.kind
            k == "video" || k == "audio"
        }
        .map { contentTaskId(it) }

    fun openContent(item: TodayItem) {
        val tid = contentTaskId(item)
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
    }

    /** 只刷新词包卡片，不动任务列表与整页滚动位置。 */
    fun reloadWords() {
        scope.launch {
            try { wordsData = Api.words() } catch (_: Exception) {}
        }
    }

    /** 逐词已会 / 取消：只提交词级状态，成功后只刷词包。 */
    fun setWordKnown(item: WordItem, known: Boolean) {
        scope.launch {
            try {
                if (known) {
                    Api.markWordKnown(WordKnownBody(
                        profile_id = Prefs.profileId,
                        word = item.word_key,
                        tier = item.tier,
                        date = wordsData?.date.orEmpty().ifBlank { LocalDate.now().toString() },
                        source_task_id = item.source_task_id,
                    ))
                } else {
                    Api.unmarkWordKnown(WordUnmarkBody(
                        profile_id = Prefs.profileId, word = item.word_key,
                    ))
                }
                wordsData = Api.words()
                Toast.makeText(ctx, if (known) "已标记：${item.word}" else "已取消：${item.word}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(ctx, "操作失败：${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(dataVersion, reload) {
        try {
            error = null
            data = Api.today()
            val active = Api.profiles().profiles.firstOrNull { it.id == Prefs.profileId }
            if (!active?.name.isNullOrBlank()) profileName = active!!.name
            try { streak = Api.statsReport() } catch (_: Exception) {}
            try { wordsData = Api.words() } catch (_: Exception) {}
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
        Column(Modifier.fillMaxSize()) {
            // 连不上服务器时仍渲染页面框架，用空数据兜底，只在数据区顶部插离线提示条
            val d = data ?: TodayResponse()
            when {
                data == null && error == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                else -> {
                    val today = LocalDate.now()
                    val wd = WD[today.dayOfWeek.value % 7]
                    val doneN = d.items.count { it.status == "done" }
                    val used = d.budget.new_used_min + d.budget.review_used_min
                    val total = d.budget.total_min.coerceAtLeast(1)
                    val frac = (used.toFloat() / total).coerceIn(0f, 1f)
                    val streakDays = streak?.streak?.current ?: 0

                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        item {
                            OfflineBannerM(error = error, onRetry = { reload++ })
                        }
                        item {
                            // 页头：删除 Hi 行与右上角头像 / 筛选，标题与副标位置不变；筛选固定「全部」
                            DemoHead(
                                hi = "Hi，$profileName ♥",
                                hideHi = true,
                                compact = true,
                                title = "今天学这 ${d.items.size} 项",
                                sub = "${today.format(DateTimeFormatter.ofPattern("M月d日"))} 周$wd · 儿童模式 · 预算 $total 分钟"
                                    + if (d.error.isNotBlank()) " · ${d.error}" else "",
                            )

                            // Hero：主视觉居中偏下 + 右上发光月亮/太阳；深蓝夜鲸皮肤放大鲸鱼占比
                            val isOcean = skin.id == com.temporis.mobile.ui.theme.Skins.OCEAN
                            Box(Modifier.fillMaxWidth().height(if (isOcean) 172.dp else 150.dp)) {
                                val sp = skin
                                Image(
                                    painter = painterResource(sp.sunRes), contentDescription = null,
                                    modifier = Modifier.align(Alignment.TopEnd)
                                        .padding(end = 20.dp).offset(y = (-70).dp)
                                        .size(if (isOcean) 168.dp else 152.dp),
                                    contentScale = ContentScale.Fit,
                                )
                                Image(
                                    painter = painterResource(sp.foxRes), contentDescription = null,
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .size(if (isOcean) 178.dp else 138.dp),
                                    contentScale = ContentScale.Fit,
                                )
                            }

                            // Streak 卡：火焰 + 连续天数 + 已学分钟 + 环形进度
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                                    .background(DemoC.streakBrush)
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("🔥", fontSize = 24.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("连续 $streakDays 天 · 已学 $used/$total 分钟", color = DemoC.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "复习 ${d.budget.review_used_min}/${d.budget.review_cap_min} 分 · "
                                            + "新学 ${d.budget.new_used_min}/${d.budget.new_cap_min} 分 · "
                                            + "完成 $doneN/${d.items.size} 项",
                                        color = DemoC.Sub, fontSize = 10.5.sp, modifier = Modifier.padding(top = 2.dp),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            RingProgress(frac = doneN.toFloat() / d.items.size.coerceAtLeast(1))
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                        // 今日词包：逐词「已会」，与任务列表解耦；点词只刷词包，不动视频/音频/任务
                        val wordPack = wordsData
                        if (wordPack != null && wordPack.items.isNotEmpty()) {
                            item {
                                WordPackCardM(words = wordPack.items, onToggle = { item ->
                                    setWordKnown(item, item.status != "known")
                                })
                                Spacer(Modifier.height(10.dp))
                            }
                        }

                        // 筛选入口已从今日页移除，固定展示全部任务
                        val shown = d.items
                        if (shown.isEmpty()) {
                            item {
                                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        if (error != null) "任务列表暂不可用" else "今天没有安排，好好休息",
                                        color = Ink2, fontSize = 15.sp,
                                    )
                                }
                            }
                        } else {
                            items(shown.filter { it.status != "done" }, key = { "${it.type}-${it.id}" }) { item ->
                                TodayPill(item) {
                                    val clicked = item
                                    when {
                                        clicked.type == "review" -> reviewTarget = clicked
                                        clicked.kind == "document" -> openContent(clicked)
                                        clicked.listen_status?.mode == "video_or_speaker" ->
                                            listenTarget = clicked.title to clicked.listen_status!!
                                        else -> onPlay(clicked.id, playQueue())
                                    }
                                }
                                Spacer(Modifier.height(9.dp))
                            }
                            // 已完成项折叠（demo 第 8 屏底部虚线卡）
                            val doneItems = shown.filter { it.status == "done" }
                            if (doneItems.isNotEmpty() && !showDone) {
                                item {
                                    DoneCollapsedPill(doneItems) { showDone = true }
                                    Spacer(Modifier.height(9.dp))
                                }
                            } else {
                                items(doneItems, key = { "done-${it.type}-${it.id}" }) { item ->
                                    TodayPill(item) {
                                        val clicked = item
                                        when {
                                            clicked.type == "review" -> reviewTarget = clicked
                                            clicked.kind == "document" -> openContent(clicked)
                                            clicked.listen_status?.mode == "video_or_speaker" ->
                                                listenTarget = clicked.title to clicked.listen_status!!
                                            else -> onPlay(clicked.id, playQueue())
                                        }
                                    }
                                    Spacer(Modifier.height(9.dp))
                                }
                            }
                        }
                        item { Spacer(Modifier.height(12.dp)) }
                    }
                }
            }
        }
    }

    reviewTarget?.let { rv ->
        ReviewDialogM(
            item = rv,
            onDismiss = { reviewTarget = null },
            onViewContent = {
                reviewTarget = null
                if (rv.kind == "document") openContent(rv) else onPlay(contentTaskId(rv), playQueue())
            },
            onDone = { msg ->
                reviewTarget = null
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                scope.launch { try { data = Api.today() } catch (_: Exception) {} }
            },
        )
    }

    listenTarget?.let { (title, st) ->
        listeningDialog(
            title = title, status = st,
            onDismiss = { listenTarget = null },
            onRefresh = {
                listenTarget = null
                scope.launch { try { data = Api.today() } catch (_: Exception) {} }
            },
        )
    }
}

/** v8：听力任务完成条件说明——看两遍视频 / 让小爱播一遍，二者任一即可。 */
@Composable
private fun listeningDialog(title: String, status: ListenStatus,
                            onDismiss: () -> Unit, onRefresh: () -> Unit) {
    val videoDone = status.video_target > 0 && status.video_views >= status.video_target
    val speakerDone = status.speaker_target > 0 && status.speaker_plays >= status.speaker_target
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("听力 · $title") },
        text = {
            Column {
                Text("这一课的听力已经包含在视频里了，不用单独播放。", fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Text("完成任意一项即可：", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    (if (videoDone) "✓ " else "○ ") +
                        "同集视频看 ${status.video_views}/${status.video_target} 遍" +
                        (if (videoDone) "（已完成）" else ""),
                    color = if (videoDone) Green else Ink2, fontSize = 13.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    (if (speakerDone) "✓ " else "○ ") +
                        "小爱音箱播放 ${status.speaker_plays}/${status.speaker_target} 遍" +
                        (if (speakerDone) "（已完成）" else ""),
                    color = if (speakerDone) Green else Ink2, fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text("看满两遍视频，或让小爱播放一次，这项就自动完成。",
                    color = Ink2, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = onRefresh) { Text("知道了·刷新") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** 今日任务胶囊（四色，按类型选图标与配色）。 */
@Composable
private fun TodayPill(item: TodayItem, onClick: () -> Unit) {
    val isReview = item.type == "review"
    val kind = if (isReview) (item.kind.ifBlank { "video" }) else item.kind
    val pillType = when {
        isReview -> 0
        kind == "audio" -> 2
        kind == "document" -> 3
        else -> 1
    }
    val iconRes = when (kind) {
        "audio" -> R.drawable.ic_numbers
        "document" -> R.drawable.ic_story
        else -> R.drawable.ic_phonics
    }
    DemoPill(
        title = item.title,
        sub = "◷ ${item.duration_min} 分钟 · ${tagOf(item)}"
            + if (item.status == "done") " · 已完成" else "",
        type = pillType,
        icon = {
            Image(
                painter = painterResource(iconRes), contentDescription = null,
                modifier = Modifier.size(46.dp),
            )
        },
        done = item.status == "done",
        onClick = onClick,
    )
}

/** 已完成折叠卡（demo 第 8 屏）：虚线框 + 类型统计 + 绿色 ✓，点击展开已完成列表。 */
@Composable
private fun DoneCollapsedPill(items: List<TodayItem>, onExpand: () -> Unit) {
    val dashColor = DemoC.Orange2.copy(alpha = 0.28f)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(DemoC.Orange2.copy(alpha = 0.08f))
            .drawBehind {
                drawRoundRect(
                    color = dashColor,
                    cornerRadius = CornerRadius(24.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 11f), 0f),
                    ),
                )
            }
            .clickable(onClick = onExpand)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "还有 ${items.size} 项 · 已完成", color = DemoC.White,
                fontSize = 15.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                kindCountText(items), color = DemoC.Dim, fontSize = 10.5.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(DemoC.Sage.copy(alpha = 0.9f)),
            contentAlignment = Alignment.Center,
        ) { Text("✓", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
    }
}

private fun kindCountText(items: List<TodayItem>): String =
    items.groupBy {
        when {
            it.type == "review" -> "复习"
            it.kind == "audio" -> "听力"
            it.kind == "document" -> "绘本"
            else -> "视频"
        }
    }.entries.joinToString(" · ") { "${it.key} ${it.value.size}" }

/** streak 右侧环形进度：金色弧 + 中心百分比。 */
@Composable
private fun RingProgress(frac: Float) {
    val gold = DemoC.Gold
    val track = DemoC.White.copy(alpha = 0.16f)
    Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(62.dp)) {
            val stroke = 6.dp.toPx()
            drawArc(track, 0f, 360f, false, style = Stroke(stroke))
            drawArc(gold, -90f, 360f * frac, false, style = Stroke(stroke))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${(frac * 100).toInt()}%", color = DemoC.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text("完成", color = Txt3, fontSize = 7.5.sp)
        }
    }
}

/** 今日词包卡片：逐词「已会」，与任务列表解耦。新学/复习分组，已会词置灰勾选。 */
@Composable
private fun WordPackCardM(words: List<WordItem>, onToggle: (WordItem) -> Unit) {
    val known = words.count { it.status == "known" }
    val learn = words.filter { it.group == "learn" }
    val review = words.filter { it.group == "review" }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(DemoC.warmCardBrush)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📖", fontSize = 17.sp)
            Spacer(Modifier.width(8.dp))
            Text("今日词包", color = DemoC.Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("已会 $known/${words.size}", color = DemoC.Sub, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        if (learn.isNotEmpty()) {
            Text("新学", color = DemoC.Orange2, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            learn.forEach { WordRowM(it, onToggle) }
        }
        if (review.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("复习", color = DemoC.Gold, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            review.forEach { WordRowM(it, onToggle) }
        }
    }
}

@Composable
private fun WordRowM(item: WordItem, onToggle: (WordItem) -> Unit) {
    val isKnown = item.status == "known"
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            item.word,
            color = if (isKnown) DemoC.Dim else DemoC.Ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (item.tier.isNotBlank()) {
            Text(item.tier, color = DemoC.Sub, fontSize = 10.sp)
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier.clip(RoundedCornerShape(999.dp))
                .let { m -> if (isKnown) m.background(DemoC.Sage.copy(alpha = 0.22f)) else m.background(DemoC.orangeBrush) }
                .clickable { onToggle(item) }
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(
                if (isKnown) "✓ 已会" else "标记已会",
                color = if (isKnown) DemoC.Sage else DemoC.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun descOf(item: TodayItem): String = when {
    item.type == "review" -> "再复习一次，加深记忆"
    item.kind == "audio" -> "认真听一听，跟着声音开口说"
    item.kind == "document" -> "翻开绘本，一起读一读"
    else -> "跟着视频一起学英语，认识新朋友吧！"
}

private fun tagOf(item: TodayItem): String {
    if (item.type == "review") return "复习"
    val m = Regex("S\\s*\\d+\\s*E\\s*\\d+", RegexOption.IGNORE_CASE).find(item.title)
    if (m != null) return m.value.replace(Regex("\\s+"), "").uppercase()
    return when (item.kind) {
        "audio" -> "听力"
        "document" -> "绘本"
        else -> "视频"
    }
}

/** 四色任务胶囊：桃（复习）/金（视频）/蓝（听力）/粉（绘本），圆图标 + 标题 + 时长 + 右圆钮。 */
@Composable
private fun TaskCardM(item: TodayItem, onClick: (TodayItem) -> Unit) {
    val isReview = item.type == "review"
    val done = item.status == "done"
    val kind = if (isReview) (item.kind.ifBlank { "video" }) else item.kind
    val tag = tagOf(item)

    val iconRes = when (kind) {
        "audio" -> R.drawable.ic_numbers
        "document" -> R.drawable.ic_story
        else -> R.drawable.ic_phonics
    }
    val t = when {
        isReview -> skin.taskTones.review
        kind == "audio" -> skin.taskTones.audio
        kind == "document" -> skin.taskTones.book
        else -> skin.taskTones.video
    }
    val chipColor = t.accent
    val ink = t.ink

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(t.from, t.to)))
            .clickable { if (!done) onClick(item) }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(t.bubble),
            contentAlignment = Alignment.Center,
        ) {
            Image(painter = painterResource(iconRes), contentDescription = null, modifier = Modifier.size(40.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$tag · ${item.duration_min} 分钟", color = ink.copy(alpha = 0.72f), fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.clip(RoundedCornerShape(999.dp)).background(chipColor.copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 1.dp)) {
                    Text(tag, color = chipColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(t.bubble),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (done) "✓" else "›", color = if (done) Green else ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}
