package com.temporis.tv.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.temporis.tv.data.Api
import com.temporis.tv.data.TodayItem
import com.temporis.tv.ui.theme.Amber
import com.temporis.tv.ui.theme.Blue
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.TextSecondary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 复习三选一（TV 全屏对话框）：记得/模糊/忘记 + 顺延，调度由后端拍板。
 * 样式按锁定版黏土暖橙；首个选项自动取焦点，D-pad 上下切换。
 */
@Composable
fun ReviewDialog(
    item: TodayItem,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf(false) }
    var submitErr by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    BackHandler { if (!submitting) onDismiss() }

    fun submit(result: String) {
        if (submitting) return
        submitting = true
        submitErr = null
        scope.launch {
            try {
                if (result == "defer") {
                    val r = Api.deferReview(item.review_id)
                    onDone("已顺延到 ${r.new_date.ifBlank { "明天" }}")
                } else {
                    val r = Api.reviewLog(item.review_id, result)
                    val label = when (result) {
                        "remember" -> "记得了"
                        "fuzzy" -> "有点模糊"
                        else -> "忘记了"
                    }
                    onDone("$label · 下次复习 ${r.next_due}（间隔 ${r.interval_days} 天）")
                }
            } catch (e: Exception) {
                submitErr = friendlyError(e)
                submitting = false
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xD9140A05)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(d(920))
                .clip(RoundedCornerShape(d(28)))
                .background(CardBg)
                .border(d(1), CardBorder, RoundedCornerShape(d(28)))
                .padding(d(36)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("复习反馈", color = Violet, fontSize = t(40), fontWeight = FontWeight.Bold)
            Text(
                item.title,
                color = TextPrimary,
                fontSize = t(28),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = d(10)),
            )
            Text(
                "这次复习的效果怎么样？",
                color = TextSecondary, fontSize = t(24),
                modifier = Modifier.padding(top = d(6)),
            )

            Column(
                Modifier.padding(top = d(30)).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(d(14)),
            ) {
                Option("记得", "间隔拉长", Green) { submit("remember") }
                Option("模糊", "间隔减半", Amber, Modifier.focusRequester(firstFocus)) { submit("fuzzy") }
                Option("忘记", "重置间隔", Rose) { submit("forgot") }
                Option("顺延", "推迟到明天", Blue) { submit("defer") }
            }

            submitErr?.let {
                Text(it, color = Amber, fontSize = t(20), modifier = Modifier.padding(top = d(16)))
            }
            Text(
                if (submitting) "提交中…" else "OK 确认 · 返回取消",
                color = Txt3, fontSize = t(20),
                modifier = Modifier.padding(top = d(18)),
            )
        }

        LaunchedEffect(Unit) {
            delay(80)
            try { firstFocus.requestFocus() } catch (_: Exception) { }
        }
    }
}

@Composable
private fun Option(
    label: String,
    hint: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .clip(RoundedCornerShape(d(18)))
            .background(if (focused) FocusOrange.copy(alpha = 0.18f) else Panel2)
            .border(
                width = if (focused) d(4) else d(1),
                color = if (focused) FocusOrange else CardBorder,
                shape = RoundedCornerShape(d(18)),
            )
            .padding(horizontal = d(24), vertical = d(16)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = if (focused) FocusOrange else TextPrimary, fontSize = t(28), fontWeight = FontWeight.SemiBold)
        Text(hint, color = TextSecondary, fontSize = t(20))
    }
}

private fun friendlyError(e: Exception): String {
    val msg = e.message ?: "提交失败"
    val m = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(msg)
    return m?.groupValues?.get(1) ?: "提交失败（${msg.take(60)}）"
}
