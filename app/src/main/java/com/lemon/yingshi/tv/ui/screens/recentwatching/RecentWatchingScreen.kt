package com.lemon.yingshi.tv.ui.screens.recentwatching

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.foundation.lazy.list.TvLazyColumn
import androidx.tv.foundation.lazy.list.items
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lemon.yingshi.tv.domain.service.WatchHistoryItem
import com.lemon.yingshi.tv.ui.components.MediaCardFocusPlayIcon
import com.lemon.yingshi.tv.ui.screens.home.HOME_ROW_VISIBLE_CARDS
import com.lemon.yingshi.tv.ui.screens.home.HomeViewModel
import com.lemon.yingshi.tv.ui.screens.settings.ConfirmDialog
import com.lemon.yingshi.tv.ui.theme.BackgroundDark
import com.lemon.yingshi.tv.ui.theme.MotionTokens
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.SurfaceDark
import com.lemon.yingshi.tv.ui.theme.TextMuted
import com.lemon.yingshi.tv.ui.theme.TextPrimary

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun RecentWatchingScreen(
    onNavigateBack: () -> Unit,
    onPlayFromHistory: (WatchHistoryItem) -> Unit,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val backFocusRequester = remember { FocusRequester() }
    val recentWatchHistory by viewModel.recentWatchHistory.collectAsState()
    var showClearConfirm by remember { mutableStateOf(false) }
    val columns = HOME_ROW_VISIBLE_CARDS
    val hGap = 12.dp
    val rowGap = 20.dp
    val contentStartPadding = 48.dp
    val contentEndPadding = 48.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BackgroundDark)
    ) {
        TvLazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 100.dp)
        ) {
            item {
                RecentWatchingHeader(
                    title = "最近播放 (${recentWatchHistory.size})",
                    showClear = recentWatchHistory.isNotEmpty(),
                    onBackClick = onNavigateBack,
                    onClearClick = { showClearConfirm = true },
                    modifier = Modifier.focusRequester(backFocusRequester)
                )
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }

            if (recentWatchHistory.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(48.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂无最近播放记录",
                            style = MaterialTheme.typography.titleLarge,
                            color = TextMuted
                        )
                    }
                }
            } else {
                val rows = recentWatchHistory.chunked(columns)
                items(rows.size) { rowIndex ->
                    val chunk = rows[rowIndex]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = contentStartPadding,
                                end = contentEndPadding,
                                bottom = rowGap
                            ),
                        horizontalArrangement = Arrangement.spacedBy(hGap)
                    ) {
                        chunk.forEach { historyItem ->
                            Box(modifier = Modifier.weight(1f)) {
                                RecentWatchingCard(
                                    historyItem = historyItem,
                                    onClick = { onPlayFromHistory(historyItem) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        repeat((columns - chunk.size).coerceAtLeast(0)) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        if (showClearConfirm) {
            ConfirmDialog(
                title = "清理历史记录",
                message = "确定要清空所有最近播放记录吗？\n此操作不可恢复。",
                onConfirm = {
                    viewModel.clearAllWatchHistory()
                    showClearConfirm = false
                },
                onDismiss = { showClearConfirm = false }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecentWatchingHeader(
    title: String,
    showClear: Boolean,
    onBackClick: () -> Unit,
    onClearClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onBackClick,
            colors = IconButtonDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = TextPrimary,
                focusedContainerColor = PrimaryYellow,
                focusedContentColor = BackgroundDark
            )
        ) {
            Icon(
                imageVector = Icons.Default.ArrowBack,
                contentDescription = "返回",
                modifier = Modifier.size(24.dp)
            )
        }

        Spacer(modifier = Modifier.width(16.dp))

        Box(
            modifier = Modifier
                .width(4.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(PrimaryYellow)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )

        if (showClear) {
            Button(
                onClick = onClearClick,
                colors = ButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = TextMuted,
                    focusedContainerColor = PrimaryYellow,
                    focusedContentColor = BackgroundDark
                )
            ) {
                Text("清理历史记录")
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecentWatchingCard(
    historyItem: WatchHistoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    val watchedTime = formatDuration(historyItem.progress)
    val remainingTime = if (historyItem.duration > 0) {
        val remaining = historyItem.duration - historyItem.progress
        if (remaining > 0) "剩余 ${formatDuration(remaining)}" else "已看完"
    } else ""

    val displayTitle = historyItem.episodeTitle
        ?.takeIf { it.isNotBlank() }
        ?.let { "${historyItem.title} $it" }
        ?: historyItem.title

    val progressPercent = if (historyItem.duration > 0) {
        (historyItem.progress.toFloat() / historyItem.duration).coerceIn(0f, 1f)
    } else 0f

    val focusScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isFocused) MotionTokens.POSTER_FOCUS_SCALE else 1f,
        animationSpec = MotionTokens.focusSpring(),
        label = "recentPosterFocusScale"
    )

    Column(
        modifier = modifier.graphicsLayer {
            scaleX = focusScale
            scaleY = focusScale
        }
    ) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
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
            Box {
                val imageUrl = historyItem.coverImageModel()
                if (imageUrl != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(LocalContext.current)
                            .data(imageUrl)
                            .size(320, 480)
                            .crossfade(true)
                            .build(),
                        contentDescription = displayTitle,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SurfaceDark),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = TextMuted
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.75f)
                                ),
                                startY = 140f
                            )
                        )
                )

                MediaCardFocusPlayIcon(isFocused = isFocused, iconSize = 48.dp)

                if (progressPercent > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressPercent)
                                .height(3.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(PrimaryYellow)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                ) {
                    Text(
                        text = "已看 $watchedTime",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (remainingTime.isNotEmpty()) {
                        Text(
                            text = remainingTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = displayTitle,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatDuration(millis: Long): String {
    val seconds = (millis / 1000).toInt()
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60

    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format("%d:%02d", minutes, secs)
    }
}
