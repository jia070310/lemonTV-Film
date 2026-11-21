package com.lemon.yingshi.tv.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.TextMuted
import com.lemon.yingshi.tv.ui.theme.TextPrimary
import com.lemon.yingshi.tv.ui.theme.TextSecondary

private const val RECOMMEND_EMPTY_HINT =
    "服务器暂无推荐信息，请在后台设置你喜欢的影片为推荐等级8，前台就会显示"

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeDiscoverHeader(
    selectedTab: HomeDiscoverTab,
    onTabSelected: (HomeDiscoverTab) -> Unit,
    tabFocusRequesters: List<FocusRequester>,
    /** 最新推荐无数据：置灰并排在发现栏末尾 */
    recommendEmpty: Boolean = false,
    /** 上键回调须自行安全 requestFocus，禁止直接绑 Lazy 内未附着的 FocusRequester */
    onMoveUp: (() -> Boolean)? = null,
    /** 首个 Tab 左键：回到当前侧栏选中项（如首页），禁止几何乱跳 */
    onMoveLeft: (() -> Boolean)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tabs = remember(recommendEmpty) { HomeDiscoverTab.displayOrdered(recommendEmpty) }
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    var focusedIndex by remember { mutableIntStateOf(-1) }
    val scrollState = rememberScrollState()

    fun showRecommendEmptyHint() {
        android.widget.Toast.makeText(
            context,
            RECOMMEND_EMPTY_HINT,
            android.widget.Toast.LENGTH_LONG
        ).show()
    }

    // 焦点只高亮 Tab；确认/点击才切换内容，避免左右扫 Tab 时连发网络与网格重建

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(22.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0xFF22c55e))
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "发现",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(start = 12.dp, end = 20.dp, top = 2.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val disabled = tab == HomeDiscoverTab.RECOMMEND && recommendEmpty
                DiscoverCapsuleTab(
                    label = tab.label,
                    selected = index == selectedIndex && !disabled,
                    focused = focusedIndex == index,
                    enabled = !disabled,
                    onClick = {
                        if (disabled) {
                            showRecommendEmptyHint()
                        } else {
                            onTabSelected(tab)
                        }
                    },
                    onFocusedChange = { focused ->
                        focusedIndex = if (focused) {
                            if (disabled) showRecommendEmptyHint()
                            index
                        } else if (focusedIndex == index) {
                            -1
                        } else {
                            focusedIndex
                        }
                    },
                    modifier = Modifier
                        .then(
                            tabFocusRequesters.getOrNull(index)
                                ?.let { Modifier.focusRequester(it) }
                                ?: Modifier
                        )
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) {
                                return@onPreviewKeyEvent false
                            }
                            when (event.key) {
                                Key.DirectionUp -> onMoveUp?.invoke() ?: false
                                Key.DirectionLeft ->
                                    if (index == 0) onMoveLeft?.invoke() ?: false else false
                                Key.DirectionRight -> index == tabs.lastIndex
                                else -> false
                            }
                        }
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun DiscoverCapsuleTab(
    label: String,
    selected: Boolean,
    focused: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onFocusedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val container = when {
        !enabled && focused -> Color.White.copy(alpha = 0.10f)
        !enabled -> Color.White.copy(alpha = 0.04f)
        focused -> PrimaryYellow
        // 选中未聚焦：无黄底，只留黄字
        else -> Color.Transparent
    }
    val labelColor = when {
        !enabled -> Color.White.copy(alpha = 0.38f)
        focused -> Color.Black
        selected -> PrimaryYellow
        else -> TextSecondary
    }
    Card(
        onClick = onClick,
        modifier = modifier.onFocusChanged { onFocusedChange(it.isFocused) },
        scale = CardDefaults.scale(
            scale = 1f,
            focusedScale = 1f,
            pressedScale = if (enabled) 0.98f else 1f
        ),
        shape = CardDefaults.shape(shape = DiscoverCapsuleShape),
        colors = CardDefaults.colors(
            containerColor = container,
            focusedContainerColor = if (enabled) PrimaryYellow else Color.White.copy(alpha = 0.10f),
            pressedContainerColor = if (enabled) PrimaryYellow.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.08f)
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(0.dp, Color.Transparent),
                shape = DiscoverCapsuleShape
            ),
            focusedBorder = Border(
                border = BorderStroke(0.dp, Color.Transparent),
                shape = DiscoverCapsuleShape
            )
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = labelColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { alpha = if (selected && enabled) 1f else 0f },
                tint = labelColor
            )
        }
    }
}

@Composable
fun HomeDiscoverGrid(
    items: List<MacCmsVodItem>,
    onItemClick: (MacCmsVodItem) -> Unit,
    showSkeleton: Boolean,
    columns: Int = HOME_ROW_VISIBLE_CARDS,
    /** 固定预留行数，避免切分类时行数变化导致整页跳动 */
    reservedRows: Int = HOME_DISCOVER_ROWS,
    onMoveUp: (() -> Boolean)? = null,
    /** 每行首列左键：回到当前侧栏选中项 */
    onMoveLeft: (() -> Boolean)? = null,
    /** 翻页后可聚焦到本页第一张卡 */
    firstCardFocusRequester: FocusRequester? = null,
    contentStartPadding: androidx.compose.ui.unit.Dp = 16.dp,
    contentEndPadding: androidx.compose.ui.unit.Dp = 20.dp
) {
    val rowGap = 20.dp
    val hGap = 12.dp
    val titleBlock = 22.dp

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val innerWidth = maxWidth - contentStartPadding - contentEndPadding
        val cardWidth = (innerWidth - hGap * (columns - 1)) / columns
        val cardHeight = cardWidth * 3f / 2f
        val rowHeight = cardHeight + titleBlock
        val minGridHeight = rowHeight * reservedRows + rowGap * (reservedRows - 1)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minGridHeight),
            verticalArrangement = Arrangement.spacedBy(rowGap)
        ) {
            if (showSkeleton) {
                repeat(reservedRows) {
                    MacCmsSkeletonRow(
                        cardCount = columns,
                        contentStartPadding = contentStartPadding,
                        contentEndPadding = contentEndPadding
                    )
                }
            } else {
                val rows = remember(items, columns) { items.chunked(columns) }
                rows.forEachIndexed { rowIndex, chunk ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = contentStartPadding, end = contentEndPadding),
                        horizontalArrangement = Arrangement.spacedBy(hGap)
                    ) {
                        chunk.forEachIndexed { colIndex, vod ->
                            val isFirstCol = colIndex == 0
                            val isLastCol = colIndex == chunk.lastIndex
                            val isFirstCard = rowIndex == 0 && colIndex == 0
                            Box(modifier = Modifier.weight(1f)) {
                                MacCmsVodCard(
                                    vod = vod,
                                    onClick = { onItemClick(vod) },
                                    fillWidth = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isFirstCard && firstCardFocusRequester != null) {
                                                Modifier.focusRequester(firstCardFocusRequester)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) {
                                                return@onPreviewKeyEvent false
                                            }
                                            when (event.key) {
                                                // 顶行上键：有回调则走回调，否则原地（禁止系统焦点跳到侧栏首页）
                                                Key.DirectionUp ->
                                                    if (rowIndex == 0) {
                                                        onMoveUp?.invoke() ?: true
                                                    } else {
                                                        false
                                                    }
                                                Key.DirectionLeft ->
                                                    if (isFirstCol && onMoveLeft != null) {
                                                        onMoveLeft()
                                                    } else {
                                                        false
                                                    }
                                                // 行末右移：原地；下键交给下方翻页条
                                                Key.DirectionRight -> isLastCol
                                                else -> false
                                            }
                                        }
                                )
                            }
                        }
                        repeat((columns - chunk.size).coerceAtLeast(0)) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                // 不足预留行时用等高占位撑住，避免切页/切分类高度塌陷
                val filledRows = rows.size
                repeat((reservedRows - filledRows).coerceAtLeast(0)) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowHeight)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeDiscoverPager(
    currentPage: Int,
    totalPages: Int,
    totalCount: Int,
    enabled: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onMoveLeft: (() -> Boolean)? = null,
    modifier: Modifier = Modifier
) {
    val pages = totalPages.coerceAtLeast(1)
    // 始终占位，避免空结果时翻页条消失导致高度跳动
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        DiscoverPageButton(
            label = "上一页",
            enabled = enabled && currentPage > 1 && totalCount > 0,
            onClick = onPrev,
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> onMoveLeft?.invoke() ?: false
                    // 翻页条已是内容最底：下键原地
                    Key.DirectionDown -> true
                    else -> false
                }
            }
        )
        Text(
            text = when {
                totalCount > 0 -> "第 $currentPage/$pages 页 · 共 $totalCount 部"
                else -> "暂无分页"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = TextMuted,
            modifier = Modifier.widthIn(min = 160.dp)
        )
        DiscoverPageButton(
            label = "下一页",
            enabled = enabled && currentPage < pages && totalCount > 0,
            onClick = onNext,
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionRight, Key.DirectionDown -> true
                    else -> false
                }
            }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun DiscoverPageButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    // 与发现 Tab / 侧栏一致：聚焦黄底黑字，无半透明橄榄底
    val container = when {
        !enabled -> Color.Transparent
        focused -> PrimaryYellow
        else -> Color.Transparent
    }
    val labelColor = when {
        !enabled -> TextMuted
        focused -> Color.Black
        else -> TextPrimary
    }
    Card(
        onClick = { if (enabled) onClick() },
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        scale = CardDefaults.scale(
            scale = 1f,
            focusedScale = 1f,
            pressedScale = 0.98f
        ),
        shape = CardDefaults.shape(shape = DiscoverCapsuleShape),
        colors = CardDefaults.colors(
            containerColor = container,
            focusedContainerColor = if (enabled) PrimaryYellow else Color.Transparent,
            pressedContainerColor = if (enabled) PrimaryYellow.copy(alpha = 0.85f) else Color.Transparent
        ),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(0.dp, Color.Transparent),
                shape = DiscoverCapsuleShape
            ),
            focusedBorder = Border(
                border = BorderStroke(0.dp, Color.Transparent),
                shape = DiscoverCapsuleShape
            )
        )
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = labelColor
        )
    }
}
