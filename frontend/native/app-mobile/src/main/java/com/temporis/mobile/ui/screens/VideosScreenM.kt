package com.temporis.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.skin
import com.temporis.tv.data.Api
import com.temporis.tv.data.VideoBrowseItem
import com.temporis.tv.data.VideoBrowseResponse
import com.temporis.tv.data.VideoFileItem
import kotlinx.coroutines.launch

private const val VIDEO_PAGE = 60

/**
 * 课外视频（手机触屏版）：按根目录的文件夹层级逐级进入，操作方式与文件管理器一致。
 * 下拉刷新重载当前目录；返回键逐层退出；点视频全屏播放（自由观看，不写学习记录）。
 */
@Composable
fun VideosScreenM(onPlayVideo: (folderLabel: String, video: VideoFileItem, queue: List<VideoFileItem>) -> Unit) {
    val scope = rememberCoroutineScope()
    var stack by remember { mutableStateOf<List<String>>(emptyList()) }
    val prefix = stack.lastOrNull().orEmpty()
    var data by remember { mutableStateOf(VideoBrowseResponse()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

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
        refreshing = false
    }

    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }

    // prefix 首段为库名（1.0 Video / 4.0 Movie），根层为空时显示"全部视频库"
    val crumbs = if (prefix.isBlank()) listOf("全部视频库")
    else prefix.split("/").filter { it.isNotBlank() }

    PullRefreshM(
        refreshing = refreshing,
        onRefresh = { refreshing = true; reload++ },
        modifier = Modifier.fillMaxSize(),
    ) {
        NightSkyBackground(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            DemoHead(
                modifier = Modifier.padding(horizontal = 16.dp),
                hiInSub = true, underline = false, compact = true,
                hi = "MOVIE · 课外视频 · ${crumbs.joinToString(" / ")}",
                title = if (prefix.isBlank()) "课外视频" else crumbs.last(),
                sub = if (prefix.isBlank()) "下拉刷新 · 选择视频库 · 自由观看不记学习"
                      else "下拉刷新 · 点击进入文件夹 · 自由观看不记学习",
                trailing = {
                    if (stack.isNotEmpty()) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上级",
                            tint = skin.white,
                            modifier = Modifier.size(30.dp).clickable { stack = stack.dropLast(1) }.padding(4.dp),
                        )
                    }
                },
            )
            when {
                loading && data.items.isEmpty() && error == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = skin.orange)
                }
                error != null && data.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        OfflineBannerM(error = error, onRetry = { reload++ }, modifier = Modifier.fillMaxWidth(0.8f))
                    }
                }
                data.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("这个文件夹里没有视频", color = skin.sub, fontSize = 14.sp)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                        OfflineBannerM(error = error, onRetry = { reload++ })
                    }
                    items(data.items, key = { it.kind + "-" + it.prefix.ifBlank { it.path } }) { item ->
                        if (item.kind != "video") {
                            FolderCardM(item) { stack = stack + item.prefix }
                        } else {
                            val file = VideoFileItem(item.path, item.name, item.size, item.mtime)
                            val queue = data.items.filter { it.kind == "video" }.map {
                                VideoFileItem(it.path, it.name, it.size, it.mtime)
                            }
                            VideoCardM(item, Api.videoCoverUrl(prefix)) {
                                onPlayVideo(crumbs.joinToString(" · "), file, queue)
                            }
                        }
                    }
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                        val hasMore = data.items.size < data.matched
                        Box(
                            Modifier.fillMaxWidth().height(46.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    androidx.compose.ui.graphics.Brush.linearGradient(
                                        if (hasMore) listOf(skin.orangeHi, skin.orange)
                                        else listOf(skin.cream2, skin.cream2),
                                    ),
                                )
                                .clickable(enabled = hasMore && !loadingMore) {
                                    if (hasMore && !loadingMore) {
                                        scope.launch {
                                            loadingMore = true
                                            load(data.items.size, true)
                                            loadingMore = false
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (loadingMore) "加载中…" else if (hasMore) "加载更多" else "已全部 ${data.matched} 项",
                                color = if (hasMore) skin.white else skin.dim,
                                fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderCardM(folder: VideoBrowseItem, onClick: () -> Unit) {
    val p = skin
    val ocean = p.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    val cardBg = if (ocean) p.panel else p.cream
    val cardBg2 = if (ocean) p.panel2 else p.cream2
    val cardInk = if (ocean) p.txt else p.ink
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(cardBg)
            .border(1.dp, if (ocean) p.orangeHi.copy(alpha = 0.22f) else p.line, RoundedCornerShape(16.dp))
            .clickable { onClick() }.padding(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
                .background(cardBg2), contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = Api.videoCoverUrl(folder.prefix), contentDescription = folder.display,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.align(Alignment.TopStart).padding(5.dp)
                    .clip(RoundedCornerShape(999.dp)).background(p.cream.copy(alpha = 0.85f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text("${folder.count} 集", color = p.ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(folder.display, color = cardInk, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        Text("进入文件夹", color = if (ocean) p.txt2 else p.dim, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun VideoCardM(video: VideoBrowseItem, coverUrl: String, onClick: () -> Unit) {
    val p = skin
    val ocean = p.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    val cardBg = if (ocean) p.panel else p.cream
    val cardBg2 = if (ocean) p.panel2 else p.cream2
    val cardInk = if (ocean) p.txt else p.ink
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).background(cardBg)
            .border(1.dp, if (ocean) p.orangeHi.copy(alpha = 0.22f) else p.line, RoundedCornerShape(16.dp))
            .clickable { onClick() }.padding(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
                .background(cardBg2), contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = coverUrl, contentDescription = video.name,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.align(Alignment.BottomEnd).padding(5.dp)
                    .clip(RoundedCornerShape(999.dp)).background(p.cream.copy(alpha = 0.85f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text("播放", color = p.ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(video.name.substringBeforeLast('.'), color = cardInk, fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp))
        Text("%.1f MB".format(video.size / 1048576.0), color = if (ocean) p.txt2 else p.dim, fontSize = 10.sp)
    }
}
