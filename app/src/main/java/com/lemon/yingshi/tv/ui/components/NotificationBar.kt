package com.lemon.yingshi.tv.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lemon.yingshi.tv.domain.model.Notification

/**
 * 通知栏组件
 * 显示滚动的通知消息
 */
@Composable
fun NotificationBar(
    notification: Notification?,
    modifier: Modifier = Modifier
) {
    if (notification == null) return

    val textColor = try {
        Color(android.graphics.Color.parseColor(notification.textColor))
    } catch (_: Exception) {
        Color.White
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.5f)),
        contentAlignment = Alignment.CenterStart
    ) {
        ScrollingText(
            text = notification.message,
            textColor = textColor,
            scrollSpeed = notification.scrollSpeed
        )
    }
}

@Composable
private fun ScrollingText(
    text: String,
    textColor: Color,
    scrollSpeed: Float
) {
    val density = LocalDensity.current
    var containerWidth by remember { mutableStateOf(0f) }
    var textWidth by remember { mutableStateOf(0f) }

    val isReady = textWidth > 0 && containerWidth > 0 && scrollSpeed > 0
    val needsScroll = isReady && textWidth > containerWidth + 8f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                containerWidth = size.width.toFloat()
            }
    ) {
        // 未超宽：静态居中，不挂无限动画，避免首页每帧重绘
        if (!needsScroll) {
            Text(
                text = text,
                color = textColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.Center)
                    .onSizeChanged { size ->
                        textWidth = size.width.toFloat()
                    }
            )
        } else {
            val scrollDuration = remember(textWidth, containerWidth, scrollSpeed) {
                ((textWidth + containerWidth) / scrollSpeed * 1000).toInt().coerceAtLeast(4000)
            }
            val infiniteTransition = rememberInfiniteTransition(label = "notification_scroll")
            val offsetX by infiniteTransition.animateFloat(
                initialValue = containerWidth,
                targetValue = -textWidth,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = scrollDuration,
                        easing = LinearEasing
                    ),
                    repeatMode = RepeatMode.Restart
                ),
                label = "notification_scroll_offset"
            )
            Text(
                text = text,
                color = textColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier
                    .offset(x = with(density) { offsetX.toDp() })
                    .align(Alignment.CenterStart)
                    .onSizeChanged { size ->
                        textWidth = size.width.toFloat()
                    }
            )
        }
    }
}
