package com.hongguo.android.screentranslate

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private val AccentOrange = Color(0xFFFF6A2A)
private val OverlayBg = Color(0xFA15151A)
private val PanelBg = Color(0xFF1A1A20)
private val PanelCardBg = Color(0xFF24242D)
private val ScrollDismissThresholdPx = 24f

/**
 * Self-contained root wrapper providing an in-app draggable translation bubble,
 * on-demand positioned overlay, and fallback list panel.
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

    val settingsStore = remember(activity.applicationContext) {
        SubtitleSettingsStore(activity.applicationContext)
    }
    val cache = remember(activity.applicationContext) {
        UiTranslationCache(File(activity.applicationContext.cacheDir, "screen_translate"))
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

    LaunchedEffect(screenKey) {
        manager.onScreenChanged()
    }

    LaunchedEffect(uiState.message, uiState.status) {
        if (uiState.message != null) {
            delay(3500L)
            manager.consumeMessage()
        }
    }

    val bubbleSizeDp = 46.dp
    val bubbleMarginDp = 12.dp
    val bubbleSizePx = with(density) { bubbleSizeDp.toPx() }
    val bubbleMarginPx = with(density) { bubbleMarginDp.toPx() }

    var bubbleX by remember { mutableFloatStateOf(-1f) }
    var bubbleY by remember { mutableFloatStateOf(-1f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val viewLoc = IntArray(2)
                localView.getLocationOnScreen(viewLoc)
                val posInWindow = coords.positionInWindow()
                hostLoc[0] = (viewLoc[0] + posInWindow.x).roundToInt()
                hostLoc[1] = (viewLoc[1] + posInWindow.y).roundToInt()
                hostSize = coords.size
                if (bubbleX < 0f && hostSize.width > 0) {
                    bubbleX = (hostSize.width - bubbleSizePx - bubbleMarginPx).coerceAtLeast(bubbleMarginPx)
                    bubbleY = (hostSize.height * 0.72f).coerceIn(
                        bubbleMarginPx,
                        (hostSize.height - bubbleSizePx - bubbleMarginPx).coerceAtLeast(bubbleMarginPx),
                    )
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
                        val singleLineSource = item.hostBounds.height < 56
                        val maxChipWidth = if (singleLineSource) {
                            wDp.coerceAtLeast(100.dp)
                        } else {
                            wDp.coerceAtLeast(72.dp)
                        }
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(x, y) }
                                .widthIn(min = wDp.coerceAtLeast(28.dp), max = maxChipWidth)
                                .heightIn(min = hDp.coerceAtLeast(18.dp))
                                .clip(RoundedCornerShape(6.dp))
                                .background(OverlayBg)
                                .border(0.75.dp, AccentOrange.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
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

        // Top floating control bar while overlay is active.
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
                    .shadow(8.dp, CircleShape)
                    .border(1.dp, AccentOrange.copy(alpha = 0.65f), CircleShape)
                    .testTag("screen_translate_controls"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cacheSuffix = if (uiState.cacheHitCount > 0 && uiState.translatedCount == 0) " · Cache" else ""
                    Text(
                        text = "Đã dịch ${uiState.items.size} mục$cacheSuffix",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { manager.toggleFallbackPanel(true) }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("screen_translate_fallback_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, null, Modifier.size(14.dp), tint = Color.White)
                        Text("Danh sách", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(AccentOrange)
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
                            Column {
                                Text(
                                    text = "Danh sách dịch khung hình",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${uiState.items.size} mục · Cache: ${uiState.cacheHitCount} · Mới dịch: ${uiState.translatedCount}",
                                    color = Color.White.copy(alpha = 0.62f),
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
                                            color = AccentOrange.copy(alpha = 0.9f),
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

        // Draggable in-app floating bubble (hidden inside fullscreen video player).
        if (!hideBubble && !uiState.fallbackPanelVisible && bubbleX >= 0f && bubbleY >= 0f) {
            val isBusy = uiState.status == ScreenTranslateStatus.SCANNING ||
                uiState.status == ScreenTranslateStatus.TRANSLATING
            val isActive = uiState.overlayVisible
            Box(
                modifier = Modifier
                    .offset { IntOffset(bubbleX.roundToInt(), bubbleY.roundToInt()) }
                    .size(bubbleSizeDp)
                    .shadow(8.dp, CircleShape)
                    .clip(CircleShape)
                    .background(if (isActive) Color(0xEE1F1F27) else AccentOrange)
                    .border(1.5.dp, if (isActive) AccentOrange else Color.White.copy(alpha = 0.72f), CircleShape)
                    .pointerInput(hostSize) {
                        detectDragGestures(
                            onDragEnd = {
                                if (hostSize.width > 0) {
                                    val center = bubbleX + bubbleSizePx / 2f
                                    val snapLeft = center < hostSize.width / 2f
                                    bubbleX = if (snapLeft) {
                                        bubbleMarginPx
                                    } else {
                                        (hostSize.width - bubbleSizePx - bubbleMarginPx).coerceAtLeast(bubbleMarginPx)
                                    }
                                }
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            val maxX = (hostSize.width - bubbleSizePx - bubbleMarginPx).coerceAtLeast(bubbleMarginPx)
                            val maxY = (hostSize.height - bubbleSizePx - bubbleMarginPx).coerceAtLeast(bubbleMarginPx)
                            bubbleX = (bubbleX + dragAmount.x).coerceIn(bubbleMarginPx, maxX)
                            bubbleY = (bubbleY + dragAmount.y).coerceIn(bubbleMarginPx, maxY)
                        }
                    }
                    .clickable {
                        manager.triggerScan(
                            activity = activity,
                            hostLocX = hostLoc[0],
                            hostLocY = hostLoc[1],
                            hostWidth = hostSize.width,
                            hostHeight = hostSize.height,
                        )
                    }
                    .testTag("screen_translate_bubble")
                    .semantics {
                        contentDescription = when {
                            isBusy -> "Hủy dịch khung hình"
                            isActive -> "Tắt lớp dịch khung hình"
                            else -> "Dịch khung hình hiện tại"
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isBusy -> CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                    isActive -> Icon(
                        Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = AccentOrange,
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
