package com.temporis.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.temporis.mobile.ui.theme.Blue
import com.temporis.mobile.ui.theme.CardBg
import com.temporis.mobile.ui.theme.NightSkyBackground
import com.temporis.mobile.ui.theme.CardBg2
import com.temporis.mobile.ui.theme.Ink
import com.temporis.mobile.ui.theme.Ink2
import com.temporis.mobile.ui.theme.skin
import com.temporis.mobile.ui.theme.Violet
import com.temporis.tv.data.Api
import com.temporis.tv.data.BookItem
import com.temporis.tv.data.FolderItem

/**
 * 书架（手机触屏版）：文件夹钻取 + 面包屑返回，与 Web book.js / TV BooksScreen 同链路。
 * 书点开 → 页图阅读器（自由阅读，不上报）。
 */
@Composable
fun BooksScreenM(onRead: (path: String, title: String) -> Unit) {
    val stack = remember { ArrayDeque<String>() } // prefix 栈，空 = 根
    var currentPrefix by remember { mutableStateOf("") }
    var folders by remember { mutableStateOf<List<FolderItem>>(emptyList()) }
    var books by remember { mutableStateOf<List<BookItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }

    fun enter(prefix: String) {
        stack.addLast(currentPrefix)
        currentPrefix = prefix
    }
    fun back(): Boolean =
        if (stack.isNotEmpty()) {
            currentPrefix = stack.removeLast()
            true
        } else false

    BackHandler(enabled = stack.isNotEmpty()) { back() }

    LaunchedEffect(currentPrefix, reload) {
        loading = true
        error = null
        try {
            val f = Api.folders(currentPrefix)
            val b = Api.books(currentPrefix, direct = true)
            folders = f.items
            books = b.items
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
            refreshing = false
        }
    }

    PullRefreshM(
        refreshing = refreshing,
        onRefresh = { refreshing = true; reload++ },
        modifier = Modifier.fillMaxSize(),
    ) {
        NightSkyBackground(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
        // 页头：对齐今日页高度；计数右置淡色、与副标底部对齐、不占标题行；去下划线
        DemoHead(
            modifier = Modifier.padding(horizontal = 16.dp),
            hiInSub = true,
            underline = false,
            compact = true,
            hi = if (currentPrefix.isBlank())
                "本地绘本 · 已匹配 ${folders.sumOf { it.count }} 本"
            else "本地绘本 / ${currentPrefix.substringAfterLast('/')}",
            title = "我的绘本",
            sub = "搜索绘本名 · GK/G1/G2 · 每页停留 >3s 记有效页",
            trailing = {
                if (stack.isNotEmpty()) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = DemoC.Cream,
                        modifier = Modifier.size(30.dp).clickable { back() }.padding(4.dp),
                    )
                }
            },
        )

        when {
            loading && folders.isEmpty() && books.isEmpty() && error == null ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Violet)
                }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp, vertical = 14.dp,
                ),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                    OfflineBannerM(error = error, onRetry = { reload++ })
                }
                if (error != null && folders.isEmpty() && books.isEmpty()) {
                    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                            Text("书架内容暂不可用", color = DemoC.Dim, fontSize = 14.sp)
                        }
                    }
                }
                items(folders, key = { "f-${it.prefix}" }) { f ->
                    FolderCardM(f) { enter(f.prefix) }
                }
                items(books, key = { "b-${it.path}" }) { b ->
                    BookCardM(b) { onRead(b.path, b.name.removeSuffix(".pdf")) }
                }
                // demo 底部的「加载更多 · 阅读器」胶囊
                item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(3) }) {
                    DemoPill(
                        title = "加载更多 · 阅读器",
                        sub = "◀ ▶ 翻页 · 点画布左右翻页 · 有效页 ≥80% 算完成",
                        type = 0,
                        icon = {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(com.temporis.mobile.R.drawable.ic_story),
                                contentDescription = null, modifier = Modifier.size(46.dp),
                            )
                        },
                    ) {
                        val first = books.firstOrNull()
                        if (first != null) onRead(first.path, first.name.removeSuffix(".pdf"))
                        else folders.firstOrNull()?.let { enter(it.prefix) }
                    }
                }
            }
        }
        }
    }
}

/** demo .word：奶油书卡（封面高 70px≈82dp，深字，奶油底）。 */
@Composable
private fun FolderCardM(f: FolderItem, onClick: () -> Unit) {
    val ocean = skin.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    val cardBg = if (ocean) skin.panel else DemoC.Cream
    val cardBg2 = if (ocean) skin.panel2 else DemoC.Cream2
    val cardInk = if (ocean) skin.txt else DemoC.Ink
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .clickable { onClick() }
            .padding(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(82.dp).clip(RoundedCornerShape(10.dp))
                .background(cardBg2),
            contentAlignment = Alignment.Center,
        ) {
            val cover = f.sample?.let { Api.documentCoverUrl(it.path, 480) }
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    contentDescription = f.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text("📁", fontSize = 32.sp)
            }
        }
        Text(
            f.name, color = cardInk, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp),
        )
        Text(
            "${f.count} 本" + if (f.subdirs > 0) " · ${f.subdirs} 夹" else "",
            color = if (ocean) skin.txt2 else DemoC.Dim, fontSize = 10.sp,
        )
    }
}

@Composable
private fun BookCardM(b: BookItem, onClick: () -> Unit) {
    val ocean = skin.id == com.temporis.mobile.ui.theme.Skins.OCEAN
    val cardBg = if (ocean) skin.panel else DemoC.Cream
    val cardBg2 = if (ocean) skin.panel2 else DemoC.Cream2
    val cardInk = if (ocean) skin.txt else DemoC.Ink
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .clickable { onClick() }
            .padding(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(82.dp).clip(RoundedCornerShape(10.dp))
                .background(cardBg2),
        ) {
            AsyncImage(
                model = Api.documentCoverUrl(b.path, 480),
                contentDescription = b.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            b.name.removeSuffix(".pdf"), color = cardInk, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp),
        )
        Text("%.1f MB".format(b.size / 1048576.0), color = if (ocean) skin.txt2 else DemoC.Dim, fontSize = 10.sp)
    }
}