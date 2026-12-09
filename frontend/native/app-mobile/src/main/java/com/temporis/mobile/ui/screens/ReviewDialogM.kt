package com.temporis.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.temporis.mobile.ui.theme.Amber
import com.temporis.mobile.ui.theme.Blue
import com.temporis.mobile.ui.theme.Cream
import com.temporis.mobile.ui.theme.Green
import com.temporis.mobile.ui.theme.InkOnCream
import com.temporis.mobile.ui.theme.Rose
import com.temporis.mobile.ui.theme.Txt3
import com.temporis.tv.data.Api
import com.temporis.tv.data.TodayItem
import kotlinx.coroutines.launch

/**
 * 复习三选一（手机版）· 锁定版黏土暖橙：奶油卡 + 橙金按钮。
 * 调度语义与 Web 家长端、TV 端完全同口径：三选一走 /api/study/log，顺延走 /api/plan/slot。
 */
@Composable
fun ReviewDialogM(
    item: TodayItem,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
    onViewContent: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var submitting by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    fun submit(kind: String) {
        if (submitting != null) return
        submitting = kind
        err = null
        scope.launch {
            try {
                val resp = if (kind == "defer") {
                    Api.deferReview(item.review_id)
                } else {
                    Api.reviewLog(item.review_id, kind)
                }
                onDone(
                    when {
                        kind == "defer" && resp.new_date.isNotBlank() -> "已顺延到 ${resp.new_date}"
                        kind == "defer" -> "已顺延到明天"
                        resp.next_due.isNotBlank() ->
                            "${label(kind)} · 下次复习 ${resp.next_due}" +
                                if (resp.interval_days > 0) "（间隔 ${resp.interval_days} 天）" else ""
                        else -> label(kind)
                    },
                )
            } catch (e: Exception) {
                submitting = null
                err = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"")
                    .find(e.message ?: "")?.groupValues?.get(1)
                    ?: (e.message ?: "提交失败")
            }
        }
    }

    Dialog(onDismissRequest = { if (submitting == null) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(DemoC.White, Cream)))
                .padding(20.dp),
        ) {
            Text("复习反馈", color = InkOnCream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(item.title, color = InkOnCream, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            Text("先看一遍内容，再反馈记得多少", color = Txt3, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))

            Box(
                Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(listOf(DemoC.Orange2, DemoC.Orange)))
                    .clickable { onViewContent() }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("▶ 查看内容（视频 / 音频 / 绘本）", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }

            err?.let {
                Text(it, fontSize = 12.sp, color = Rose, modifier = Modifier.padding(top = 8.dp))
            }

            Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OptionRow("记得了", Green, enabled = submitting == null) { submit("remember") }
                OptionRow("有点模糊", Amber, enabled = submitting == null) { submit("fuzzy") }
                OptionRow("忘了", Rose, enabled = submitting == null) { submit("forgot") }
                OptionRow("顺延到明天", Blue, enabled = submitting == null) { submit("defer") }
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = if (enabled) 0.18f else 0.08f))
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 10.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(color))
        Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 10.dp))
    }
}

private fun label(kind: String) = when (kind) {
    "remember" -> "记得了"
    "fuzzy" -> "有点模糊"
    "forgot" -> "忘了"
    else -> kind
}
