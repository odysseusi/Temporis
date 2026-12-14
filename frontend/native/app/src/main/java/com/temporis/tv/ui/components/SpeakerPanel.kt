package com.temporis.tv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.temporis.tv.data.Api
import com.temporis.tv.data.SpeakerItem
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.Blue
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Violet
import kotlinx.coroutines.launch

/**
 * 音箱推送面板（音频播放器内呼出，覆盖右侧）：
 * 设备多选（OK 切换勾选，初始勾选=家长端已保存播放组）+ 音量步进 + 开始播放 / 停止音箱。
 * 只写代码未实测——真机验收放在白天进行。
 */
@Composable
fun SpeakerPanel(
    taskId: Int,
    onToast: (String) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<SpeakerItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadErr by remember { mutableStateOf<String?>(null) }
    var volume by remember { mutableStateOf(60) }
    var busy by remember { mutableStateOf(false) }
    val checked = remember { mutableStateMapOf<String, Boolean>() }
    val firstFocus = remember { FocusRequester() }

    BackHandler { if (!busy) onClose() }

    LaunchedEffect(taskId) {
        try {
            val r = Api.speakers()
            devices = r.devices
            r.devices.forEach { d ->
                checked[d.device_id] = d.selected || d.device_id in r.selected
            }
            // 恢复上次面板音量（本地记忆，后端默认 60）
            volume = com.temporis.tv.data.Prefs.speakerVolume
        } catch (e: Exception) {
            loadErr = e.message ?: "音箱列表加载失败"
        } finally {
            loading = false
        }
    }

    fun push() {
        val ids = devices.filter { checked[it.device_id] == true }.map { it.device_id }
        if (ids.isEmpty()) {
            onToast("请至少勾选一台音箱")
            return
        }
        busy = true
        scope.launch {
            try {
                com.temporis.tv.data.Prefs.speakerVolume = volume
                val r = Api.playTaskOnSpeaker(taskId, com.temporis.tv.data.SpeakerPlayBody(volume = volume, device_ids = ids))
                val failed = r.devices.filter { !it.ok }
                onToast(
                    if (r.ok) "已推送到 ${r.device_ids.size} 台音箱 · 音量 $volume"
                    else "推送失败：${failed.firstOrNull()?.error?.take(60) ?: "未知错误"}",
                )
                onClose()
            } catch (e: Exception) {
                val m = e.message ?: "推送失败"
                val d = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(m)?.groupValues?.get(1)
                onToast(d ?: ("推送失败：" + m.take(60)))
                busy = false
            }
        }
    }

    fun stopAll() {
        busy = true
        scope.launch {
            try {
                Api.stopSpeaker(all = false)
                onToast("已停止播放组音箱")
            } catch (e: Exception) {
                onToast("停止失败：" + (e.message ?: "").take(60))
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 半透明遮罩（吃掉面板外点击；键位由 BackHandler 关闭）
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x88060410))
                .clickable(enabled = !busy) { onClose() },
        )
        Column(
            Modifier
                .align(Alignment.CenterEnd)
                .width(430.dp)
                .fillMaxHeight()
                .padding(vertical = 40.dp)
                .background(CardBg, RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp))
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("推送到小爱", color = Violet, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(
                "选择音箱后开始播放，电视端会自动暂停",
                color = TextSecondary, fontSize = 14.sp,
            )

            when {
                loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
                loadErr != null -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("加载失败：$loadErr", color = Amber, fontSize = 15.sp)
                }
                devices.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("没有发现音箱设备", color = TextSecondary, fontSize = 16.sp)
                }
                else -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    devices.forEachIndexed { idx, d ->
                        val on = checked[d.device_id] == true
                        var focused by remember(d.device_id) { mutableStateOf(false) }
                        Row(
                            Modifier
                                .onFocusChanged { focused = it.isFocused }
                                .clickable { checked[d.device_id] = !on }
                                .then(if (idx == 0) Modifier.focusRequester(firstFocus) else Modifier)
                                .background(
                                    if (focused) Blue.copy(alpha = 0.18f) else Color(0xFF140F22),
                                    RoundedCornerShape(12.dp),
                                )
                                .border(
                                    width = if (focused) 2.dp else 1.dp,
                                    color = if (focused) Blue else Color(0xFF241C38),
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                d.name.ifBlank { d.device_id },
                                color = TextPrimary, fontSize = 19.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (on) "已选" else "未选",
                                color = if (on) Green else TextSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // 音量步进
            var volFocused by remember { mutableStateOf(false) }
            Row(
                Modifier
                    .onFocusChanged { volFocused = it.isFocused }
                    .background(
                        if (volFocused) Violet.copy(alpha = 0.15f) else Color(0xFF140F22),
                        RoundedCornerShape(12.dp),
                    )
                    .border(
                        width = if (volFocused) 2.dp else 1.dp,
                        color = if (volFocused) Violet else Color(0xFF241C38),
                        shape = RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("音量", color = TextPrimary, fontSize = 18.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .clickable(enabled = !busy) { volume = (volume - 10).coerceIn(0, 100) }
                            .background(Color(0xFF241C38), RoundedCornerShape(8.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("−", color = TextPrimary, fontSize = 18.sp) }
                    Text("$volume", color = Violet, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier
                            .clickable(enabled = !busy) { volume = (volume + 10).coerceIn(0, 100) }
                            .background(Color(0xFF241C38), RoundedCornerShape(8.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("＋", color = TextPrimary, fontSize = 18.sp) }
                }
            }

            PanelButton("开始播放", Violet) { push() }
            PanelButton("停止音箱", Blue) { stopAll() }
            PanelButton("关闭", Color(0xFF4A4062)) { onClose() }

            if (busy) Text("处理中…", color = TextSecondary, fontSize = 14.sp)
        }

        LaunchedEffect(devices) {
            if (devices.isNotEmpty()) {
                kotlinx.coroutines.delay(120)
                try { firstFocus.requestFocus() } catch (_: Exception) {}
            }
        }
    }
}

@Composable
private fun PanelButton(label: String, accent: Color, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .background(if (focused) accent.copy(alpha = 0.25f) else Color(0xFF140F22), RoundedCornerShape(12.dp))
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) accent else Color(0xFF241C38),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(label, color = if (focused) accent else TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    }
}
