// SPDX-License-Identifier: GPL-3.0-only
package com.hongguo.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal enum class PlayerMoreSubview {
    MAIN,
    TIMER,
    TIMER_CUSTOM,
    DANMAKU,
}

private val MoreSheetAccent = Color(0xFFF08058)
private val MoreSheetAccentDeep = Color(0xFFD4522F)
private val MoreSheetCardBg = Color.White.copy(alpha = 0.055f)
private val MoreSheetBorder = Color.White.copy(alpha = 0.08f)
private val MoreSheetTrackBg = Color.Black.copy(alpha = 0.34f)
private val MoreQualityOrder = listOf("", "1080p", "720p", "480p")

private fun moreQualityHint(quality: String): String = when (quality.lowercase(Locale.ROOT)) {
    "1080p" -> "Siêu nét · Chi tiết rõ ràng"
    "720p" -> "HD cân bằng · Tiết kiệm dung lượng"
    "480p" -> "Tiêu chuẩn · Mượt khi mạng yếu"
    else -> "Tự động theo tốc độ mạng"
}

private fun moreQualityShortLabel(quality: String): String =
    if (quality.isEmpty()) "Tự động" else quality.uppercase(Locale.ROOT)

@Composable
internal fun PlayerMoreContent(
    state: HongguoUiState,
    holdSpeed: Float,
    pipSupported: Boolean,
    portraitImmersive: Boolean = false,
    isPortrait: Boolean = true,
    subview: PlayerMoreSubview,
    onSubviewChange: (PlayerMoreSubview) -> Unit,
    onSelectQuality: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onToggleBackgroundPlayback: () -> Unit,
    onToggleAutoPlayNext: () -> Unit,
    onEnterPiP: () -> Unit,
    onCleanScreen: () -> Unit,
    onSleepTimerOff: () -> Unit,
    onSleepTimerEndOfEpisode: () -> Unit,
    onSleepTimerPreset: (Int) -> Unit,
    onSleepTimerCustomDuration: (Int, Int) -> Unit,
    onSleepTimerCustomClock: (Int, Int) -> Unit,
    onSleepTimerFinishEpisodeChange: (Boolean) -> Unit,
    onChangeDanmaku: (com.hongguo.android.danmaku.DanmakuSettings) -> Unit,
    viSubEnabled: Boolean = false,
    onOpenViSubSettings: () -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .testTag("player_more_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (subview) {
            PlayerMoreSubview.MAIN -> MoreMainView(
                state = state,
                holdSpeed = holdSpeed,
                pipSupported = pipSupported,
                portraitImmersive = portraitImmersive,
                isPortrait = isPortrait,
                onOpenTimer = { onSubviewChange(PlayerMoreSubview.TIMER) },
                onOpenDanmaku = { onSubviewChange(PlayerMoreSubview.DANMAKU) },
                onSelectQuality = onSelectQuality,
                onSelectSpeed = onSelectSpeed,
                onToggleBackgroundPlayback = onToggleBackgroundPlayback,
                onToggleAutoPlayNext = onToggleAutoPlayNext,
                onEnterPiP = onEnterPiP,
                onCleanScreen = onCleanScreen,
                viSubEnabled = viSubEnabled,
                onOpenViSubSettings = onOpenViSubSettings,
                onDismiss = onDismiss,
            )
            PlayerMoreSubview.TIMER -> MoreTimerView(
                sleepTimer = state.sleepTimer,
                onBack = { onSubviewChange(PlayerMoreSubview.MAIN) },
                onOff = onSleepTimerOff,
                onEndOfEpisode = onSleepTimerEndOfEpisode,
                onPreset = onSleepTimerPreset,
                onOpenCustom = { onSubviewChange(PlayerMoreSubview.TIMER_CUSTOM) },
                onFinishEpisodeChange = onSleepTimerFinishEpisodeChange,
            )
            PlayerMoreSubview.TIMER_CUSTOM -> MoreTimerCustomView(
                onBack = { onSubviewChange(PlayerMoreSubview.TIMER) },
                onApplyDuration = { h, m ->
                    onSleepTimerCustomDuration(h, m)
                    onSubviewChange(PlayerMoreSubview.TIMER)
                },
                onApplyClock = { h, m ->
                    onSleepTimerCustomClock(h, m)
                    onSubviewChange(PlayerMoreSubview.TIMER)
                },
            )
            PlayerMoreSubview.DANMAKU -> MoreDanmakuView(
                settings = state.danmaku,
                onBack = { onSubviewChange(PlayerMoreSubview.MAIN) },
                onChange = onChangeDanmaku,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun MoreMainView(
    state: HongguoUiState,
    holdSpeed: Float,
    pipSupported: Boolean,
    portraitImmersive: Boolean,
    isPortrait: Boolean,
    onOpenTimer: () -> Unit,
    onOpenDanmaku: () -> Unit,
    onSelectQuality: (String) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onToggleBackgroundPlayback: () -> Unit,
    onToggleAutoPlayNext: () -> Unit,
    onEnterPiP: () -> Unit,
    onCleanScreen: () -> Unit,
    viSubEnabled: Boolean = false,
    onOpenViSubSettings: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val summary = buildString {
        append(moreQualityShortLabel(state.playbackQuality))
        append(" · ")
        append(playbackSpeedLabel(state.playbackSpeed))
        if (state.sleepTimer.isActive) append(" · Hẹn giờ")
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cài đặt thêm", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(summary, color = Color.White.copy(alpha = 0.68f), fontSize = 11.sp, maxLines = 1)
            }
        }
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .clickable(onClickLabel = "Đóng cài đặt khác", onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "Đóng", tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(16.dp))
        }
    }

    // 3x2 Control-Center rounded pill grid
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreActionTile(
                icon = Icons.Rounded.Bedtime,
                label = state.sleepTimer.badgeText ?: "Hẹn giờ tắt",
                active = state.sleepTimer.isActive,
                tag = "player_more_sleep_timer",
                modifier = Modifier.weight(1f),
                onClick = onOpenTimer,
            )
            MoreActionTile(
                icon = Icons.Rounded.Headphones,
                label = if (state.backgroundPlayback) "Đang phát nền" else "Phát nền",
                active = state.backgroundPlayback,
                tag = "player_more_background_playback",
                modifier = Modifier.weight(1f),
                onClick = onToggleBackgroundPlayback,
            )
            MoreActionTile(
                icon = AppIcons.PictureInPicture,
                label = "Cửa sổ nhỏ",
                active = false,
                enabled = pipSupported,
                tag = "player_more_pip",
                modifier = Modifier.weight(1f),
                onClick = { onDismiss(); onEnterPiP() },
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreActionTile(
                icon = Icons.Rounded.Subtitles,
                label = "Đạn mạc",
                active = false,
                showDot = state.danmaku.enabled,
                tag = "player_more_danmaku_settings",
                modifier = Modifier.weight(1f),
                onClick = onOpenDanmaku,
            )
            MoreActionTile(
                icon = Icons.Rounded.OpenInFull,
                label = if (isPortrait) (if (portraitImmersive) "Thoát toàn màn" else "Toàn màn dọc") else "Ẩn giao diện",
                active = isPortrait && portraitImmersive,
                tag = "player_more_clean_screen",
                modifier = Modifier.weight(1f),
                onClick = { onDismiss(); onCleanScreen() },
            )
            MoreActionTile(
                icon = Icons.Rounded.Repeat,
                label = if (state.autoPlayNext) "Tự chuyển tập" else "Tắt chuyển tập",
                active = state.autoPlayNext,
                tag = "player_more_auto_next",
                modifier = Modifier.weight(1f),
                onClick = onToggleAutoPlayNext,
            )
        }
        MoreActionTile(
            icon = Icons.Rounded.Subtitles,
            label = if (viSubEnabled) "Phụ đề Việt (AI) · Đang bật" else "Phụ đề Việt (AI) · Cài đặt",
            active = viSubEnabled,
            showDot = viSubEnabled,
            tag = "player_more_vi_subtitle",
            modifier = Modifier.fillMaxWidth(),
            onClick = onOpenViSubSettings,
        )
    }

    // Quality grouped card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MoreSheetCardBg)
            .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Chất lượng", color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(moreQualityHint(state.playbackQuality), color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MoreSheetTrackBg)
                .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MoreQualityOrder.forEach { quality ->
                val selected = state.playbackQuality == quality
                MoreSegmentItem(
                    text = moreQualityShortLabel(quality),
                    selected = selected,
                    tag = "player_more_quality_${quality.ifEmpty { "auto" }}",
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectQuality(quality) },
                )
            }
        }
    }

    // Speed grouped card (4x2 clean grid covering all 8 PlaybackSpeeds)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MoreSheetCardBg)
            .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Tốc độ phát", color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text("Nhấn giữ màn hình để tạm tua ${playbackSpeedLabel(holdSpeed)}", color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp)
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MoreSheetTrackBg)
                .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PlaybackSpeeds.chunked(4).forEach { rowSpeeds ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowSpeeds.forEach { speed ->
                        MoreSegmentItem(
                            text = playbackSpeedLabel(speed),
                            selected = state.playbackSpeed == speed,
                            tag = "player_more_speed_${playbackSpeedLabel(speed)}",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectSpeed(speed) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreActionTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showDot: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = if (active) MoreSheetAccent.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f)
    val border = if (active) MoreSheetAccent.copy(alpha = 0.42f) else MoreSheetBorder
    val fg = when {
        !enabled -> Color.White.copy(alpha = 0.35f)
        active -> MoreSheetAccent
        else -> Color.White.copy(alpha = 0.88f)
    }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .testTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showDot) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 5.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(MoreSheetAccent)
            )
        }
    }
}

@Composable
private fun MoreSegmentItem(
    text: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .height(32.dp)
            .clip(shape)
            .then(
                if (selected) Modifier.background(Brush.linearGradient(listOf(MoreSheetAccent, MoreSheetAccentDeep)))
                else Modifier
            )
            .testTag(tag)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
private fun MoreTimerView(
    sleepTimer: SleepTimerUiState,
    onBack: () -> Unit,
    onOff: () -> Unit,
    onEndOfEpisode: () -> Unit,
    onPreset: (Int) -> Unit,
    onOpenCustom: () -> Unit,
    onFinishEpisodeChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Quay lại", tint = Color.White.copy(alpha = 0.82f), modifier = Modifier.size(20.dp))
            Text("Quay lại", color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
        }
        Text("Hẹn giờ tắt", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(
            sleepTimer.detailedStatusText,
            color = if (sleepTimer.isActive) MoreSheetAccent else Color.White.copy(alpha = 0.48f),
            fontSize = 11.sp,
            fontWeight = if (sleepTimer.isActive) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MoreSheetCardBg)
            .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
    ) {
        TimerOptionRow("Không bật", "Phát liên tục, không tự dừng", sleepTimer.mode == SleepTimerMode.Off, onOff)
        HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
        TimerOptionRow("Hết tập này thì tắt", "Tự dừng sau khi phát xong tập hiện tại", sleepTimer.mode == SleepTimerMode.EndOfEpisode, onEndOfEpisode)
        SleepTimerRules.PRESET_MINUTES.forEach { mins ->
            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
            val desc = when (mins) {
                15 -> "Phù hợp nghỉ trưa hoặc nghe trước khi ngủ"
                30 -> "Thời lượng gợi ý trước khi ngủ"
                else -> "Phát liền khoảng 20–30 tập"
            }
            TimerOptionRow("$mins phút", desc, sleepTimer.activePresetMinutes == mins) { onPreset(mins) }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
        val customActive = sleepTimer.customLabel != null
        Row(
            Modifier
                .fillMaxWidth()
                .testTag("player_sleep_timer_custom")
                .clickable(onClick = onOpenCustom)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Tùy chỉnh giờ tắt",
                    color = if (customActive) MoreSheetAccent else Color.White.copy(alpha = 0.92f),
                    fontSize = 13.sp,
                    fontWeight = if (customActive) FontWeight.SemiBold else FontWeight.Medium,
                )
                Text(
                    if (customActive) "Đã đặt: ${sleepTimer.customLabel} (còn ${SleepTimerRules.formatCountdown(sleepTimer.remainingSeconds)})"
                    else "Tự chọn đếm ngược hoặc giờ cụ thể",
                    color = if (customActive) MoreSheetAccent.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.48f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (customActive) sleepTimer.customLabel.orEmpty() else "Thiết lập",
                    color = if (customActive) MoreSheetAccent else Color.White.copy(alpha = 0.48f),
                    fontSize = 11.sp,
                )
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = if (customActive) MoreSheetAccent else Color.White.copy(alpha = 0.48f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }

    // Finish current episode after countdown switch card
    val isEndOfEp = sleepTimer.mode == SleepTimerMode.EndOfEpisode
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (isEndOfEp) 0.45f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(MoreSheetCardBg)
            .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Chờ hết tập hiện tại rồi mới tắt", color = Color.White.copy(alpha = 0.92f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(
                when {
                    isEndOfEp -> "Đang chọn「Hết tập này tắt」, không cần bật thêm"
                    sleepTimer.finishCurrentEpisodeAfterCountdown -> "Khi hết giờ, chờ tập này kết thúc rồi mới tạm dừng"
                    else -> "Tạm dừng ngay khi hết đếm ngược"
                },
                color = Color.White.copy(alpha = 0.50f),
                fontSize = 11.sp,
            )
        }
        Switch(
            checked = sleepTimer.finishCurrentEpisodeAfterCountdown,
            onCheckedChange = onFinishEpisodeChange,
            modifier = Modifier.scale(0.85f).testTag("player_sleep_timer_finish_episode"),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MoreSheetAccent,
                uncheckedThumbColor = Color.White.copy(alpha = 0.85f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.20f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.30f),
            ),
        )
    }

    Text(
        "Tự động tạm dừng và lưu tiến độ khi đến giờ hoặc hết tập; nếu đang bật「Phát nền」sẽ đồng thời dừng âm thanh.",
        color = Color.White.copy(alpha = 0.45f),
        fontSize = 11.sp,
        lineHeight = 16.sp,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun TimerOptionRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = if (selected) MoreSheetAccent else Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            Text(subtitle, color = Color.White.copy(alpha = 0.48f), fontSize = 11.sp)
        }
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (selected) MoreSheetAccent else Color.Transparent)
                .border(1.5.dp, if (selected) MoreSheetAccent else Color.White.copy(alpha = 0.28f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun MoreTimerCustomView(
    onBack: () -> Unit,
    onApplyDuration: (Int, Int) -> Unit,
    onApplyClock: (Int, Int) -> Unit,
) {
    var useClock by remember { mutableStateOf(false) }
    var durHours by remember { mutableIntStateOf(0) }
    var durMinutes by remember { mutableIntStateOf(45) }
    var clockHour by remember { mutableIntStateOf(23) }
    var clockMinute by remember { mutableIntStateOf(30) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Quay lại", tint = Color.White.copy(alpha = 0.82f), modifier = Modifier.size(20.dp))
            Text("Quay lại", color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
        }
        Text("Tùy chỉnh giờ tắt", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(44.dp))
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MoreSheetTrackBg)
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MoreSegmentItem("Theo đếm ngược", !useClock, "player_custom_timer_duration", Modifier.weight(1f)) { useClock = false }
        MoreSegmentItem("Theo giờ cụ thể", useClock, "player_custom_timer_clock", Modifier.weight(1f)) { useClock = true }
    }

    val durClamped = SleepTimerRules.clampCustomDuration(durHours, durMinutes)
    val clockPreview = SleepTimerRules.clockDeadline(
        nowWallMs = System.currentTimeMillis(),
        nowElapsedMs = 0L,
        hour = clockHour,
        minute = clockMinute,
    )
    val clockRemMins = (clockPreview.remainingSeconds / 60).coerceAtLeast(1)
    val clockRemStr = if (clockRemMins >= 60) "${clockRemMins / 60} giờ ${clockRemMins % 60} phút" else "$clockRemMins phút"

    if (!useClock) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MoreSheetCardBg)
                .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StepperBox(
                    label = "Giờ",
                    value = "$durHours",
                    onMinus = {
                        durHours = (durHours - 1).coerceAtLeast(0)
                        if (durHours == 0 && durMinutes == 0) durMinutes = 5
                    },
                    onPlus = {
                        durHours = (durHours + 1).coerceAtMost(5)
                        if (durHours == 5) durMinutes = 0
                    },
                    modifier = Modifier.weight(1f),
                )
                StepperBox(
                    label = "Phút",
                    value = String.format(Locale.ROOT, "%02d", durMinutes),
                    onMinus = {
                        val next = SleepTimerRules.clampCustomDuration(durHours, durMinutes - 5)
                        durHours = next.hours; durMinutes = next.minutes
                    },
                    onPlus = {
                        val next = SleepTimerRules.clampCustomDuration(durHours, durMinutes + 5)
                        durHours = next.hours; durMinutes = next.minutes
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Triple(0, 20, "20p"), Triple(0, 45, "45p"), Triple(1, 30, "1.5g"), Triple(2, 0, "2g")).forEach { (h, m, label) ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { durHours = h; durMinutes = m },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    } else {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MoreSheetCardBg)
                .border(1.dp, MoreSheetBorder, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StepperBox(
                    label = "Giờ",
                    value = String.format(Locale.ROOT, "%02d", clockHour),
                    onMinus = { clockHour = (clockHour + 23) % 24 },
                    onPlus = { clockHour = (clockHour + 1) % 24 },
                    modifier = Modifier.weight(1f),
                )
                Text(":", color = Color.White.copy(alpha = 0.55f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                StepperBox(
                    label = "Phút",
                    value = String.format(Locale.ROOT, "%02d", clockMinute),
                    onMinus = {
                        val total = (clockHour * 60 + clockMinute - 5 + 1440) % 1440
                        clockHour = total / 60; clockMinute = total % 60
                    },
                    onPlus = {
                        val total = (clockHour * 60 + clockMinute + 5) % 1440
                        clockHour = total / 60; clockMinute = total % 60
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                "Sẽ tạm dừng lúc ${clockPreview.label} (sau khoảng $clockRemStr)",
                color = Color.White.copy(alpha = 0.58f),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            )
        }
    }

    val durText = if (durClamped.hours > 0) {
        "${durClamped.hours} giờ${if (durClamped.minutes > 0) " ${durClamped.minutes} phút" else ""}"
    } else {
        "${durClamped.totalMinutes} phút"
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(MoreSheetAccent, MoreSheetAccentDeep)))
            .testTag("player_sleep_timer_custom_confirm")
            .clickable {
                if (!useClock) onApplyDuration(durHours, durMinutes)
                else onApplyClock(clockHour, clockMinute)
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (!useClock) "Xác nhận bật (tắt sau $durText)" else "Xác nhận bật (tắt lúc ${clockPreview.label})",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun StepperBox(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.32f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = Color.White.copy(alpha = 0.50f), fontSize = 11.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onMinus),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Remove, contentDescription = "Giảm", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onPlus),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Tăng", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun MoreDanmakuView(
    settings: com.hongguo.android.danmaku.DanmakuSettings,
    onBack: () -> Unit,
    onChange: (com.hongguo.android.danmaku.DanmakuSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onBack)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Quay lại", tint = Color.White.copy(alpha = 0.82f), modifier = Modifier.size(20.dp))
            Text("Quay lại", color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
        }
        Text("Cài đặt đạn mạc", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Xong",
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 13.sp,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
    DanmakuSettingsPanel(settings, onChange, scrollable = false)
}
