package com.hongguo.android.subtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.hongguo.subengine.pipeline.EpisodeSubtitleSnapshot
import com.hongguo.subengine.pipeline.PipelineState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * In-player Vietnamese subtitle overlay synchronized directly to [ExoPlayer.getCurrentPosition].
 *
 * - Supports direct vertical drag right on the subtitle box to position it over Chinese hardsubs.
 * - Leaves the rest of the video surface untouched so player tap/double-tap/seek gestures still work.
 * - Updates immediately on seek via [Player.Listener.onPositionDiscontinuity] and polls at 80ms.
 */
@Composable
internal fun VietnameseSubtitleOverlay(
    player: ExoPlayer,
    snapshot: EpisodeSubtitleSnapshot,
    settings: SubtitleSettings,
    onBottomOffsetCommit: (Float) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!settings.enabled) return

    var positionMs by remember(player) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var dragging by remember { mutableStateOf(false) }
    var liveBottomOffset by remember(settings.bottomOffsetPercent) {
        mutableFloatStateOf(settings.bottomOffsetPercent.coerceIn(0.01f, 0.75f))
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                positionMs = newPosition.positionMs.coerceAtLeast(0L)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            delay(80L)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val maxHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val bottomPad = maxHeight * liveBottomOffset.coerceIn(0.01f, 0.75f)
        val activeCues = remember(snapshot.track, positionMs) {
            snapshot.track?.activeSegmentsAt(positionMs)
                ?.mapNotNull { it.translatedText?.takeIf(String::isNotBlank) }
                .orEmpty()
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = bottomPad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!settings.isConfigured) {
                StatusChip(
                    text = "Phụ đề Việt: Chưa nhập API Key (bấm để cấu hình)",
                    onClick = onOpenSettings,
                )
            } else if (activeCues.isNotEmpty()) {
                if (dragging) {
                    StatusChip(text = "Kéo để đặt vị trí sub · ${(liveBottomOffset * 100).roundToInt()}%")
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = settings.backdropAlpha))
                        .then(
                            if (dragging) {
                                Modifier.border(1.5.dp, Color(0xFFF08058), RoundedCornerShape(8.dp))
                            } else {
                                Modifier
                            },
                        )
                        .pointerInput(maxHeightPx) {
                            detectDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = {
                                    dragging = false
                                    onBottomOffsetCommit(liveBottomOffset)
                                },
                                onDragCancel = {
                                    dragging = false
                                    onBottomOffsetCommit(liveBottomOffset)
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val deltaPercent = -dragAmount.y / maxHeightPx
                                    liveBottomOffset = (liveBottomOffset + deltaPercent).coerceIn(0.01f, 0.75f)
                                },
                            )
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = activeCues.joinToString("\n"),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        style = TextStyle(
                            fontSize = settings.fontSizeSp.sp,
                            lineHeight = (settings.fontSizeSp * 1.35f).sp,
                            fontWeight = FontWeight.SemiBold,
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.9f),
                                offset = Offset(1f, 1f),
                                blurRadius = 4f,
                            ),
                        ),
                    )
                }
            } else {
                val statusLabel = when (snapshot.state) {
                    PipelineState.EXTRACTING -> "Đang tách audio..."
                    PipelineState.TRANSCRIBING -> "Đang nhận diện thoại Trung (ASR)..."
                    PipelineState.TRANSLATING -> "Đang dịch phụ đề tiếng Việt..."
                    PipelineState.PARTIAL -> if (snapshot.errorMessage != null) {
                        "Dịch 1 phần (${snapshot.completedBatches}/${snapshot.totalBatches}) · Lỗi: ${snapshot.errorMessage}"
                    } else null
                    PipelineState.FAILED -> "Lỗi phụ đề: ${snapshot.errorMessage ?: "Không rõ"} (bấm cấu hình)"
                    PipelineState.NOT_STARTED, PipelineState.READY -> null
                }
                if (statusLabel != null) {
                    StatusChip(
                        text = statusLabel,
                        onClick = if (snapshot.state == PipelineState.FAILED) onOpenSettings else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusChip(
    text: String,
    onClick: (() -> Unit)? = null,
) {
    val mod = Modifier
        .clip(RoundedCornerShape(999.dp))
        .background(Color.Black.copy(alpha = 0.65f))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 12.dp, vertical = 5.dp)

    Box(modifier = mod) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
        )
    }
}
