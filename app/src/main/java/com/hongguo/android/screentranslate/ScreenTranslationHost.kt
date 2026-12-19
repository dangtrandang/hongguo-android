package com.hongguo.android.screentranslate

import android.app.Activity
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguo.android.subtitle.SubtitleSettingsStore
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

private val AccentOrange = Color(0xFFFF6A2A)
private val AccentOrangeLight = Color(0xFFFF7A3D)
private val AccentOrangeDark = Color(0xFFE54826)
private val ChipBorderOrange = Color(0x66FF7A3D)
private val OverlayBg = Color(0xFA15151A)
private val DockedTabBg = Color(0xCC181820)
private val ActiveBubbleBg = Color(0xF21B1B24)
private val PanelBg = Color(0xFF1A1A20)
private val PanelCardBg = Color(0xFF24242D)

private const val ScrollDismissThresholdPx = 24f
private const val AutoDockDelayMs = 3000L
private const val UiPrefsName = "screen_translate_ui"
private const val PrefBubbleSide = "bubble_side"
private const val PrefBubbleYFraction = "bubble_y_fraction"

internal enum class BubbleSide {
    LEFT,
    RIGHT,
}

/**
 * Pure geometry helpers for floating bubble edge snapping, vertical clamping, and docking.
 */
internal object BubbleDockMath {
    const val MIN_Y_FRACTION = 0.14f
    const val MAX_Y_FRACTION = 0.82f
    const val DEFAULT_Y_FRACTION = 0.68f

    fun snapSide(centerX: Float, hostWidth: Float): BubbleSide =
        if (centerX < hostWidth / 2f) BubbleSide.LEFT else BubbleSide.RIGHT

    fun clampY(
        y: Float,
        hostHeight: Float,
        bubbleSizePx: Float,
        marginPx: Float,
    ): Float {
        if (hostHeight <= 0f) return marginPx
        val maxY = (hostHeight - bubbleSizePx - marginPx).coerceAtLeast(marginPx)
        return y.coerceIn(marginPx, maxY)
    }

    fun yFromFraction(
        fraction: Float,
        hostHeight: Float,
        bubbleSizePx: Float,
        marginPx: Float,
    ): Float {
        if (hostHeight <= 0f) return marginPx
        val safeFraction = fraction.coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
        return clampY(hostHeight * safeFraction, hostHeight, bubbleSizePx, marginPx)
    }

    fun yFraction(y: Float, hostHeight: Float): Float {
        if (hostHeight <= 0f) return DEFAULT_Y_FRACTION
        return (y / hostHeight).coerceIn(MIN_Y_FRACTION, MAX_Y_FRACTION)
    }

    fun expandedX(
        side: BubbleSide,
        hostWidth: Float,
        bubbleSizePx: Float,
        marginPx: Float,
    ): Float = when (side) {
        BubbleSide.LEFT -> marginPx
        BubbleSide.RIGHT -> (hostWidth - bubbleSizePx - marginPx).coerceAtLeast(marginPx)
    }

    fun dockedX(
        side: BubbleSide,
        hostWidth: Float,
        tabWidthPx: Float,
    ): Float = when (side) {
        BubbleSide.LEFT -> 0f
        BubbleSide.RIGHT -> (hostWidth - tabWidthPx).coerceAtLeast(0f)
    }
}

/**
 * Self-contained root wrapper providing an in-app draggable translation bubble
 * with edge snapping & auto-hide docking, on-demand positioned overlay, and fallback list panel.
 *
 * Fail-open by design: does not block startup, login, navigation, or video playback.
 */
@Composable
internal fun ScreenTranslationHost(
    activity: Activity,
    screenKey: String,
    hideBubble: Boolean,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val localView = LocalView.current
    val density = LocalDensity.current
    val appContext = activity.applicationContext

    val settingsStore = remember(appContext) { SubtitleSettingsStore(appContext) }
    val uiPrefs = remember(appContext) {
        appContext.getSharedPreferences(UiPrefsName, Context.MODE_PRIVATE)
    }
    val cache = remember(appContext) {
        UiTranslationCache(File(appContext.cacheDir, "screen_translate"))
    }
    val scanner = remember { AccessibilityNodeProviderScanner() }
    val manager = remember(scanner, cache, settingsStore, scope) {
        ScreenTranslationManager(
            scanner = scanner,
            cache = cache,
            settingsProvider = { settingsStore.settings.value },
            scope = scope,
        )
    }
    val uiState by manager.state.collectAsStateWithLifecycle()

    val hostLoc = remember { IntArray(2) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }

    val bubbleSizeDp = 48.dp
    val dockedWidthDp = 26.dp
    val dockedHeightDp = 54.dp
    val bubbleMarginDp = 12.dp
    val bubbleSizePx = with(density) { bubbleSizeDp.toPx() }
    val dockedWidthPx = with(density) { dockedWidthDp.toPx() }
    val dockedHeightPx = with(density) { dockedHeightDp.toPx() }
    val bubbleMarginPx = with(density) { bubbleMarginDp.toPx() }

    var bubbleSide by remember {
        val saved = uiPrefs.getString(PrefBubbleSide, BubbleSide.RIGHT.name)
        mutableStateOf(
            runCatching { BubbleSide.valueOf(saved ?: BubbleSide.RIGHT.name) }
                .getOrDefault(BubbleSide.RIGHT),
        )
    }
    var bubbleYFraction by remember {
        val raw = uiPrefs.getFloat(PrefBubbleYFraction, BubbleDockMath.DEFAULT_Y_FRACTION)
        mutableFloatStateOf(raw.coerceIn(BubbleDockMath.MIN_Y_FRACTION, BubbleDockMath.MAX_Y_FRACTION))
    }
    var bubbleX by remember { mutableFloatStateOf(-1f) }
    var bubbleY by remember { mutableFloatStateOf(-1f) }
    var isDragging by remember { mutableStateOf(false) }
    var isDocked by remember { mutableStateOf(false) }
    var dockTimerKey by remember { mutableIntStateOf(0) }
    var cacheClearedHint by remember { mutableStateOf(false) }

    val isBusy = uiState.status == ScreenTranslateStatus.SCANNING ||
        uiState.status == ScreenTranslateStatus.TRANSLATING
    val isActive = uiState.overlayVisible
    val canAutoDock = !isDragging &&
        !isBusy &&
        !isActive &&
        !uiState.fallbackPanelVisible &&
        !hideBubble &&
        (uiState.status == ScreenTranslateStatus.IDLE || uiState.status == ScreenTranslateStatus.ERROR)

    LaunchedEffect(screenKey) {
        manager.onScreenChanged()
        cacheClearedHint = false
    }

    LaunchedEffect(uiState.fallbackPanelVisible) {
        if (!uiState.fallbackPanelVisible) {
            cacheClearedHint = false
        }
    }

    LaunchedEffect(cacheClearedHint) {
        if (cacheClearedHint) {
            delay(2200L)
            cacheClearedHint = false
        }
    }

    LaunchedEffect(uiState.message, uiState.status) {
        if (uiState.message != null) {
            delay(3500L)
            manager.consumeMessage()
        }
    }

    LaunchedEffect(isBusy, isActive) {
        if (isBusy || isActive) {
            isDocked = false
        }
    }

    LaunchedEffect(canAutoDock, dockTimerKey) {
        if (canAutoDock) {
            delay(AutoDockDelayMs)
            isDocked = true
        }
    }

    fun persistBubblePosition(side: BubbleSide, yFraction: Float) {
        uiPrefs.edit()
            .putString(PrefBubbleSide, side.name)
            .putFloat(PrefBubbleYFraction, yFraction)
            .apply()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val viewLoc = IntArray(2)
                localView.getLocationOnScreen(viewLoc)
                val posInWindow = coords.positionInWindow()
                hostLoc[0] = (viewLoc[0] + posInWindow.x).roundToInt()
                hostLoc[1] = (viewLoc[1] + posInWindow.y).roundToInt()
                val newSize = coords.size
                val sizeChanged = newSize != hostSize
                hostSize = newSize
                if (newSize.width > 0 && newSize.height > 0 && !isDragging && (bubbleX < 0f || sizeChanged)) {
                    bubbleY = BubbleDockMath.yFromFraction(
                        fraction = bubbleYFraction,
                        hostHeight = newSize.height.toFloat(),
                        bubbleSizePx = bubbleSizePx,
                        marginPx = bubbleMarginPx,
                    )
                    bubbleX = if (isDocked) {
                        BubbleDockMath.dockedX(bubbleSide, newSize.width.toFloat(), dockedWidthPx)
                    } else {
                        BubbleDockMath.expandedX(bubbleSide, newSize.width.toFloat(), bubbleSizePx, bubbleMarginPx)
                    }
                }
            }
            .pointerInput(uiState.overlayVisible, uiState.fallbackPanelVisible) {
                if (!uiState.overlayVisible || uiState.fallbackPanelVisible) return@pointerInput
                awaitPointerEventScope {
                    var downPos: Offset? = null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (!change.pressed) {
                            downPos = null
                            continue
                        }
                        if (downPos == null) {
                            downPos = change.position
                        } else {
                            val dist = hypot(
                                change.position.x - downPos.x,
                                change.position.y - downPos.y,
                            )
                            if (dist > ScrollDismissThresholdPx) {
                                manager.dismissOverlay()
                                downPos = null
                            }
                        }
                    }
                }
            },
    ) {
        content()

        // Positioned translation chips over reliable screen coordinates.
        if (uiState.overlayVisible && uiState.items.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("screen_translate_overlay"),
            ) {
                uiState.items.forEach { item ->
                    if (item.reliablePosition) {
                        val x = item.hostBounds.left.coerceAtLeast(0)
                        val y = item.hostBounds.top.coerceAtLeast(0)
                        val wDp = with(density) { item.hostBounds.width.toDp() }
                        val hDp = with(density) { item.hostBounds.height.toDp() }
                        val fontSize = when {
                            item.hostBounds.height < 36 -> 9.5.sp
                            item.hostBounds.height < 48 -> 11.sp
                            else -> 12.sp
                        }
                        val isCompactPill = item.hostBounds.height < 42 && item.hostBounds.width < 110
                        val singleLineSource = item.hostBounds.height < 56
                        val maxChipWidth = when {
                            isCompactPill -> wDp + 14.dp
                            singleLineSource -> wDp.coerceAtLeast(100.dp)
                            else -> wDp.coerceAtLeast(72.dp)
                        }
                        val chipShape = RoundedCornerShape(6.dp)
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(x, y) }
                                .widthIn(
                                    min = wDp.coerceAtLeast(if (isCompactPill) 24.dp else 28.dp),
                                    max = maxChipWidth,
                                )
                                .heightIn(min = hDp.coerceAtLeast(18.dp))
                                .shadow(2.dp, chipShape)
                                .clip(chipShape)
                                .background(OverlayBg)
                                .border(0.75.dp, ChipBorderOrange, chipShape)
                                .clickable { manager.toggleFallbackPanel(true) }
                                .padding(horizontal = if (isCompactPill) 3.dp else 4.dp, vertical = 1.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = item.translatedText,
                                color = Color.White,
                                fontSize = fontSize,
                                lineHeight = (fontSize.value + 2.5f).sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = if (singleLineSource) 1 else if (item.hostBounds.height >= 64) 3 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Compact top floating control capsule while overlay is active.
        AnimatedVisibility(
            visible = uiState.overlayVisible && !uiState.fallbackPanelVisible && uiState.items.isNotEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = OverlayBg,
                modifier = Modifier
                    .shadow(10.dp, CircleShape)
                    .border(1.dp, ChipBorderOrange, CircleShape)
                    .testTag("screen_translate_controls"),
            ) {
                Row(
                    modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = AccentOrangeLight,
                        )
                        Text(
                            text = "${uiState.items.size} mục",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (uiState.cacheHitCount > 0 && uiState.translatedCount == 0) {
                            Text(
                                text = "Cache",
                                color = AccentOrangeLight,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(AccentOrange.copy(alpha = 0.16f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                            .clickable { manager.toggleFallbackPanel(true) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("screen_translate_fallback_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.FormatListBulleted,
                            null,
                            Modifier.size(13.dp),
                            tint = Color.White,
                        )
                        Text("Danh sách", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(listOf(AccentOrangeLight, AccentOrangeDark)),
                            )
                            .clickable { manager.dismissOverlay() }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("screen_translate_close_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(Icons.Rounded.Close, null, Modifier.size(13.dp), tint = Color.White)
                        Text("Tắt", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Transient status/error notice pill (fail-open feedback).
        AnimatedVisibility(
            visible = uiState.message != null && !uiState.fallbackPanelVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 72.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = OverlayBg,
                modifier = Modifier
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                    .clickable { manager.consumeMessage() }
                    .testTag("screen_translate_notice"),
            ) {
                Text(
                    text = uiState.message.orEmpty(),
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }

        // Fallback panel: scrollable original -> Vietnamese list when overlay bounds are tight or unreliable.
        if (uiState.fallbackPanelVisible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.52f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { manager.toggleFallbackPanel(false) }
                    .testTag("screen_translate_fallback_panel"),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    color = PanelBg,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {},
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.25f)),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Danh sách dịch khung hình",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (cacheClearedHint) {
                                        "Đã xóa bộ nhớ đệm dịch khung hình"
                                    } else {
                                        "${uiState.items.size} mục · Cache: ${uiState.cacheHitCount} · Mới dịch: ${uiState.translatedCount}"
                                    },
                                    color = if (cacheClearedHint) AccentOrangeLight else Color.White.copy(alpha = 0.62f),
                                    fontSize = 11.sp,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(PanelCardBg)
                                        .clickable {
                                            manager.clearCache()
                                            cacheClearedHint = true
                                        }
                                        .testTag("screen_translate_clear_cache_btn")
                                        .semantics { contentDescription = "Xóa cache" },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Xóa cache",
                                        modifier = Modifier.size(18.dp),
                                        tint = Color.White.copy(alpha = 0.88f),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(PanelCardBg)
                                        .clickable {
                                            cacheClearedHint = false
                                            manager.triggerScan(
                                                activity = activity,
                                                hostLocX = hostLoc[0],
                                                hostLocY = hostLoc[1],
                                                hostWidth = hostSize.width,
                                                hostHeight = hostSize.height,
                                                forceRescan = true,
                                            )
                                        }
                                        .testTag("screen_translate_rescan_btn"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Refresh, "Quét lại", Modifier.size(18.dp), tint = Color.White)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(AccentOrange)
                                        .clickable { manager.toggleFallbackPanel(false) }
                                        .testTag("screen_translate_panel_close_btn"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Close, "Đóng", Modifier.size(18.dp), tint = Color.White)
                                }
                            }
                        }
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(uiState.items, key = { it.id }) { item ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(PanelCardBg)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = item.translatedText,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 20.sp,
                                    )
                                    Text(
                                        text = item.sourceText,
                                        color = Color.White.copy(alpha = 0.56f),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                    )
                                    if (!item.reliablePosition || item.fromCache) {
                                        Text(
                                            text = buildString {
                                                if (item.fromCache) append("Cache")
                                                if (!item.reliablePosition) {
                                                    if (isNotEmpty()) append(" · ")
                                                    append("Không định vị đè")
                                                }
                                            },
                                            color = AccentOrangeLight.copy(alpha = 0.9f),
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Draggable, edge-snapping, auto-docking in-app floating bubble.
        if (!hideBubble && !uiState.fallbackPanelVisible && bubbleX >= 0f && bubbleY >= 0f && hostSize.width > 0) {
            val dockMode = isDocked && !isDragging && !isBusy && !isActive
            val targetX = when {
                isDragging -> bubbleX
                dockMode -> BubbleDockMath.dockedX(bubbleSide, hostSize.width.toFloat(), dockedWidthPx)
                else -> BubbleDockMath.expandedX(bubbleSide, hostSize.width.toFloat(), bubbleSizePx, bubbleMarginPx)
            }
            val targetY = when {
                isDragging -> bubbleY
                dockMode -> BubbleDockMath.clampY(
                    bubbleY - (dockedHeightPx - bubbleSizePx) / 2f,
                    hostSize.height.toFloat(),
                    dockedHeightPx,
                    0f,
                )
                else -> BubbleDockMath.clampY(bubbleY, hostSize.height.toFloat(), bubbleSizePx, bubbleMarginPx)
            }

            val motionSpec = spring<Float>(
                dampingRatio = 0.78f,
                stiffness = Spring.StiffnessMediumLow,
            )
            val dpSpec = spring<androidx.compose.ui.unit.Dp>(
                dampingRatio = 0.78f,
                stiffness = Spring.StiffnessMediumLow,
            )

            val alphaSpec = spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )
            val cornerDpSpec = spring<androidx.compose.ui.unit.Dp>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            )

            val animX by animateFloatAsState(
                targetValue = targetX,
                animationSpec = if (isDragging) snap() else motionSpec,
                label = "bubbleX",
            )
            val animY by animateFloatAsState(
                targetValue = targetY,
                animationSpec = if (isDragging) snap() else motionSpec,
                label = "bubbleY",
            )
            val animWidth by animateDpAsState(
                targetValue = if (dockMode) dockedWidthDp else bubbleSizeDp,
                animationSpec = dpSpec,
                label = "bubbleWidth",
            )
            val animHeight by animateDpAsState(
                targetValue = if (dockMode) dockedHeightDp else bubbleSizeDp,
                animationSpec = dpSpec,
                label = "bubbleHeight",
            )
            val animAlpha by animateFloatAsState(
                targetValue = if (dockMode) 0.78f else 1f,
                animationSpec = alphaSpec,
                label = "bubbleAlpha",
            )
            val animScale by animateFloatAsState(
                targetValue = if (isDragging) 1.08f else 1f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
                label = "bubbleScale",
            )

            val outerCornerTarget = if (dockMode) 0.dp else 24.dp
            val innerCornerTarget = if (dockMode) 14.dp else 24.dp
            val outerCorner by animateDpAsState(outerCornerTarget, cornerDpSpec, label = "outerCorner")
            val innerCorner by animateDpAsState(innerCornerTarget, cornerDpSpec, label = "innerCorner")
            val safeOuter = outerCorner.coerceAtLeast(0.dp)
            val safeInner = innerCorner.coerceAtLeast(0.dp)
            val bubbleShape = if (bubbleSide == BubbleSide.LEFT) {
                RoundedCornerShape(
                    topStart = safeOuter,
                    bottomStart = safeOuter,
                    topEnd = safeInner,
                    bottomEnd = safeInner,
                )
            } else {
                RoundedCornerShape(
                    topStart = safeInner,
                    bottomStart = safeInner,
                    topEnd = safeOuter,
                    bottomEnd = safeOuter,
                )
            }

            var bubbleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val latestBubbleCoords by rememberUpdatedState(bubbleCoords)
            val latestBubbleX by rememberUpdatedState(bubbleX)
            val latestBubbleY by rememberUpdatedState(bubbleY)
            val latestHostSize by rememberUpdatedState(hostSize)
            val latestHostLocX by rememberUpdatedState(hostLoc[0])
            val latestHostLocY by rememberUpdatedState(hostLoc[1])
            val latestIsDocked by rememberUpdatedState(dockMode)
            val latestBubbleSide by rememberUpdatedState(bubbleSide)

            val touchWidthDp = if (dockMode) 36.dp else bubbleSizeDp
            val touchHeightDp = if (dockMode) 64.dp else bubbleSizeDp
            val touchOffsetX = if (dockMode && bubbleSide == BubbleSide.RIGHT) {
                (animX + with(density) { (animWidth - touchWidthDp).toPx() }).roundToInt()
            } else {
                animX.roundToInt()
            }
            val touchOffsetY = if (dockMode) {
                (animY - with(density) { ((touchHeightDp - animHeight) / 2).toPx() }).roundToInt()
            } else {
                animY.roundToInt()
            }
            val visualAlignment = when {
                dockMode && bubbleSide == BubbleSide.LEFT -> Alignment.CenterStart
                dockMode && bubbleSide == BubbleSide.RIGHT -> Alignment.CenterEnd
                else -> Alignment.Center
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(touchOffsetX, touchOffsetY) }
                    .size(width = touchWidthDp, height = touchHeightDp)
                    .systemGestureExclusion()
                    .onGloballyPositioned { bubbleCoords = it }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val coords = latestBubbleCoords ?: return@awaitEachGesture
                            val startRoot = coords.localToRoot(down.position)
                            val startX = if (latestIsDocked) {
                                BubbleDockMath.expandedX(
                                    latestBubbleSide,
                                    latestHostSize.width.toFloat(),
                                    bubbleSizePx,
                                    bubbleMarginPx,
                                )
                            } else {
                                latestBubbleX
                            }
                            val startY = latestBubbleY
                            val touchSlop = viewConfiguration.touchSlop
                            var dragging = false
                            var endedNormally = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        endedNormally = true
                                        change.consume()
                                        if (dragging) {
                                            val width = latestHostSize.width.toFloat()
                                            val height = latestHostSize.height.toFloat()
                                            val snappedSide = BubbleDockMath.snapSide(
                                                centerX = latestBubbleX + bubbleSizePx / 2f,
                                                hostWidth = width,
                                            )
                                            val clampedY = BubbleDockMath.clampY(
                                                y = latestBubbleY,
                                                hostHeight = height,
                                                bubbleSizePx = bubbleSizePx,
                                                marginPx = bubbleMarginPx,
                                            )
                                            val newFraction = BubbleDockMath.yFraction(clampedY, height)
                                            bubbleSide = snappedSide
                                            bubbleYFraction = newFraction
                                            bubbleY = clampedY
                                            bubbleX = BubbleDockMath.expandedX(
                                                snappedSide,
                                                width,
                                                bubbleSizePx,
                                                bubbleMarginPx,
                                            )
                                            isDragging = false
                                            isDocked = false
                                            dockTimerKey++
                                            persistBubblePosition(snappedSide, newFraction)
                                        } else {
                                            isDocked = false
                                            dockTimerKey++
                                            manager.triggerScan(
                                                activity = activity,
                                                hostLocX = latestHostLocX,
                                                hostLocY = latestHostLocY,
                                                hostWidth = latestHostSize.width,
                                                hostHeight = latestHostSize.height,
                                            )
                                        }
                                        break
                                    }
                                    val curRoot = (latestBubbleCoords ?: coords).localToRoot(change.position)
                                    val dx = curRoot.x - startRoot.x
                                    val dy = curRoot.y - startRoot.y
                                    if (!dragging && hypot(dx, dy) > touchSlop) {
                                        dragging = true
                                        isDragging = true
                                        isDocked = false
                                        bubbleX = startX
                                        bubbleY = startY
                                    }
                                    if (dragging) {
                                        change.consume()
                                        val maxDragX = (latestHostSize.width.toFloat() - bubbleSizePx)
                                            .coerceAtLeast(0f)
                                        bubbleX = (startX + dx).coerceIn(0f, maxDragX)
                                        bubbleY = BubbleDockMath.clampY(
                                            y = startY + dy,
                                            hostHeight = latestHostSize.height.toFloat(),
                                            bubbleSizePx = bubbleSizePx,
                                            marginPx = bubbleMarginPx,
                                        )
                                    }
                                }
                            } finally {
                                if (dragging && !endedNormally) {
                                    val width = latestHostSize.width.toFloat()
                                    val height = latestHostSize.height.toFloat()
                                    val snappedSide = BubbleDockMath.snapSide(
                                        centerX = latestBubbleX + bubbleSizePx / 2f,
                                        hostWidth = width,
                                    )
                                    val clampedY = BubbleDockMath.clampY(
                                        y = latestBubbleY,
                                        hostHeight = height,
                                        bubbleSizePx = bubbleSizePx,
                                        marginPx = bubbleMarginPx,
                                    )
                                    bubbleSide = snappedSide
                                    bubbleYFraction = BubbleDockMath.yFraction(clampedY, height)
                                    bubbleY = clampedY
                                    bubbleX = BubbleDockMath.expandedX(
                                        snappedSide,
                                        width,
                                        bubbleSizePx,
                                        bubbleMarginPx,
                                    )
                                    isDragging = false
                                    isDocked = false
                                    dockTimerKey++
                                    persistBubblePosition(snappedSide, bubbleYFraction)
                                }
                            }
                        }
                    }
                    .testTag("screen_translate_bubble")
                    .semantics {
                        contentDescription = when {
                            isBusy -> "Hủy dịch khung hình"
                            isActive -> "Tắt lớp dịch khung hình"
                            dockMode -> "Mở nút dịch khung hình"
                            else -> "Dịch khung hình hiện tại"
                        }
                    },
                contentAlignment = visualAlignment,
            ) {
                val visualModifier = Modifier
                    .graphicsLayer {
                        scaleX = animScale
                        scaleY = animScale
                    }
                    .size(
                        width = animWidth.coerceAtLeast(1.dp),
                        height = animHeight.coerceAtLeast(1.dp),
                    )
                    .alpha(animAlpha.coerceIn(0f, 1f))
                    .shadow(if (dockMode) 4.dp else 10.dp, bubbleShape)
                    .clip(bubbleShape)
                    .let { mod ->
                        when {
                            dockMode -> mod.background(DockedTabBg)
                            isActive -> mod
                                .background(ActiveBubbleBg)
                                .border(1.5.dp, AccentOrangeLight, bubbleShape)
                            else -> mod
                                .background(
                                    Brush.linearGradient(listOf(AccentOrangeLight, AccentOrangeDark)),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.45f), bubbleShape)
                        }
                    }

                Box(
                    modifier = visualModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    if (dockMode) {
                        Box(
                            modifier = Modifier
                                .align(
                                    if (bubbleSide == BubbleSide.LEFT) {
                                        Alignment.CenterEnd
                                    } else {
                                        Alignment.CenterStart
                                    },
                                )
                                .padding(vertical = 10.dp)
                                .width(2.5.dp)
                                .height(30.dp)
                                .clip(CircleShape)
                                .background(AccentOrangeLight),
                        )
                        Icon(
                            Icons.Rounded.Translate,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(
                                    start = if (bubbleSide == BubbleSide.RIGHT) 2.5.dp else 0.dp,
                                    end = if (bubbleSide == BubbleSide.LEFT) 2.5.dp else 0.dp,
                                )
                                .size(14.dp),
                            tint = Color.White.copy(alpha = 0.92f),
                        )
                    } else {
                        when {
                            isBusy -> CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.2.dp,
                                color = Color.White,
                            )
                            isActive -> Icon(
                                Icons.Rounded.Close,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = AccentOrangeLight,
                            )
                            else -> Icon(
                                Icons.Rounded.Translate,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}
