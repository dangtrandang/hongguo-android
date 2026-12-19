package com.hongguo.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguo.account.AccountSection
import com.hongguo.account.AccountSessionStatus
import com.hongguo.account.AccountState
import com.hongguo.account.AccountViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun accountSettingsStatusPill(state: AccountState): String = when (state.sessionStatus) {
    AccountSessionStatus.LOGGED_IN -> if (state.syncEnabled) "Đang đồng bộ" else "Đã đăng nhập"
    AccountSessionStatus.WEBSITE_ONLY -> "Chờ kết nối"
    AccountSessionStatus.NEEDS_VERIFICATION -> "Cần xác minh"
    AccountSessionStatus.RESTORING -> "Đang kiểm tra"
    AccountSessionStatus.SIGNED_OUT -> if (state.localClearFailed) "Cần dọn dẹp" else "Chưa đăng nhập"
}

internal fun formatAccountSyncTime(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
}

/**
 * 软件设置 › 账号设置:
 * 账号状态概览、同步此后观看进度开关、待上报进度与手动刷新、账号主页入口及退出账号管理。
 */
@Composable
internal fun AccountSettingsScreen(
    accountModel: AccountViewModel,
    historyCount: Int,
    favoriteCount: Int = -1,
    onOpenHistory: () -> Unit,
    onOpenAccount: () -> Unit,
    onBack: () -> Unit,
) {
    val state by accountModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sessionKey = accountModel.sessionKey
    val ownerKey = accountModel.ownerKey
    val sessionStatus = state.sessionStatus
    val signedIn = sessionStatus == AccountSessionStatus.LOGGED_IN && state.profile != null
    val hasSavedSession = signedIn ||
        sessionStatus == AccountSessionStatus.WEBSITE_ONLY ||
        sessionStatus == AccountSessionStatus.NEEDS_VERIFICATION ||
        state.localClearFailed

    var logoutRequested by remember(sessionKey, ownerKey, state.profile?.id, sessionStatus) { mutableStateOf(false) }
    var diagnosticCopied by remember(state.loginDiagnostic) { mutableStateOf(false) }
    var localResetRequired by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.message, state.sessionStatus, state.localClearFailed) {
        if (state.localClearFailed) {
            localResetRequired = true
        } else if (state.sessionStatus == AccountSessionStatus.LOGGED_IN ||
            state.sessionStatus == AccountSessionStatus.WEBSITE_ONLY ||
            state.message?.startsWith("Đã đăng xuất") == true
        ) {
            localResetRequired = false
        } else if (state.sessionStatus == AccountSessionStatus.SIGNED_OUT &&
            state.message?.let { "Không đọc được dữ liệu tài khoản trên máy" in it || "xóa dữ liệu trên máy thất bại" in it || "Lưu dữ liệu tài khoản thất bại" in it } == true
        ) {
            localResetRequired = true
        }
    }

    val cardShape = RoundedCornerShape(22.dp)
    val navClearance = LocalNavClearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("account_settings_screen")
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp + navClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PageHeader("Cài đặt tài khoản", "Quay lại Cài đặt", "account_settings_back", onBack)

        if (state.message != null || state.loginDiagnostic != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Cream,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, Line, RoundedCornerShape(18.dp)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    state.message?.let { message ->
                        Text(
                            text = message,
                            color = Ink,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.testTag("account_settings_message"),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.loginDiagnostic?.let { diagnostic ->
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    if (clipboard != null) {
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Chẩn đoán đăng nhập Hongguo", diagnostic))
                                        diagnosticCopied = true
                                    }
                                },
                                modifier = Modifier.testTag("account_settings_copy_diagnostic"),
                            ) {
                                Text(if (diagnosticCopied) "Đã sao chép chẩn đoán" else "Sao chép chẩn đoán", fontSize = 12.sp)
                            }
                        }
                        if (state.message != null) {
                            TextButton(onClick = accountModel::consumeMessage) {
                                Text("Đã hiểu", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // 1. Account Identity & Status Card
        AccountSettingsIdentityCard(
            state = state,
            historyCount = historyCount,
            favoriteCount = if (favoriteCount >= 0) favoriteCount else state.favorites.size,
            onOpenHistory = onOpenHistory,
            signedIn = signedIn,
            onOpenAccount = onOpenAccount,
            onOpenSection = { section ->
                accountModel.selectSection(section)
                onOpenAccount()
            },
            onRetryWebsite = accountModel::retryWebsiteAccount,
            onVerifySaved = accountModel::refresh,
        )

        // 2. Watch Progress Sync & Cloud Sync Card
        Surface(
            shape = cardShape,
            color = CardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Line, cardShape)
                .testTag("account_settings_sync_card"),
        ) {
            Column {
                SettingSwitch(
                    title = "Đồng bộ tiến độ xem từ bây giờ",
                    subtitle = when {
                        signedIn && state.syncEnabled -> "Đã bật: các tập phát từ bây giờ sẽ tự đồng bộ lên tài khoản Hongguo"
                        signedIn -> "Mặc định tắt: khi bật chỉ đồng bộ tiến độ mới, không tải lịch sử cũ trên máy"
                        sessionStatus == AccountSessionStatus.WEBSITE_ONLY -> "Hoàn tất kết nối tài khoản đám mây để bật đồng bộ"
                        sessionStatus == AccountSessionStatus.NEEDS_VERIFICATION -> "Xác minh lại tài khoản để quản lý đồng bộ tiến độ"
                        sessionStatus == AccountSessionStatus.RESTORING -> "Đang kiểm tra trạng thái tài khoản…"
                        else -> "Đăng nhập tài khoản Hongguo để bật đồng bộ tiến độ"
                    },
                    checked = signedIn && state.syncEnabled,
                    enabled = signedIn && !state.busy,
                    tag = "account_sync_switch",
                    onChange = accountModel::setSyncEnabled,
                )

                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                // Sync status & pending progress queue
                val canFlush = signedIn && state.syncEnabled && state.pendingProgressCount > 0 && !state.busy
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_settings_sync_status")
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (signedIn && state.syncEnabled) StatusOkSoft else Cream),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.CloudSync,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = if (signedIn && state.syncEnabled) StatusOk else Muted,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Trạng thái đồng bộ tiến độ", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = when {
                                !signedIn -> "Chưa kết nối tài khoản đám mây, tiến độ chỉ lưu trên máy"
                                state.pendingProgressCount > 0 -> "Còn ${state.pendingProgressCount} mục tiến độ chờ đồng bộ"
                                state.lastSyncAt > 0L -> "Đồng bộ gần nhất: ${formatAccountSyncTime(state.lastSyncAt)}"
                                state.syncEnabled -> "Chờ lịch sử phát mới để tự động đồng bộ"
                                else -> "Đã tạm dừng đồng bộ, lịch sử trên máy vẫn giữ nguyên"
                            },
                            color = if (signedIn && state.pendingProgressCount > 0) StatusWarn else Muted,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            modifier = if (state.pendingProgressCount > 0) Modifier.testTag("account_pending_progress") else Modifier,
                        )
                    }
                    if (canFlush) {
                        Surface(
                            shape = CircleShape,
                            color = SoftOrange,
                            modifier = Modifier
                                .clip(CircleShape)
                                .testTag("account_settings_flush")
                                .clickable { accountModel.flushProgress(ownerKey) },
                        ) {
                            Text(
                                text = "Đồng bộ ngay",
                                color = AccentInk,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = when {
                                !signedIn -> Cream
                                state.syncEnabled -> StatusOkSoft
                                else -> Cream
                            },
                        ) {
                            Text(
                                text = when {
                                    !signedIn -> "Chỉ trên máy"
                                    state.syncEnabled -> "Tự động"
                                    else -> "Đã tắt"
                                },
                                color = if (signedIn && state.syncEnabled) StatusOk else Muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                HorizontalDivider(
                    color = Line.copy(alpha = 0.55f),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                // Manual cloud library refresh
                val canRefresh = (signedIn || sessionStatus == AccountSessionStatus.NEEDS_VERIFICATION) && !state.busy
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_settings_refresh")
                        .clickable(enabled = canRefresh, onClick = accountModel::refresh)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (canRefresh) StatusBlueSoft else Cream),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = StatusBlue)
                        } else {
                            Icon(
                                imageVector = AppIcons.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                tint = if (canRefresh) StatusBlue else Muted,
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = if (sessionStatus == AccountSessionStatus.NEEDS_VERIFICATION) "Xác minh lại & làm mới" else "Làm mới dữ liệu tài khoản",
                            color = if (canRefresh || state.busy) Ink else Ink.copy(alpha = 0.55f),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                state.busy -> "Đang đồng bộ với đám mây Hongguo…"
                                signedIn -> "Cập nhật lịch sử xem, yêu thích, thích và đặt trước"
                                sessionStatus == AccountSessionStatus.NEEDS_VERIFICATION -> "Có thể xác minh lại và làm mới khi có mạng"
                                else -> "Đăng nhập tài khoản Hongguo để làm mới thủ công"
                            },
                            color = Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (canRefresh) Cream else Color.Transparent,
                    ) {
                        Text(
                            text = if (state.busy) "Đang đồng bộ" else "Làm mới",
                            color = if (canRefresh) Ink else Muted.copy(alpha = 0.65f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // 3. Account & Session Management Card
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
                        .testTag("account_settings_open_account")
                        .clickable(onClick = onOpenAccount)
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
                        Icon(AppIcons.Person, null, Modifier.size(19.dp), tint = Ink)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = if (signedIn) "Tài khoản của tôi" else "Cách đăng nhập & kết nối",
                            color = Ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (signedIn) "Xem yêu thích, lượt thích và hẹn xem của tài khoản" else "Hỗ trợ mã OTP điện thoại và quét mã QR",
                            color = Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
                }

                if (hasSavedSession || localResetRequired) {
                    HorizontalDivider(
                        color = Line.copy(alpha = 0.55f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("account_settings_logout")
                            .clickable(enabled = !state.busy) { logoutRequested = true }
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
                            Icon(AppIcons.Logout, null, Modifier.size(19.dp), tint = AccentInk)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = when {
                                    localResetRequired -> "Xóa phiên đăng nhập trên máy"
                                    sessionStatus == AccountSessionStatus.WEBSITE_ONLY -> "Đăng xuất phiên web đã lưu"
                                    else -> "Đăng xuất tài khoản Hongguo"
                                },
                                color = AccentInk,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Sau khi đăng xuất sẽ dừng đồng bộ, lịch sử chưa đăng nhập vẫn giữ lại",
                                color = Muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
                    }
                }
            }
        }

        // 4. Data Isolation & Privacy Card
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
                    imageVector = AppIcons.VerifiedUser,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                    tint = StatusOk,
                )
                Text(
                    text = "Yêu thích và lịch sử xem sẽ tự gộp sau khi đăng nhập. Thông tin đăng nhập được mã hóa an toàn trên máy.",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                )
            }
        }
    }

    AccountConfirmationDialogs(
        logoutRequested = logoutRequested,
        onDismissLogout = { logoutRequested = false },
        onLogout = {
            logoutRequested = false
            if (accountModel.sessionKey == sessionKey && accountModel.state.value.sessionStatus == sessionStatus) {
                accountModel.logout()
            }
        },
        removeTarget = null,
        onDismissRemove = {},
        onRemove = {},
        accountLabel = if (state.sessionStatus == AccountSessionStatus.WEBSITE_ONLY) {
            state.websiteProfile?.nickname?.let { "Phiên web của tài khoản「$it」" } ?: "Phiên web đã lưu trên máy"
        } else {
            state.profile?.let { "${it.nickname.ifBlank { "Người dùng Hongguo" }} (Tài khoản ${it.id})" }
        },
        localReset = localResetRequired,
    )
}

@Composable
private fun AccountSettingsIdentityCard(
    state: AccountState,
    historyCount: Int,
    favoriteCount: Int,
    onOpenHistory: () -> Unit,
    signedIn: Boolean,
    onOpenAccount: () -> Unit,
    onOpenSection: (AccountSection) -> Unit,
    onRetryWebsite: () -> Unit,
    onVerifySaved: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val status = state.sessionStatus
    val avatarUrl = if (status == AccountSessionStatus.WEBSITE_ONLY) state.websiteProfile?.avatarUrl else state.profile?.avatarUrl
    val displayTitle = when (status) {
        AccountSessionStatus.LOGGED_IN -> state.profile?.nickname?.ifBlank { "Người dùng Hongguo" } ?: "Người dùng Hongguo"
        AccountSessionStatus.WEBSITE_ONLY -> state.websiteProfile?.nickname ?: "Đã lưu đăng nhập web"
        AccountSessionStatus.NEEDS_VERIFICATION -> state.profile?.nickname?.ifBlank { "Tài khoản đã lưu" } ?: "Tài khoản đã lưu"
        AccountSessionStatus.RESTORING -> "Đang xác nhận tài khoản đã lưu"
        AccountSessionStatus.SIGNED_OUT -> "Chưa đăng nhập tài khoản"
    }
    val statusSubtitle = when (status) {
        AccountSessionStatus.LOGGED_IN -> "ID Hongguo ${state.profile?.id.orEmpty()} · Đã kết nối"
        AccountSessionStatus.WEBSITE_ONLY -> "Đã đăng nhập web, chờ kết nối tài khoản đám mây"
        AccountSessionStatus.NEEDS_VERIFICATION -> "Cần xác minh lại để tiếp tục đồng bộ"
        AccountSessionStatus.RESTORING -> "Đang đọc phiên đăng nhập mã hóa trên máy…"
        AccountSessionStatus.SIGNED_OUT -> "Đăng nhập để đồng bộ yêu thích và tiến độ xem"
    }
    val dotColor = when (status) {
        AccountSessionStatus.LOGGED_IN -> StatusOk
        AccountSessionStatus.WEBSITE_ONLY, AccountSessionStatus.NEEDS_VERIFICATION -> StatusWarn
        else -> null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(AccountCardStart, AccountCardEnd)))
            .border(1.dp, AccountCardBorder, shape)
            .testTag("account_settings_identity"),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenAccount)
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
                        val initial = displayTitle.trim().firstOrNull()?.toString() ?: "H"
                        Text(initial, color = AccentInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(AppIcons.Person, null, Modifier.size(24.dp), tint = Muted)
                    }
                    AccountAvatarImage(avatarUrl)
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = displayTitle,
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
                        dotColor?.let { color ->
                            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                        }
                        Text(
                            text = statusSubtitle,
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
                        text = when (status) {
                            AccountSessionStatus.LOGGED_IN -> "Tài khoản"
                            AccountSessionStatus.SIGNED_OUT -> "Đăng nhập"
                            else -> "Quản lý"
                        },
                        color = if (signedIn) Ink else AccentInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            if (signedIn) {
                HorizontalDivider(
                    color = Line,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 11.dp),
                ) {
                    AccountQuickStat(
                        value = historyCount.toString(),
                        label = "Lịch sử",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenHistory,
                    )
                    AccountQuickStat(
                        value = favoriteCount.toString(),
                        label = "Yêu thích",
                        valueColor = AccentInk,
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenSection(AccountSection.FAVORITES) },
                    )
                    AccountQuickStat(
                        value = state.likes.size.toString(),
                        label = "Đã thích",
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenSection(AccountSection.LIKES) },
                    )
                    AccountQuickStat(
                        value = state.reservations.size.toString(),
                        label = "Hẹn xem",
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenSection(AccountSection.RESERVATIONS) },
                    )
                }
            } else if (status == AccountSessionStatus.WEBSITE_ONLY || status == AccountSessionStatus.NEEDS_VERIFICATION) {
                HorizontalDivider(
                    color = Line,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                val isWebsiteOnly = status == AccountSessionStatus.WEBSITE_ONLY
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (!state.busy) Orange else Cream,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(CircleShape)
                            .testTag(if (isWebsiteOnly) "account_settings_retry_website" else "account_settings_verify")
                            .clickable(enabled = !state.busy) {
                                if (isWebsiteOnly) onRetryWebsite() else onVerifySaved()
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        ) {
                            if (state.busy) {
                                CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = Muted)
                            }
                            Text(
                                text = when {
                                    state.busy && isWebsiteOnly -> "Đang kết nối tài khoản đám mây…"
                                    state.busy -> "Đang xác minh tài khoản…"
                                    isWebsiteOnly -> "Thử kết nối lại đám mây"
                                    else -> "Xác minh lại tài khoản đã lưu"
                                },
                                color = if (!state.busy) OnOrange else Muted,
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
