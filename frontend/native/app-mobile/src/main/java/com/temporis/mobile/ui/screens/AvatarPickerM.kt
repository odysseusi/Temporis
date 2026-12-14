package com.temporis.mobile.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.temporis.tv.data.Api
import com.temporis.mobile.ui.theme.Ink
import com.temporis.mobile.ui.theme.Paper
import com.temporis.mobile.ui.theme.Rose
import java.io.ByteArrayOutputStream

/**
 * 手机版头像选择器：内置 48 款 + 已上传头像 + 从相册上传自定义头像。
 * 相册图片本地居中裁成 256² JPEG（≤2MB）再上传，后端落持久卷。
 */
@Composable
fun AvatarPickerM(
    current: String,
    name: String,
    onPick: (String) -> Unit,
    onUpload: (String) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    var builtin by remember { mutableStateOf<List<String>>(emptyList()) }
    var custom by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val data = compressAvatar(ctx, uri)
            if (data != null) onUpload(data)
            else Toast.makeText(ctx, "图片读取失败，请换一张", Toast.LENGTH_SHORT).show()
        }
    }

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
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Paper).padding(18.dp),
        ) {
            Text("选择头像", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text("点头像应用 · 上传后会保存到家庭服务器", color = DemoC.Dim, fontSize = 11.sp,
                modifier = Modifier.padding(top = 3.dp))
            Button(
                onClick = { pickImage.launch("image/*") },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) { Text("从相册上传自定义头像") }
            if (error != null) {
                Text("加载失败：$error", color = Rose, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.fillMaxWidth().height(310.dp).padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    AvatarTileM("", "默认", current, onPick)
                }
                items(builtin) { key -> AvatarTileM(key, "头", current, onPick) }
                items(custom) { key -> AvatarTileM(key, "我", current, onPick) }
            }
            TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) {
                Text("关闭", color = Ink)
            }
        }
    }
}

@Composable
private fun AvatarTileM(key: String, name: String, current: String, onClick: (String) -> Unit) {
    val selected = key == current
    Box(
        Modifier.size(62.dp)
            .clip(CircleShape)
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) DemoC.Sage else DemoC.Line,
                CircleShape,
            )
            .clickable { onClick(key) },
        contentAlignment = Alignment.Center,
    ) {
        AvatarImageM(avatar = key, name = name, modifier = Modifier.size(58.dp), textSize = 22.sp)
    }
}

/** 相册图片 → 256² 居中正方形 JPEG dataURL；失败返回 null。 */
private fun compressAvatar(ctx: Context, uri: Uri): String? = try {
    val source = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        ?: return null
    val side = minOf(source.width, source.height)
    val square = Bitmap.createBitmap(
        source, (source.width - side) / 2, (source.height - side) / 2, side, side
    )
    val out = Bitmap.createBitmap(256, 256, Bitmap.Config.RGB_565)
    val canvas = Canvas(out)
    canvas.drawColor(android.graphics.Color.WHITE)
    canvas.drawBitmap(square, null, Rect(0, 0, 256, 256), null)
    val bos = ByteArrayOutputStream()
    out.compress(Bitmap.CompressFormat.JPEG, 82, bos)
    "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
} catch (_: Exception) {
    null
}
