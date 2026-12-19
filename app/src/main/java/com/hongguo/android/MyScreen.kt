package com.hongguo.android

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hongguo.account.AccountSection
import com.hongguo.account.AccountState
import com.hongguo.tv.DisplayMode
import com.hongguo.tv.TvMode
import com.hongguo.tv.findActivity
import kotlinx.coroutines.launch

@Composable
internal fun MyScreen(
    state: HongguoUiState,
    model: HongguoViewModel,
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onOpenAccountSection: (AccountSection) -> Unit,
    accountName: String? = null,
    accountStatus: String = "Đăng nhập để xem yêu thích, lịch sử & hẹn xem",
    accountAvatar: String? = null,
    accountSignedIn: Boolean = false,
) {
    val openSettings = { model.selectTab(AppTab.SETTINGS) }
    val openAbout = { model.selectTab(AppTab.ABOUT) }
    val openLocalFavorites = { model.selectTab(AppTab.LOCAL_FAVORITES) }

    val navClearance = LocalNavClearance.current
    val accountCard: @Composable () -> Unit = {
        RefinedAccountCard(
            accountName = accountName,
            accountStatus = accountStatus,
            accountAvatar = accountAvatar,
            signedIn = accountSignedIn,
            onAccount = { onOpenAccountSection(AccountSection.FAVORITES) },
            onOpenAccountSection = onOpenAccountSection,
        )
    }
    val bento: @Composable () -> Unit = {
        MyBentoSection(
            latest = state.history.firstOrNull(),
            favoriteCount = state.chaseFavorites.size,
            historyCount = state.history.size,
            onContinue = { entry ->
                if (entry != null) model.openLibrary(entry) else model.selectTab(AppTab.HOME)
            },
            onFavorites = openLocalFavorites,
            onHistory = model::openPlayHistory,
        )
    }
    val menu: @Composable (Modifier) -> Unit = { menuModifier ->
        MyMainMenuCard(
            themeLabel = state.themeStyle.label,
            updateState = updateState,
            onSettings = openSettings,
            onAbout = openAbout,
            onQuickUpdate = updateModel::checkForUpdates,
            modifier = menuModifier,
        )
    }

    // 横屏：账号卡与快捷数据在左，设置菜单在右；竖屏仍是原来的一整列。
    if (isWideLayout()) {
        val density = LocalDensity.current
        // 右栏只有一张菜单卡，跟左栏的账号卡保持同高。
        var accountCardHeight by remember { mutableStateOf(0.dp) }
        Box(Modifier.fillMaxSize().testTag("my_screen")) {
        WarmTwoPane(
            left = {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.onSizeChanged { accountCardHeight = with(density) { it.height.toDp() } }) {
                        accountCard()
                    }
                    bento()
                }
            },
            rightScroll = true,
            right = {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navClearance),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    menu(if (accountCardHeight > 0.dp) Modifier.heightIn(min = accountCardHeight) else Modifier)
                }
            },
        )
        }
    } else {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("my_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        accountCard()
        bento()
        menu(Modifier)
    }
    }
}

@Composable
private fun RefinedAccountCard(
    accountName: String?,
    accountStatus: String,
    accountAvatar: String?,
    signedIn: Boolean,
    onAccount: () -> Unit,
    onOpenAccountSection: (AccountSection) -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(AccountCardStart, AccountCardEnd)))
            .border(1.dp, AccountCardBorder, shape),
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.TopEnd) {
            Box(
                Modifier.offset(x = 28.dp, y = (-32).dp).size(136.dp)
                    .background(Brush.radialGradient(listOf(AccountCardGlow, Color.Transparent))),
            )
            Image(
                painter = painterResource(R.drawable.ic_logo),
                contentDescription = null,
                modifier = Modifier.offset(x = 12.dp, y = (-12).dp).size(84.dp).alpha(0.05f),
            )
        }

        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("my_account_card")
                    .clickable(onClick = onAccount)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (signedIn) SoftOrange else Cream)
                        .border(if (signedIn) 1.5.dp else 1.dp, if (signedIn) AccentBorder else Line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (signedIn) {
                        val initial = accountName?.trim()?.firstOrNull()?.toString() ?: "H"
                        Text(initial, color = AccentInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(AppIcons.Person, null, Modifier.size(24.dp), tint = Muted)
                    }
                    AccountAvatarImage(accountAvatar)
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = accountName ?: "Đăng nhập tài khoản Hongguo",
                        color = Ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (signedIn) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(StatusOk))
                        }
                        Text(
                            text = accountStatus,
                            color = Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = if (signedIn) Cream else SoftOrange,
                ) {
                    Text(
                        text = if (signedIn) "Tài khoản" else "Đăng nhập",
                        color = if (signedIn) Ink else AccentInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            if (signedIn) {
                HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 16.dp))
                AccountShortcut("Hẹn xem của tôi", Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("my_reservations")) {
                    onOpenAccountSection(AccountSection.RESERVATIONS)
                }
            }
        }
    }
}

@Composable
private fun AccountShortcut(label: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier.clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f), color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Icon(AppIcons.ChevronRight, null, modifier = Modifier.size(16.dp), tint = Muted)
    }
}

@Composable
internal fun AccountQuickStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Ink,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(value, color = valueColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun MyBentoSection(
    latest: LibraryEntry?,
    favoriteCount: Int,
    historyCount: Int,
    onContinue: (LibraryEntry?) -> Unit,
    onFavorites: () -> Unit,
    onHistory: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val posterWidth = minOf((maxWidth - 10.dp) * 7f / 12f, 168.dp)
        val titleLines = if (posterWidth < 132.dp * LocalDensity.current.fontScale) 3 else 2
        Row(Modifier.fillMaxWidth().height(posterWidth / DramaPosterRatio), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ContinueWatchingCard(latest, titleLines, Modifier.width(posterWidth), onClick = { onContinue(latest) })
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BentoStatTile(
                    label = "Yêu thích",
                    count = favoriteCount,
                    icon = AppIcons.Star,
                    iconTint = AccentInk,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("my_favorites"),
                    onClick = onFavorites,
                )
                BentoStatTile(
                    label = "Lịch sử xem",
                    count = historyCount,
                    icon = AppIcons.History,
                    iconTint = StatusBlue,
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("my_history"),
                    onClick = onHistory,
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(latest: LibraryEntry?, titleLines: Int, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val progress = latest?.completedCaption ?: when {
        latest == null -> "Ra trang chủ tìm phim hay"
        latest.episodeIndex > 0 && latest.card.episodeCount > 0 -> {
            val percent = (100L * latest.episodeIndex / latest.card.episodeCount).coerceIn(1L, 100L)
            "Tập ${latest.episodeIndex} · Đã xem $percent%"
        }
        latest.episodeIndex > 0 -> "Tập ${latest.episodeIndex} · ${libraryPositionLabel(latest.positionMs)}"
        latest.positionMs > 0 -> "Đã xem ${libraryPositionLabel(latest.positionMs)}"
        else -> "Xem phim"
    }
    Box(
        modifier.fillMaxHeight().clip(shape)
            .background(CardSurface)
            .border(1.dp, Line, shape)
            .testTag("my_continue_watching")
            .clickable(role = Role.Button, onClickLabel = if (latest == null) "Về trang chủ" else "Mở chi tiết phim", onClick = onClick),
    ) {
        if (latest != null) {
            Cover(latest.card.cover, latest.card.title, Modifier.matchParentSize().testTag("my_continue_poster"))
        } else {
            Box(Modifier.matchParentSize().background(SoftOrange).padding(bottom = 48.dp), contentAlignment = Alignment.Center) {
                Icon(AppIcons.PlayCircle, null, modifier = Modifier.size(36.dp), tint = AccentInk)
            }
        }
        Column(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(
                    0f to Color.Transparent,
                    .25f to Color.Black.copy(alpha = .68f),
                    1f to Color.Black.copy(alpha = .91f),
                ))
                .padding(start = 11.dp, end = 11.dp, top = 32.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            PosterCaption("Xem tiếp", 10.sp, 12.sp, Color(0xFFFFCEB6), FontWeight.SemiBold)
            PosterCaption(
                latest?.card?.title ?: "Chưa có lịch sử xem", 13.sp, 20.sp, Color.White, FontWeight.Bold,
                maxLines = titleLines, modifier = Modifier.weight(1f, fill = false),
            )
            PosterCaption(progress, 10.sp, 12.sp, Color.White.copy(alpha = .9f))
            if (latest != null) WatchProgress(latest, Modifier.padding(top = 3.dp),
                track = Color.White.copy(alpha = .32f), fill = Color(0xFFFF896D))
        }
    }
}

@Composable
private fun PosterCaption(
    text: String, minSize: TextUnit, maxSize: TextUnit, color: Color,
    weight: FontWeight = FontWeight.Normal, maxLines: Int = 1, modifier: Modifier = Modifier,
) {
    BasicText(
        text, modifier,
        style = LocalTextStyle.current.copy(color = color, fontWeight = weight, lineHeight = 1.18.em, letterSpacing = 0.sp),
        autoSize = TextAutoSize.StepBased(minSize, maxSize, 1.sp),
        maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun BentoStatTile(
    label: String,
    count: Int,
    icon: ImageVector,
    iconTint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .border(1.dp, Line, shape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        color = CardSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), tint = iconTint)
                Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp), tint = Muted)
            }
            Spacer(Modifier.height(6.dp))
            Text(label, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$count bộ", color = Muted, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** Only two entries on 我的: 软件设置 and 关于软件. */
@Composable
private fun MyMainMenuCard(
    themeLabel: String,
    updateState: UpdateUiState,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
    onQuickUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    val update = updateState.update
    Surface(
        shape = shape,
        color = CardSurface,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, Line, shape),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("my_settings")
                    .clickable(onClick = onSettings)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Cream),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Settings, null, Modifier.size(19.dp), tint = Ink)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Cài đặt ứng dụng", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Giao diện · Phát phim · Tài khoản · Bộ nhớ", color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(themeLabel, color = Muted, fontSize = 12.sp, maxLines = 1)
                Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
            }

            HorizontalDivider(
                color = Line.copy(alpha = 0.55f),
                modifier = Modifier.padding(start = 64.dp, end = 16.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("my_about")
                    .clickable(onClick = onAbout)
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Cream),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.Info, null, Modifier.size(19.dp), tint = Ink)
                    }
                    if (update != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 2.dp, y = (-2).dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Orange)
                                .border(1.5.dp, CardSurface, CircleShape),
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Giới thiệu", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    val pct = updateState.downloadProgress?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
                    Text(
                        text = when {
                            updateState.downloading -> if (pct != null) "Đang tải cập nhật $pct%" else "Đang tải cập nhật…"
                            updateState.downloadedFile != null && update != null -> "v${update.versionName} đã tải xong · Bấm để cài"
                            update != null -> "Có bản mới v${update.versionName} · Phiên bản & giấy phép"
                            else -> "Hongguo VN v${BuildConfig.VERSION_NAME} · Kiểm tra cập nhật"
                        },
                        color = Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (updateState.downloading) {
                    val pct = updateState.downloadProgress?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
                    Surface(
                        shape = CircleShape,
                        color = SoftOrange,
                        modifier = Modifier
                            .testTag("my_update_badge")
                            .clickable(onClick = onQuickUpdate),
                    ) {
                        Text(
                            text = if (pct != null) "Tải $pct%" else "Đang tải",
                            color = AccentInk,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                } else if (updateState.downloadedFile != null && update != null) {
                    Surface(
                        shape = CircleShape,
                        color = StatusOkSoft,
                        modifier = Modifier
                            .testTag("my_update_badge")
                            .clickable(onClick = onQuickUpdate),
                    ) {
                        Text(
                            text = "Chờ cài",
                            color = StatusOk,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                } else if (update != null) {
                    Surface(
                        shape = CircleShape,
                        color = SoftOrange,
                        modifier = Modifier
                            .testTag("my_update_badge")
                            .clickable(onClick = onQuickUpdate),
                    ) {
                        Text(
                            text = "Bản mới ${update.versionName}",
                            color = AccentInk,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                } else {
                    Text("v${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 12.sp, maxLines = 1)
                }
                Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
            }
        }
    }
}

@Composable
internal fun PageHeader(title: String, backLabel: String, backTag: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag(backTag)) {
            Icon(AppIcons.ArrowBack, backLabel, tint = Ink)
        }
        Text(title, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

/** 软件设置: 4 grouped destinations (外观设置 / 播放设置 / 账号设置 / 存储设置), no footer caption. */
@Composable
internal fun SystemSettingsScreen(
    state: HongguoUiState,
    accountState: AccountState = AccountState(),
    onAppearance: () -> Unit,
    onPlayback: () -> Unit,
    onAccount: () -> Unit,
    onStorage: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { cacheBytes = CacheStorage.measure(context).totalBytes }

    val navClearance = LocalNavClearance.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageHeader("Cài đặt ứng dụng", "Quay lại Của tôi", "settings_back", onBack)
        val shape = RoundedCornerShape(22.dp)
        Surface(
            shape = shape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, shape),
        ) {
            Column {
                SettingsHubRow(
                    title = "Giao diện",
                    subtitle = "Chủ đề, chế độ sáng/tối, thanh điều hướng & TV",
                    pill = state.themeStyle.label,
                    icon = AppIcons.Palette,
                    iconBg = SoftOrange,
                    iconTint = AccentInk,
                    tag = "settings_theme",
                    onClick = onAppearance,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                )
                SettingsHubRow(
                    title = "Phát phim",
                    subtitle = "Chuyển tập, PiP, chất lượng, tốc độ, đạn mạc & cử chỉ",
                    pill = playbackSpeedLabel(state.playbackSpeed),
                    icon = AppIcons.PlayCircle,
                    iconBg = StatusBlueSoft,
                    iconTint = StatusBlue,
                    tag = "settings_playback",
                    onClick = onPlayback,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                )
                SettingsHubRow(
                    title = "Tài khoản",
                    subtitle = "Đăng nhập, đồng bộ tiến độ & quản lý đám mây",
                    pill = accountSettingsStatusPill(accountState),
                    icon = AppIcons.ManageAccounts,
                    iconBg = StatusWarnSoft,
                    iconTint = StatusWarn,
                    tag = "settings_account",
                    onClick = onAccount,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(start = 68.dp, end = 16.dp),
                )
                SettingsHubRow(
                    title = "Bộ nhớ & Cache",
                    subtitle = "Xem dung lượng bộ nhớ đệm và dọn dẹp",
                    pill = cacheBytes?.let(CacheStorage::formatBytes) ?: "Đang tính…",
                    icon = AppIcons.Storage,
                    iconBg = StatusOkSoft,
                    iconTint = StatusOk,
                    tag = "settings_storage",
                    onClick = onStorage,
                )
            }
        }
    }
}

@Composable
private fun SettingsHubRow(
    title: String,
    subtitle: String,
    pill: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(20.dp), tint = iconTint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Surface(shape = CircleShape, color = Cream) {
            Text(
                text = pill,
                color = Ink,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            )
        }
        Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
    }
}

/** 外观设置: 主题样式 + 外观模式 + 底栏样式. Preserves theme_screen / theme_option_* / theme_mode_* / settings_navbar_* tags. */
@Composable
internal fun ThemeStyleScreen(state: HongguoUiState, model: HongguoViewModel, onBack: () -> Unit) {
    val cardShape = RoundedCornerShape(22.dp)
    val navClearance = LocalNavClearance.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("theme_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader("Giao diện", "Quay lại Cài đặt", "theme_back", onBack)
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Kiểu chủ đề", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(state.themeStyle.label, color = AccentInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppThemeStyle.entries.forEach { style ->
                        ThemeOption(
                            style = style,
                            selected = state.themeStyle == style,
                            modifier = Modifier.weight(1f),
                            previewDark = LocalHongguoPalette.current.isDark,
                        ) {
                            model.setThemeStyle(style)
                        }
                    }
                }
                Text(
                    text = state.themeStyle.summary,
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                )
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Chế độ sáng/tối", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                val current = state.themeMode.orDefaultFor(state.themeStyle)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Cream)
                        .padding(4.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        val selected = current == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) CardSurface else Color.Transparent)
                                .selectable(selected = selected, role = Role.RadioButton) { model.setThemeMode(mode) }
                                .testTag("theme_mode_${mode.key}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = mode.label,
                                color = if (selected) AccentInk else Muted,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }
                Text(
                    text = "Cả 3 chủ đề đều hỗ trợ Sáng & Tối; giao diện lướt phim tối luôn giữ nền tối.",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                )
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            NavBarStyleSetting(state.navBarStyle, model::setNavBarStyle)
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            DisplayModeSetting()
        }
    }
}

@Composable
internal fun PlaybackSettingsScreen(state: HongguoUiState, model: HongguoViewModel, onBack: () -> Unit) {
    val cardShape = RoundedCornerShape(22.dp)
    val navClearance = LocalNavClearance.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("playback_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader("Phát phim", "Quay lại Cài đặt", "playback_back", onBack)
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column {
                SettingSwitch(
                    title = "Tự động phát tập tiếp theo",
                    subtitle = "Tự chuyển tập khi hết tập hiện tại, hoặc vuốt lên/xuống",
                    checked = state.autoPlayNext,
                    tag = "settings_autoplay",
                    onChange = model::setAutoPlayNext,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                SettingSwitch(
                    title = "Tải trước tập tiếp theo",
                    subtitle = "Chuẩn bị sẵn dữ liệu tập sau, tắt để tiết kiệm dung lượng",
                    checked = state.preloadNext,
                    tag = "settings_preload",
                    onChange = model::setPreloadNext,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                SettingSwitch(
                    title = "Tự bật cửa sổ nhỏ (PiP) khi thoát",
                    subtitle = "Tiếp tục xem trong cửa sổ nổi khi quay về màn hình chính",
                    checked = state.autoPictureInPicture,
                    tag = "settings_auto_pip",
                    onChange = model::setAutoPictureInPicture,
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                SettingSwitch(
                    title = "Phát nền (nghe khi tắt màn hình)",
                    subtitle = "Tiếp tục phát âm thanh khi thoát ứng dụng hoặc khóa màn hình",
                    checked = state.backgroundPlayback,
                    tag = "settings_background_playback",
                    onChange = model::setBackgroundPlayback,
                )
                SettingSwitch(
                    title = "Ẩn thanh trạng thái khi xem dọc",
                    subtitle = "Tự ẩn giờ & pin ở cạnh trên khi xem dọc; có thể chụm/phóng 2 ngón để bật tắt",
                    checked = state.portraitHideStatusBar,
                    tag = "settings_portrait_hide_status_bar",
                    onChange = model::setPortraitHideStatusBar,
                )
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Chất lượng mặc định", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Mặc định tự động; nếu tập không có mức đã chọn sẽ tự khớp mức gần nhất",
                            color = Muted,
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                        )
                    }
                    Text(
                        text = playbackQualityLabel(state.playbackQuality),
                        color = AccentInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaybackQualities.forEach { quality ->
                        val selected = state.playbackQuality == quality
                        val label = playbackQualityLabel(quality)
                        val tagId = quality.ifEmpty { "auto" }
                        val chipShape = RoundedCornerShape(12.dp)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(chipShape)
                                .background(if (selected) SoftOrange else Canvas)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) Orange else Color.Transparent,
                                    shape = chipShape,
                                )
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    model.setDefaultPlaybackQuality(quality)
                                }
                                .testTag("settings_quality_$tagId"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) AccentInk else Ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Tốc độ phát mặc định", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = playbackSpeedLabel(state.playbackSpeed),
                        color = AccentInk,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlaybackSpeeds.chunked(4).forEach { row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { speed ->
                                val selected = state.playbackSpeed == speed
                                val label = playbackSpeedLabel(speed)
                                val chipShape = RoundedCornerShape(12.dp)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 40.dp)
                                        .clip(chipShape)
                                        .background(if (selected) SoftOrange else Canvas)
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) Orange else Color.Transparent,
                                            shape = chipShape,
                                        )
                                        .selectable(selected = selected, role = Role.RadioButton) {
                                            model.setPlaybackSpeed(speed)
                                        }
                                        .testTag("settings_speed_$label"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) AccentInk else Ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            SettingSwitch(
                title = "Mặc định bật đạn mạc chính thức",
                subtitle = "Vẫn có thể chỉnh vùng hiển thị, cỡ chữ và độ mờ trong màn hình phát",
                checked = state.danmaku.enabled,
                tag = "settings_danmaku",
                onChange = model::setDanmakuEnabled,
            )
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape)
                .testTag("settings_gestures_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Cử chỉ màn hình ngang", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Mặc định vuốt lên/xuống hai bên để chuyển tập. Có thể tùy chỉnh riêng từng bên.",
                        color = Muted,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                    )
                }
                PlaybackGestureOptionGroup(
                    title = "Vuốt dọc bên trái",
                    currentLabel = state.playerGestures.leftVertical.label,
                    options = LandscapeVerticalGesture.entries,
                    selected = state.playerGestures.leftVertical,
                    labelOf = { it.label },
                    tagOf = { "settings_gesture_left_${it.key}" },
                    onSelect = model::setLandscapeLeftGesture,
                )
                HorizontalDivider(color = Line.copy(alpha = 0.55f))
                PlaybackGestureOptionGroup(
                    title = "Vuốt dọc bên phải",
                    currentLabel = state.playerGestures.rightVertical.label,
                    options = LandscapeVerticalGesture.entries,
                    selected = state.playerGestures.rightVertical,
                    labelOf = { it.label },
                    tagOf = { "settings_gesture_right_${it.key}" },
                    onSelect = model::setLandscapeRightGesture,
                )
                HorizontalDivider(color = Line.copy(alpha = 0.55f))
                PlaybackGestureOptionGroup(
                    title = "Vuốt ngang trái/phải",
                    currentLabel = state.playerGestures.horizontal.label,
                    options = LandscapeHorizontalGesture.entries,
                    selected = state.playerGestures.horizontal,
                    labelOf = { it.label },
                    tagOf = { "settings_gesture_horizontal_${it.key}" },
                    onSelect = model::setLandscapeHorizontalGesture,
                )
                Text(
                    text = "Nhấn giữ màn hình để tua nhanh tạm thời, thả tay để về tốc độ cũ.",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun <T> PlaybackGestureOptionGroup(
    title: String,
    currentLabel: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    tagOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(currentLabel, color = AccentInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val chipShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(chipShape)
                        .background(if (isSelected) SoftOrange else Canvas)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) Orange else Color.Transparent,
                            shape = chipShape,
                        )
                        .selectable(selected = isSelected, role = Role.RadioButton) {
                            onSelect(option)
                        }
                        .testTag(tagOf(option)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(option),
                        color = if (isSelected) AccentInk else Ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 存储设置: 实时展示视频/封面/更新包缓存占用并支持单项与一键清理. */
@Composable
internal fun StorageSettingsScreen(
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf(CacheSnapshot()) }
    var loading by remember { mutableStateOf(true) }
    var clearing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        snapshot = CacheStorage.measure(context)
        loading = false
    }

    fun clearSingle(category: CacheCategory, label: String) {
        if (clearing) return
        if (category == CacheCategory.UPDATES && updateState.downloading) {
            feedback = "Đang tải gói cập nhật, tạm thời không thể xóa"
            return
        }
        val before = when (category) {
            CacheCategory.MEDIA -> snapshot.mediaBytes
            CacheCategory.IMAGE -> snapshot.imageBytes
            CacheCategory.UPDATES -> snapshot.updatesBytes
        }
        if (before <= 0L) return
        clearing = true
        scope.launch {
            snapshot = CacheStorage.clear(context, category, allowUpdatesCleanup = !updateState.downloading)
            if (category == CacheCategory.UPDATES && !updateState.downloading) {
                updateModel.clearDownloadedFile()
            }
            feedback = "Đã xóa $label (giải phóng ${CacheStorage.formatBytes(before)})"
            clearing = false
        }
    }

    fun clearAll() {
        if (clearing || snapshot.totalBytes <= 0L) return
        val before = snapshot.totalBytes
        clearing = true
        scope.launch {
            val allowUpdates = !updateState.downloading
            snapshot = CacheStorage.clearAll(context, allowUpdatesCleanup = allowUpdates)
            if (allowUpdates) updateModel.clearDownloadedFile()
            val freed = (before - snapshot.totalBytes).coerceAtLeast(0L)
            feedback = if (allowUpdates) "Đã xóa toàn bộ bộ nhớ đệm (giải phóng ${CacheStorage.formatBytes(freed)})"
            else "Đã xóa cache video & ảnh, bỏ qua gói cập nhật đang tải"
            clearing = false
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val navClearance = LocalNavClearance.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("storage_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader("Bộ nhớ & Cache", "Quay lại Cài đặt", "storage_back", onBack)
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Dung lượng bộ nhớ đệm", color = Muted, fontSize = 12.sp)
                        Text(
                            text = if (loading) "Đang tính…" else CacheStorage.formatBytes(snapshot.totalBytes),
                            color = Ink,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Surface(shape = CircleShape, color = Cream) {
                        Text(
                            text = if (snapshot.totalBytes > 0L) "Có thể xóa an toàn" else "Bộ nhớ sạch",
                            color = Muted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                // 3-segment proportional bar
                val total = snapshot.totalBytes.coerceAtLeast(1L).toFloat()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(Cream),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (snapshot.mediaBytes > 0L) {
                        Box(
                            Modifier
                                .weight((snapshot.mediaBytes / total).coerceAtLeast(0.03f))
                                .fillMaxHeight()
                                .background(Orange),
                        )
                    }
                    if (snapshot.imageBytes > 0L) {
                        Box(
                            Modifier
                                .weight((snapshot.imageBytes / total).coerceAtLeast(0.03f))
                                .fillMaxHeight()
                                .background(StatusBlue),
                        )
                    }
                    if (snapshot.updatesBytes > 0L) {
                        Box(
                            Modifier
                                .weight((snapshot.updatesBytes / total).coerceAtLeast(0.03f))
                                .fillMaxHeight()
                                .background(StatusOk),
                        )
                    }
                }

                // Legend
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CacheLegendDot("Video", CacheStorage.formatBytes(snapshot.mediaBytes), Orange)
                    CacheLegendDot("Ảnh", CacheStorage.formatBytes(snapshot.imageBytes), StatusBlue)
                    CacheLegendDot("Gói cài", CacheStorage.formatBytes(snapshot.updatesBytes), StatusOk)
                }

                val canClearAll = !loading && !clearing && snapshot.totalBytes > 0L
                Surface(
                    shape = CircleShape,
                    color = if (canClearAll) Orange else Cream,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(CircleShape)
                        .testTag("storage_clear_all")
                        .clickable(enabled = canClearAll, onClick = ::clearAll),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        if (clearing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Muted)
                        } else {
                            Icon(
                                AppIcons.Delete,
                                null,
                                Modifier.size(17.dp),
                                tint = if (canClearAll) OnOrange else Muted,
                            )
                        }
                        Text(
                            text = when {
                                clearing -> "Đang dọn bộ nhớ đệm…"
                                canClearAll -> "Dọn toàn bộ bộ nhớ đệm (${CacheStorage.formatBytes(snapshot.totalBytes)})"
                                else -> "Bộ nhớ đệm trống"
                            },
                            color = if (canClearAll) OnOrange else Muted,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                feedback?.let { message ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StatusOkSoft,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(AppIcons.VerifiedUser, null, Modifier.size(16.dp), tint = StatusOk)
                            Text(message, color = StatusOk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column {
                CacheItemRow(
                    title = "Cache phát video",
                    subtitle = "Các đoạn phim đệm & tải trước",
                    bytes = snapshot.mediaBytes,
                    dotColor = Orange,
                    enabled = !loading && !clearing && snapshot.mediaBytes > 0L,
                    tag = "storage_clear_media",
                    onClear = { clearSingle(CacheCategory.MEDIA, "Bộ nhớ đệm video") },
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                CacheItemRow(
                    title = "Cache ảnh bìa",
                    subtitle = "Ảnh bìa trang chủ, bảng xếp hạng & tủ phim",
                    bytes = snapshot.imageBytes,
                    dotColor = StatusBlue,
                    enabled = !loading && !clearing && snapshot.imageBytes > 0L,
                    tag = "storage_clear_image",
                    onClear = { clearSingle(CacheCategory.IMAGE, "Bộ nhớ đệm ảnh bìa") },
                )
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                CacheItemRow(
                    title = "Gói cài đặt cập nhật",
                    subtitle = if (updateState.downloading) "Đang tải gói cập nhật, chưa thể xóa" else "File APK cập nhật còn lưu trên máy",
                    bytes = snapshot.updatesBytes,
                    dotColor = StatusOk,
                    enabled = !loading && !clearing && !updateState.downloading && snapshot.updatesBytes > 0L,
                    tag = "storage_clear_updates",
                    onClear = { clearSingle(CacheCategory.UPDATES, "Gói cài đặt cập nhật") },
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, RoundedCornerShape(18.dp)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    AppIcons.VerifiedUser,
                    null,
                    Modifier.padding(top = 1.dp).size(16.dp),
                    tint = StatusOk,
                )
                Text(
                    text = "Xóa cache chỉ xóa file video/ảnh tạm, không ảnh hưởng đăng nhập, yêu thích hay lịch sử xem.",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun CacheLegendDot(label: String, size: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text("$label $size", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun CacheItemRow(
    title: String,
    subtitle: String,
    bytes: Long,
    dotColor: Color,
    enabled: Boolean,
    tag: String,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(CacheStorage.formatBytes(bytes), color = Muted, fontSize = 12.sp)
            }
            Text(subtitle, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Surface(
            shape = CircleShape,
            color = if (enabled) Cream else Color.Transparent,
            modifier = Modifier
                .clip(CircleShape)
                .testTag(tag)
                .clickable(enabled = enabled, onClick = onClear),
        ) {
            Text(
                text = if (bytes > 0L) "Xóa" else "Trống",
                color = if (enabled) Ink else Muted.copy(alpha = 0.65f),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** 关于软件: 品牌版本卡 + 检查更新 / 启动查新 / 更新线路 + 开源许可. */
@Composable
internal fun AboutSoftwareScreen(
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(22.dp)
    val navClearance = LocalNavClearance.current
    val update = updateState.update

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("about_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader("Giới thiệu", "Quay lại Của tôi", "about_back", onBack)
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Canvas)
                        .border(1.dp, Line, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(34.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Hongguo VN", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Android ${BuildConfig.VERSION_NAME}（Build ${BuildConfig.VERSION_CODE}）",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_check")
                        .clickable(onClick = updateModel::checkForUpdates)
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(SoftOrange),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(AppIcons.SystemUpdate, null, Modifier.size(19.dp), tint = AccentInk)
                    }
                    val pct = updateState.downloadProgress?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Kiểm tra cập nhật", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = when {
                                updateState.downloading -> if (pct != null) "Đang tải bản cập nhật $pct%..." else "Đang tải bản cập nhật..."
                                updateState.downloadedFile != null && update != null -> "v${update.versionName} đã sẵn sàng, bấm để cài"
                                updateState.checking -> "Đang kiểm tra bản mới…"
                                update != null -> "Có bản mới v${update.versionName}, bấm để tải"
                                else -> "Đang ở phiên bản mới nhất"
                            },
                            color = Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (updateState.checking) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentInk)
                    } else if (updateState.downloading) {
                        Surface(shape = CircleShape, color = SoftOrange) {
                            Text(
                                text = if (pct != null) "$pct%" else "Đang tải",
                                color = AccentInk,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    } else if (updateState.downloadedFile != null && update != null) {
                        Surface(shape = CircleShape, color = StatusOk) {
                            Text(
                                text = "Cài đặt",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    } else if (update != null) {
                        Surface(shape = CircleShape, color = Orange) {
                            Text(
                                text = "NEW",
                                color = OnOrange,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
                }

                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                SettingSwitch(
                    title = "Kiểm tra cập nhật khi mở app",
                    subtitle = "Tự kiểm tra ngầm, vẫn cần bạn xác nhận trước khi tải và cài",
                    checked = updateState.automaticChecksEnabled,
                    tag = "settings_auto_update",
                    onChange = updateModel::setAutomaticChecksEnabled,
                )

                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("about_update_source")
                        .clickable(enabled = !updateState.downloading) {
                            val entries = UpdateSource.entries
                            val next = entries[(entries.indexOf(updateState.source) + 1) % entries.size]
                            updateModel.selectSource(next)
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Nguồn cập nhật", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(updateState.source.label, color = AccentInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Icon(AppIcons.ChevronRight, null, Modifier.size(16.dp), tint = Muted)
                    }
                }
            }
        }
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape),
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${BuildConfig.UPDATE_REPOSITORY}")),
                                )
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Mã nguồn & trang phát hành", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(BuildConfig.UPDATE_REPOSITORY, color = Muted, fontSize = 12.sp)
                }
                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Giấy phép mã nguồn mở", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("GPL-3.0-only", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
internal fun ThemeOption(
    style: AppThemeStyle,
    selected: Boolean,
    modifier: Modifier,
    previewDark: Boolean? = null,
    onSelect: () -> Unit,
) {
    val ring = if (selected) Orange else Color.Transparent
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = "Giao diện ${style.label}" }
            .testTag("theme_option_${style.key}")
            .border(2.dp, ring, RoundedCornerShape(16.dp))
            .background(Canvas)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ThemePreview(style, previewDark)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            if (selected) Box(Modifier.size(18.dp).clip(CircleShape).background(Orange), Alignment.Center) {
                Icon(AppIcons.Check, null, Modifier.size(13.dp), tint = OnOrange)
            } else Box(Modifier.size(18.dp).padding(1.dp).border(2.dp, Muted, CircleShape))
            Text(
                text = style.label,
                color = Ink,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

private val PreviewTones = listOf(
    Color(0xFF7B3B2C), Color(0xFF8A4F62), Color(0xFF5B4636), Color(0xFF3E4A61),
    Color(0xFF2F5D50), Color(0xFF7A5C2E), Color(0xFF4B3F6B),
)

/** A miniature of each theme's home screen, always drawn in that theme's own colors. */
@Composable
private fun ThemePreview(style: AppThemeStyle, dark: Boolean?) {
    val p = if (dark == null) style.palette() else style.palette(dark)
    Box(
        Modifier
            .widthIn(max = 116.dp)
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(10.dp))
            .background(p.canvas)
            .border(1.dp, p.line, RoundedCornerShape(10.dp)),
    ) {
        when (style) {
            AppThemeStyle.IMMERSIVE -> {
                Box(Modifier.fillMaxSize().background(PreviewTones[0]))
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = .85f))),
                )
                Column(Modifier.align(Alignment.CenterEnd).padding(end = 5.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(3) { Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White.copy(alpha = .85f))) }
                }
                Column(
                    Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.width(44.dp).height(5.dp).clip(CircleShape).background(Color.White))
                    Box(Modifier.width(30.dp).height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = .6f)))
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(12.dp).background(p.canvas))
            }
            AppThemeStyle.WARM -> Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(p.cream))
                Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(4.dp)).background(PreviewTones[5]))
                repeat(2) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(3) { col ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(.75f)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(PreviewTones[(row * 3 + col) % PreviewTones.size]),
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                PreviewNav(p)
            }
            AppThemeStyle.CARDS -> Column(Modifier.fillMaxSize().padding(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(p.card))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(p.card)
                        .padding(3.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(Modifier.fillMaxWidth(.7f).height(3.dp).background(p.accent))
                    Box(Modifier.fillMaxWidth(.85f).height(3.dp).background(p.line))
                    Box(Modifier.fillMaxWidth(.6f).height(3.dp).background(p.line))
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.fillMaxWidth().weight(1.4f).clip(RoundedCornerShape(3.dp)).background(PreviewTones[5]))
                        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(3.dp)).background(PreviewTones[2]))
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(3.dp)).background(PreviewTones[1]))
                        Box(Modifier.fillMaxWidth().weight(1.4f).clip(RoundedCornerShape(3.dp)).background(PreviewTones[6]))
                    }
                }
                PreviewNav(p)
            }
        }
    }
}

@Composable
private fun PreviewNav(p: HongguoPalette) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(p.card),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(4) { i ->
            Box(
                Modifier
                    .size(width = 6.dp, height = 3.dp)
                    .clip(CircleShape)
                    .background(if (i == 0) p.accent else p.line),
            )
        }
    }
}

@Composable
private fun DisplayModeSetting() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(TvMode.read(context)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Chế độ giao diện", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Cream)
                .padding(4.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DisplayMode.entries.forEach { option ->
                val selected = mode == option
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) CardSurface else Color.Transparent)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            mode = option
                            val activity = context.findActivity()
                            if (activity != null) TvMode.applySelectionFromPhone(activity, option)
                            else TvMode.write(context, option)
                        }
                        .testTag("settings_display_mode_${option.key}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        color = if (selected) AccentInk else Muted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        Text(
            text = "Tự nhận diện TV/Box; chọn TV để chuyển ngay sang giao diện điều khiển từ xa màn hình lớn.",
            color = Muted,
            fontSize = 12.sp,
            lineHeight = 19.sp,
        )
    }
}

/** 底栏样式: two-way choice, applied immediately so the bar below changes while the user watches. */
@Composable
private fun NavBarStyleSetting(selected: NavBarStyle, onSelect: (NavBarStyle) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Kiểu thanh đáy", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Kính lỏng: nội dung cuộn mượt dưới thanh bán trong suốt (Android 12+ có hiệu ứng mờ)", color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
        }
        val pill = rememberTabIndicator()
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Cream)
                .padding(3.dp)
                .slidingPill(pill, selected, CardSurface, corner = 10.dp)
                .selectableGroup(),
        ) {
            NavBarStyle.entries.forEach { style ->
                val isSelected = style == selected
                Box(
                    Modifier
                        .weight(1f)
                        .tabAnchor(pill, style)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(style) }
                        .testTag("settings_navbar_${style.key}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = style.label,
                        color = if (isSelected) Ink else Muted,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = title,
                color = if (enabled) Ink else Ink.copy(alpha = 0.55f),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(subtitle, color = Muted, fontSize = 12.sp, lineHeight = 19.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            modifier = Modifier.testTag(tag),
            colors = SwitchDefaults.colors(
                uncheckedThumbColor = Muted,
                uncheckedBorderColor = Muted,
                uncheckedTrackColor = Cream,
            ),
        )
    }
}

/** Account avatar over its placeholder; the placeholder stays while loading, without an avatar, or when the image fails. */
@Composable
internal fun AccountAvatarImage(url: String?) {
    if (url.isNullOrBlank()) return
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(url).crossfade(true).build(),
        contentDescription = "Ảnh đại diện tài khoản",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
}
