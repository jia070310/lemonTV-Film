package com.lemon.yingshi.tv.ui.screens.home

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.PivotOffsets
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.items
import androidx.tv.foundation.lazy.list.rememberTvLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.lemon.yingshi.tv.ui.theme.MotionTokens
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.SurfaceDark
import com.lemon.yingshi.tv.ui.theme.TextMuted
import kotlin.math.roundToInt

private val RailShape = RoundedCornerShape(24.dp)
private val CategoryItemSpacing = 6.dp
private val DestinationItemSpacing = 4.dp
private val RailItemHeight = 38.dp

/**
 * 侧栏导航（对齐 Marco 交互）：
 * - 焦点只移动单层滑动高亮，不切换右侧内容
 * - 确认/点击才提交；右键进入内容由上层决定是否提交
 * - 条目本身不换底色，避免每项 cross-fade
 */
@Composable
fun HomeCapsuleSidebar(
    selectedItem: HomeSidebarItem,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onItemFocused: (HomeSidebarItem) -> Unit,
    onItemClick: (HomeSidebarItem) -> Unit,
    onMoveToContent: () -> Boolean,
    itemFocusRequesters: List<FocusRequester>,
    modifier: Modifier = Modifier
) {
    val railItems = HomeSidebarItem.ordered
    val categoryItems = HomeSidebarItem.categoryItems
    val destinationItems = HomeSidebarItem.destinationItems
    val categoryListState = rememberTvLazyListState()
    val density = LocalDensity.current

    val railWidth by animateDpAsState(
        targetValue = if (expanded) {
            HOME_SIDEBAR_EXPANDED_WIDTH_DP.dp
        } else {
            HOME_SIDEBAR_COLLAPSED_WIDTH_DP.dp
        },
        animationSpec = MotionTokens.railWidth(),
        label = "railWidth"
    )
    val shadeExtra by animateDpAsState(
        targetValue = if (expanded) 72.dp else 36.dp,
        animationSpec = MotionTokens.railWidth(),
        label = "shadeExtra"
    )
    val shadeWidth = railWidth + shadeExtra + 8.dp

    var focusedItem by remember { mutableStateOf<HomeSidebarItem?>(null) }
    // 仅聚焦时显示滑动高亮底；选中未聚焦只留黄图标/黄字
    val highlightItem = focusedItem
    val itemBounds = remember { mutableStateMapOf<HomeSidebarItem, Rect>() }
    var railContentCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val railScope = rememberCoroutineScope()
    var clearFocusJob by remember { mutableStateOf<Job?>(null) }

    val target = highlightItem?.let { itemBounds[it] }
    val hasTarget = focusedItem != null && target != null && (target?.width ?: 0f) > 0f
    val animLeft by animateFloatAsState(
        targetValue = target?.left ?: 0f,
        animationSpec = MotionTokens.capsuleSpring(),
        label = "railLensLeft"
    )
    val animTop by animateFloatAsState(
        targetValue = target?.top ?: 0f,
        animationSpec = MotionTokens.capsuleSpring(),
        label = "railLensTop"
    )
    val animWidth by animateFloatAsState(
        targetValue = target?.width ?: 0f,
        animationSpec = MotionTokens.capsuleSlide(),
        label = "railLensWidth"
    )
    val animHeight by animateFloatAsState(
        targetValue = target?.height ?: 0f,
        animationSpec = MotionTokens.capsuleSlide(),
        label = "railLensHeight"
    )

    fun requesterOf(item: HomeSidebarItem): Modifier {
        val index = railItems.indexOf(item)
        return itemFocusRequesters.getOrNull(index)?.let { Modifier.focusRequester(it) } ?: Modifier
    }

    fun tryFocusItem(item: HomeSidebarItem): Boolean {
        val index = railItems.indexOf(item)
        val fr = itemFocusRequesters.getOrNull(index) ?: return false
        return runCatching {
            fr.requestFocus()
            true
        }.getOrElse { false }
    }

    fun updateItemBounds(item: HomeSidebarItem, coords: LayoutCoordinates) {
        val parent = railContentCoords ?: return
        if (!coords.isAttached || !parent.isAttached) return
        val pos = parent.localPositionOf(coords, Offset.Zero)
        val next = Rect(
            left = pos.x,
            top = pos.y,
            right = pos.x + coords.size.width,
            bottom = pos.y + coords.size.height
        )
        val prev = itemBounds[item]
        if (prev == null ||
            kotlin.math.abs(prev.left - next.left) > 0.5f ||
            kotlin.math.abs(prev.top - next.top) > 0.5f ||
            kotlin.math.abs(prev.width - next.width) > 0.5f ||
            kotlin.math.abs(prev.height - next.height) > 0.5f
        ) {
            itemBounds[item] = next
        }
    }

    fun moveUpInRail(item: HomeSidebarItem): Boolean {
        return when {
            item == HomeSidebarItem.HOME -> true
            item.isCategory -> {
                val i = categoryItems.indexOf(item)
                when {
                    i < 0 -> false
                    i == 0 -> tryFocusItem(HomeSidebarItem.HOME)
                    else -> tryFocusItem(categoryItems[i - 1])
                }
            }
            item.isDestination -> {
                val i = destinationItems.indexOf(item)
                when {
                    i < 0 -> false
                    i == 0 -> categoryItems.lastOrNull()?.let { tryFocusItem(it) } ?: true
                    else -> tryFocusItem(destinationItems[i - 1])
                }
            }
            else -> false
        }
    }

    fun moveDownInRail(item: HomeSidebarItem): Boolean {
        return when {
            item == HomeSidebarItem.HOME ->
                categoryItems.firstOrNull()?.let { tryFocusItem(it) } ?: true
            item.isCategory -> {
                val i = categoryItems.indexOf(item)
                when {
                    i < 0 -> false
                    i >= categoryItems.lastIndex ->
                        destinationItems.firstOrNull()?.let { tryFocusItem(it) } ?: true
                    else -> tryFocusItem(categoryItems[i + 1])
                }
            }
            item.isDestination -> {
                val i = destinationItems.indexOf(item)
                when {
                    i < 0 -> false
                    i >= destinationItems.lastIndex -> true
                    else -> tryFocusItem(destinationItems[i + 1])
                }
            }
            else -> false
        }
    }

    fun bindItem(item: HomeSidebarItem): @Composable () -> Unit = {
        HomeRailItem(
            item = item,
            expanded = expanded,
            isSelected = selectedItem == item,
            isFocused = focusedItem == item,
            onFocused = {
                clearFocusJob?.cancel()
                focusedItem = item
                onExpandedChange(true)
                onItemFocused(item)
            },
            onFocusCleared = {
                // 内容区重组时焦点会短暂离开，勿立刻清高亮（由侧栏整体失焦防抖处理）
            },
            onClick = { onItemClick(item) },
            onMoveRight = {
                val moved = onMoveToContent()
                if (moved) onExpandedChange(false)
                moved
            },
            onMoveUp = { moveUpInRail(item) },
            onMoveDown = { moveDownInRail(item) },
            onRailFocusLostTowardContent = { onExpandedChange(false) },
            onPositioned = { updateItemBounds(item, it) },
            modifier = Modifier
                .fillMaxWidth()
                .then(requesterOf(item))
        )
    }

    Box(
        modifier = modifier
            .width(shadeWidth)
            .fillMaxHeight()
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(shadeWidth)
                .background(
                    brush = Brush.horizontalGradient(
                        colors = if (expanded) {
                            listOf(
                                Color(0xFA141B24),
                                Color(0xF51B242F),
                                Color(0xE019222E),
                                Color(0x0019222E)
                            )
                        } else {
                            listOf(
                                Color(0xEE10151D),
                                Color(0xA6121720),
                                Color(0x00121720)
                            )
                        }
                    )
                )
        )

        Box(
            modifier = Modifier
                .padding(start = 8.dp, top = 12.dp, bottom = 12.dp)
                .width(railWidth)
                .fillMaxHeight()
                .align(Alignment.CenterStart)
                .clip(RailShape)
                .background(SurfaceDark.copy(alpha = 0.92f))
                .padding(horizontal = 6.dp, vertical = 10.dp)
                .onFocusChanged { state ->
                    if (state.hasFocus) {
                        clearFocusJob?.cancel()
                        onExpandedChange(true)
                    } else {
                        // 防抖：确认切面板时焦点会抖一下，延迟收起避免高亮闪没
                        clearFocusJob?.cancel()
                        clearFocusJob = railScope.launch {
                            delay(160)
                            focusedItem = null
                            onExpandedChange(false)
                        }
                    }
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .onGloballyPositioned { railContentCoords = it }
            ) {
                if (hasTarget && animWidth > 1f) {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(animLeft.roundToInt(), animTop.roundToInt())
                            }
                            .width(with(density) { animWidth.toDp() })
                            .height(with(density) { animHeight.toDp() })
                            .clip(RailItemShape)
                            .background(PrimaryYellow)
                    )
                }

                Column(modifier = Modifier.fillMaxHeight()) {
                    bindItem(HomeSidebarItem.HOME)()
                    RailDivider(modifier = Modifier.padding(top = 8.dp, bottom = 6.dp))

                    TvLazyColumn(
                        state = categoryListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(CategoryItemSpacing),
                        pivotOffsets = PivotOffsets(parentFraction = 0.4f)
                    ) {
                        items(
                            count = categoryItems.size,
                            key = { categoryItems[it].key }
                        ) { index ->
                            bindItem(categoryItems[index])()
                        }
                    }

                    RailDivider(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(DestinationItemSpacing)
                    ) {
                        destinationItems.forEach { item ->
                            bindItem(item)()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RailDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.14f))
    )
}

@Composable
private fun HomeRailItem(
    item: HomeSidebarItem,
    expanded: Boolean,
    isSelected: Boolean,
    isFocused: Boolean,
    onFocused: () -> Unit,
    onFocusCleared: () -> Unit,
    onClick: () -> Unit,
    onMoveRight: () -> Boolean,
    onMoveUp: () -> Boolean = { false },
    onMoveDown: () -> Boolean = { false },
    onRailFocusLostTowardContent: () -> Unit,
    onPositioned: (LayoutCoordinates) -> Unit,
    modifier: Modifier = Modifier
) {
    val iconTint = when {
        isFocused -> Color.Black
        isSelected -> PrimaryYellow
        else -> TextMuted
    }
    val labelColor = when {
        isFocused -> Color.Black
        isSelected -> PrimaryYellow
        else -> TextMuted
    }

    Row(
        modifier = modifier
            .height(RailItemHeight)
            .clip(RailItemShape)
            .onGloballyPositioned(onPositioned)
            .semantics {
                role = Role.Button
                selected = isSelected
            }
            .onFocusChanged {
                if (it.isFocused) onFocused() else onFocusCleared()
            }
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onFocused()
                onClick()
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> true
                    Key.Enter, Key.DirectionCenter -> {
                        onFocused()
                        onClick()
                        true
                    }
                    Key.DirectionRight -> {
                        val moved = onMoveRight()
                        if (moved) {
                            onRailFocusLostTowardContent()
                            true
                        } else {
                            false
                        }
                    }
                    Key.DirectionUp -> onMoveUp()
                    Key.DirectionDown -> onMoveDown()
                    else -> false
                }
            }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = iconFor(item),
            contentDescription = item.label,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
        if (expanded) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Medium
                ),
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun iconFor(item: HomeSidebarItem): ImageVector = when (item) {
    HomeSidebarItem.HOME -> Icons.Default.Home
    HomeSidebarItem.MOVIE -> Icons.Default.Movie
    HomeSidebarItem.TV -> Icons.Default.LiveTv
    HomeSidebarItem.VARIETY -> Icons.Default.TheaterComedy
    HomeSidebarItem.ANIME -> Icons.Default.Animation
    HomeSidebarItem.DOCUMENTARY -> Icons.Default.Description
    HomeSidebarItem.SEARCH -> Icons.Default.Search
    HomeSidebarItem.FAVORITES -> Icons.Default.Favorite
    HomeSidebarItem.FILTER -> Icons.Default.FilterList
    HomeSidebarItem.SETTINGS -> Icons.Default.Settings
}
