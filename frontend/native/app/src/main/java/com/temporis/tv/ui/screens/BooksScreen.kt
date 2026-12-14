package com.temporis.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import coil.compose.AsyncImage
import com.temporis.tv.data.Api
import com.temporis.tv.data.BookItem
import com.temporis.tv.data.BooksResponse
import com.temporis.tv.data.FolderItem
import com.temporis.tv.data.FoldersResponse
import com.temporis.tv.ui.components.TvChip
import com.temporis.tv.ui.components.TvOfflineBanner
import com.temporis.tv.ui.components.TvHead
import com.temporis.tv.ui.components.TvStateBox
import com.temporis.tv.ui.components.tvFocusable
import com.temporis.tv.ui.theme.CardBg
import com.temporis.tv.ui.theme.CardBorder
import com.temporis.tv.ui.theme.CtaHi
import com.temporis.tv.ui.theme.CtaLo
import com.temporis.tv.ui.theme.Ink
import com.temporis.tv.ui.theme.Panel2
import com.temporis.tv.ui.theme.TextPrimary
import com.temporis.tv.ui.theme.Txt3
import com.temporis.tv.ui.theme.Violet
import com.temporis.tv.ui.theme.skin
import com.temporis.tv.ui.theme.d
import com.temporis.tv.ui.theme.t
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BOOK_CHIPS = listOf("全部", "GK", "G1", "G2", "已读完", "读到一半", "未开始")

private const val BOOK_PAGE_SIZE = 8

/**
 * 绘本书架（锁定版黏土暖橙 TV 风格，排版对齐 tv-pages-demo.html #v-books）。
 * 数据链路：prefix 栈逐级钻取；Api.books 使用服务端 offset 分页；
 * 阅读进度由后端按当前档案 join document_progress 返回，chips 基于真实进度过滤。
 */
@Composable
fun BooksScreen(onOpenBook: (BookItem) -> Unit) {
    val stack = remember { mutableStateListOf("") } // 当前层级的 prefix 路径栈
    var folders by remember { mutableStateOf(FoldersResponse()) }
    var books by remember { mutableStateOf(BooksResponse()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val prefix = stack.last()
    val scope = rememberCoroutineScope()
    // 目录切换后把焦点恢复到网格第一张卡（避免焦点跳回筛选栏/侧栏）
    val firstCardFocus = remember { FocusRequester() }
    var pendingFocus by remember { mutableStateOf(false) }

    // 筛选 / 服务端分页（TV 不使用文字输入）
    var chip by remember { mutableIntStateOf(0) }
    // 会话内刚打开的书先本地标记为「读到一半」，后端上报后再由真实进度覆盖
    val opened = remember { mutableStateMapOf<String, Int>() } // path -> 1 读到一半 / 2 已读完

    // 返回键逐级退出；在最外层时不拦截（交给系统）
    BackHandler(enabled = stack.size > 1) {
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            reload++
            pendingFocus = true
        }
    }

    LaunchedEffect(prefix, reload) {
        loading = true
        error = null
        try {
            val f = Api.folders(prefix)
            val b = Api.books(prefix, direct = true, limit = BOOK_PAGE_SIZE, offset = 0)
            folders = f
            books = b
        } catch (e: Exception) {
            error = e.message ?: "加载失败"
        } finally {
            loading = false
        }
    }

    val crumbs = remember(prefix) {
        val list = mutableListOf("书库")
        var acc = ""
        prefix.split("/").forEach { seg ->
            if (seg.isNotBlank()) {
                acc = if (acc.isEmpty()) seg else "$acc/$seg"
                list.add(seg)
            }
        }
        list
    }

    val filteredFolders = if (chip > 3) {
        emptyList() // 文件夹没有进度状态，进度 chip 下不展示
    } else {
        folders.items.filter { f ->
            val text = f.name + " " + f.prefix
            val gradeOk = when (chip) {
                1 -> text.contains("GK", ignoreCase = true)
                2 -> text.contains("G1", ignoreCase = true)
                3 -> text.contains("G2", ignoreCase = true)
                else -> true
            }
            gradeOk
        }
    }
    val filteredBooks = books.items.filter { b ->
        val text = b.name + " " + b.rel + " " + b.path
        val gradeOk = when (chip) {
            1 -> text.contains("GK", ignoreCase = true)
            2 -> text.contains("G1", ignoreCase = true)
            3 -> text.contains("G2", ignoreCase = true)
            else -> true
        }
        val status = bookStatus(b, opened)
        val statusOk = when (chip) {
            4 -> status == 2
            5 -> status == 1
            6 -> status == 0
            else -> true
        }
        gradeOk && statusOk
    }
    val shown = filteredBooks
    val total = folders.matched + books.matched
    val hasMore = books.items.size < books.matched

    // 数据加载完成且目录切换标记为待恢复时，把焦点交给第一张卡片
    LaunchedEffect(prefix, loading, filteredFolders.size, shown.size) {
        if (!loading && pendingFocus && (filteredFolders.isNotEmpty() || shown.isNotEmpty())) {
            pendingFocus = false
            // 等网格按新目录重组完成后再请求焦点，避免焦点落到侧栏
            delay(80)
            runCatching { firstCardFocus.requestFocus() }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(start = d(96), end = d(96), top = d(48), bottom = d(140)),
    ) {
        when {
            error == null && loading && folders.items.isEmpty() && books.items.isEmpty() ->
                CircularProgressIndicator(color = Violet, modifier = Modifier.align(Alignment.Center))
            else -> Column(Modifier.fillMaxSize()) {
                TvOfflineBanner(error = error, onRetry = { reload++ })
                TvHead(
                    hi = buildString {
                        append("本地绘本 · ")
                        if (stack.size > 1) append(crumbs.drop(1).joinToString(" / ")).append(" · ")
                        append("已匹配 $total 本")
                    },
                    title = "我的绘本",
                    sub = "",
                    trailing = { TvChip(if (loading) "刷新中…" else "↻ 刷新") { reload++ } },
                )

                // 筛选按钮 + 加载更多（已全部）同放一行：左筛选、右按钮
                Row(
                    Modifier.fillMaxWidth().padding(top = d(12)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(d(14)),
                ) {
                    BOOK_CHIPS.forEachIndexed { i, label ->
                        TvChip(label, selected = chip == i, onClick = { chip = i })
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .tvFocusable(
                                onClick = {
                                    if (hasMore && !loadingMore) {
                                        scope.launch {
                                            loadingMore = true
                                            try {
                                                val more = Api.books(
                                                    prefix = prefix,
                                                    direct = true,
                                                    limit = BOOK_PAGE_SIZE,
                                                    offset = books.items.size,
                                                )
                                                books = books.copy(
                                                    items = books.items + more.items,
                                                    matched = more.matched,
                                                    limit = more.limit,
                                                    offset = more.offset,
                                                )
                                            } catch (e: Exception) {
                                                error = e.message ?: "加载更多失败"
                                            } finally {
                                                loadingMore = false
                                            }
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(d(18)),
                            )
                            .height(d(64))
                            .background(
                                if (hasMore) {
                                    Brush.linearGradient(listOf(CtaHi, CtaLo))
                                } else {
                                    Brush.linearGradient(listOf(Panel2, Panel2))
                                },
                                RoundedCornerShape(d(18)),
                            )
                            .padding(horizontal = d(28)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (loadingMore) "加载中…" else if (hasMore) "加载更多" else "已全部",
                            color = if (hasMore) Ink else TextPrimary,
                            fontSize = t(24),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // .books：4 列书卡网格
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(d(32)),
                    verticalArrangement = Arrangement.spacedBy(d(18)),
                    contentPadding = PaddingValues(top = d(14), bottom = d(8)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(filteredFolders, key = { _, it -> "f-" + it.prefix }) { idx, f ->
                        ShelfFolderCard(
                            f,
                            focusRequester = firstCardFocus.takeIf { idx == 0 },
                        ) {
                            stack.add(f.prefix)
                            reload++
                            pendingFocus = true
                        }
                    }
                    itemsIndexed(shown, key = { _, it -> "b-" + it.path }) { idx, b ->
                        ShelfBookCard(
                            b,
                            statusLabel(b, bookStatus(b, opened)),
                            focusRequester = firstCardFocus.takeIf { idx == 0 && filteredFolders.isEmpty() },
                        ) {
                            opened[b.path] = 1
                            onOpenBook(b)
                        }
                    }
                    if (filteredFolders.isEmpty() && shown.isEmpty()) {
                        item {
                            Text(
                                if (chip != 0) "没有匹配的绘本" else "这里没有绘本",
                                color = Txt3, fontSize = t(24),
                                modifier = Modifier.padding(top = d(24)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 服务端真实进度优先；会话内刚打开的书先本地标记为读到一半。 */
private fun bookStatus(b: BookItem, opened: Map<String, Int>): Int {
    if (b.progress == 1 || b.progress == 2) return b.progress
    return opened[b.path] ?: 0
}

private fun statusLabel(b: BookItem, status: Int): String {
    val base = when (status) {
        2 -> "已读完"
        1 -> "读到一半"
        else -> "未开始"
    }
    return if (b.progress_percent > 0 && status != 0) {
        "$base · ${b.progress_percent}%"
    } else {
        base
    }
}

@Composable
private fun ShelfFolderCard(
    f: FolderItem,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val coverPlaceholder = if (skin().id == com.temporis.tv.ui.theme.Skins.OCEAN) Panel2 else Color(0xFFFBE7C8)
    Column(
        Modifier
            .clip(RoundedCornerShape(d(22)))
            .background(CardBg, RoundedCornerShape(d(22)))
            .border(d(1), CardBorder, RoundedCornerShape(d(22)))
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(22)), focusRequester = focusRequester),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.85f)
                .clip(RoundedCornerShape(d(22)))
                .background(coverPlaceholder),
        ) {
            val cover = if (f.sample != null && f.sample.path.isNotBlank()) {
                Api.documentCoverUrl(f.sample.path, 480)
            } else {
                Api.prefixCoverUrl(f.prefix, 480)
            }
            AsyncImage(
                model = cover,
                contentDescription = f.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                "${f.count} 本" + if (f.subdirs > 0) " · ${f.subdirs} 夹" else "",
                color = Color.White,
                fontSize = t(22),
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(d(12))
                    .background(Violet, RoundedCornerShape(d(999)))
                    .padding(horizontal = d(14), vertical = d(5)),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = d(18), vertical = d(10)),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = TextPrimary, fontSize = t(22), fontWeight = FontWeight.Bold)) {
                        append(f.name)
                    }
                    withStyle(SpanStyle(color = Txt3, fontSize = t(19))) {
                        append("  ·  文件夹 ${f.count} 本")
                    }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ShelfBookCard(
    b: BookItem,
    progress: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val coverPlaceholder = if (skin().id == com.temporis.tv.ui.theme.Skins.OCEAN) Panel2 else Color(0xFFFBE7C8)
    Column(
        Modifier
            .clip(RoundedCornerShape(d(22)))
            .background(CardBg, RoundedCornerShape(d(22)))
            .border(d(1), CardBorder, RoundedCornerShape(d(22)))
            .tvFocusable(onClick = onClick, shape = RoundedCornerShape(d(22)), focusRequester = focusRequester),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.85f)
                .clip(RoundedCornerShape(d(22)))
                .background(coverPlaceholder),
        ) {
            AsyncImage(
                model = Api.documentCoverUrl(b.path, 480),
                contentDescription = b.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = d(18), vertical = d(10)),
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = TextPrimary, fontSize = t(22), fontWeight = FontWeight.Bold)) {
                        append(b.name.removeSuffix(".pdf"))
                    }
                    withStyle(SpanStyle(color = Txt3, fontSize = t(19))) {
                        append("  ·  $progress")
                    }
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
