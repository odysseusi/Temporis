package com.temporis.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import com.temporis.tv.data.Api
import com.temporis.tv.ui.components.AvatarImage
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.FocusOrange
import com.temporis.tv.ui.theme.Green
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.Rose
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t

/**
 * TV 端头像选择器：内置 48 款 + 用户已上传的自定义头像，遥控器选择。
 * 上传入口在手机端（TV 无相册）；两端共用同一后端头像库。
 */
@Composable
fun AvatarPicker(
    current: String,
    name: String,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    var builtin by remember { mutableStateOf<List<String>>(emptyList()) }
    var custom by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        try {
            val r = Api.avatars()
            builtin = r.builtin
            custom = r.custom
        } catch (e: Exception) {
            error = e.message ?: "头像库加载失败"
        }
    }

    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(d(28)))
                .background(Panel2).padding(d(28)),
        ) {
            Text("选择头像", color = TextPrimary, fontSize = t(34), fontWeight = FontWeight.Bold)
            Text(
                "遥控器移动选中，按确认应用 · 自定义上传请在手机端操作",
                color = Txt3, fontSize = t(20), modifier = Modifier.padding(top = d(6)),
            )
            if (error != null) {
                Text("加载失败：$error", color = Rose, fontSize = t(20),
                    modifier = Modifier.padding(top = d(10)))
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = d(112)),
                modifier = Modifier.fillMaxWidth().height(d(430)).padding(top = d(18)),
                horizontalArrangement = Arrangement.spacedBy(d(16)),
                verticalArrangement = Arrangement.spacedBy(d(16)),
            ) {
                item {
                    AvatarTile(
                        key = "", name = "默认", current = current, onClick = { onPick("") },
                    )
                }
                items(builtin) { key -> AvatarTile(key, "头", current) { onPick(key) } }
                items(custom) { key -> AvatarTile(key, "我", current) { onPick(key) } }
            }
            Box(
                Modifier.fillMaxWidth().padding(top = d(16))
                    .clip(RoundedCornerShape(d(18)))
                    .background(FocusOrange.copy(alpha = 0.16f))
                    .border(d(2), FocusOrange.copy(alpha = 0.5f), RoundedCornerShape(d(18)))
                    .tvFocusable(onClick = onClose)
                    .padding(horizontal = d(30), vertical = d(14)),
                contentAlignment = Alignment.Center,
            ) {
                Text("关闭", color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AvatarTile(
    key: String,
    name: String,
    current: String,
    onClick: () -> Unit,
) {
    val selected = key == current
    Box(
        Modifier.size(d(96))
            .clip(CircleShape)
            .border(if (selected) d(5) else d(2), if (selected) Green else FocusOrange.copy(alpha = 0.4f), CircleShape)
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(999))),
        contentAlignment = Alignment.Center,
    ) {
        AvatarImage(avatar = key, name = name, modifier = Modifier.size(d(86)), textSize = t(30))
    }
}
