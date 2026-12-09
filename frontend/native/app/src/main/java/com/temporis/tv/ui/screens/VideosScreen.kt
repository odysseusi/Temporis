package com.temporis.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.temporis.tv.data.Api
import com.temporis.tv.data.VideoBrowseItem
import com.temporis.tv.data.VideoBrowseResponse
import com.temporis.tv.data.VideoFileItem
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvHead
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VIDEO_PAGE = 40

/**
 * 课外视频（video 目录）：按根目录的文件夹层级逐级进入，操作方式与文件管理器一致。
 * - 每级只展示当前目录的直属子文件夹（含视频的子树）与直属视频文件；
 * - 文件夹封面优先取本目录图片，没有则往下一层文件夹找，最后才抽帧；
 * - 点视频回调全屏播放，队列为当前目录下的视频；返回键逐层退出。
 */
@Composable
fun VideosScreen(onPlayVideo: (VideoFileItem, String, List<VideoFileItem>) -> Unit) {
    val scope = rememberCoroutineScope()
    // 目录栈：空=根目录；每项为相对 EXTRA_VIDEO_ROOTS 的 prefix。
    var stack by remember { mutableStateOf<List<String>>(emptyList()) }
    val prefix = stack.lastOrNull().orEmpty()
    var data by remember { mutableStateOf(VideoBrowseResponse()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // 目录切换后把焦点恢复到网格第一张卡（避免焦点跳回左上「返回上级」/侧栏）
    val firstCardFocus = remember { FocusRequester() }
    var pendingFocus by remember { mutableStateOf(false) }

    suspend fun load(offset: Int, append: Boolean) {
        try {
            val r = Api.videoBrowse(
                prefix = prefix, limit = VIDEO_PAGE, offset = offset,
                refresh = if (reload == 0) 0 else 1,
            )
            data = if (append) data.copy(
                items = data.items + r.items, matched = r.matched,
                limit = r.limit, offset = r.offset,
            ) else r
            error = null
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        }
    }

    LaunchedEffect(prefix, reload) {
        loading = true
        load(0, false)
        loading = false
    }

    BackHandler(enabled = stack.isNotEmpty()) {
        stack = stack.dropLast(1)
        pendingFocus = true
    }

    // prefix 首段为库名（1.0 Video / 4.0 Movie），根层为空时显示"全部视频库"
    val crumbs = if (prefix.isBlank()) listOf("全部视频库")
    else prefix.split("/").filter { it.isNotBlank() }

    LaunchedEffect(prefix, loading, data.items.size) {
        if (!loading && pendingFocus && data.items.isNotEmpty()) {
            pendingFocus = false
            // 等 LazyVerticalGrid 用新数据完成重组、卡片挂上 FocusRequester 后再请求，
            // 否则焦点会被仍在旧节点或已销毁节点上的请求吞掉，落到侧栏。
            delay(80)
            runCatching { firstCardFocus.requestFocus() }
        }
    }

    Box(Modifier.fillMaxSize().padding(start = d(48), end = d(48), top = d(36), bottom = d(36))) {
        Column(Modifier.fillMaxSize()) {
            TvHead(
                hi = "MOVIE · 课外视频",
                title = if (prefix.isBlank()) "课外视频" else crumbs.last(),
                sub = "${crumbs.joinToString(" / ")} · ${data.matched} 项 · ${if (prefix.isBlank()) "选择视频库" else "点击进入文件夹"}",
                trailing = {
                    TvChip(if (loading) "刷新中…" else "↻ 刷新", selected = false) { reload++ }
                },
            )
            val errorText = error
            when {
                loading && data.items.isEmpty() -> TvStateBox("加载中…")
                errorText != null && data.items.isEmpty() -> TvStateBox(errorText) { reload++ }
                data.items.isEmpty() -> TvStateBox("这个文件夹里没有视频") { reload++ }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxSize().padding(top = d(24)),
                    contentPadding = PaddingValues(bottom = d(80)),
                    verticalArrangement = Arrangement.spacedBy(d(26)),
                    horizontalArrangement = Arrangement.spacedBy(d(26)),
                ) {
                    itemsIndexed(
                        data.items,
                        key = { _, it -> it.kind + "-" + it.prefix.ifBlank { it.path } },
                    ) { idx, item ->
                        if (item.kind != "video") {
                            FolderCard(
                                item,
                                focusRequester = firstCardFocus.takeIf { idx == 0 },
                            ) {
                                stack = stack + item.prefix
                                pendingFocus = true
                            }
                        } else {
                            val file = VideoFileItem(item.path, item.name, item.size, item.mtime)
                            val queue = data.items.filter { it.kind == "video" }.map {
                                VideoFileItem(it.path, it.name, it.size, it.mtime)
                            }
                            VideoCard(
                                item,
                                Api.videoCoverUrl(prefix),
                                focusRequester = firstCardFocus.takeIf { idx == 0 },
                            ) {
                                onPlayVideo(file, crumbs.joinToString(" · "), queue)
                            }
                        }
                    }
                    item(key = "more") {
                        val hasMore = data.items.size < data.matched
                        Box(
                            Modifier
                                .tvFocusable(
                                    enabled = hasMore && !loadingMore,
                                    onClick = {
                                        if (hasMore && !loadingMore) {
                                            scope.launch {
                                                loadingMore = true
                                                load(data.items.size, true)
                                                loadingMore = false
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(d(18)),
                                )
                                .fillMaxWidth()
                                .height(d(150))
                                .background(
                                    Brush.linearGradient(
                                        if (hasMore) listOf(Violet, Panel2) else listOf(Panel2, Panel2),
                                    ),
                                    RoundedCornerShape(d(18)),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (loadingMore) "加载中…" else if (hasMore) "加载更多" else "已全部",
                                color = TextPrimary, fontSize = t(24), fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCard(
    folder: VideoBrowseItem,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(22)), focusRequester = focusRequester)
            .background(CardBg, RoundedCornerShape(d(22)))
            .border(d(1), CardBorder, RoundedCornerShape(d(22)))
            .padding(d(12)),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(d(16)))
                .background(Panel2),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = Api.videoCoverUrl(folder.prefix),
                contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.align(Alignment.TopStart).padding(d(10))
                    .background(Ink.copy(alpha = 0.78f), RoundedCornerShape(d(999)))
                    .padding(horizontal = d(14), vertical = d(6)),
            ) {
                Text("${folder.count} 集", color = TextPrimary, fontSize = t(20), fontWeight = FontWeight.Bold)
            }
        }
        Text(
            folder.display, color = TextPrimary, fontSize = t(26), fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = d(6), end = d(6), top = d(12), bottom = d(6)),
        )
    }
}

@Composable
private fun VideoCard(
    video: VideoBrowseItem,
    coverUrl: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(22)), focusRequester = focusRequester)
            .background(CardBg, RoundedCornerShape(d(22)))
            .border(d(1), CardBorder, RoundedCornerShape(d(22)))
            .padding(d(12)),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(d(16)))
                .background(Panel2),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = coverUrl, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.align(Alignment.BottomEnd).padding(d(10))
                    .background(Ink.copy(alpha = 0.82f), RoundedCornerShape(d(999)))
                    .padding(horizontal = d(12), vertical = d(6)),
            ) {
                Text("播放", color = TextPrimary, fontSize = t(20), fontWeight = FontWeight.Bold)
            }
        }
        Text(
            video.name.substringBeforeLast('.'), color = TextPrimary, fontSize = t(24),
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = d(6), end = d(6), top = d(12), bottom = d(6)),
        )
    }
}
