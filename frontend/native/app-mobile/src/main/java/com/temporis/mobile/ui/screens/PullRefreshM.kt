package com.temporis.mobile.ui.screens

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 手机端统一下拉刷新容器：所有主页面用同一个手势与指示器。
 * isRefreshing 由页面自己的加载状态驱动，onRefresh 触发页面已有的 reload。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullRefreshM(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        content = content,
    )
}
