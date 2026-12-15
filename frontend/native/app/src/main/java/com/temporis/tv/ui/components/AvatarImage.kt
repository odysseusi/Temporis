package com.temporis.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import coil.compose.SubcomposeAsyncImage
import com.temporis.tv.data.Api
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.CtaLo
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.t

/**
 * 档案头像：后端有 avatar key 时从 /api/avatars/{key} 加载；
 * 未设置或加载失败时回退到「名字首字 + 渐变底」，与原来的展示一致。
 */
@Composable
fun AvatarImage(
    avatar: String,
    name: String,
    modifier: Modifier = Modifier,
    textSize: TextUnit = t(32),
    textColor: Color = Ink,
) {
    if (avatar.isBlank()) {
        AvatarFallback(name, modifier, textSize, textColor)
    } else {
        SubcomposeAsyncImage(
            model = Api.avatarUrl(avatar),
            contentDescription = "头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            loading = { AvatarFallback(name, Modifier.fillMaxSize(), textSize, textColor) },
            error = { AvatarFallback(name, Modifier.fillMaxSize(), textSize, textColor) },
        )
    }
}

@Composable
private fun AvatarFallback(name: String, modifier: Modifier, textSize: TextUnit, textColor: Color) {
    Box(
        modifier.clip(CircleShape).background(Brush.linearGradient(listOf(CtaHi, CtaLo))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.trim().take(1).ifBlank { "可" },
            color = textColor,
            fontSize = textSize,
            fontWeight = FontWeight.Bold,
        )
    }
}
