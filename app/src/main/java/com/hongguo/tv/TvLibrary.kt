package com.hongguo.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hongguo.account.AccountSection
import com.hongguo.account.AccountSessionStatus
import com.hongguo.account.AccountViewModel
import com.hongguo.android.*

private val libraryMuted = Color(0xffc6bbbf)

@Composable
internal fun TvLibrary(
    state: HongguoUiState,
    model: HongguoViewModel,
    account: AccountViewModel,
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onSwitchToPhone: () -> Unit,
    entryFocus: FocusRequester,
) {
    // The shell can send focus from the rail to the first enabled action in each page or login state.
    Box(Modifier.fillMaxSize().focusRequester(entryFocus).focusGroup()) {
        when (state.tab) {
            AppTab.MINE -> MyPage(model, account, updateState, updateModel, onSwitchToPhone)
            AppTab.ACCOUNT -> TvAccountPage(model, account)
            AppTab.SETTINGS -> TvPlaybackSettings(state, model, account, updateState, updateModel, onSwitchToPhone)
            else -> ShelfPage(state, model, account)
        }
    }
}

@Composable
private fun Heading(title: String) {
    Text(title, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
}

private fun accountLabel(stage: AccountSessionStatus) = when (stage) {
    AccountSessionStatus.LOGGED_IN -> "Đã đăng nhập tài khoản Hongguo"
    AccountSessionStatus.RESTORING -> "Đang xác minh tài khoản đã lưu"
    AccountSessionStatus.WEBSITE_ONLY -> "Đã đăng nhập web, chờ kết nối đám mây"
    AccountSessionStatus.NEEDS_VERIFICATION -> "Tài khoản cần xác minh lại"
    AccountSessionStatus.SIGNED_OUT -> "Chưa đăng nhập tài khoản Hongguo"
}

@Composable
private fun MyPage(
    model: HongguoViewModel,
    account: AccountViewModel,
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onSwitchToPhone: () -> Unit,
) {
    val user by account.state.collectAsStateWithLifecycle()
    val signed = user.sessionStatus == AccountSessionStatus.LOGGED_IN
    val update = updateState.update
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(23.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Heading("Của tôi")
        Text(if (signed) user.profile?.nickname.orEmpty().ifBlank { "Người dùng Hongguo" } else accountLabel(user.sessionStatus), color = Color.White, fontSize = 20.sp)
        if (!signed) Text("Đăng nhập để đồng bộ yêu thích, lịch sử xem và đặt trước.", color = libraryMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            TvButton(if (signed) "Quản lý tài khoản" else "Đăng nhập Hongguo", { model.selectTab(AppTab.ACCOUNT) }, Modifier.testTag("tv_my_login"), selected = true)
            TvButton("Cài đặt phát", { model.selectTab(AppTab.SETTINGS) }, Modifier.testTag("tv_my_settings"))
        }
        Text("Lịch sử của tôi", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            TvButton("Yêu thích", { model.selectTab(AppTab.LOCAL_FAVORITES) })
            TvButton("Lịch sử xem", model::openPlayHistory)
            if (signed) TvButton("Đặt trước của tôi", { account.selectSection(AccountSection.RESERVATIONS); model.selectTab(AppTab.ACCOUNT) })
        }
        Text("Ứng dụng & Cập nhật", color = Color.White, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            val pct = updateState.downloadProgress?.let { (it.coerceIn(0f, 1f) * 100).toInt() }
            val updateLabel = when {
                updateState.downloading -> if (pct != null) "Đang tải ngầm $pct%" else "Đang tải ngầm…"
                updateState.downloadedFile != null && update != null -> "Đã tải v${update.versionName} · Cài ngay"
                update != null -> "Có bản mới v${update.versionName}"
                else -> "Kiểm tra cập nhật"
            }
            TvButton(
                label = updateLabel,
                onClick = updateModel::checkForUpdates,
                modifier = Modifier.testTag("tv_my_update"),
                selected = update != null || updateState.downloading,
            )
            TvButton("Chuyển sang giao diện điện thoại", onSwitchToPhone, Modifier.testTag("tv_switch_phone"))
        }
        Text("Phiên bản hiện tại v${BuildConfig.VERSION_NAME}", color = libraryMuted, fontSize = 13.sp)
    }
}

@Composable
private fun TvAccountPage(model: HongguoViewModel, account: AccountViewModel) {
    val user by account.state.collectAsStateWithLifecycle()
    var other by rememberSaveable { mutableStateOf(false) }
    if (other || user.localClearFailed || user.sessionStatus != AccountSessionStatus.SIGNED_OUT) {
        AccountScreen(account, onBack = {
            if (other && user.sessionStatus == AccountSessionStatus.SIGNED_OUT) other = false
            else { other = false; model.closeAccount() }
        }, onOpenLibrary = model::openLibrary, onOpenHistory = model::openPlayHistory)
        return
    }
    DisposableEffect(account) { onDispose { account.cancelLogin() } }
    LaunchedEffect(account) { if (!user.busy && user.qrBytes == null) account.startQrLogin() }
    val image = remember(user.qrBytes) { decodeAccountQr(user.qrBytes) }
    Column(Modifier.fillMaxSize().padding(23.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Heading("Quét mã QR đăng nhập")
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(175.dp).background(Color(0xff252227)), contentAlignment = Alignment.Center) {
                if (image != null) Image(image, "Mã QR đăng nhập Hongguo", Modifier.fillMaxSize().alpha(if (user.qrRemainingSeconds > 0) 1f else .35f))
                else if (user.busy) CircularProgressIndicator()
                else Text("Mã QR tạm không khả dụng", color = libraryMuted, fontSize = 14.sp)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Dùng ứng dụng Hongguo trên điện thoại quét xác nhận", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(when {
                    image != null && user.qrRemainingSeconds > 0 -> "Mã QR sẽ hết hạn sau ${user.qrRemainingSeconds} giây"
                    image != null -> "Mã QR đã hết hạn, vui lòng làm mới"
                    user.busy -> "Đang lấy mã QR…"
                    else -> user.message ?: "Vui lòng lấy lại mã hoặc dùng cách đăng nhập khác."
                }, color = libraryMuted, fontSize = 14.sp)
                TvButton(if (image != null) "Làm mới QR" else "Lấy mã QR", account::startQrLogin, enabled = !user.busy || image != null)
                TvButton("Cách đăng nhập khác", { other = true }, Modifier.testTag("tv_login_other"))
                TvButton("Quay lại", model::closeAccount)
            }
        }
    }
}

@Composable
private fun TvPlaybackSettings(
    state: HongguoUiState,
    model: HongguoViewModel,
    account: AccountViewModel,
    updateState: UpdateUiState,
    updateModel: UpdateViewModel,
    onSwitchToPhone: () -> Unit,
) {
    val user by account.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(23.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Heading("Cài đặt phát")
        TvButton("Tự phát tập tiếp　${if (state.autoPlayNext) "Bật" else "Tắt"}", { model.setAutoPlayNext(!state.autoPlayNext) })
        TvButton("Tải trước tập tiếp　${if (state.preloadNext) "Bật" else "Tắt"}", { model.setPreloadNext(!state.preloadNext) })
        TvButton("Độ phân giải mặc định　${qualityLabel(state.playbackQuality)}", {
            val index = tvQualities.indexOf(state.playbackQuality).coerceAtLeast(0)
            model.setDefaultPlaybackQuality(tvQualities[(index + 1) % tvQualities.size])
        })
        TvButton("Tốc độ phát　${speedLabel(state.playbackSpeed)}", {
            val index = tvSpeeds.indexOf(state.playbackSpeed)
            model.setPlaybackSpeed(tvSpeeds[(index + 1) % tvSpeeds.size])
        })
        val signed = user.sessionStatus == AccountSessionStatus.LOGGED_IN
        TvButton("Đồng bộ tiến độ từ bây giờ　${if (!signed) "Cần đăng nhập" else if (user.syncEnabled) "Bật" else "Tắt"}", { account.setSyncEnabled(!user.syncEnabled) }, enabled = signed)
        TvButton("Kiểm tra cập nhật khi mở app　${if (updateState.automaticChecksEnabled) "Bật" else "Tắt"}", { updateModel.setAutomaticChecksEnabled(!updateState.automaticChecksEnabled) })
        TvButton("Chuyển sang giao diện điện thoại", onSwitchToPhone)
        TvButton("Quay lại", model::closeSettings)
    }
}

@Composable
private fun ShelfPage(state: HongguoUiState, model: HongguoViewModel, account: AccountViewModel) {
    val personal = state.tab == AppTab.LOCAL_FAVORITES || state.tab == AppTab.PLAY_HISTORY
    val history = state.tab == AppTab.HISTORY || state.tab == AppTab.PLAY_HISTORY
    var managing by rememberSaveable(state.tab, state.historyOwnerId) { mutableStateOf(false) }
    var clear by rememberSaveable(state.tab, state.historyOwnerId) { mutableStateOf(false) }
    val entries = if (history) state.history else state.chaseFavorites.map { it.entry }
    val canClear = history || state.historyOwnerId == null
    LaunchedEffect(entries.isEmpty()) { if (entries.isEmpty()) managing = false }
    BackHandler(managing && !clear) { managing = false }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Heading(if (history) "Lịch sử xem" else "Yêu thích của tôi") }
            if (personal) TvButton("Quay lại", model::closeMyLibrary)
            if (!personal) {
                TvButton("Yêu thích", { model.selectTab(AppTab.FAVORITES) }, selected = !history)
                TvButton("Lịch sử xem", { model.selectTab(AppTab.HISTORY) }, selected = history)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (entries.isNotEmpty() && state.libraryError == null) {
                TvButton(if (managing) "Xong" else "Quản lý", { managing = !managing })
                if (managing && canClear) TvButton("Xóa hết", { clear = true })
            }
        }
        val error = state.libraryError ?: if (history) state.historyError else state.chaseFavoritesError
        if (error != null) { Text(error, color = libraryMuted); TvButton("Thử lại", model::reloadLibrary) }
        if (error == null && entries.isEmpty()) {
            Text(if (history) "Khi bắt đầu xem, số tập và tiến độ sẽ lưu ở đây." else "Phim bạn yêu thích sẽ hiện ở đây.", color = libraryMuted)
        }
        LazyVerticalGrid(columns = GridCells.Adaptive(122.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(4.dp)) {
            items(entries, key = { it.card.id }) { entry ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Cover(entry.card.cover, entry.card.title, Modifier.fillMaxWidth().height(105.dp),
                        contentScale = ContentScale.Fit)
                    TvButton(if (managing) "Xóa · ${entry.card.title}" else entry.card.title, {
                        if (!managing) model.openLibrary(entry)
                        else if (history) model.removeHistory(entry.card.id) else model.removeFavorite(entry.card)
                    }, Modifier.fillMaxWidth())
                    val progress = entry.completedCaption ?: if (entry.episodeIndex > 0)
                        "Tập ${entry.episodeIndex} · ${libraryPositionLabel(entry.positionMs)}" else "Trọn bộ ${entry.card.episodeCount} tập"
                    Text(progress, color = libraryMuted, fontSize = 13.sp)
                }
            }
        }
    }
    if (clear) {
        val cancel = remember { FocusRequester() }
        val kind = if (history) "lịch sử xem" else "yêu thích"
        AlertDialog(onDismissRequest = { clear = false }, title = { Text("Xóa sạch $kind?") },
            text = { Text("Sẽ xóa ${entries.size} mục trong danh sách hiện tại.") },
            confirmButton = { TvButton("Xác nhận xóa", {
                clear = false; managing = false
                if (history) model.clearHistory() else model.clearFavorites()
            }) },
            dismissButton = {
                TvButton("Hủy", { clear = false }, Modifier.focusRequester(cancel))
                LaunchedEffect(Unit) { cancel.requestFocus() }
            })
    }
}
