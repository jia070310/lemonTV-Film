@file:OptIn(ExperimentalComposeUiApi::class)

package com.lemon.yingshi.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.util.Log
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.SwitchDefaults
import androidx.tv.material3.Text
import com.lemon.yingshi.tv.data.preferences.MacCmsCategorySortPreferences
import com.lemon.yingshi.tv.data.repository.MacCmsRepository
import com.lemon.yingshi.tv.domain.model.MacCmsHomeSectionRef
import com.lemon.yingshi.tv.domain.model.MacCmsTaxonomy
import com.lemon.yingshi.tv.ui.DialogDimens
import com.lemon.yingshi.tv.ui.theme.BackgroundDark
import com.lemon.yingshi.tv.ui.theme.DialogUiTokens
import com.lemon.yingshi.tv.ui.theme.PrimaryYellow
import com.lemon.yingshi.tv.ui.theme.SuccessGreen
import com.lemon.yingshi.tv.ui.theme.TextMuted
import com.lemon.yingshi.tv.ui.theme.TextPrimary
import com.lemon.yingshi.tv.ui.theme.TextSecondary
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * 与「隐藏分类」PrivacyHideRow 同一套路：
 * 按键挂在当前获焦控件上；长按 = 计时 或 遥控器 repeat。
 */
private const val LONG_PRESS_MS = 500L
private const val FOCUS_TAG = "SortFocus"

private fun FocusRequester.tryRequestFocus(): Boolean =
    runCatching {
        requestFocus()
        true
    }.onFailure { err ->
        Log.w(FOCUS_TAG, "requestFocus threw: ${err.message}")
    }.getOrDefault(false)

private enum class RowControl {
    Toggle, MoveUp, MoveDown
}

private data class FocusTarget(
    val row: Int,
    val control: RowControl
)

private data class CategoryRowFocusRequesters(
    val toggle: FocusRequester = FocusRequester(),
    val moveUp: FocusRequester = FocusRequester(),
    val moveDown: FocusRequester = FocusRequester()
)

private fun swapSectionOrder(order: List<String>, fromIndex: Int, toIndex: Int): List<String> {
    if (fromIndex !in order.indices || toIndex !in order.indices || fromIndex == toIndex) {
        return order
    }
    val list = order.toMutableList()
    val item = list.removeAt(fromIndex)
    list.add(toIndex, item)
    return list
}

/** 不用 Compose State，避免 KeyUp 读到过期的 longTriggered */
private class LongPressKeyState {
    var downJob: Job? = null
    var upJob: Job? = null
    var downLongTriggered: Boolean = false
    var upLongTriggered: Boolean = false
}

/**
 * 对齐 PrivacySettingsSection.rememberLongPressDownKeyModifier，
 * 并补上：遥控器 repeatCount>0 视为长按；同时支持长按 ↑。
 */
@Composable
private fun rememberCategorySortKeyModifier(
    /** 末行为 false：不拦截 ↓，交给 focusProperties.down 进取消/保存 */
    interceptDown: Boolean = true,
    onShortDown: () -> Unit,
    onLongDown: () -> Unit,
    onShortUp: () -> Unit,
    onLongUp: () -> Unit
): Modifier {
    val scope = rememberCoroutineScope()
    val state = remember { LongPressKeyState() }

    return Modifier.onPreviewKeyEvent { event ->
        when (event.key) {
            Key.DirectionDown -> {
                if (!interceptDown) {
                    Log.d(FOCUS_TAG, "↓ pass-through (last row system focus)")
                    return@onPreviewKeyEvent false
                }
                when (event.type) {
                KeyEventType.KeyDown -> {
                    val repeat = event.nativeKeyEvent.repeatCount
                    Log.d(FOCUS_TAG, "↓ KeyDown repeat=$repeat long=${state.downLongTriggered}")
                    if (repeat != 0) {
                        // 电视盒常见：按住后发 repeat，直接当长按
                        if (!state.downLongTriggered) {
                            state.downLongTriggered = true
                            state.downJob?.cancel()
                            state.downJob = null
                            Log.d(FOCUS_TAG, "↓ LONG via repeat")
                            onLongDown()
                        }
                        return@onPreviewKeyEvent true
                    }
                    state.downLongTriggered = false
                    state.downJob?.cancel()
                    state.downJob = scope.launch {
                        delay(LONG_PRESS_MS)
                        state.downLongTriggered = true
                        Log.d(FOCUS_TAG, "↓ LONG via timer")
                        onLongDown()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    state.downJob?.cancel()
                    state.downJob = null
                    if (!state.downLongTriggered) {
                        Log.d(FOCUS_TAG, "↓ SHORT")
                        onShortDown()
                    } else {
                        Log.d(FOCUS_TAG, "↓ KeyUp after long, skip short")
                    }
                    state.downLongTriggered = false
                    true
                }
                else -> false
                }
            }
            Key.DirectionUp -> when (event.type) {
                KeyEventType.KeyDown -> {
                    val repeat = event.nativeKeyEvent.repeatCount
                    Log.d(FOCUS_TAG, "↑ KeyDown repeat=$repeat long=${state.upLongTriggered}")
                    if (repeat != 0) {
                        if (!state.upLongTriggered) {
                            state.upLongTriggered = true
                            state.upJob?.cancel()
                            state.upJob = null
                            Log.d(FOCUS_TAG, "↑ LONG via repeat")
                            onLongUp()
                        }
                        return@onPreviewKeyEvent true
                    }
                    state.upLongTriggered = false
                    state.upJob?.cancel()
                    state.upJob = scope.launch {
                        delay(LONG_PRESS_MS)
                        state.upLongTriggered = true
                        Log.d(FOCUS_TAG, "↑ LONG via timer")
                        onLongUp()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    state.upJob?.cancel()
                    state.upJob = null
                    if (!state.upLongTriggered) {
                        Log.d(FOCUS_TAG, "↑ SHORT")
                        onShortUp()
                    }
                    state.upLongTriggered = false
                    true
                }
                else -> false
            }
            else -> false
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MacCmsCategorySortDialog(
    sortPreferences: MacCmsCategorySortPreferences,
    macCmsRepository: MacCmsRepository,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    val savedOrder by sortPreferences.sectionOrder.collectAsState(initial = emptyList())
    val savedVisibleKeys by sortPreferences.visibleSectionKeys.collectAsState(initial = emptySet())
    val visibilityConfigured by sortPreferences.visibilityConfigured.collectAsState(initial = false)
    var taxonomy by remember { mutableStateOf<MacCmsTaxonomy?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var editableOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    var editableVisibleKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var currentFocus by remember { mutableStateOf<FocusTarget?>(null) }
    var footerFocused by remember { mutableStateOf(false) }
    var footerFocusNonce by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    // 注意：FocusManager 必须在 Dialog 内容里取，外层会指到背后设置页
    val dialogFocusManagerRef = remember {
        arrayOfNulls<androidx.compose.ui.focus.FocusManager>(1)
    }

    val cancelFocusRequester = remember { FocusRequester() }
    val saveFocusRequester = remember { FocusRequester() }
    val rowFocusRequesters = remember(editableOrder.size) {
        List(editableOrder.size) { CategoryRowFocusRequesters() }
    }

    fun requesterFor(target: FocusTarget): FocusRequester? {
        val row = rowFocusRequesters.getOrNull(target.row) ?: return null
        return when (target.control) {
            RowControl.Toggle -> row.toggle
            // 首行没有上移按钮、末行没有下移按钮：Requester 未挂载，绝不能 requestFocus
            RowControl.MoveUp -> if (target.row > 0) row.moveUp else null
            RowControl.MoveDown -> if (target.row < editableOrder.lastIndex) row.moveDown else null
        }
    }

    /** 触发 Dialog 内 LaunchedEffect 抢焦（按键回调里同步 requestFocus 无效） */
    fun focusFooterAsync(reason: String) {
        Log.d(FOCUS_TAG, "focusFooterAsync($reason) nonce=${footerFocusNonce + 1}")
        footerFocusNonce++
    }

    fun moveFocusVertically(from: FocusTarget, down: Boolean): Boolean {
        val lastIndex = editableOrder.lastIndex
        Log.d(
            FOCUS_TAG,
            "moveVert from=$from down=$down lastIndex=$lastIndex current=$currentFocus"
        )
        if (lastIndex < 0) return false

        if (down) {
            if (from.row < lastIndex) {
                val nextRow = from.row + 1
                val preferred = FocusTarget(nextRow, from.control)
                if (requesterFor(preferred)?.tryRequestFocus() == true) {
                    currentFocus = preferred
                    Log.d(FOCUS_TAG, "  -> row control $preferred")
                    return true
                }
                // 下一行可能没有同款按钮（末行无↓），落到开关
                val fallback = FocusTarget(nextRow, RowControl.Toggle)
                if (requesterFor(fallback)?.tryRequestFocus() == true) {
                    currentFocus = fallback
                    Log.d(FOCUS_TAG, "  -> row toggle fallback $fallback")
                    return true
                }
                Log.w(FOCUS_TAG, "  -> next row focus FAILED")
                return false
            }
            // 末行正常靠 focusProperties.down 系统寻焦；此处作兜底
            focusFooterAsync("shortDown-lastRow-fallback")
            return true
        }

        if (from.row > 0) {
            val prevRow = from.row - 1
            val preferred = FocusTarget(prevRow, from.control)
            if (requesterFor(preferred)?.tryRequestFocus() == true) {
                currentFocus = preferred
                return true
            }
            val fallback = FocusTarget(prevRow, RowControl.Toggle)
            if (requesterFor(fallback)?.tryRequestFocus() == true) {
                currentFocus = fallback
                return true
            }
            return false
        }
        return false
    }

    /** 与「隐藏分类」jumpToSave 同套路：先滚到底，再抢底部焦点 */
    fun jumpToFooter() {
        scope.launch {
            Log.d(FOCUS_TAG, "jumpToFooter start")
            scrollState.scrollTo(scrollState.maxValue)
            delay(80)
            focusFooterAsync("longDown")
        }
    }

    fun jumpToFirstRow() {
        scope.launch {
            scrollState.scrollTo(0)
            delay(50)
            currentFocus = FocusTarget(0, RowControl.Toggle)
            rowFocusRequesters.firstOrNull()?.toggle?.tryRequestFocus()
        }
    }

    fun jumpToLastRow() {
        val lastIndex = editableOrder.lastIndex
        if (lastIndex < 0) return
        scope.launch {
            scrollState.scrollTo(scrollState.maxValue)
            delay(50)
            currentFocus = FocusTarget(lastIndex, RowControl.Toggle)
            rowFocusRequesters[lastIndex].toggle.tryRequestFocus()
        }
    }

    val footerKeyModifier = rememberCategorySortKeyModifier(
        onShortDown = {},
        onLongDown = {},
        onShortUp = { jumpToLastRow() },
        onLongUp = { jumpToFirstRow() }
    )

    LaunchedEffect(Unit) {
        runCatching {
            macCmsRepository.fetchTaxonomy(forceRefresh = true)
        }.onSuccess { loaded ->
            taxonomy = loaded
            loadError = null
        }.onFailure { error ->
            loadError = error.message ?: "加载分类失败"
        }
    }

    LaunchedEffect(savedOrder, savedVisibleKeys, visibilityConfigured, taxonomy) {
        val tax = taxonomy ?: return@LaunchedEffect
        editableOrder = tax.resolveSectionOrder(savedOrder)
        editableVisibleKeys = tax.resolveVisibleSectionKeys(
            savedVisible = savedVisibleKeys,
            visibilityConfigured = visibilityConfigured
        )
    }

    LaunchedEffect(editableOrder.size) {
        if (editableOrder.isNotEmpty()) {
            delay(48)
            repeat(8) {
                currentFocus = FocusTarget(0, RowControl.Toggle)
                if (rowFocusRequesters.firstOrNull()?.toggle?.tryRequestFocus() == true) {
                    return@LaunchedEffect
                }
                delay(40)
            }
        }
    }

    val tax = taxonomy

    // 必须用系统 Dialog：否则背后设置页仍可获焦，光标会“跑到外面”
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        val dialogFocusManager = LocalFocusManager.current
        SideEffect { dialogFocusManagerRef[0] = dialogFocusManager }
        // 在 Dialog 窗口内抢焦；按键回调里直接 requestFocus 不会出现 focused CANCEL
        LaunchedEffect(footerFocusNonce) {
            if (footerFocusNonce == 0) return@LaunchedEffect
            Log.d(FOCUS_TAG, "LaunchedEffect footerFocus nonce=$footerFocusNonce")
            yield()
            delay(48)
            repeat(10) { attempt ->
                if (footerFocused) {
                    Log.d(FOCUS_TAG, "  already footerFocused attempt=$attempt")
                    currentFocus = null
                    return@LaunchedEffect
                }
                val cancelOk = cancelFocusRequester.tryRequestFocus()
                Log.d(FOCUS_TAG, "  LE attempt=$attempt cancel=$cancelOk footerFocused=$footerFocused")
                if (footerFocused) {
                    currentFocus = null
                    return@LaunchedEffect
                }
                val saveOk = saveFocusRequester.tryRequestFocus()
                Log.d(FOCUS_TAG, "  LE attempt=$attempt save=$saveOk footerFocused=$footerFocused")
                if (footerFocused) {
                    currentFocus = null
                    return@LaunchedEffect
                }
                val moved = dialogFocusManager.moveFocus(FocusDirection.Down)
                Log.d(FOCUS_TAG, "  LE attempt=$attempt moveDown=$moved footerFocused=$footerFocused")
                if (footerFocused) {
                    currentFocus = null
                    return@LaunchedEffect
                }
                delay(50)
            }
            Log.w(FOCUS_TAG, "LaunchedEffect footerFocus GAVE UP")
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.7f))
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.key == Key.Back && keyEvent.type == KeyEventType.KeyUp) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (tax == null) {
                Text(
                    text = loadError ?: "正在加载服务器分类…",
                    color = TextSecondary
                )
            } else {
            Box(
                modifier = Modifier
                    .width(DialogDimens.CardWidthSort)
                    .height(DialogDimens.CardHeightSort)
                    .padding(DialogDimens.CardPaddingOuter)
                    .background(
                        DialogUiTokens.ContainerColor,
                        RoundedCornerShape(DialogUiTokens.CornerRadius)
                    )
                    .border(
                        DialogUiTokens.BorderWidth,
                        DialogUiTokens.BorderColor,
                        RoundedCornerShape(DialogUiTokens.CornerRadius)
                    )
                    // 不用 focusGroup：会干扰列表→底部按钮的焦点迁移（隐藏分类也未使用）
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DialogDimens.CardPaddingInner)
            ) {
                Text(
                    text = "首页分类设置",
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "开关：是否在首页显示该类目；↑↓按钮：调整排序位置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                    // 注意：不要 focusGroup()——会把焦点锁在列表里，末行↓无法到取消/保存（隐藏分类也未加）
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    editableOrder.forEachIndexed { index, sectionKey ->
                        val sectionRef = tax.parseSectionKey(sectionKey)
                        val isVisible = sectionKey in editableVisibleKeys
                        val isSecondary = sectionRef is MacCmsHomeSectionRef.Secondary
                        val title = sectionRef?.displayName ?: sectionKey
                        val rowFocus = rowFocusRequesters.getOrNull(index) ?: return@forEachIndexed
                        val canMoveUp = index > 0
                        val canMoveDown = index < editableOrder.lastIndex
                        val isLastRow = index == editableOrder.lastIndex

                        CategorySortRow(
                            index = index,
                            title = title,
                            isSecondary = isSecondary,
                            isVisible = isVisible,
                            canMoveUp = canMoveUp,
                            canMoveDown = canMoveDown,
                            toggleFocusRequester = rowFocus.toggle,
                            moveUpFocusRequester = rowFocus.moveUp,
                            moveDownFocusRequester = rowFocus.moveDown,
                            onToggleFocused = {
                                currentFocus = FocusTarget(index, RowControl.Toggle)
                                Log.d(FOCUS_TAG, "focused toggle row=$index")
                            },
                            onMoveUpFocused = {
                                currentFocus = FocusTarget(index, RowControl.MoveUp)
                                Log.d(FOCUS_TAG, "focused moveUp row=$index")
                            },
                            onMoveDownFocused = {
                                currentFocus = FocusTarget(index, RowControl.MoveDown)
                                Log.d(FOCUS_TAG, "focused moveDown row=$index")
                            },
                            toggleFocusProperties = {
                                left = FocusRequester.Cancel
                                right = when {
                                    canMoveUp -> rowFocus.moveUp
                                    canMoveDown -> rowFocus.moveDown
                                    else -> FocusRequester.Cancel
                                }
                                if (isLastRow) down = cancelFocusRequester
                            },
                            moveUpFocusProperties = {
                                left = rowFocus.toggle
                                // 末行没有下移按钮：绝不能指向未挂载的 moveDown（会导致焦点消失）
                                right = if (canMoveDown) rowFocus.moveDown else FocusRequester.Cancel
                                if (isLastRow) down = cancelFocusRequester
                            },
                            moveDownFocusProperties = {
                                left = if (canMoveUp) rowFocus.moveUp else rowFocus.toggle
                                right = FocusRequester.Cancel
                                if (isLastRow) down = cancelFocusRequester
                            },
                            onToggleVisible = { checked ->
                                editableVisibleKeys = if (checked) {
                                    editableVisibleKeys + sectionKey
                                } else {
                                    editableVisibleKeys - sectionKey
                                }
                            },
                            onMoveUp = {
                                if (index > 0) {
                                    editableOrder = swapSectionOrder(editableOrder, index, index - 1)
                                    currentFocus = FocusTarget(index - 1, RowControl.MoveUp)
                                    rowFocusRequesters.getOrNull(index - 1)?.moveUp?.tryRequestFocus()
                                }
                            },
                            onMoveDown = {
                                if (index < editableOrder.lastIndex) {
                                    editableOrder = swapSectionOrder(editableOrder, index, index + 1)
                                    currentFocus = FocusTarget(index + 1, RowControl.MoveDown)
                                    rowFocusRequesters.getOrNull(index + 1)?.moveDown?.tryRequestFocus()
                                }
                            },
                            interceptDown = !isLastRow,
                            onShortDown = {
                                val focus = currentFocus ?: FocusTarget(index, RowControl.Toggle)
                                Log.d(FOCUS_TAG, "row onShortDown current=$currentFocus use=$focus index=$index last=${editableOrder.lastIndex}")
                                moveFocusVertically(focus, down = true)
                            },
                            onLongDown = { jumpToFooter() },
                            onShortUp = {
                                val focus = currentFocus ?: FocusTarget(index, RowControl.Toggle)
                                moveFocusVertically(focus, down = false)
                            },
                            onLongUp = { jumpToFirstRow() }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "←→ 切换开关/排序 | 短按 ↓↑ 逐条移动 | 末项↓到取消 →到保存 | 返回退出",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
                Text(
                    text = "长按 ↓：直达取消/保存 | 长按 ↑：直达第一条",
                    style = MaterialTheme.typography.bodySmall,
                    color = PrimaryYellow.copy(alpha = 0.85f),
                    modifier = Modifier.padding(top = 4.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusProperties {
                            exit = { FocusRequester.Cancel }
                        },
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    var cancelFocused by remember { mutableStateOf(false) }
                    var saveFocused by remember { mutableStateOf(false) }
                    // 末行没有下移按钮，只能指到已挂载的上移或开关
                    val lastRowUpTarget = rowFocusRequesters.lastOrNull()?.let { last ->
                        if (editableOrder.lastIndex > 0) last.moveUp else last.toggle
                    }

                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = TextMuted,
                            focusedContainerColor = PrimaryYellow,
                            focusedContentColor = BackgroundDark
                        ),
                        shape = ButtonDefaults.shape(shape = RoundedCornerShape(12.dp)),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 96.dp, minHeight = 44.dp)
                            .focusRequester(cancelFocusRequester)
                            .then(footerKeyModifier)
                            .onFocusChanged {
                                cancelFocused = it.isFocused
                                if (it.isFocused) {
                                    footerFocused = true
                                    currentFocus = null
                                    Log.d(FOCUS_TAG, "focused CANCEL")
                                } else if (!saveFocused) {
                                    footerFocused = false
                                }
                            }
                            .focusProperties {
                                // 对齐隐藏分类：只锁左右，上键回末行
                                left = FocusRequester.Cancel
                                right = saveFocusRequester
                                up = lastRowUpTarget ?: FocusRequester.Cancel
                            }
                    ) {
                        Text(
                            text = "取消",
                            color = if (cancelFocused) BackgroundDark else TextMuted
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                sortPreferences.saveCategoryConfig(
                                    sectionOrder = editableOrder,
                                    visibleKeys = editableVisibleKeys
                                )
                                onSuccess()
                            }
                        },
                        colors = ButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = TextSecondary,
                            focusedContainerColor = PrimaryYellow,
                            focusedContentColor = BackgroundDark
                        ),
                        shape = ButtonDefaults.shape(shape = RoundedCornerShape(12.dp)),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 96.dp, minHeight = 44.dp)
                            .focusRequester(saveFocusRequester)
                            .then(footerKeyModifier)
                            .onFocusChanged {
                                saveFocused = it.isFocused
                                if (it.isFocused) {
                                    footerFocused = true
                                    currentFocus = null
                                    Log.d(FOCUS_TAG, "focused SAVE")
                                } else if (!cancelFocused) {
                                    footerFocused = false
                                }
                            }
                            .focusProperties {
                                left = cancelFocusRequester
                                right = FocusRequester.Cancel
                                up = lastRowUpTarget ?: FocusRequester.Cancel
                            }
                    ) {
                        Text(
                            text = "保存",
                            color = if (saveFocused) BackgroundDark else TextPrimary
                        )
                    }
                }
            }
            } // dialog card
            } // tax != null
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun CategorySortRow(
    index: Int,
    title: String,
    isSecondary: Boolean,
    isVisible: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    toggleFocusRequester: FocusRequester,
    moveUpFocusRequester: FocusRequester,
    moveDownFocusRequester: FocusRequester,
    onToggleFocused: () -> Unit,
    onMoveUpFocused: () -> Unit,
    onMoveDownFocused: () -> Unit,
    toggleFocusProperties: androidx.compose.ui.focus.FocusProperties.() -> Unit,
    moveUpFocusProperties: androidx.compose.ui.focus.FocusProperties.() -> Unit,
    moveDownFocusProperties: androidx.compose.ui.focus.FocusProperties.() -> Unit,
    onToggleVisible: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    interceptDown: Boolean,
    onShortDown: () -> Unit,
    onLongDown: () -> Unit,
    onShortUp: () -> Unit,
    onLongUp: () -> Unit
) {
    var toggleFocused by remember { mutableStateOf(false) }
    // 与 PrivacyHideRow 一致：每行自己的长按状态，挂在获焦控件上
    val verticalKeyNavigation = rememberCategorySortKeyModifier(
        interceptDown = interceptDown,
        onShortDown = onShortDown,
        onLongDown = onLongDown,
        onShortUp = onShortUp,
        onLongUp = onLongUp
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${index + 1}. $title",
                style = MaterialTheme.typography.bodyLarge,
                color = if (isVisible) TextPrimary else TextMuted
            )
            if (isSecondary) {
                Text(
                    text = "二级类目",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }

        Box(
            modifier = Modifier
                .border(
                    width = if (toggleFocused) 2.dp else 0.dp,
                    color = if (toggleFocused) PrimaryYellow else Color.Transparent,
                    shape = RoundedCornerShape(18.dp)
                )
                .padding(3.dp)
        ) {
            Switch(
                checked = isVisible,
                onCheckedChange = onToggleVisible,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = if (toggleFocused) BackgroundDark else PrimaryYellow,
                    checkedTrackColor = if (toggleFocused) PrimaryYellow else SuccessGreen,
                    uncheckedThumbColor = if (toggleFocused) BackgroundDark else TextMuted,
                    uncheckedTrackColor = if (toggleFocused) PrimaryYellow.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.2f)
                ),
                modifier = Modifier
                    .focusRequester(toggleFocusRequester)
                    .then(verticalKeyNavigation)
                    .focusProperties(toggleFocusProperties)
                    .onFocusChanged {
                        toggleFocused = it.isFocused
                        if (it.isFocused) onToggleFocused()
                    }
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        if (canMoveUp) {
            IconButton(
                onClick = onMoveUp,
                colors = IconButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = TextSecondary,
                    focusedContainerColor = PrimaryYellow,
                    focusedContentColor = BackgroundDark
                ),
                modifier = Modifier
                    .size(40.dp)
                    .focusRequester(moveUpFocusRequester)
                    .then(verticalKeyNavigation)
                    .focusProperties(moveUpFocusProperties)
                    .onFocusChanged { if (it.isFocused) onMoveUpFocused() }
            ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "上移", modifier = Modifier.size(20.dp))
            }
        } else {
            Spacer(modifier = Modifier.size(40.dp))
        }

        if (canMoveDown) {
            IconButton(
                onClick = onMoveDown,
                colors = IconButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = TextSecondary,
                    focusedContainerColor = PrimaryYellow,
                    focusedContentColor = BackgroundDark
                ),
                modifier = Modifier
                    .size(40.dp)
                    .focusRequester(moveDownFocusRequester)
                    .then(verticalKeyNavigation)
                    .focusProperties(moveDownFocusProperties)
                    .onFocusChanged { if (it.isFocused) onMoveDownFocused() }
            ) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "下移", modifier = Modifier.size(20.dp))
            }
        } else {
            Spacer(modifier = Modifier.size(40.dp))
        }
    }
}
