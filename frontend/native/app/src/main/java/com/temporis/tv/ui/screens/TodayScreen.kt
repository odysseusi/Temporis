package com.temporis.tv.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.temporis.tv.R
import com.temporis.tv.data.Api
import com.temporis.tv.data.ListenStatus
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.TaskDetail
import com.temporis.tv.data.TodayItem
import com.temporis.tv.data.TodayResponse
import com.temporis.tv.data.WordItem
import com.temporis.tv.data.WordKnownBody
import com.temporis.tv.data.WordUnmarkBody
import com.temporis.tv.data.WordsResponse
import com.temporis.tv.ui.components.AvatarImage
import com.temporis.tv.ui.components.ReviewDialog
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvOfflineBanner
import com.temporis.tv.ui.components.TvHead
import com.temporis.tv.ui.components.TvPill
import com.temporis.tv.ui.components.TvSection
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.components.TvStreakCard
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.WordPackBrush
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.skin
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun TodayScreen(
    onPlay: (TaskDetail, List<Int>) -> Unit,
    onOpenMe: () -> Unit = {},
) {
    var data by remember { mutableStateOf<TodayResponse?>(null) }
    var wordsData by remember { mutableStateOf<WordsResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var loadingRefresh by remember { mutableStateOf(false) }
    var streak by remember { mutableIntStateOf(0) }
    var profileName by remember { mutableStateOf("可可") }
    var profileAvatar by remember { mutableStateOf("") }
    var reviewFor by remember { mutableStateOf<TodayItem?>(null) }
    var listenFor by remember { mutableStateOf<Pair<String, ListenStatus>?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        loadingRefresh = true
        try {
            error = null
            data = Api.today()
            streak = runCatching { Api.statsReport().streak.current }.getOrDefault(0)
            val me = runCatching {
                Api.profiles().profiles.firstOrNull { it.id == Prefs.profileId }
            }.getOrNull()
            profileName = me?.name?.takeIf { it.isNotBlank() } ?: "可可"
            profileAvatar = me?.avatar.orEmpty()
            runCatching { wordsData = Api.words() }
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loadingRefresh = false
        }
    }

    /** 逐词已会 / 取消：只提交词级状态，成功后只刷词包，不动任务列表。 */
    fun setWordKnown(item: WordItem, known: Boolean) {
        scope.launch {
            val ok = runCatching {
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
            }.isSuccess
            if (ok) {
                runCatching { wordsData = Api.words() }
                toast = if (known) "已标记：${item.word}" else "已取消：${item.word}"
            } else {
                toast = "操作失败，请重试"
            }
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3500)
            toast = null
        }
    }

    // 连不上服务器时用空数据兜底，页头与框架保留，只在数据区顶部插离线提示条
    val today = data ?: TodayResponse()
    val p = skin()
    Box(Modifier.fillMaxSize().padding(start = d(96), end = d(96), top = d(54), bottom = d(176))) {
        when {
            data == null && error == null -> CircularProgressIndicator(color = Violet, modifier = Modifier.align(Alignment.Center))
            today.items.isEmpty() && error == null -> TvStateBox(today.error.ifBlank { "今天没有安排，好好休息" })
            else -> {
                // 太阳/月亮装饰：深蓝夜鲸皮肤放大月亮；其余皮肤保持原位
                val isOcean = p.id == com.temporis.tv.ui.theme.Skins.OCEAN
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                    Image(
                        painterResource(p.sunRes),
                        contentDescription = null,
                        modifier = Modifier
                            .size(d(if (isOcean) 260 else 245))
                            .offset(x = d(if (isOcean) 470 else 318), y = d(if (isOcean) -95 else -78)),
                        contentScale = ContentScale.Fit,
                    )
                }

                // 主视觉装饰（兔兔/鲸鱼）：独立浮层，深蓝夜鲸放大鲸鱼占比
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                    Image(
                        painterResource(p.foxRes),
                        contentDescription = null,
                        modifier = Modifier
                            .size(d(if (isOcean) 620 else 480))
                            .offset(x = d(if (isOcean) 40 else 70), y = d(if (isOcean) -300 else -250)),
                        contentScale = ContentScale.Fit,
                    )
                }

                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    TvOfflineBanner(error = error, onRetry = { reload++ })
                    TvHead(
                        hi = "Hi，$profileName ♥",
                        title = "今天学这 ${today.items.size} 项",
                        sub = "${dateLabel(today.date)} · 儿童模式 · 预算 ${today.budget.total_min} 分钟",
                        trailing = {
                            TvChip(if (loadingRefresh) "刷新中…" else "↻ 刷新") { reload++ }
                            // 今日页头像：聚焦确认进入「我的」页换头像
                            Box(
                                Modifier.size(d(76))
                                    .tvFocusable(onClick = onOpenMe, shape = RoundedCornerShape(d(999))),
                                contentAlignment = Alignment.Center,
                            ) {
                                AvatarImage(
                                    avatar = profileAvatar, name = profileName,
                                    modifier = Modifier.size(d(76)), textSize = t(32),
                                )
                            }
                        },
                    )

                    val done = today.items.count { it.status == "done" }
                    val b = today.budget
                    TvStreakCard(
                        streak = streak,
                        usedMin = b.review_used_min + b.new_used_min,
                        totalMin = b.total_min,
                        review = "复习 ${b.review_used_min}/${b.review_cap_min} 分",
                        newLearn = "新学 ${b.new_used_min}/${b.new_cap_min} 分",
                        done = "完成 $done/${today.items.size} 项",
                        percent = done.toFloat() / today.items.size,
                    )

                    // 今日词包：逐词「已会」，与任务列表解耦；遥控器焦点可选中并确认
                    val wordPack = wordsData
                    if (wordPack != null && wordPack.items.isNotEmpty()) {
                        WordPackSection(wordPack) { item -> setWordKnown(item, item.status != "known") }
                        Spacer(Modifier.height(d(18)))
                    }

                    TvSection("今日任务", "${today.items.size} 项 · 已完成 $done")

                    // 卡片按两列排布，但不自带滚动：整页由外层 Column 统一滚动
                    val rows = today.items.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(d(22))) {
                        rows.forEach { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(d(22)),
                            ) {
                                row.forEach { item ->
                                    Box(Modifier.weight(1f)) {
                                        TaskPill(item) { clicked ->
                                            if (clicked.type == "review") {
                                                reviewFor = clicked
                                            } else {
                                                scope.launch {
                                                    runCatching { Api.taskDetail(clicked.id) }.onSuccess { detail ->
                                                        // v8：绑定视频的听力任务不再在端上播放，改为展示完成条件。
                                                        if (!detail.playable && detail.listen_status != null) {
                                                            listenFor = detail.title to detail.listen_status!!
                                                            return@onSuccess
                                                        }
                                                        // 连播队列：今日列表中所有未完成的视频/音频任务，按当前顺序。
                                                        // 复习项用源任务 id（与 taskDetail 一致），绘本不进队列。
                                                        val queue = today.items
                                                            .filter { it.status != "done" }
                                                            .filter { item ->
                                                                val k = if (item.type == "review") item.kind.ifBlank { "video" } else item.kind
                                                                k == "video" || k == "audio"
                                                            }
                                                            .filter { it.listen_status?.mode != "video_or_speaker" }
                                                            .map { item ->
                                                                if (item.type == "review" && item.source_task_id > 0) item.source_task_id else item.id
                                                            }
                                                        onPlay(detail, queue)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(d(24)))
                }
            }
        }

        toast?.let { msg ->
            Box(Modifier.fillMaxSize().padding(bottom = d(120)), contentAlignment = Alignment.BottomCenter) {
                Text(msg, color = TextPrimary, fontSize = t(24))
            }
        }
    }

    reviewFor?.let { rv ->
        ReviewDialog(
            item = rv,
            onDismiss = { reviewFor = null },
            onDone = { msg ->
                reviewFor = null
                toast = msg
                reload++
            },
        )
    }

    listenFor?.let { (title, st) ->
        ListeningDialog(
            title = title, status = st,
            onDismiss = { listenFor = null },
            onRefresh = { listenFor = null; reload++ },
        )
    }
}

/** v8：听力任务完成条件说明——看两遍视频 / 让小爱播一遍，二者任一即可。 */
@Composable
private fun ListeningDialog(title: String, status: ListenStatus,
                            onDismiss: () -> Unit, onRefresh: () -> Unit) {
    val videoDone = status.video_target > 0 && status.video_views >= status.video_target
    val speakerDone = status.speaker_target > 0 && status.speaker_plays >= status.speaker_target
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("听力 · $title", color = TextPrimary, fontSize = t(28)) },
        text = {
            Column {
                Text("这一课的听力已经包含在视频里了，不用单独播放。",
                    color = TextPrimary, fontSize = t(22))
                Spacer(Modifier.height(d(12)))
                Text("完成任意一项即可：", color = TextPrimary,
                    fontSize = t(22), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(Modifier.height(d(8)))
                Text(
                    (if (videoDone) "✓ " else "○ ") +
                        "同集视频看 ${status.video_views}/${status.video_target} 遍" +
                        (if (videoDone) "（已完成）" else ""),
                    color = if (videoDone) Green else TextSecondary, fontSize = t(20))
                Spacer(Modifier.height(d(6)))
                Text(
                    (if (speakerDone) "✓ " else "○ ") +
                        "小爱音箱播放 ${status.speaker_plays}/${status.speaker_target} 遍" +
                        (if (speakerDone) "（已完成）" else ""),
                    color = if (speakerDone) Green else TextSecondary, fontSize = t(20))
                Spacer(Modifier.height(d(10)))
                Text("看满两遍视频，或让小爱播放一次，这项就自动完成。",
                    color = TextSecondary, fontSize = t(18))
            }
        },
        confirmButton = { TextButton(onClick = onRefresh) { Text("知道了·刷新", color = Amber) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭", color = TextSecondary) } },
    )
}

@Composable
private fun TaskPill(item: TodayItem, onClick: (TodayItem) -> Unit) {
    val (accent, icon) = when {
        item.type == "review" -> Violet to R.drawable.ic_phonics
        item.kind == "video" -> Amber to R.drawable.ic_story
        item.kind == "audio" -> Green to R.drawable.ic_numbers
        else -> Rose to R.drawable.ic_phonics
    }
    val done = item.status == "done"
    val percent = item.progress?.percent ?: 0.0
    val sub = when {
        done -> "◷ ${item.duration_min} 分钟 · 已完成"
        percent > 0.01 -> "◷ ${item.duration_min} 分钟 · 已看 ${(percent * 100).toInt()}%，继续"
        else -> "◷ ${item.duration_min} 分钟 · ${if (item.type == "review") "待复习" else "待学"}"
    }
    TvPill(accent = accent, icon = icon, title = item.title, sub = sub, done = done, onClick = { onClick(item) })
}

/** 今日词包区（TV）：两列排布，遥控器可聚焦确认，已会词打勾。 */
@Composable
private fun WordPackSection(data: WordsResponse, onToggle: (WordItem) -> Unit) {
    val known = data.items.count { it.status == "known" }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(d(22)))
            .background(WordPackBrush)
            .padding(d(20)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📖 今日词包", color = TextPrimary, fontSize = t(26))
            Spacer(Modifier.weight(1f))
            Text("已会 $known/${data.items.size}", color = TextSecondary, fontSize = t(18))
        }
        Spacer(Modifier.height(d(14)))
        val learn = data.items.filter { it.group == "learn" }
        val review = data.items.filter { it.group == "review" }
        if (learn.isNotEmpty()) {
            Text("新学", color = Amber, fontSize = t(16))
            Spacer(Modifier.height(d(6)))
            WordGrid(learn, onToggle)
        }
        if (review.isNotEmpty()) {
            Spacer(Modifier.height(d(12)))
            Text("复习", color = Violet, fontSize = t(16))
            Spacer(Modifier.height(d(6)))
            WordGrid(review, onToggle)
        }
    }
}

@Composable
private fun WordGrid(words: List<WordItem>, onToggle: (WordItem) -> Unit) {
    words.chunked(2).forEach { row ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = d(4)),
            horizontalArrangement = Arrangement.spacedBy(d(12)),
        ) {
            row.forEach { item ->
                WordCell(item, Modifier.weight(1f), onToggle)
            }
        }
    }
}

@Composable
private fun WordCell(item: WordItem, modifier: Modifier, onToggle: (WordItem) -> Unit) {
    val isKnown = item.status == "known"
    Row(
        modifier.clip(RoundedCornerShape(d(16)))
            .background(if (isKnown) Green.copy(alpha = 0.16f) else CardBg)
            .tvFocusable(onClick = { onToggle(item) }, shape = RoundedCornerShape(d(16)))
            .padding(horizontal = d(14), vertical = d(10)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (isKnown) "✓" else "○",
            color = if (isKnown) Green else TextSecondary,
            fontSize = t(20),
        )
        Spacer(Modifier.width(d(10)))
        Column(Modifier.weight(1f)) {
            Text(item.word, color = if (isKnown) TextSecondary else TextPrimary, fontSize = t(20))
            if (item.tier.isNotBlank()) {
                Text(item.tier, color = TextSecondary, fontSize = t(13))
            }
        }
        Text(
            if (isKnown) "已会" else "标记",
            color = if (isKnown) Green else Amber,
            fontSize = t(15),
        )
    }
}

private fun dateLabel(raw: String): String = runCatching {
    val date = LocalDate.parse(raw)
    val week = when (date.dayOfWeek.value) {
        1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"; 6 -> "六"; else -> "日"
    }
    "${date.monthValue}月${date.dayOfMonth}日 周$week"
}.getOrDefault(raw)
