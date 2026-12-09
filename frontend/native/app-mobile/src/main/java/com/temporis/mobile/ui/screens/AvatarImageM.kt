package com.temporis.mobile.ui.screens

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
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.temporis.tv.data.Api

/**
 * 手机版档案头像：从后端头像库加载；未设置或加载失败时回退名字首字。
 */
@Composable
fun AvatarImageM(
    avatar: String,
    name: String,
    modifier: Modifier = Modifier,
    textSize: TextUnit = 30.sp,
    textColor: Color = DemoC.Ink,
) {
    if (avatar.isBlank()) {
        AvatarFallbackM(name, modifier, textSize, textColor)
    } else {
        SubcomposeAsyncImage(
            model = Api.avatarUrl(avatar),
            contentDescription = "头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            loading = { AvatarFallbackM(name, Modifier.fillMaxSize(), textSize, textColor) },
            error = { AvatarFallbackM(name, Modifier.fillMaxSize(), textSize, textColor) },
        )
    }
}

@Composable
private fun AvatarFallbackM(name: String, modifier: Modifier, textSize: TextUnit, textColor: Color) {
    Box(
        modifier.clip(CircleShape).background(Brush.linearGradient(listOf(DemoC.Orange2, DemoC.Orange))),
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
