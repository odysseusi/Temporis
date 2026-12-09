package com.temporis.mobile.ui.screens

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.mobile.BuildConfig
import com.temporis.mobile.ui.theme.CurrentSkin
import com.temporis.mobile.ui.theme.Green
import com.temporis.mobile.ui.theme.Ink
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.Skins
import com.temporis.mobile.ui.theme.Violet
import com.temporis.mobile.ui.theme.paletteOf
import com.temporis.tv.data.Api
import com.temporis.tv.data.Prefs
import kotlinx.coroutines.launch
import com.temporis.tv.data.ProfileItem

/**
 * 我的（手机版）· 对齐 clay-keep.html 第 10–14 屏：
 * 档案列表 / 播放偏好 / 外观主题 / 音箱播放组 / 晨间播报 / 设备与服务。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MeScreenM(
    onProfileSwitched: () -> Unit,
    onToggleTheme: () -> Unit,
    onLogout: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var profiles by remember { mutableStateOf<List<ProfileItem>>(emptyList()) }
    var broadcast by remember { mutableStateOf<com.temporis.tv.data.BroadcastInfo?>(null) }
    var speakerCount by remember { mutableStateOf(0) }
    var dailyBudget by remember { mutableStateOf(30) }
    var speed by remember { mutableStateOf(1.0f) }
    var eyeCare by remember { mutableStateOf(true) }
    var autoNext by remember { mutableStateOf(Prefs.autoNext) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var showSpeaker by remember { mutableStateOf(false) }
    // B3：服务地址可编辑（Api.url 每次读 Prefs.serverUrl，保存即生效）
    var editingServer by remember { mutableStateOf(false) }
    var serverDraft by remember { mutableStateOf(Prefs.serverUrl) }
    // P3：管理台令牌
    var editingToken by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf(Prefs.apiToken) }
    var showAvatarPicker by remember { mutableStateOf(false) }
    var showProfilePicker by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        loading = true
        error = null
        try {
            profiles = Api.profiles().profiles
            broadcast = Api.broadcastInfo()
            speakerCount = Api.speakers().devices.size
            try { dailyBudget = Api.planInfo().daily_budget_min } catch (_: Exception) {}
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
            refreshing = false
        }
    }

    val active = profiles.firstOrNull { it.id == Prefs.profileId }
    val displayName = active?.name ?: "可可"
    val displayAvatar = active?.avatar.orEmpty()
    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = DemoC.Orange,
        uncheckedThumbColor = DemoC.White,
        uncheckedTrackColor = DemoC.White.copy(alpha = 0.22f),
    )

    PullRefreshM(
        refreshing = refreshing,
        onRefresh = { refreshing = true; reload++ },
        modifier = Modifier.fillMaxSize(),
    ) {
        NightSkyBackground(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            when {
                // 「我的」页承载服务器地址设置——连不上时更要完整显示，用户才能改地址自救
                error == null && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp),
                ) {
                    item { OfflineBannerM(error = error, onRetry = { reload++ }) }
                    item {
                        // demo .s-me .top：头像 + 名字 + 副标 + 编辑胶囊
                        Row(
                            Modifier.fillMaxWidth().padding(top = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 点头像进入头像选择器；长按仍保留原来的换肤入口
                            Box(
                                Modifier.size(72.dp).clip(CircleShape)
                                    .combinedClickable(
                                        onClick = { showAvatarPicker = true },
                                        onLongClick = {
                                            onToggleTheme()
                                            Toast.makeText(
                                                ctx,
                                                "已切换到「${CurrentSkin.palette.zh}」皮肤",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                AvatarImageM(
                                    avatar = displayAvatar, name = displayName,
                                    modifier = Modifier.size(72.dp), textSize = 30.sp,
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(displayName, color = DemoC.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                Text("家庭档案 · 多学习者切换", color = DemoC.Dim, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 2.dp))
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(DemoC.Orange2.copy(alpha = 0.14f))
                                    .border(1.dp, DemoC.Orange2.copy(alpha = 0.26f), RoundedCornerShape(999.dp))
                                    .clickable { showAvatarPicker = true }
                                    .padding(horizontal = 15.dp, vertical = 7.dp),
                            ) { Text("换头像", color = DemoC.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }

                    // 10 · 档案列表：合成一行，点击弹出选择框（删除「新建档案」）
                    item { DemoGroupTitle("档案列表") }
                    item {
                        DemoCard {
                            DemoLine(
                                glyph = "★",
                                label = displayName,
                                sub = "每日 $dailyBudget 分钟 · 家庭档案 · 点击查看全部",
                                value = "切换",
                                valueColor = DemoC.Sub,
                                showDivider = false,
                                onClick = { showProfilePicker = true },
                            )
                        }
                    }

                    // 11 · 播放偏好
                    item { DemoGroupTitle("播放偏好") }
                    item {
                        DemoCard {
                            DemoLine("◷", "每日预算", "超出部分自动顺延到明天", "$dailyBudget 分钟") {
                                dailyBudget = if (dailyBudget >= 60) 10 else dailyBudget + 10
                            }
                            DemoLine("▷", "默认倍速", "超过 1.5x 不计入有效时长", "${speed}x") {
                                speed = when (speed) { 1.0f -> 1.25f; 1.25f -> 1.5f; else -> 1.0f }
                                Toast.makeText(ctx, "默认倍速 ${speed}x", Toast.LENGTH_SHORT).show()
                            }
                            DemoLine("◉", "护眼提醒", "连续 30 分钟提醒休息", trailing = {
                                Switch(checked = eyeCare, onCheckedChange = { eyeCare = it }, colors = switchColors)
                            }, onClick = { eyeCare = !eyeCare })
                            DemoLine(
                                "↻", "完成自动下一条",
                                if (autoNext) "已开启 · 完成后自动拉取下一项" else "已关闭 · 播完停在本条",
                                showDivider = false,
                                trailing = {
                                    Switch(checked = autoNext, onCheckedChange = {
                                        autoNext = it
                                        Prefs.autoNext = it
                                    }, colors = switchColors)
                                },
                                onClick = {
                                    autoNext = !autoNext
                                    Prefs.autoNext = autoNext
                                },
                            )
                        }
                    }

                    // 11 · 外观主题：四套皮肤包（与 TV 端同源，结构不动只换 token）
                    item { DemoGroupTitle("外观主题") }
                    item { SkinPicker(ctx) }

                    // 12 · 音箱播放组
                    item { DemoGroupTitle("音箱播放组") }
                    item {
                        DemoCard {
                            DemoLine("♫", "小爱音箱 · $speakerCount 台在线",
                                "听力任务与播放页默认推送到播放组",
                                valueColor = Green, showDivider = false,
                                value = if (speakerCount > 0) "播放组" else "未选",
                            ) { showSpeaker = true }
                        }
                    }

                    // 13 · 晨间播报
                    item { DemoGroupTitle("晨间播报") }
                    item {
                        DemoCard {
                            DemoLine("☀", "开启定时播报", "到点让小爱朗读今日学习和复习",
                                trailing = {
                                    Switch(checked = broadcast?.enabled == true,
                                        onCheckedChange = {
                                            Toast.makeText(ctx, "播报开关请在家长端网页版设置", Toast.LENGTH_SHORT).show()
                                        }, colors = switchColors)
                                }, onClick = {})
                            DemoLine("◷", "播报时间", "上次播报 ${broadcast?.last_date ?: "--"} · ${broadcast?.last_error.orEmpty()}",
                                broadcast?.time?.takeIf { it.isNotBlank() } ?: "07:30", showDivider = false) {}
                        }
                    }

                    // 14 · 设备与服务
                    item { DemoGroupTitle("设备与服务") }
                    item {
                        DemoCard {
                            DemoLine("⌁", "本地后端", Prefs.serverUrl, "点此修改",
                                valueColor = DemoC.Sage) { editingServer = true }
                            if (editingServer) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = serverDraft,
                                    onValueChange = { serverDraft = it },
                                    label = { Text("服务地址") },
                                    placeholder = { Text("http://192.168.91.130:8899") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(onClick = {
                                        val normalized = Prefs.normalizeServerUrl(serverDraft)
                                        if (normalized == null) {
                                            Toast.makeText(ctx, "地址格式不对，需形如 http://IP:8899", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Prefs.serverUrl = normalized
                                            serverDraft = normalized
                                            editingServer = false
                                            Toast.makeText(ctx, "服务地址已更新", Toast.LENGTH_SHORT).show()
                                        }
                                    }) { Text("保存") }
                                    Button(onClick = {
                                        Prefs.serverUrl = Prefs.DEFAULT_SERVER_URL
                                        serverDraft = Prefs.DEFAULT_SERVER_URL
                                        editingServer = false
                                        Toast.makeText(ctx, "已恢复默认地址", Toast.LENGTH_SHORT).show()
                                    }) { Text("恢复默认") }
                                }
                            }
                            DemoLine("⚿", "管理台令牌",
                                if (Prefs.apiToken.isEmpty()) "未设置（后端开启鉴权时需要）" else "已设置",
                                "点此修改") { editingToken = true }
                            if (editingToken) {
                                androidx.compose.material3.OutlinedTextField(
                                    value = tokenDraft,
                                    onValueChange = { tokenDraft = it },
                                    label = { Text("管理台令牌") },
                                    placeholder = { Text("后端 data/admin_token.txt 内容") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(onClick = {
                                        Prefs.apiToken = tokenDraft
                                        editingToken = false
                                        Toast.makeText(ctx, "令牌已保存", Toast.LENGTH_SHORT).show()
                                    }) { Text("保存") }
                                    Button(onClick = {
                                        Prefs.apiToken = ""
                                        tokenDraft = ""
                                        editingToken = false
                                        Toast.makeText(ctx, "令牌已清空", Toast.LENGTH_SHORT).show()
                                    }) { Text("清空") }
                                }
                            }
                            DemoLine("♫", "音箱播放组", "小爱音箱 · $speakerCount 台在线",
                                if (speakerCount > 0) "在线" else "离线",
                                valueColor = if (speakerCount > 0) DemoC.Sage else Ink) {}
                            DemoLine("▤", "本地媒体服务", "NAS 本地流", "正常",
                                valueColor = DemoC.Sage) {}
                            DemoLine("◈", "客户端版本", "V${BuildConfig.VERSION_NAME}",
                                "正式版", valueColor = DemoC.Sage) {}
                            DemoLine("↪", "退出登录", "返回登录页，切换其他普通账号",
                                "退出", valueColor = DemoC.Orange2, showDivider = false) { onLogout() }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

    if (showProfilePicker) {
        AlertDialog(
            onDismissRequest = { showProfilePicker = false },
            title = { Text("切换档案", color = DemoC.White, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    profiles.forEach { p ->
                        val current = p.id == Prefs.profileId
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                showProfilePicker = false
                                if (!current) {
                                    Prefs.profileId = p.id
                                    Toast.makeText(ctx, "已切换到「${p.name}」", Toast.LENGTH_SHORT).show()
                                    onProfileSwitched()
                                }
                            }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape)
                                    .background(DemoC.Orange2.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) { Text("★", color = DemoC.Orange2, fontSize = 14.sp) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = DemoC.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("每日 $dailyBudget 分钟 · 已排 ${p.id.take(6)}",
                                    color = DemoC.Dim, fontSize = 10.sp)
                            }
                            if (current) Text("当前", color = DemoC.Sage, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showProfilePicker = false }) { Text("关闭") }
            },
        )
    }

    if (showSpeaker) {
        SpeakerPanelM(
            taskId = null,
            onToast = { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() },
            onClose = { showSpeaker = false },
        )
    }

    if (showAvatarPicker) {
        val pickerMe = profiles.firstOrNull { it.id == Prefs.profileId }
        fun applyAvatar(key: String, upload: Boolean) {
            scope.launch {
                try {
                    if (upload) Api.uploadAvatar(Prefs.profileId, key)
                    else Api.setAvatar(Prefs.profileId, key)
                    profiles = Api.profiles().profiles
                    Toast.makeText(ctx, "头像已更新", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(ctx, "头像保存失败：${e.message}", Toast.LENGTH_SHORT).show()
                } finally {
                    showAvatarPicker = false
                }
            }
        }
        AvatarPickerM(
            current = pickerMe?.avatar.orEmpty(),
            name = pickerMe?.name ?: displayName,
            onPick = { applyAvatar(it, false) },
            onUpload = { applyAvatar(it, true) },
            onClose = { showAvatarPicker = false },
        )
    }
}

private fun serverHost(): String = Prefs.serverUrl
    .replace(Regex("^https?://"), "")
    .substringBefore("/")
    .substringBefore(":")

/**
 * 皮肤选择：五套皮肤包（storybook / paper / forest / night / ocean，前四套与 TV 端同源）。
 * 每行左侧三色点预览该皮肤的 底色 / 主色 / 强调色，点击即时全站换肤并持久化。
 */
@Composable
private fun SkinPicker(ctx: android.content.Context) {
    val active = CurrentSkin.id
    DemoCard {
        Skins.ids.forEachIndexed { idx, id ->
            val p = paletteOf(id)
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        CurrentSkin.set(id)
                        Toast.makeText(ctx, "已切换到「${Skins.names[id]}」皮肤", Toast.LENGTH_SHORT).show()
                    }
                    .padding(vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(p.bg0, p.orange, p.gold).forEach { c ->
                        Box(
                            Modifier.size(13.dp).clip(CircleShape).background(c)
                                .border(1.dp, DemoC.White.copy(alpha = 0.30f), CircleShape),
                        )
                    }
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        Skins.names[id] ?: id,
                        color = if (id == active) DemoC.Orange2 else DemoC.White,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    )
                    Text(
                        Skins.descs[id] ?: "",
                        color = DemoC.Dim, fontSize = 10.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (id == active) Text("✓", color = DemoC.Sage, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            if (idx < Skins.ids.lastIndex) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(DemoC.Line))
            }
        }
    }
}
