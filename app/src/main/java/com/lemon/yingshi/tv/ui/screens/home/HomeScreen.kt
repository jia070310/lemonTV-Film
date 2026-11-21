package com.lemon.yingshi.tv.ui.screens.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.tv.foundation.PivotOffsets
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.tv.material3.Icon
import com.lemon.yingshi.tv.data.remote.model.MacCmsIds
import com.lemon.yingshi.tv.R
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lemon.yingshi.tv.ui.components.MediaCardFocusPlayIcon
import com.lemon.yingshi.tv.ui.theme.BackgroundDark
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.SurfaceDark
import com.lemon.yingshi.tv.ui.theme.TextMuted
import com.lemon.yingshi.tv.ui.theme.TextPrimary
import com.lemon.yingshi.tv.ui.theme.TextSecondary
import com.lemon.yingshi.tv.ui.viewmodel.VersionUpdateViewModel
import com.lemon.yingshi.tv.ui.components.VersionUpdateBadge
import android.view.MotionEvent


private const val HOME_SECTION_MAX_ITEMS = HOME_HISTORY_MAX_ITEMS

private fun FocusRequester.tryRequestFocus(): Boolean {
    return runCatching {
        requestFocus()
        true
    }.getOrElse { false }
}

/**
 * 安全跨区焦点跳转：禁止用 focusProperties 指向未附着 FocusRequester，
 * 否则系统 moveFocus 会抛 IllegalStateException 闪退。
 */
private fun Modifier.safeFocusMove(
    up: FocusRequester? = null,
    down: FocusRequester? = null,
    left: FocusRequester? = null,
    right: FocusRequester? = null,
    onUp: (() -> Boolean)? = null,
    onDown: (() -> Boolean)? = null,
    onLeft: (() -> Boolean)? = null,
    onRight: (() -> Boolean)? = null
): Modifier = this.onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    when (event.key) {
        Key.DirectionUp -> when {
            onUp != null -> onUp()
            up != null -> up.tryRequestFocus()
            else -> false
        }
        Key.DirectionDown -> when {
            onDown != null -> onDown()
            down != null -> down.tryRequestFocus()
            else -> false
        }
        Key.DirectionLeft -> when {
            onLeft != null -> onLeft()
            left != null -> left.tryRequestFocus()
            else -> false
        }
        Key.DirectionRight -> when {
            onRight != null -> onRight()
            right != null -> right.tryRequestFocus()
            else -> false
        }
        else -> false
    }
}

private fun navigateUpToVersionBadge(
    keyEvent: androidx.compose.ui.input.key.KeyEvent,
    showBadge: Boolean,
    badgeFocusRequester: FocusRequester?
): Boolean {
    if (keyEvent.key == Key.DirectionUp && keyEvent.type == KeyEventType.KeyDown &&
        showBadge && badgeFocusRequester != null
    ) {
        badgeFocusRequester.tryRequestFocus()
        return true
    }
    return false
}

private fun requestFirstAvailableFocus(vararg requesters: FocusRequester?): Boolean {
    requesters.forEach { requester ->
        if (requester != null && requester.tryRequestFocus()) {
            return true
        }
    }
    return false
}

@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.mousePrimaryClick(onClick: () -> Unit): Modifier =
    this.pointerInteropFilter { motionEvent ->
        when (motionEvent.action) {
            MotionEvent.ACTION_DOWN -> true
            MotionEvent.ACTION_UP -> {
                onClick()
                true
            }
            else -> false
        }
    }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToDetail: (String) -> Unit,
    onNavigateToSearch: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToRecentWatching: () -> Unit = {},
    onNavigateToRecommended: () -> Unit = {},
    onNavigateToFavorites: () -> Unit = {},
    onNavigateToFilter: (typeId: Int, navTypeId: Int) -> Unit = { _, _ -> },
    onPlayFromHistory: (com.lemon.yingshi.tv.domain.service.WatchHistoryItem) -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
    macCmsHomeViewModel: MacCmsHomeViewModel = hiltViewModel(),
    versionUpdateViewModel: VersionUpdateViewModel = hiltViewModel()
) {
    var selectedSidebarItem by remember { mutableStateOf(HomeSidebarItem.HOME) }
    /** 侧栏焦点预览（不切内容）；提交态见 [selectedSidebarItem] */
    var focusedSidebarItem by remember { mutableStateOf<HomeSidebarItem?>(null) }
    var railExpanded by remember { mutableStateOf(false) }
    val sidebarFocusRequesters = remember { HomeSidebarItem.ordered.map { FocusRequester() } }
    val contentFocusRequester = remember { FocusRequester() }
    /** 开屏隐形焦点槽：无光标外观，避免系统自动落到历史卡导致整页被拽动 */
    val initialFocusSink = remember { FocusRequester() }
    var waitingFirstUserKey by remember { mutableStateOf(true) }
    var focusedColumnIndex by remember { mutableStateOf(0) } // 0/1/2 对应第一/二/三列
    val homeFocusScope = rememberCoroutineScope()

    fun handleSidebarAction(item: HomeSidebarItem) {
        when (item) {
            HomeSidebarItem.SEARCH -> onNavigateToSearch()
            HomeSidebarItem.FAVORITES -> onNavigateToFavorites()
            HomeSidebarItem.FILTER -> onNavigateToFilter(-1, -1)
            HomeSidebarItem.SETTINGS -> onNavigateToSettings()
            else -> {
                // 提交选中后立刻把焦点钉回侧栏，避免内容区重组时短暂失焦导致高亮闪一下
                selectedSidebarItem = item
                focusedSidebarItem = item
                railExpanded = true
                homeFocusScope.launch {
                    val idx = HomeSidebarItem.ordered.indexOf(item).coerceAtLeast(0)
                    val fr = sidebarFocusRequesters.getOrNull(idx) ?: return@launch
                    delay(1)
                    repeat(10) {
                        if (fr.tryRequestFocus()) return@launch
                        delay(16)
                    }
                }
            }
        }
    }

    // 获取最近播放记录
    val recentWatchHistory by viewModel.recentWatchHistory.collectAsState()
    
    // 获取通知
    val currentNotification by viewModel.currentNotification.collectAsState()
    
    // 每次显示首页时刷新通知
    LaunchedEffect(Unit) {
        android.util.Log.d("HomeScreen", "Refreshing notifications on resume")
        viewModel.refreshNotifications()
    }
    
    // 调试日志 - 通知状态
    LaunchedEffect(currentNotification) {
        android.util.Log.d("HomeScreen", "Current notification: ${currentNotification?.message ?: "null"}")
    }
    
    // 调试日志
    LaunchedEffect(recentWatchHistory) {
        android.util.Log.d("HomeScreen", "Recent watch history updated: ${recentWatchHistory.size} items")
        recentWatchHistory.forEach { item ->
            android.util.Log.d("HomeScreen", "  - ${item.title} (${item.mediaId})")
        }
    }

    // MacCMS 首页数据
    val macCmsHomeState by macCmsHomeViewModel.uiState.collectAsState()
    val isHomeRefreshing by macCmsHomeViewModel.isRefreshing.collectAsState()
    val macCmsSections = macCmsHomeState.sections
    val discoverTab = macCmsHomeState.discoverTab
    val discoverItems = macCmsHomeState.discoverItems
    val recommendEmpty = macCmsHomeState.isDiscoverRecommendEmpty
    val discoverTabs = remember(recommendEmpty) {
        HomeDiscoverTab.displayOrdered(recommendEmpty)
    }
    // 仅在无内容可展示时出骨架，切分类时保留旧列表避免整屏高度跳动
    val showDiscoverSkeleton = discoverItems.isEmpty() &&
        (macCmsHomeState.isDiscoverLoading || isHomeRefreshing)
    val discoverTabFocusRequesters = remember(discoverTabs) {
        discoverTabs.map { FocusRequester() }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                macCmsHomeViewModel.onHomeVisible()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val unloadedSectionKeys = remember(macCmsSections) {
        macCmsSections.filter { !it.isLoaded }.map { it.sectionKey }
    }
    LaunchedEffect(macCmsHomeState.isConfigured, unloadedSectionKeys) {
        if (!macCmsHomeState.isConfigured || unloadedSectionKeys.isEmpty()) return@LaunchedEffect
        macCmsHomeViewModel.ensureSectionsLoaded(unloadedSectionKeys)
    }

    // 内容区按上键回到侧栏（右上角功能已迁入侧栏）
    val headerFocusRequesters = sidebarFocusRequesters

    val selectedDiscoverFocusRequester = remember(discoverTab, discoverTabs, discoverTabFocusRequesters) {
        val idx = discoverTabs.indexOf(discoverTab).coerceAtLeast(0)
        discoverTabFocusRequesters.getOrNull(idx)
    }
    // 历史区稳定锚点（非 Lazy 回收）
    val historyFirstFocusRequester = remember { FocusRequester() }
    val historyLastFocusRequester = remember { FocusRequester() }
    val historyAllFocusRequester = remember { FocusRequester() }
    val discoverFirstCardFocusRequester = remember { FocusRequester() }
    val homeListState = rememberTvLazyListState()
    // LazyColumn：0=历史标题，1=历史卡片行
    val historyCardsListIndex = 1
    // 有历史：0标题 1卡片 2spacer 3发现头 4spacer 5网格；无历史：0发现头 1spacer 2网格
    val discoverGridListIndex = if (recentWatchHistory.isNotEmpty()) 5 else 2

    var didInitialContentFocus by remember { mutableStateOf(false) }

    fun focusFirstHistoryCard(): Boolean =
        historyFirstFocusRequester.tryRequestFocus()

    fun focusDiscoverSelectedOrFirst(): Boolean {
        if (selectedDiscoverFocusRequester?.tryRequestFocus() == true) return true
        return discoverTabFocusRequesters.firstOrNull()?.tryRequestFocus() == true
    }

    /** 滚到历史行并聚焦首卡；返回是否已开始处理（调用方用于消费按键） */
    fun focusHistorySection(): Boolean {
        if (recentWatchHistory.isEmpty()) return false
        homeFocusScope.launch {
            // 仅在历史行不可见时滚动，避免已在顶部再 scroll 造成整页跳动
            if (homeListState.firstVisibleItemIndex > historyCardsListIndex) {
                runCatching { homeListState.scrollToItem(historyCardsListIndex) }
                delay(64)
            }
            repeat(6) {
                if (focusFirstHistoryCard()) return@launch
                delay(50)
            }
        }
        return true
    }

    /** 把焦点从内容桥分散到真实控件（优先历史卡）；已在顶部则不滚动 */
    fun disperseContentFocus() {
        homeFocusScope.launch {
            if (recentWatchHistory.isNotEmpty()) {
                if (homeListState.firstVisibleItemIndex > historyCardsListIndex) {
                    runCatching { homeListState.scrollToItem(historyCardsListIndex) }
                    delay(64)
                }
                repeat(6) {
                    if (focusFirstHistoryCard()) return@launch
                    delay(50)
                }
            }
            focusDiscoverSelectedOrFirst()
        }
    }

    fun focusPrimaryHomeContent(): Boolean {
        if (focusFirstHistoryCard()) return true
        if (focusDiscoverSelectedOrFirst()) return true
        return contentFocusRequester.tryRequestFocus()
    }

    /** 内容区任意左缘：只回到当前侧栏选中项（首页区→首页），禁止几何乱跳到其它栏 */
    fun focusSelectedSidebar(): Boolean {
        val idx = HomeSidebarItem.ordered.indexOf(selectedSidebarItem).coerceAtLeast(0)
        val fr = sidebarFocusRequesters.getOrNull(idx) ?: return false
        railExpanded = true
        return fr.tryRequestFocus()
    }

    /** 用户首按键：焦点落到「最新推荐」，并锁列表在顶部，避免整页跳动 */
    fun focusRecommendTabWithoutJump() {
        homeFocusScope.launch {
            runCatching { homeListState.scrollToItem(0) }
            val ok = focusDiscoverSelectedOrFirst()
            // 获焦可能触发 Lazy 对齐滚动，连续两帧拉回顶部，避免肉眼可见跳动
            withFrameNanos { }
            runCatching { homeListState.scrollToItem(0) }
            withFrameNanos { }
            runCatching { homeListState.scrollToItem(0) }
            if (!ok) {
                contentFocusRequester.tryRequestFocus()
            }
        }
    }

    // 开屏：列表置顶 + 隐形焦点槽获焦（无可见光标）；等用户按键再落到「最新推荐」
    LaunchedEffect(Unit) {
        runCatching { homeListState.scrollToItem(0) }
        delay(60)
        repeat(12) {
            if (initialFocusSink.tryRequestFocus()) {
                didInitialContentFocus = true
                return@LaunchedEffect
            }
            delay(40)
        }
    }

    // 发现区分页后：滚到网格顶部并聚焦本页第一张卡
    var lastDiscoverPage by remember { mutableStateOf(macCmsHomeState.discoverPage) }
    LaunchedEffect(
        macCmsHomeState.discoverPage,
        discoverItems.firstOrNull()?.vodId,
        selectedSidebarItem
    ) {
        if (selectedSidebarItem != HomeSidebarItem.HOME) return@LaunchedEffect
        val pageChanged = lastDiscoverPage != macCmsHomeState.discoverPage
        lastDiscoverPage = macCmsHomeState.discoverPage
        if (!pageChanged || discoverItems.isEmpty()) return@LaunchedEffect
        runCatching { homeListState.scrollToItem(discoverGridListIndex) }
        delay(48)
        repeat(6) {
            if (discoverFirstCardFocusRequester.tryRequestFocus()) return@LaunchedEffect
            delay(40)
        }
    }

    val sidebarSections = remember(macCmsSections, selectedSidebarItem) {
        macCmsSections.forSidebar(selectedSidebarItem)
    }
    LaunchedEffect(selectedSidebarItem, sidebarSections.map { it.sectionKey }) {
        if (selectedSidebarItem.isCategory) {
            macCmsHomeViewModel.selectCategoryPanel(selectedSidebarItem)
            return@LaunchedEffect
        }
        val keys = sidebarSections
            .filter { !it.isLoaded && !it.isLoading }
            .map { it.sectionKey }
        if (keys.isNotEmpty()) {
            macCmsHomeViewModel.ensureSectionsLoaded(keys)
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val downloadScope = rememberCoroutineScope()

    // 版本更新检查
    val hasUpdate by versionUpdateViewModel.hasUpdate.collectAsState()
    val versionInfo by versionUpdateViewModel.versionInfo.collectAsState()
    var showVersionUpdateDialog by remember { mutableStateOf(false) }
    val versionUpdateBadgeFocusRequester = remember { FocusRequester() }
    var showTopVersionBadge by remember(versionInfo?.versionName, hasUpdate) {
        mutableStateOf(true)
    }

    val startVersionDownload: () -> Unit = startVersionDownload@{
        val currentVersionInfo = versionInfo ?: return@startVersionDownload
        showTopVersionBadge = false
        showVersionUpdateDialog = false
        versionUpdateViewModel.startDownloadProgress()
        val downloadService = com.lemon.yingshi.tv.domain.service.DownloadService(context)
        downloadScope.launch {
            downloadService.downloadApk(
                versionInfo = currentVersionInfo,
                onProgress = { progress ->
                    versionUpdateViewModel.updateDownloadProgress(progress)
                },
                onComplete = { apkFile ->
                    versionUpdateViewModel.completeDownload()
                    if (apkFile != null) {
                        downloadService.installApk(apkFile)
                    }
                }
            )
        }
    }

    // 启动时检查版本更新
    LaunchedEffect(Unit) {
        delay(500)
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val currentVersionCode = packageInfo.versionCode
        versionUpdateViewModel.checkForUpdates(currentVersionCode)
    }

    // 双击返回键处理
    var backPressedOnce by remember { mutableStateOf(false) }
    var backPressJob by remember { mutableStateOf<Job?>(null) }

    BackHandler {
        if (backPressedOnce) {
            // 第二次按返回键，退出APP
            backPressJob?.cancel()
            // 退出APP
            (context as? android.app.Activity)?.finish()
        } else {
            // 第一次按返回键，显示提示
            backPressedOnce = true
            // 显示提示（使用Toast）
            android.widget.Toast.makeText(
                context,
                "再按一次退出APP",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            // 2秒后重置状态
            backPressJob = CoroutineScope(Dispatchers.Main).launch {
                delay(2000)
                backPressedOnce = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackgroundDark)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // 开屏无可见光标：用户第一次方向键/确认 → 「最新推荐」，且不带动整页跳动
                if (waitingFirstUserKey && selectedSidebarItem == HomeSidebarItem.HOME) {
                    when (keyEvent.key) {
                        Key.DirectionDown,
                        Key.DirectionUp,
                        Key.DirectionLeft,
                        Key.DirectionRight,
                        Key.DirectionCenter,
                        Key.Enter -> {
                            waitingFirstUserKey = false
                            focusRecommendTabWithoutJump()
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .onKeyEvent { keyEvent ->
                if (keyEvent.key == Key.Menu && keyEvent.type == KeyEventType.KeyUp) {
                    waitingFirstUserKey = false
                    railExpanded = true
                    sidebarFocusRequesters.first().tryRequestFocus()
                    true
                } else {
                    false
                }
            }
    ) {
        val showVersionBadgeOverlay =
            hasUpdate && versionInfo != null && showTopVersionBadge

        // 隐形焦点槽：开屏占住焦点，不显示选中态、不滚动列表
        Box(
            modifier = Modifier
                .size(1.dp)
                .align(Alignment.TopStart)
                .focusRequester(initialFocusSink)
                .focusable()
        )

        Column(modifier = Modifier.fillMaxSize()) {
            HomeHeader(
                isRefreshing = isHomeRefreshing,
                notification = currentNotification
            )

            // 内容区占满；侧栏叠在左侧展开，不推动右侧布局
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                val contentGutter = (HOME_SIDEBAR_COLLAPSED_WIDTH_DP + 20).dp
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = contentGutter)
                ) {
                    // 首页内容焦点桥：侧栏右键兜底；开屏首焦不走这里
                    if (selectedSidebarItem == HomeSidebarItem.HOME) {
                        Box(
                            modifier = Modifier
                                .size(1.dp)
                                .align(Alignment.TopStart)
                                .focusRequester(contentFocusRequester)
                                .focusable()
                                .onFocusChanged { state ->
                                    if (state.isFocused && !waitingFirstUserKey) {
                                        disperseContentFocus()
                                    }
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) {
                                        return@onPreviewKeyEvent false
                                    }
                                    when (event.key) {
                                        Key.DirectionDown,
                                        Key.DirectionUp,
                                        Key.DirectionLeft,
                                        Key.DirectionRight,
                                        Key.DirectionCenter,
                                        Key.Enter -> {
                                            disperseContentFocus()
                                            true
                                        }
                                        else -> false
                                    }
                                }
                        )
                    }
                    // 内容区轻量切换动效：只做 alpha/位移，不拆焦点树（侧栏确认后仍钉在原按钮）
                    val sidebarItem = selectedSidebarItem
                    val panelAlpha = remember { Animatable(1f) }
                    val panelOffsetX = remember { Animatable(0f) }
                    LaunchedEffect(sidebarItem) {
                        panelAlpha.snapTo(0.28f)
                        panelOffsetX.snapTo(18f)
                        launch {
                            panelAlpha.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                            )
                        }
                        panelOffsetX.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = panelAlpha.value
                                translationX = panelOffsetX.value
                            }
                    ) {
                    if (sidebarItem == HomeSidebarItem.HOME) {
                        TvLazyColumn(
                            state = homeListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 32.dp),
                            // 获焦对齐略偏上，避免历史卡被拽到贴顶挡住「历史记录」标题
                            pivotOffsets = PivotOffsets(parentFraction = 0.18f)
                        ) {
                            if (recentWatchHistory.isNotEmpty()) {
                                val historyDisplayCount =
                                    recentWatchHistory.size.coerceAtMost(HOME_SECTION_MAX_ITEMS)
                                val historyShowMore =
                                    recentWatchHistory.size > HOME_SECTION_MAX_ITEMS
                                // 仅一张卡时首末同一节点，只能挂一个 FocusRequester
                                val historyLastRequester =
                                    if (historyDisplayCount <= 1 && !historyShowMore) {
                                        historyFirstFocusRequester
                                    } else {
                                        historyLastFocusRequester
                                    }
                                item {
                                    HomeHistorySectionHeader(
                                        onViewAll = onNavigateToRecentWatching,
                                        allHistoryFocusRequester = historyAllFocusRequester,
                                        // 全部历史：左/下 → 最右侧历史卡片
                                        lastCardFocusRequester = historyLastRequester
                                    )
                                }
                                item {
                                    RecentWatchingRow(
                                        watchHistoryItems = recentWatchHistory,
                                        onItemClick = onPlayFromHistory,
                                        showMore = historyShowMore,
                                        onMoreClick = onNavigateToRecentWatching,
                                        firstCardFocusRequester = historyFirstFocusRequester,
                                        lastCardFocusRequester = historyLastRequester,
                                        // 卡片上移 / 末卡右移 → 全部历史
                                        allHistoryFocusRequester = historyAllFocusRequester,
                                        onFocusedColumnChanged = { focusedColumnIndex = it.coerceIn(0, 3) },
                                        // 下键落到当前选中发现栏（如动漫），不要几何落到电影
                                        downFocusRequester = selectedDiscoverFocusRequester,
                                        // 首卡左移 → 当前侧栏（首页）
                                        onMoveLeftToSidebar = { focusSelectedSidebar() }
                                    )
                                }
                                item { Spacer(modifier = Modifier.height(20.dp)) }
                            }

                            item {
                                HomeDiscoverHeader(
                                    selectedTab = discoverTab,
                                    onTabSelected = { macCmsHomeViewModel.selectDiscoverTab(it) },
                                    tabFocusRequesters = discoverTabFocusRequesters,
                                    recommendEmpty = recommendEmpty,
                                    // 上键：先滚到历史行再聚焦首卡（非 Lazy 行，附着稳定）
                                    onMoveUp = { focusHistorySection() },
                                    onMoveLeft = { focusSelectedSidebar() }
                                )
                            }
                            item { Spacer(modifier = Modifier.height(12.dp)) }

                            when {
                                !macCmsHomeState.isConfigured -> item {
                                    HomePanelEmpty(
                                        text = macCmsHomeState.error ?: "请先在设置中配置 MacCMS 服务器"
                                    )
                                }
                                else -> {
                                    // 始终用定高网格占位：空结果也不换成矮的 Empty，避免切分类整页塌陷跳动
                                    item {
                                        Box(modifier = Modifier.fillMaxWidth()) {
                                            HomeDiscoverGrid(
                                                items = discoverItems,
                                                onItemClick = { vod ->
                                                    macCmsHomeViewModel.cacheVodForDetail(vod)
                                                    onNavigateToDetail(MacCmsIds.encode(vod.vodId))
                                                },
                                                showSkeleton = showDiscoverSkeleton,
                                                onMoveUp = {
                                                    selectedDiscoverFocusRequester?.tryRequestFocus() == true
                                                },
                                                onMoveLeft = { focusSelectedSidebar() },
                                                firstCardFocusRequester = discoverFirstCardFocusRequester
                                            )
                                            if (!showDiscoverSkeleton && discoverItems.isEmpty()) {
                                                HomePanelEmpty(
                                                    text = macCmsHomeState.discoverError
                                                        ?: macCmsHomeState.error
                                                        ?: "暂无内容",
                                                    loading = macCmsHomeState.isDiscoverLoading
                                                )
                                            }
                                        }
                                    }
                                    item {
                                        HomeDiscoverPager(
                                            currentPage = macCmsHomeState.discoverPage,
                                            totalPages = macCmsHomeState.discoverPageCount.coerceAtLeast(1),
                                            totalCount = macCmsHomeState.discoverTotal,
                                            enabled = !macCmsHomeState.isDiscoverLoading,
                                            onPrev = {
                                                macCmsHomeViewModel.loadDiscoverPage(
                                                    macCmsHomeState.discoverPage - 1
                                                )
                                            },
                                            onNext = {
                                                macCmsHomeViewModel.loadDiscoverPage(
                                                    macCmsHomeState.discoverPage + 1
                                                )
                                            },
                                            onMoveLeft = { focusSelectedSidebar() }
                                        )
                                    }
                                }
                            }
                        }
                    } else if (sidebarItem.isContent) {
                        HomeCategoryPanel(
                            sidebarItem = sidebarItem,
                            items = macCmsHomeState.categoryPanelItems,
                            currentPage = macCmsHomeState.categoryPanelPage,
                            totalPages = macCmsHomeState.categoryPanelPageCount,
                            totalCount = macCmsHomeState.categoryPanelTotal,
                            isConfigured = macCmsHomeState.isConfigured,
                            error = macCmsHomeState.categoryPanelError ?: macCmsHomeState.error,
                            isLoading = macCmsHomeState.isCategoryPanelLoading ||
                                (macCmsHomeState.isLoading &&
                                    macCmsHomeState.categoryPanelItems.isEmpty()),
                            contentFocusRequester = contentFocusRequester,
                            onMoveLeftToSidebar = { focusSelectedSidebar() },
                            onPrevPage = {
                                macCmsHomeViewModel.loadCategoryPanelPage(
                                    macCmsHomeState.categoryPanelPage - 1
                                )
                            },
                            onNextPage = {
                                macCmsHomeViewModel.loadCategoryPanelPage(
                                    macCmsHomeState.categoryPanelPage + 1
                                )
                            },
                            onItemClick = { vod ->
                                macCmsHomeViewModel.cacheVodForDetail(vod)
                                onNavigateToDetail(MacCmsIds.encode(vod.vodId))
                            }
                        )
                    }
                    } // panel switch graphicsLayer
                }

                HomeCapsuleSidebar(
                    selectedItem = selectedSidebarItem,
                    expanded = railExpanded,
                    onExpandedChange = { railExpanded = it },
                    // 焦点只预览高亮，不切右侧整页（Marco：rail focus ≠ content commit）
                    onItemFocused = { item ->
                        focusedSidebarItem = item
                    },
                    onItemClick = { handleSidebarAction(it) },
                    onMoveToContent = {
                        // 右键进入内容：若焦点停在分类上则先提交再进入
                        val preview = focusedSidebarItem
                        if (preview != null && preview.isContent && preview != selectedSidebarItem) {
                            selectedSidebarItem = preview
                        }
                        focusPrimaryHomeContent()
                    },
                    itemFocusRequesters = sidebarFocusRequesters,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .zIndex(8f)
                )
            }
        }

        if (showVersionBadgeOverlay) {
            val ver = versionInfo!!
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(20f)
                    .fillMaxWidth()
                    .padding(top = 24.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                VersionUpdateBadge(
                    versionName = ver.versionName,
                    onClick = startVersionDownload,
                    onDismiss = { showTopVersionBadge = false },
                    focusRequester = versionUpdateBadgeFocusRequester,
                    headerFocusRequesters = headerFocusRequesters,
                    focusedHeaderColumnIndex = focusedColumnIndex,
                    modifier = Modifier
                )
            }
        }

        // 版本更新对话框
        if (showVersionUpdateDialog && versionInfo != null) {
            val currentVersionInfo = versionInfo
            if (currentVersionInfo != null) {
                com.lemon.yingshi.tv.ui.components.VersionUpdateDialog(
                    versionInfo = currentVersionInfo,
                    onUpdate = startVersionDownload,
                    onCancel = {
                        showVersionUpdateDialog = false
                    }
                )
            }
        }
        
        // 下载进度提示
        val isDownloading by versionUpdateViewModel.isDownloading.collectAsState()
        val downloadProgress by versionUpdateViewModel.downloadProgress.collectAsState()
        if (isDownloading) {
            com.lemon.yingshi.tv.ui.components.DownloadProgressToast(progress = downloadProgress)
        }

    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeHeader(
    isRefreshing: Boolean = false,
    notification: com.lemon.yingshi.tv.domain.model.Notification? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 48.dp, top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val drawable = context.getDrawable(R.mipmap.ic_launcher)
        drawable?.let {
            Image(
                bitmap = it.toBitmap().asImageBitmap(),
                contentDescription = "Logo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = "柠檬影视TV",
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary
        )

        if (isRefreshing) {
            Spacer(modifier = Modifier.width(16.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = PrimaryYellow,
                strokeWidth = 2.dp
            )
        }

        if (notification != null) {
            Spacer(modifier = Modifier.width(24.dp))
            com.lemon.yingshi.tv.ui.components.NotificationBar(
                notification = notification,
                modifier = Modifier.width(520.dp)
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MoreMediaCard(
    label: String,
    onClick: () -> Unit,
    width: androidx.compose.ui.unit.Dp = 160.dp,
    height: androidx.compose.ui.unit.Dp = 240.dp,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        modifier = modifier
            .width(width)
            .height(height)
            .mousePrimaryClick { onClick() },
        scale = CardDefaults.scale(
            scale = 1.0f,
            focusedScale = 1.04f,
            pressedScale = 0.97f
        ),
        colors = CardDefaults.colors(
            containerColor = SurfaceDark,
            focusedContainerColor = PrimaryYellow,
            pressedContainerColor = PrimaryYellow.copy(alpha = 0.8f)
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(width = 2.dp, color = Color.White.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(8.dp)
            )
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceDark),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.VideoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = PrimaryYellow
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SectionTitle(
    title: String,
    accentColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 16.dp),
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
private fun HomeHistorySectionHeader(
    onViewAll: () -> Unit,
    allHistoryFocusRequester: FocusRequester,
    lastCardFocusRequester: FocusRequester
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 20.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(PrimaryYellow)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "历史记录",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
        var allHistoryFocused by remember { mutableStateOf(false) }
        Card(
            onClick = onViewAll,
            modifier = Modifier
                .focusRequester(allHistoryFocusRequester)
                .onFocusChanged { allHistoryFocused = it.isFocused }
                // 全部历史：左/下 → 最右历史卡；上键原地（上面没有了）
                .safeFocusMove(
                    left = lastCardFocusRequester,
                    down = lastCardFocusRequester,
                    onUp = { true }
                ),
            scale = CardDefaults.scale(
                scale = 1f,
                focusedScale = 1f,
                pressedScale = 0.98f
            ),
            shape = CardDefaults.shape(shape = RoundedCornerShape(50)),
            colors = CardDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = PrimaryYellow,
                pressedContainerColor = PrimaryYellow.copy(alpha = 0.85f)
            ),
            border = CardDefaults.border(
                border = Border(
                    border = BorderStroke(0.dp, Color.Transparent),
                    shape = RoundedCornerShape(50)
                ),
                focusedBorder = Border(
                    border = BorderStroke(0.dp, Color.Transparent),
                    shape = RoundedCornerShape(50)
                )
            )
        ) {
            Text(
                text = "全部历史 >",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (allHistoryFocused) Color.Black else TextPrimary
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecentWatchingRow(
    watchHistoryItems: List<com.lemon.yingshi.tv.domain.service.WatchHistoryItem>,
    onItemClick: (com.lemon.yingshi.tv.domain.service.WatchHistoryItem) -> Unit,
    showMore: Boolean = false,
    onMoreClick: () -> Unit = {},
    firstCardFocusRequester: FocusRequester,
    lastCardFocusRequester: FocusRequester,
    allHistoryFocusRequester: FocusRequester,
    onFocusedColumnChanged: (Int) -> Unit,
    downFocusRequester: FocusRequester? = null,
    onMoveLeftToSidebar: (() -> Boolean)? = null
) {
    val displayCount = watchHistoryItems.size.coerceAtMost(HOME_SECTION_MAX_ITEMS)
    val scrollState = rememberScrollState()
    // 最右侧可聚焦项：有「更多」则是更多，否则是最后一张历史卡
    val lastHistoryIndex = (displayCount - 1).coerceAtLeast(0)

    // 不用 TvLazyRow：条目少，常驻组合可保证 FocusRequester 附着
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(start = 16.dp, end = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        for (index in 0 until displayCount) {
            val historyItem = watchHistoryItems[index]
            val isFirst = index == 0
            val isLastHistory = index == lastHistoryIndex && !showMore
            HistoryInfoCard(
                historyItem = historyItem,
                onClick = { onItemClick(historyItem) },
                modifier = Modifier
                    .then(
                        when {
                            // 单卡时 first==last，外层已传入同一 FocusRequester
                            isFirst -> Modifier.focusRequester(firstCardFocusRequester)
                            isLastHistory -> Modifier.focusRequester(lastCardFocusRequester)
                            else -> Modifier
                        }
                    )
                    .onFocusChanged { if (it.isFocused) onFocusedColumnChanged(index.coerceAtMost(2)) }
                    .safeFocusMove(
                        // 任一历史卡上移 → 全部历史
                        up = allHistoryFocusRequester,
                        down = downFocusRequester,
                        // 首卡左移 → 当前侧栏；中间卡左右交给系统
                        onLeft = if (isFirst) onMoveLeftToSidebar else null,
                        // 最后一张历史卡右移 → 全部历史
                        right = if (isLastHistory) allHistoryFocusRequester else null
                    )
            )
        }
        if (showMore) {
            MoreMediaCard(
                label = "更多",
                onClick = onMoreClick,
                width = 200.dp,
                height = 96.dp,
                modifier = Modifier
                    .focusRequester(lastCardFocusRequester)
                    .safeFocusMove(
                        up = allHistoryFocusRequester,
                        down = downFocusRequester,
                        right = allHistoryFocusRequester
                    )
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HistoryInfoCard(
    historyItem: com.lemon.yingshi.tv.domain.service.WatchHistoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val episodeLabel = historyItem.episodeTitle
        ?.takeIf { it.isNotBlank() }
        ?: historyItem.episodeNumber?.let { "第${it}集" }
        ?: ""
    val progressPercent = when {
        historyItem.duration > 0 ->
            (historyItem.progress.toFloat() / historyItem.duration).coerceIn(0f, 1f)
        historyItem.progressPercent > 0 ->
            (historyItem.progressPercent / 100f).coerceIn(0f, 1f)
        else -> 0f
    }
    val progressText = when {
        historyItem.duration > 0 -> "已看 ${formatDuration(historyItem.progress)}"
        progressPercent > 0 -> "已看 ${(progressPercent * 100).toInt()}%"
        else -> "继续观看"
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .width(220.dp)
            .height(96.dp)
            .mousePrimaryClick { onClick() }
            .onFocusChanged { isFocused = it.isFocused },
        scale = CardDefaults.scale(
            scale = 1.0f,
            focusedScale = 1.04f,
            pressedScale = 0.97f
        ),
        colors = CardDefaults.colors(
            containerColor = SurfaceDark,
            focusedContainerColor = PrimaryYellow.copy(alpha = 0.16f),
            pressedContainerColor = PrimaryYellow.copy(alpha = 0.16f)
        ),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(width = 2.dp, color = Color.White.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(12.dp)
            )
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(52.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                val imageUrl = historyItem.coverImageModel()
                if (imageUrl != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                            .data(imageUrl)
                            .size(120, 180)
                            .crossfade(false)
                            .build(),
                        contentDescription = historyItem.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = TextMuted
                    )
                }
                MediaCardFocusPlayIcon(isFocused = isFocused, iconSize = 28.dp)
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = historyItem.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (episodeLabel.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = episodeLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(Color.White.copy(alpha = 0.18f))
                ) {
                    if (progressPercent > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressPercent)
                                .height(3.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(if (isFocused) PrimaryYellow else Color.White.copy(alpha = 0.85f))
                        )
                    }
                }
            }
        }
    }
}

// 格式化时长（毫秒转 MM:SS 或 HH:MM:SS）
private fun formatDuration(milliseconds: Long): String {
    val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(milliseconds)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%d:%02d", minutes, seconds)
    }
}

