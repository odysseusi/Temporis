package com.temporis.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.ui.theme.Amber
import com.temporis.mobile.ui.theme.Blue
import com.temporis.mobile.ui.theme.CardBg
import com.temporis.mobile.ui.theme.CardBg2
import com.temporis.mobile.ui.theme.Green
import com.temporis.mobile.ui.theme.Ink
import com.temporis.mobile.ui.theme.Ink2
import com.temporis.mobile.ui.theme.Rose
import com.temporis.mobile.ui.theme.Violet
import com.temporis.tv.data.Api
import com.temporis.tv.data.AudioFolderItem
import com.temporis.tv.data.AudioLibItem
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.SpeakerConfigBody
import com.temporis.tv.data.SpeakerItem
import com.temporis.tv.data.SpeakerPlayBody
import com.temporis.tv.data.SpeakerQueueItem
import com.temporis.tv.data.SpeakerTestBody
import com.temporis.tv.data.todayLocal
import kotlinx.coroutines.launch

/**
 * 音箱推送面板（手机版）：
 * - 设备多选（默认后端保存的播放组；单台默认发声，多选同步）
 * - 播放队列：当天课表音频自动生成（锁定不可删），可手动追加听力
 * - 播放 / 停止 / 试听 / 音量 / 保存默认组
 * 只写代码不实测（用户要求不要真去试小爱）。
 */
@Composable
fun SpeakerPanelM(
    taskId: Int? = null,
    onToast: (String) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val day = todayLocal()
    var devices by remember { mutableStateOf<List<SpeakerItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadErr by remember { mutableStateOf<String?>(null) }
    var volume by remember { mutableStateOf(Prefs.speakerVolume) }
    var busy by remember { mutableStateOf<String?>(null) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }

    // 播放队列
    var queue by remember { mutableStateOf<List<SpeakerQueueItem>>(emptyList()) }
    var queueLoading by remember { mutableStateOf(true) }
    var currentKey by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    BackHandler(enabled = !showAdd && busy == null) { onClose() }

    fun reloadQueue() {
        queueLoading = true
        scope.launch {
            try {
                val r = Api.speakerQueue(day)
                queue = r.items
                if (currentKey == null || r.items.none { it.key == currentKey }) {
                    currentKey = r.items.firstOrNull()?.key
                }
            } catch (e: Exception) {
                onToast("播放列表加载失败：" + (e.message ?: "").take(50))
            } finally {
                queueLoading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            val r = Api.speakers()
            devices = r.devices
            r.devices.forEach { d -> checked[d.device_id] = d.selected || d.device_id in r.selected }
        } catch (e: Exception) {
            loadErr = e.message ?: "音箱列表加载失败"
        } finally {
            loading = false
        }
        reloadQueue()
        // 从播放器进入：把当前任务对应的音频项设为首曲
        if (taskId != null) {
            try {
                val t = Api.taskDetail(taskId)
                if (t.kind == "audio" && t.resource_ref.isNotBlank()) {
                    val match = queue.firstOrNull { it.path == t.resource_ref }
                    if (match != null) currentKey = match.key
                }
            } catch (_: Exception) { }
        }
    }

    fun selectedIds(): List<String> = devices.filter { checked[it.device_id] == true }.map { it.device_id }

    fun saveGroup() {
        val ids = selectedIds()
        if (ids.isEmpty()) { onToast("至少选一台音箱"); return }
        busy = "保存"
        scope.launch {
            try {
                Api.saveSpeakerConfig(SpeakerConfigBody(ids))
                onToast("已保存默认播放组：${ids.size} 台")
            } catch (e: Exception) {
                onToast("保存失败：" + (e.message ?: "").take(60))
            } finally { busy = null }
        }
    }

    fun play(item: SpeakerQueueItem) {
        val ids = selectedIds()
        if (ids.isEmpty()) { onToast("至少选一台音箱"); return }
        busy = "推送"
        scope.launch {
            try {
                Prefs.speakerVolume = volume
                val r = Api.speakerPlayPath(item.path, volume, ids)
                val failed = r.devices.filter { !it.ok }
                currentKey = item.key
                onToast(
                    if (r.ok) "已推送「${item.title}」到 ${r.device_ids.size} 台音箱 · 音量 $volume"
                    else "推送失败：${failed.firstOrNull()?.error?.take(50) ?: r.detail.take(50) ?: "未知错误"}"
                )
            } catch (e: Exception) {
                val m = e.message ?: "推送失败"
                val d = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(m)?.groupValues?.get(1)
                onToast(d ?: ("推送失败：" + m.take(60)))
            } finally { busy = null }
        }
    }

    fun stop() {
        busy = "停止"
        scope.launch {
            try {
                Api.stopSpeaker(all = false)
                onToast("已停止播放组音箱")
            } catch (e: Exception) {
                onToast("停止失败：" + (e.message ?: "").take(60))
            } finally { busy = null }
        }
    }

    fun test(d: SpeakerItem) {
        busy = "试听 ${d.name}"
        scope.launch {
            try {
                Api.speakerTest(SpeakerTestBody(device_id = d.device_id, volume = 25))
                onToast("已在「${d.name.ifBlank { d.device_id }}」试听")
            } catch (e: Exception) {
                onToast("试听失败：" + (e.message ?: "").take(60))
            } finally { busy = null }
        }
    }

    fun removeManual(item: SpeakerQueueItem) {
        busy = "移除"
        scope.launch {
            try {
                Api.speakerQueueRemove(item.key, day)
                queue = queue.filter { it.key != item.key }
                if (currentKey == item.key) currentKey = queue.firstOrNull()?.key
                onToast("已移除「${item.title}」")
            } catch (e: Exception) {
                onToast("移除失败：" + (e.message ?: "").take(60))
            } finally { busy = null }
        }
    }

    Box(Modifier.fillMaxSize().background(CardBg2)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "推送到音箱", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text("关闭", color = Violet, fontSize = 14.sp, modifier = Modifier.clickable { onClose() })
            }
            Text(
                "默认一台发声，可勾选多台同步播放",
                color = Ink2, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp),
            )

            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 设备区
                item {
                    Text("音箱设备", color = Ink2, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (loading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Violet)
                        }
                    }
                } else if (loadErr != null) {
                    item { Text("设备加载失败：$loadErr", color = Rose, fontSize = 13.sp) }
                } else if (devices.isEmpty()) {
                    item { Text("没有发现音箱设备", color = Ink2, fontSize = 13.sp) }
                } else {
                    items(devices, key = { it.device_id }) { d ->
                        val on = checked[d.device_id] == true
                        Row(
                            Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp))
                                .clickable { checked[d.device_id] = !on }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(20.dp).background(
                                    if (on) Violet else Color.Transparent, CircleShape,
                                ),
                            )
                            Text(
                                d.name.ifBlank { d.device_id }, color = Ink,
                                fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                            )
                            Text(
                                "试听", color = Blue, fontSize = 12.sp,
                                modifier = Modifier.clickable(enabled = busy == null) { test(d) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            Text(if (on) "已选" else "未选", color = if (on) Green else Ink2, fontSize = 12.sp)
                        }
                    }
                }

                // 播放队列区
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            "本次播放列表", color = Ink2, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text("＋ 添加听力", color = Violet, fontSize = 13.sp,
                            modifier = Modifier.clickable { showAdd = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp))
                    }
                }
                item {
                    Text(
                        "课表曲目自动生成为列表，只能增不能删；手动添加的曲目可移除",
                        color = Ink2, fontSize = 11.sp,
                    )
                }
                if (queueLoading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Violet)
                        }
                    }
                } else if (queue.isEmpty()) {
                    item { Text("今天没有音频任务，点「添加听力」手动加入", color = Ink2, fontSize = 13.sp) }
                } else {
                    items(queue, key = { it.key }) { q ->
                        val active = q.key == currentKey
                        Row(
                            Modifier.fillMaxWidth().background(
                                if (active) Violet.copy(alpha = 0.14f) else CardBg,
                                RoundedCornerShape(12.dp),
                            ).padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    q.title, color = if (active) Violet else Ink,
                                    fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    (if (q.source == "auto") "课表" else "手动添加") +
                                        (if (q.duration_min > 0) " · ${q.duration_min} 分钟" else ""),
                                    color = Ink2, fontSize = 11.sp,
                                )
                            }
                            Text(
                                "▶ 播放", color = Violet, fontSize = 12.sp,
                                modifier = Modifier.clickable(enabled = busy == null) { play(q) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                            if (!q.locked) {
                                Text(
                                    "移除", color = Rose, fontSize = 12.sp,
                                    modifier = Modifier.clickable(enabled = busy == null) { removeManual(q) }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 音量
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("音量", color = Ink, fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("−", color = Violet, fontSize = 20.sp,
                        modifier = Modifier.clickable(enabled = busy == null) { volume = (volume - 10).coerceIn(0, 100) }
                            .padding(horizontal = 12.dp, vertical = 4.dp))
                    Text("$volume", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("＋", color = Violet, fontSize = 20.sp,
                        modifier = Modifier.clickable(enabled = busy == null) { volume = (volume + 10).coerceIn(0, 100) }
                            .padding(horizontal = 12.dp, vertical = 4.dp))
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionButton("保存默认组", Violet, Modifier.weight(1f), busy == null) { saveGroup() }
                ActionButton(
                    "▶ 播放当前", Violet, Modifier.weight(1f), busy == null && currentKey != null,
                ) { queue.firstOrNull { it.key == currentKey }?.let { play(it) } }
                ActionButton("停止", Amber, Modifier.weight(1f), busy == null) { stop() }
            }
            if (busy != null) Text("处理中：$busy", color = Ink2, fontSize = 12.sp)
        }

        // 添加听力子面板
        if (showAdd) {
            AddAudioPanel(
                day = day,
                onAdded = { reloadQueue(); onToast("已添加到播放列表") },
                onToast = onToast,
                onClose = { showAdd = false },
            )
        }
    }
}

/**
 * 添加听力子面板：与绘本 BooksScreenM 同链路的文件夹钻取。
 * - 默认按目录逐层浏览：文件夹卡片 → 当前目录直属音频
 * - 输入关键词后搜索全库，结果为扁平列表；清除关键词回到目录浏览
 */
@Composable
private fun AddAudioPanel(
    day: String,
    onAdded: () -> Unit,
    onToast: (String) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val stack = remember { ArrayDeque<String>() }
    var currentPrefix by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<AudioFolderItem>>(emptyList()) }
    var files by remember { mutableStateOf<List<AudioLibItem>>(emptyList()) }
    var keyword by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    fun enter(prefix: String) {
        stack.addLast(currentPrefix)
        currentPrefix = prefix
    }
    fun back(): Boolean =
        if (stack.isNotEmpty()) {
            currentPrefix = stack.removeLast()
            true
        } else false

    fun clearSearch() {
        keyword = ""
        submitted = ""
    }

    BackHandler {
        if (submitted.isNotBlank()) clearSearch()
        else if (!back()) onClose()
    }

    fun reload() {
        loading = true
        scope.launch {
            try {
                if (submitted.isNotBlank()) {
                    folders = emptyList()
                    files = Api.audioLibrary(q = submitted).items
                } else {
                    folders = Api.audioFolders(currentPrefix).items
                    files = Api.audioLibrary(prefix = currentPrefix, direct = true).items
                }
            } catch (e: Exception) {
                onToast("音频库加载失败：" + (e.message ?: "").take(50))
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(currentPrefix, submitted) { reload() }

    Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
        Column(
            Modifier.fillMaxSize().padding(16.dp).background(CardBg2, RoundedCornerShape(16.dp))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (stack.isNotEmpty() || submitted.isNotBlank()) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Ink,
                        modifier = Modifier.size(26.dp).clickable {
                            if (submitted.isNotBlank()) clearSearch() else back()
                        }.padding(2.dp),
                    )
                }
                Text(
                    buildString {
                        append("添加听力")
                        if (submitted.isNotBlank()) append(" · 搜索“").append(submitted).append("”")
                        else if (currentPrefix.isNotBlank()) append(" / ").append(currentPrefix.substringAfterLast('/'))
                    },
                    color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                Text("关闭", color = Violet, fontSize = 14.sp, modifier = Modifier.clickable { onClose() })
            }
            TextField(
                value = keyword, onValueChange = { keyword = it },
                label = { Text("搜索文件名", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = CardBg, unfocusedContainerColor = CardBg,
                    focusedTextColor = Ink, unfocusedTextColor = Ink,
                    focusedIndicatorColor = Violet, unfocusedIndicatorColor = Ink2,
                    cursorColor = Violet,
                ),
            )
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("搜索全部音频", color = Violet, fontSize = 13.sp,
                    modifier = Modifier.clickable { submitted = keyword.trim() })
                if (submitted.isNotBlank()) {
                    Text(" · 清除", color = Ink2, fontSize = 12.sp,
                        modifier = Modifier.clickable { clearSearch() })
                }
            }

            when {
                loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                folders.isEmpty() && files.isEmpty() ->
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            if (submitted.isNotBlank()) "没有找到音频文件" else "这个文件夹里没有音频",
                            color = Ink2, fontSize = 13.sp,
                        )
                    }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp),
                ) {
                    gridItems(folders, key = { "af-${it.prefix}" }) { f ->
                        AudioFolderCardM(f) { enter(f.prefix) }
                    }
                    gridItems(files, key = { "aa-${it.path}" }) { a ->
                        AudioFileCardM(a) {
                            scope.launch {
                                try {
                                    val r = Api.speakerQueueAdd(day, a.path, a.name)
                                    if (r.ok) {
                                        onAdded()
                                        onClose()
                                    } else {
                                        onToast(r.reason.ifBlank { "添加失败" })
                                    }
                                } catch (e: Exception) {
                                    onToast("添加失败：" + (e.message ?: "").take(50))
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
private fun AudioFolderCardM(f: AudioFolderItem, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
            .clickable(onClick = onClick).padding(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp))
                .background(CardBg2),
            contentAlignment = Alignment.Center,
        ) { Text("🎧", fontSize = 34.sp) }
        Text(
            f.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            buildString {
                append("${f.count} 首")
                if (f.subdirs > 0) append(" · ${f.subdirs} 夹")
            },
            color = Blue, fontSize = 11.sp,
        )
    }
}

@Composable
private fun AudioFileCardM(a: AudioLibItem, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).background(CardBg)
            .clickable(onClick = onClick).padding(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp))
                .background(Violet.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) { Text("♫", color = Violet, fontSize = 36.sp) }
        Text(
            a.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text("%.1f MB".format(a.size / 1048576.0), color = Ink2, fontSize = 11.sp)
    }
}

@Composable
private fun ActionButton(label: String, accent: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label, color = accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier.background(CardBg, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 12.dp),
    )
}
