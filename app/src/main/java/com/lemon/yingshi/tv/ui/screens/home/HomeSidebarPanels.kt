package com.lemon.yingshi.tv.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.PivotOffsets
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.TextMuted
import com.lemon.yingshi.tv.ui.theme.TextPrimary
import kotlinx.coroutines.delay

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeCategoryPanel(
    sidebarItem: HomeSidebarItem,
    items: List<MacCmsVodItem>,
    currentPage: Int,
    totalPages: Int,
    totalCount: Int,
    isConfigured: Boolean,
    error: String?,
    isLoading: Boolean,
    contentFocusRequester: FocusRequester,
    onMoveLeftToSidebar: () -> Boolean,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onItemClick: (MacCmsVodItem) -> Unit,
    contentStartPadding: Dp = 16.dp
) {
    val showSkeleton = isLoading && items.isEmpty()
    val pageItems = items.take(HOME_CATEGORY_PAGE_SIZE)
    val listState = rememberTvLazyListState()
    val firstCardFocusRequester = remember { FocusRequester() }
    // null = 尚未记录；仅「用户翻页」时抢焦点，避免切侧栏分类时把焦点从侧栏抢走却不收起
    var lastFocusedPage by remember(sidebarItem.key) { mutableStateOf<Int?>(null) }

    LaunchedEffect(currentPage, sidebarItem.key, pageItems.firstOrNull()?.vodId) {
        runCatching { listState.scrollToItem(0) }
        val pageChanged = lastFocusedPage != null && lastFocusedPage != currentPage
        lastFocusedPage = currentPage
        if (!pageChanged || pageItems.isEmpty()) return@LaunchedEffect
        delay(48)
        repeat(6) {
            if (runCatching { firstCardFocusRequester.requestFocus(); true }.getOrDefault(false)) {
                return@LaunchedEffect
            }
            delay(40)
        }
    }

    TvLazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(contentFocusRequester),
        contentPadding = PaddingValues(bottom = 48.dp),
        pivotOffsets = PivotOffsets(parentFraction = 0.12f)
    ) {
        item {
            HomePanelSectionTitle(
                title = when {
                    totalCount > 0 -> "${sidebarItem.label}最新 ($totalCount)"
                    else -> "${sidebarItem.label}最新"
                },
                accentColor = accentColorForCategory(sidebarItem.label),
                startPadding = contentStartPadding
            )
        }

        when {
            !isConfigured -> item {
                HomePanelEmpty(text = error ?: "请先在设置中配置 MacCMS 服务器")
            }
            showSkeleton -> item {
                HomeDiscoverGrid(
                    items = emptyList(),
                    onItemClick = {},
                    showSkeleton = true,
                    columns = HOME_CATEGORY_GRID_COLUMNS,
                    reservedRows = HOME_CATEGORY_ROWS,
                    onMoveUp = { true },
                    onMoveLeft = onMoveLeftToSidebar,
                    contentStartPadding = contentStartPadding,
                    contentEndPadding = 20.dp
                )
            }
            pageItems.isEmpty() -> item {
                HomePanelEmpty(
                    text = if (isLoading) null else (error ?: "暂无${sidebarItem.label}内容"),
                    loading = isLoading
                )
            }
            else -> item {
                HomeDiscoverGrid(
                    items = pageItems,
                    onItemClick = onItemClick,
                    showSkeleton = false,
                    columns = HOME_CATEGORY_GRID_COLUMNS,
                    reservedRows = HOME_CATEGORY_ROWS,
                    onMoveUp = { true },
                    onMoveLeft = onMoveLeftToSidebar,
                    firstCardFocusRequester = firstCardFocusRequester,
                    contentStartPadding = contentStartPadding,
                    contentEndPadding = 20.dp
                )
            }
        }

        item {
            HomeDiscoverPager(
                currentPage = currentPage,
                totalPages = totalPages.coerceAtLeast(1),
                totalCount = totalCount,
                enabled = !isLoading && isConfigured,
                onPrev = onPrevPage,
                onNext = onNextPage,
                onMoveLeft = onMoveLeftToSidebar
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomePanelSectionTitle(
    title: String,
    accentColor: Color,
    startPadding: Dp = 24.dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = startPadding, end = 24.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomePanelEmpty(
    text: String?,
    loading: Boolean = false
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(48.dp),
        contentAlignment = Alignment.Center
    ) {
        if (loading || text == null) {
            CircularProgressIndicator(color = PrimaryYellow)
        } else {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = TextMuted
            )
        }
    }
}
