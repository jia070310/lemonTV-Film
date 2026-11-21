package com.lemon.yingshi.tv.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.foundation.PivotOffsets
import androidx.tv.foundation.lazy.list.TvLazyRow
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.lemon.yingshi.tv.data.remote.model.MacCmsVodItem
import com.lemon.yingshi.tv.domain.model.mapMacCmsTypeName
import com.lemon.yingshi.tv.ui.components.VodPosterImage
import com.lemon.yingshi.tv.ui.theme.BackgroundDark
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.SurfaceDark
import com.lemon.yingshi.tv.ui.theme.TextPrimary

fun accentColorForCategory(typeName: String): Color {
    return when (mapMacCmsTypeName(typeName)) {
        com.lemon.yingshi.tv.domain.model.MediaType.TV_SHOW -> Color(0xFF10b981)
        com.lemon.yingshi.tv.domain.model.MediaType.ANIME -> Color(0xFFf59e0b)
        com.lemon.yingshi.tv.domain.model.MediaType.MOVIE -> PrimaryYellow
        com.lemon.yingshi.tv.domain.model.MediaType.VARIETY -> Color(0xFFec4899)
        com.lemon.yingshi.tv.domain.model.MediaType.CONCERT -> Color(0xFFa855f7)
        com.lemon.yingshi.tv.domain.model.MediaType.DOCUMENTARY -> Color(0xFF3b82f6)
        else -> Color(0xFF6b7280)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MacCmsVodRow(
    items: List<MacCmsVodItem>,
    onItemClick: (MacCmsVodItem) -> Unit,
    showMore: Boolean,
    moreLabel: String,
    onMoreClick: () -> Unit,
    currentRowFocusRequesters: List<FocusRequester>?,
    headerFocusRequesters: List<FocusRequester>,
    isFirstContentRow: Boolean,
    onFocusedColumnChanged: (Int) -> Unit,
    showTopVersionBadge: Boolean,
    topVersionBadgeFocusRequester: FocusRequester?,
    upRowFocusRequesters: List<FocusRequester>? = null,
    downRowFocusRequesters: List<FocusRequester>? = null,
    showSkeleton: Boolean = false,
    skeletonCount: Int = HOME_SKELETON_CARD_COUNT,
    contentStartPadding: androidx.compose.ui.unit.Dp = 24.dp,
    contentEndPadding: androidx.compose.ui.unit.Dp = 48.dp
) {
    if (showSkeleton) {
        MacCmsSkeletonRow(
            cardCount = skeletonCount,
            contentStartPadding = contentStartPadding,
            contentEndPadding = contentEndPadding
        )
        return
    }

    val displayCount = items.size.coerceAtMost(HOME_MACCMS_MAX_ITEMS)
    val totalItems = displayCount + if (showMore) 1 else 0

    TvLazyRow(
        contentPadding = PaddingValues(start = contentStartPadding, end = contentEndPadding),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        pivotOffsets = PivotOffsets(parentFraction = 0.2f)
    ) {
        items(count = totalItems, key = { index ->
            if (index < displayCount) "cms_${items[index].vodId}" else "more_$moreLabel"
        }) { index ->
            if (index < displayCount) {
                val vod = items[index]
                MacCmsVodCard(
                    vod = vod,
                    onClick = { onItemClick(vod) },
                    modifier = Modifier
                        .then(
                            currentRowFocusRequesters?.getOrNull(index)?.let {
                                Modifier.focusRequester(it)
                            } ?: Modifier
                        )
                        .onFocusChanged { if (it.isFocused) onFocusedColumnChanged(index.coerceAtMost(2)) }
                        .focusProperties {
                            if (isFirstContentRow) {
                                up = if (showTopVersionBadge && topVersionBadgeFocusRequester != null) {
                                    topVersionBadgeFocusRequester
                                } else {
                                    headerFocusRequesters[index.coerceAtMost(headerFocusRequesters.lastIndex)]
                                }
                            } else {
                                upRowFocusRequesters?.getOrNull(index)?.let { up = it }
                            }
                            downRowFocusRequesters?.getOrNull(index)?.let { down = it }
                        }
                )
            } else {
                MoreMediaCard(
                    label = moreLabel,
                    onClick = onMoreClick,
                    modifier = Modifier
                        .then(
                            currentRowFocusRequesters?.getOrNull(index)?.let {
                                Modifier.focusRequester(it)
                            } ?: Modifier
                        )
                        .onFocusChanged { if (it.isFocused) onFocusedColumnChanged(index.coerceAtMost(2)) }
                        .focusProperties {
                            if (isFirstContentRow) {
                                up = if (showTopVersionBadge && topVersionBadgeFocusRequester != null) {
                                    topVersionBadgeFocusRequester
                                } else {
                                    headerFocusRequesters[index.coerceAtMost(headerFocusRequesters.lastIndex)]
                                }
                            } else {
                                upRowFocusRequesters?.getOrNull(index)?.let { up = it }
                            }
                            downRowFocusRequesters?.getOrNull(index)?.let { down = it }
                        }
                )
            }
        }
    }
}

@Composable
fun MacCmsSkeletonRow(
    cardCount: Int = HOME_SKELETON_CARD_COUNT,
    contentStartPadding: androidx.compose.ui.unit.Dp = 24.dp,
    contentEndPadding: androidx.compose.ui.unit.Dp = 24.dp
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = contentStartPadding, end = contentEndPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(cardCount) {
            MacCmsSkeletonCard(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun MacCmsSkeletonCard(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(SurfaceDark)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.75f)
                .height(12.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(SurfaceDark.copy(alpha = 0.85f))
        )
    }
}

@Composable
fun RecommendedSkeletonSection() {
    MacCmsSkeletonRow(cardCount = HOME_ROW_VISIBLE_CARDS)
}

/**
 * 首页固定一排 N 卡：均分宽度、全部露出，不横滑。
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun HomeFitVodRow(
    items: List<MacCmsVodItem>,
    onItemClick: (MacCmsVodItem) -> Unit,
    visibleCount: Int = HOME_ROW_VISIBLE_CARDS,
    currentRowFocusRequesters: List<FocusRequester>?,
    headerFocusRequesters: List<FocusRequester>,
    isFirstContentRow: Boolean,
    onFocusedColumnChanged: (Int) -> Unit,
    showTopVersionBadge: Boolean,
    topVersionBadgeFocusRequester: FocusRequester?,
    upRowFocusRequesters: List<FocusRequester>? = null,
    downRowFocusRequesters: List<FocusRequester>? = null,
    showSkeleton: Boolean = false,
    contentStartPadding: androidx.compose.ui.unit.Dp = 16.dp,
    contentEndPadding: androidx.compose.ui.unit.Dp = 20.dp
) {
    if (showSkeleton) {
        MacCmsSkeletonRow(
            cardCount = visibleCount,
            contentStartPadding = contentStartPadding,
            contentEndPadding = contentEndPadding
        )
        return
    }

    val displayItems = items.take(visibleCount)
    if (displayItems.isEmpty()) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = contentStartPadding, end = contentEndPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        displayItems.forEachIndexed { index, vod ->
            Box(modifier = Modifier.weight(1f)) {
                MacCmsVodCard(
                    vod = vod,
                    onClick = { onItemClick(vod) },
                    fillWidth = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            currentRowFocusRequesters?.getOrNull(index)?.let {
                                Modifier.focusRequester(it)
                            } ?: Modifier
                        )
                        .onFocusChanged {
                            if (it.isFocused) onFocusedColumnChanged(index.coerceAtMost(2))
                        }
                        .focusProperties {
                            if (isFirstContentRow) {
                                up = if (
                                    showTopVersionBadge &&
                                    topVersionBadgeFocusRequester != null
                                ) {
                                    topVersionBadgeFocusRequester
                                } else {
                                    headerFocusRequesters[
                                        index.coerceAtMost(headerFocusRequesters.lastIndex)
                                    ]
                                }
                            } else {
                                upRowFocusRequesters?.getOrNull(index)?.let { up = it }
                            }
                            downRowFocusRequesters?.getOrNull(index)?.let { down = it }
                        }
                )
            }
        }
        // 不足可见数时占位，保持卡片宽度稳定
        repeat((visibleCount - displayItems.size).coerceAtLeast(0)) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RecommendedVodSection(
    items: List<MacCmsVodItem>,
    onItemClick: (MacCmsVodItem) -> Unit,
    onMoreClick: () -> Unit,
    rowFocusRequesters: List<List<FocusRequester>>,
    firstRowIndex: Int,
    headerFocusRequesters: List<FocusRequester>,
    isFirstContentRow: Boolean,
    onFocusedColumnChanged: (Int) -> Unit,
    showTopVersionBadge: Boolean = false,
    topVersionBadgeFocusRequester: FocusRequester? = null
) {
    val displayItems = items.take(HOME_RECOMMENDED_HOME_ITEMS)
    val firstRowItems = displayItems.take(HOME_RECOMMENDED_COLUMNS)
    val secondRowItems = displayItems.drop(HOME_RECOMMENDED_COLUMNS)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        if (firstRowItems.isNotEmpty()) {
            MacCmsVodRow(
                items = firstRowItems,
                onItemClick = onItemClick,
                showMore = false,
                moreLabel = "更多",
                onMoreClick = {},
                currentRowFocusRequesters = rowFocusRequesters.getOrNull(firstRowIndex),
                headerFocusRequesters = headerFocusRequesters,
                isFirstContentRow = isFirstContentRow,
                onFocusedColumnChanged = onFocusedColumnChanged,
                showTopVersionBadge = showTopVersionBadge,
                topVersionBadgeFocusRequester = topVersionBadgeFocusRequester,
                downRowFocusRequesters = rowFocusRequesters.getOrNull(firstRowIndex + 1)
            )
        }
        MacCmsVodRow(
            items = secondRowItems,
            onItemClick = onItemClick,
            showMore = true,
            moreLabel = "更多",
            onMoreClick = onMoreClick,
            currentRowFocusRequesters = rowFocusRequesters.getOrNull(
                firstRowIndex + if (firstRowItems.isNotEmpty()) 1 else 0
            ),
            headerFocusRequesters = headerFocusRequesters,
            isFirstContentRow = isFirstContentRow && firstRowItems.isEmpty(),
            onFocusedColumnChanged = onFocusedColumnChanged,
            showTopVersionBadge = showTopVersionBadge,
            topVersionBadgeFocusRequester = topVersionBadgeFocusRequester,
            upRowFocusRequesters = rowFocusRequesters.getOrNull(firstRowIndex)
                .takeIf { firstRowItems.isNotEmpty() }
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun MacCmsVodCard(
    vod: MacCmsVodItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** true：宽度由外层 weight/fill 决定，高度按 2:3 海报比 */
    fillWidth: Boolean = false,
    cardWidth: androidx.compose.ui.unit.Dp = 160.dp,
    cardHeight: androidx.compose.ui.unit.Dp = 240.dp
) {
    var isFocused by remember { mutableStateOf(false) }

    val focusScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isFocused) com.lemon.yingshi.tv.ui.theme.MotionTokens.POSTER_FOCUS_SCALE else 1f,
        animationSpec = com.lemon.yingshi.tv.ui.theme.MotionTokens.focusSpring(),
        label = "posterFocusScale"
    )

    Column(
        modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(cardWidth))
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
    ) {
        val posterModifier = if (fillWidth) {
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
        } else {
            Modifier
                .width(cardWidth)
                .height(cardHeight)
        }
        Card(
            onClick = onClick,
            modifier = modifier
                .then(posterModifier)
                .onFocusChanged { isFocused = it.isFocused },
            scale = CardDefaults.scale(
                scale = 1f,
                focusedScale = 1f,
                pressedScale = 0.98f
            ),
            colors = CardDefaults.colors(
                containerColor = SurfaceDark,
                focusedContainerColor = SurfaceDark
            ),
            border = CardDefaults.border(
                focusedBorder = Border(
                    border = BorderStroke(2.dp, Color.White.copy(alpha = 0.72f)),
                    shape = RoundedCornerShape(8.dp)
                )
            )
        ) {
            MacCmsVodCardPoster(vod = vod, isFocused = isFocused)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = vod.vodName,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun MacCmsVodCardPoster(
    vod: MacCmsVodItem,
    isFocused: Boolean
) {
    VodPosterImage(
        posterUrl = vod.vodPic,
        thumbUrl = vod.vodPicThumb,
        contentDescription = vod.vodName,
        modifier = Modifier.fillMaxSize(),
        showFocusPlayIcon = true,
        isFocused = isFocused,
        iconSize = 48.dp,
        crossfade = false,
        overlay = {
            val remarks = vod.vodRemarks
            if (!remarks.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .padding(8.dp)
                        .align(Alignment.TopStart)
                        .clip(RoundedCornerShape(4.dp))
                        .background(PrimaryYellow.copy(alpha = 0.9f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = remarks,
                        style = MaterialTheme.typography.labelSmall,
                        color = BackgroundDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    )
}
