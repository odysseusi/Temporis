package com.temporis.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import com.temporis.tv.BuildConfig
import com.temporis.tv.data.Api
import com.temporis.tv.data.BroadcastConfigBody
import com.temporis.tv.data.BroadcastInfo
import com.temporis.tv.data.Prefs
import com.temporis.tv.data.ProfilesResp
import com.temporis.tv.data.SpeakerConfigBody
import com.temporis.tv.data.SpeakerTestBody
import com.temporis.tv.data.SpeakersResp
import com.temporis.tv.ui.components.AvatarImage
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.CtaLo
import com.temporis.tv.ui.theme.CurrentSkin
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Txt4
import com.temporis.tv.ui.theme.Skins
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 「系统设置」页（对应 demo #v-me）：档案列表（仅切换）/ 播放偏好 / 设备与服务 / 课表 /
 * 音箱播放组 / 晨间播报 / 外观主题。
 * 用户创建与管理统一在后台管理页面完成，TV 端不提供新建档案入口；
 * 播报配置走 POST /api/broadcast/config，服务端持久化。
 */
@Composable
fun SettingsScreen(onLogout: () -> Unit) {
    var profiles by remember { mutableStateOf<ProfilesResp?>(null) }
    var speakers by remember { mutableStateOf<SpeakersResp?>(null) }
    var broadcast by remember { mutableStateOf<BroadcastInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var toast by remember { mutableStateOf<String?>(null) }
    var currentProfile by remember { mutableStateOf(Prefs.profileId) }

    var selectedSpeakers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var broadcastOn by remember { mutableStateOf(false) }
    var broadcastTime by remember { mutableStateOf("07:30") }
    // B3：服务地址可编辑；改完立即生效（Api.url 每次读 Prefs.serverUrl）
    var editingServer by remember { mutableStateOf(false) }
    var serverDraft by remember { mutableStateOf(Prefs.serverUrl) }
    // P3：管理台令牌，后端开启鉴权时写接口需要
    var editingToken by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf(Prefs.apiToken) }
    var broadcastVolume by remember { mutableIntStateOf(60) }
    var eyeCare by remember { mutableStateOf(true) }
    var autoNext by remember { mutableStateOf(Prefs.autoNext) }
    var showAvatarPicker by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(reload) {
        try {
            profiles = Api.profiles()
            speakers = Api.speakers()
            val b = Api.broadcastInfo()
            broadcast = b
            broadcastOn = b.enabled
            if (b.time.isNotBlank()) broadcastTime = b.time
            if (b.volume > 0) broadcastVolume = b.volume
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        }
    }
    LaunchedEffect(speakers) {
        speakers?.let { sp ->
            selectedSpeakers = sp.selected.ifEmpty {
                sp.devices.filter { it.selected }.map { it.device_id }
            }.toSet()
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3000)
            toast = null
        }
    }

    /** 播报配置服务端持久化；保存成功后用返回的最新配置覆盖本地状态。 */
    fun persistBroadcast(
        enabled: Boolean = broadcastOn,
        time: String = broadcastTime,
        volume: Int = broadcastVolume,
    ) {
        scope.launch {
            runCatching {
                Api.saveBroadcastConfig(
                    BroadcastConfigBody(
                        enabled = enabled,
                        time = time,
                        profile = currentProfile,
                        speaker = broadcast?.speaker.orEmpty(),
                        volume = volume,
                    ),
                )
            }.onSuccess { saved ->
                broadcast = saved
                toast = if (enabled) "晨间播报已开启 · $time" else "晨间播报已关闭"
            }.onFailure { toast = "保存失败：${it.message}" }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(start = d(96), end = d(96), top = d(54), bottom = d(176)),
    ) {
        if (error != null && profiles == null && speakers == null && broadcast == null) {
            TvStateBox("加载失败：$error")
        } else {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                val allProfiles = profiles?.profiles.orEmpty()
                val me = allProfiles.firstOrNull { it.id == currentProfile }
                val meName = me?.name?.ifBlank { "可可" } ?: "可可"
                val meAvatar = me?.avatar.orEmpty()
                val devices = speakers?.devices.orEmpty()

                // 顶部头像行：刷新按钮 + 点头像进入头像选择器（自定义上传在手机端）
                Row(Modifier.fillMaxWidth()) {
                    TvChip(if (profiles == null) "刷新中…" else "↻ 刷新") { reload++ }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(22)),
                ) {
                    Box(
                        Modifier.size(d(72))
                            .tvFocusable(onClick = { showAvatarPicker = true }, shape = RoundedCornerShape(d(999))),
                        contentAlignment = Alignment.Center,
                    ) {
                        AvatarImage(meAvatar, meName, Modifier.size(d(72)), textSize = t(32))
                    }
                    Column {
                        Text(meName, color = TextPrimary, fontSize = t(30), fontWeight = FontWeight.Bold)
                        Text("家庭档案 · 多学习者切换", color = Txt3, fontSize = t(22))
                    }
                    Box(Modifier.weight(1f))
                    MeButton("换头像") { showAvatarPicker = true }
                }

                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(top = d(14)),
                    horizontalArrangement = Arrangement.spacedBy(d(26)),
                ) {
                    // 左列：末张卡片吸收剩余高度，让两栏底部对齐
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(d(14)),
                    ) {
                        MeCard("档案列表") {
                            allProfiles.forEach { prof ->
                                MeRow(
                                    title = prof.name.ifBlank { prof.id },
                                    desc = if (prof.id == currentProfile) "每日 30 分钟 · 当前使用" else "点击切换使用该档案",
                                ) {
                                    if (prof.id == currentProfile) {
                                        Text("当前", color = Green, fontSize = t(22), fontWeight = FontWeight.Bold)
                                    } else {
                                        MeButton("切换 ›") {
                                            currentProfile = prof.id
                                            Prefs.profileId = prof.id
                                            toast = "已切换到「${prof.name}」，返回今日页即生效"
                                        }
                                    }
                                }
                            }
                            if (allProfiles.isEmpty()) {
                                Text("档案加载中…", color = Txt3, fontSize = t(20))
                            }
                            // 用户创建/管理统一在后台管理页面完成，TV 端只做档案切换。
                        }

                        MeCard(
                            "播放偏好",
                            modifier = Modifier.weight(1f),
                            fillHeight = true,
                        ) {
                            MeRow("默认倍速", "超过 1.5x 不计入有效时长") {
                                Text("1.0x", color = TextSecondary, fontSize = t(22))
                            }
                            MeRow("护眼提醒", "连续 30 分钟提醒休息") {
                                MeSwitch(eyeCare) { eyeCare = !eyeCare }
                            }
                            MeRow(
                                "完成自动下一条",
                                if (autoNext) "已开启 · 今日计划与课外视频播完自动续播" else "已关闭 · 播完停在本条",
                            ) {
                                MeSwitch(autoNext) {
                                    autoNext = !autoNext
                                    Prefs.autoNext = autoNext
                                    toast = if (autoNext) "自动下一个已开启" else "自动下一个已关闭"
                                }
                            }
                        }

                    }

                    // 右列
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(d(14)),
                    ) {
                        MeCard("音箱播放组") {
                            if (devices.isEmpty()) {
                                Text("未检测到音箱", color = Txt3, fontSize = t(20))
                            } else {
                                devices.take(4).forEach { dev ->
                                    val on = dev.device_id in selectedSpeakers
                                    MeRow(
                                        title = dev.name.ifBlank { dev.device_id },
                                        desc = "智能音箱 · ${dev.device_id}",
                                        leading = {
                                            SpeakerDot(on) {
                                                val next = if (on) selectedSpeakers - dev.device_id else selectedSpeakers + dev.device_id
                                                selectedSpeakers = next
                                                scope.launch {
                                                    runCatching { Api.saveSpeakerConfig(SpeakerConfigBody(next.toList())) }
                                                        .onSuccess { toast = "播放组已更新" }
                                                        .onFailure { toast = "保存失败：${it.message}" }
                                                }
                                            }
                                        },
                                    ) {
                                        MeButton("试听") {
                                            scope.launch {
                                                runCatching {
                                                    Api.speakerTest(SpeakerTestBody(device_id = dev.device_id, volume = 25))
                                                }.onSuccess { r ->
                                                    toast = if (r.ok) "已向「${dev.name}」发送试听" else "试听失败：${r.device_id}"
                                                }.onFailure { toast = "试听失败：${it.message}" }
                                            }
                                        }
                                        Text(
                                            if (on) "播放组" else "未选",
                                            color = if (on) Green else Txt3, fontSize = t(20),
                                        )
                                    }
                                }
                            }
                        }

                        MeCard("晨间播报") {
                            MeRow("开启定时播报", "到点让小爱朗读今日学习和复习") {
                                MeSwitch(broadcastOn) {
                                    broadcastOn = !broadcastOn
                                    persistBroadcast(enabled = broadcastOn)
                                }
                            }
                            MeRow(
                                "播报时间",
                                "上次播报 ${broadcast?.last_date?.ifBlank { "无" } ?: "无"} · ${
                                    if (broadcast?.last_error?.isNotBlank() == true) "失败 1 次" else "正常"
                                }",
                            ) {
                                MeInput(broadcastTime, "07:30") { broadcastTime = it }
                                MeButton("设定") {
                                    persistBroadcast(time = broadcastTime)
                                }
                            }
                            MeRow("档案 · 音箱", "朗读档案与播报音箱") {
                                Text(
                                    "$meName · ${broadcast?.speaker?.ifBlank { "客厅小爱" } ?: "客厅小爱"}",
                                    color = TextSecondary, fontSize = t(22),
                                )
                            }
                            MeRow("播报音量", "0 ~ 100") {
                                VolBar(broadcastVolume) {
                                    broadcastVolume = (broadcastVolume + 10).coerceAtMost(100)
                                    persistBroadcast(volume = broadcastVolume)
                                }
                                Text("$broadcastVolume", color = TextSecondary, fontSize = t(22))
                            }
                        }

                    }
                }

                // 设备与服务 / 课表 / 外观主题 合并为一张大卡片，保留各自分组标签
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = d(14))
                        .clip(RoundedCornerShape(d(24)))
                        .background(CardBg)
                        .border(d(1), CardBorder, RoundedCornerShape(d(24)))
                        .padding(horizontal = d(28), vertical = d(14)),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(d(12))) {
                        MeSection("设备与服务") {
                            MeRow(
                                "本地后端 · 本地媒体",
                                "${Prefs.serverUrl.removePrefix("http://").trimEnd('/')} · V${BuildConfig.VERSION_NAME} · NAS 本地流",
                            ) {
                                MeButton("改地址") { editingServer = !editingServer }
                            }
                            if (editingServer) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(d(12)),
                                ) {
                                    MeInput(serverDraft, "http://192.168.91.130:8899") { serverDraft = it }
                                    MeButton("保存", primary = true) {
                                        val normalized = Prefs.normalizeServerUrl(serverDraft)
                                        if (normalized == null) {
                                            toast = "地址格式不对，需形如 http://IP:8899"
                                        } else {
                                            Prefs.serverUrl = normalized
                                            serverDraft = normalized
                                            editingServer = false
                                            toast = "服务地址已更新：$normalized"
                                        }
                                    }
                                    MeButton("恢复默认") {
                                        Prefs.serverUrl = Prefs.DEFAULT_SERVER_URL
                                        serverDraft = Prefs.DEFAULT_SERVER_URL
                                        editingServer = false
                                        toast = "已恢复默认地址"
                                    }
                                }
                            }
                            MeRow(
                                "管理台令牌",
                                if (Prefs.apiToken.isEmpty()) "未设置（后端开启鉴权时需要）" else "已设置",
                            ) { MeButton("设置 ›") { editingToken = !editingToken } }
                            if (editingToken) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(d(12)),
                                ) {
                                    MeInput(tokenDraft, "后端 data/admin_token.txt 内容") { tokenDraft = it }
                                    MeButton("保存", primary = true) {
                                        Prefs.apiToken = tokenDraft
                                        editingToken = false
                                        toast = "令牌已保存"
                                    }
                                    MeButton("清空") {
                                        Prefs.apiToken = ""
                                        tokenDraft = ""
                                        editingToken = false
                                        toast = "令牌已清空"
                                    }
                                }
                            }
                        }
                        MeSection("课表") {
                            MeRow("重算计划", "按容量与机动日重排今日计划 · 导入导出在后台管理") {
                                MeButton("重算", primary = true) {
                                    scope.launch {
                                        runCatching { Api.planInfo() }
                                            .onSuccess { toast = "课表已刷新" }
                                            .onFailure { toast = "刷新失败：${it.message}" }
                                    }
                                }
                            }
                        }
                        MeSection("外观主题") {
                            val activeSkin = CurrentSkin.id
                            MeRow("皮肤包", "换皮不动结构 · 六套皮肤共用素材槽位") {
                                Row(horizontalArrangement = Arrangement.spacedBy(d(10))) {
                                    Skins.ids.forEach { id ->
                                        MeButton(
                                            label = Skins.names[id] ?: id,
                                            primary = id == activeSkin,
                                        ) {
                                            CurrentSkin.set(id)
                                            toast = "已切换到「${Skins.names[id]}」皮肤"
                                        }
                                    }
                                }
                            }
                        }
                        MeSection("账号") {
                            MeRow("退出登录", "返回登录页，切换其他普通账号") {
                                MeButton("退出", primary = true) { onLogout() }
                            }
                        }
                    }
                }

                if (error != null) {
                    Text(
                        "部分数据加载失败：$error", color = Rose, fontSize = t(20),
                        modifier = Modifier.padding(top = d(10)),
                    )
                }
            }
        }

        toast?.let { msg ->
            Box(Modifier.fillMaxSize().padding(bottom = d(120)), contentAlignment = Alignment.BottomCenter) {
                Text(msg, color = TextPrimary, fontSize = t(24))
            }
        }

        if (showAvatarPicker) {
            val pickerMe = profiles?.profiles.orEmpty().firstOrNull { it.id == currentProfile }
            AvatarPicker(
                current = pickerMe?.avatar.orEmpty(),
                name = pickerMe?.name?.ifBlank { "可可" } ?: "可可",
                onPick = { key ->
                    scope.launch {
                        try {
                            Api.setAvatar(currentProfile, key)
                            profiles = Api.profiles()
                            toast = if (key.isBlank()) "已恢复默认头像" else "头像已更新"
                        } catch (e: Exception) {
                            toast = "头像保存失败：${e.message}"
                        } finally {
                            showAvatarPicker = false
                        }
                    }
                },
                onClose = { showAvatarPicker = false },
            )
        }
    }
}

/** 与 TvCard 同配色，但纵向 padding 收窄以贴合 demo 的 .me-box（padding:3px 28px）。 */
@Composable
private fun MeCard(
    title: String,
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Text(
            title, color = TextSecondary, fontSize = t(23), fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = d(2), bottom = d(8)),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.fillMaxHeight() else Modifier)
                .clip(RoundedCornerShape(d(24)))
                .background(CardBg)
                .border(d(1), CardBorder, RoundedCornerShape(d(24)))
                .padding(vertical = d(6), horizontal = d(28)),
        ) {
            Column(
                modifier = if (fillHeight) Modifier.fillMaxHeight() else Modifier,
                verticalArrangement = if (fillHeight) Arrangement.SpaceEvenly else Arrangement.Top,
                content = content,
            )
        }
    }
}

/** 合并大卡片内的分组标题，保留原三张小卡片各自的标签。 */
@Composable
private fun MeSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title, color = TextSecondary, fontSize = t(23), fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = d(2)),
        )
        Column(content = content)
    }
}

@Composable
private fun MeRow(
    title: String,
    desc: String,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = d(5)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(d(12)),
    ) {
        if (leading != null) leading()
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontSize = t(22), fontWeight = FontWeight.Bold, maxLines = 1)
            Text(desc, color = Txt3, fontSize = t(18), maxLines = 1)
        }
        trailing()
    }
}

@Composable
private fun MeSwitch(checked: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = d(56), height = d(32))
            .clip(RoundedCornerShape(d(999)))
            .background(
                if (checked) {
                    Brush.verticalGradient(listOf(CtaHi, CtaLo))
                } else {
                    Brush.verticalGradient(listOf(Color(0x29FFFFFF), Color(0x29FFFFFF)))
                },
            )
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(999))),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .padding(start = d(3))
                .offset(x = if (checked) d(24) else d(0))
                .size(d(26))
                .clip(CircleShape)
                .background(TextPrimary),
        )
    }
}

@Composable
private fun SpeakerDot(on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(d(34))
            .clip(CircleShape)
            .background(if (on) Green else Color.Transparent)
            .border(d(2), if (on) Green else Txt4, CircleShape)
            .tvFocusable(onClick = onClick, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Text("✓", color = Color.White, fontSize = t(20))
    }
}

@Composable
private fun MeButton(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = if (primary) Ink else TextSecondary,
        fontSize = t(22),
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(14)))
            .background(
                if (primary) {
                    Brush.linearGradient(listOf(CtaHi, CtaLo))
                } else {
                    Brush.verticalGradient(listOf(Panel2, Panel2))
                },
                RoundedCornerShape(d(14)),
            )
            .border(d(1), if (primary) Color.Transparent else CardBorder, RoundedCornerShape(d(14)))
            .padding(horizontal = d(22), vertical = d(10)),
    )
}

@Composable
private fun MeInput(value: String, placeholder: String, onValueChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        modifier = Modifier
            .width(d(240))
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
            .background(Panel2, RoundedCornerShape(d(14)))
            .border(d(1), if (focused) FocusOrange else CardBorder, RoundedCornerShape(d(14)))
            .padding(horizontal = d(18), vertical = d(12)),
        textStyle = LocalTextStyle.current.copy(color = TextPrimary, fontSize = t(22)),
        decorationBox = { inner ->
            if (value.isEmpty()) Text(placeholder, color = Txt4, fontSize = t(22))
            inner()
        },
    )
}

@Composable
private fun VolBar(value: Int, onClick: () -> Unit) {
    val fillWidth = d(180) * (value.coerceIn(0, 100) / 100f)
    Box(
        Modifier
            .size(width = d(180), height = d(12))
            .clip(RoundedCornerShape(d(99)))
            .background(Color(0x29FFFFFF))
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(99))),
    ) {
        Box(
            Modifier
                .size(width = fillWidth, height = d(12))
                .clip(RoundedCornerShape(d(99)))
                .background(Brush.horizontalGradient(listOf(CtaHi, CtaLo))),
        )
    }
}
