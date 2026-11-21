package com.lemon.yingshi.tv.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.dp

/**
 * 自研动效 token（参考市面 TV 导航体感参数，非拷贝第三方源码）。
 */
object MotionTokens {
    const val TV_PAGE_FADE_MS = 80
    const val FOCUS_SCALE_MS = 120
    const val RAIL_EXPAND_MS = 140
    const val CAPSULE_SLIDE_MS = 140

    val Decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val Standard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val CapsuleEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

    const val RAIL_FOCUS_SCALE = 1.03f
    const val POSTER_FOCUS_SCALE = 1.025f

    val RailCollapsedWidth = 52.dp
    val RailExpandedWidth = 108.dp
    val RailCellSize = 40.dp

    fun <T> pageFade() = tween<T>(durationMillis = TV_PAGE_FADE_MS, easing = Decelerate)

    fun <T> railWidth() = tween<T>(durationMillis = RAIL_EXPAND_MS, easing = Standard)

    fun <T> focusSpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )

    /** 发现栏光标胶囊横向滑动 */
    fun <T> capsuleSlide() = tween<T>(durationMillis = CAPSULE_SLIDE_MS, easing = CapsuleEase)

    fun <T> capsuleSpring() = spring<T>(
        dampingRatio = 0.92f,
        stiffness = Spring.StiffnessMedium
    )
}
