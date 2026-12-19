package com.hongguo.android

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import com.hongguo.account.ReservationResult

/** Owned by the app shell so scrolling or leaving a detail page cannot hide the result. */
@Composable
internal fun ReservationResultDialog(result: ReservationResult?, onDismiss: (ReservationResult) -> Unit) {
    result?.let { notice ->
        AlertDialog(
            modifier = Modifier.testTag("reservation_result"),
            onDismissRequest = { onDismiss(notice) },
            title = { Text("Kết quả đặt trước") },
            text = { Text("「${notice.title}」\n\n${notice.message}", modifier = Modifier.testTag("reservation_result_message"), fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { onDismiss(notice) }, modifier = Modifier.testTag("reservation_result_dismiss")) { Text("Đã hiểu") }
            },
        )
    }
}

/** Explicit confirmations are tied to a specific account operation, never a whole list. */
@Composable
internal fun AccountConfirmationDialogs(
    logoutRequested: Boolean,
    onDismissLogout: () -> Unit,
    onLogout: () -> Unit,
    removeTarget: LibraryEntry?,
    onDismissRemove: () -> Unit,
    onRemove: (LibraryEntry) -> Unit,
    accountLabel: String? = null,
    localReset: Boolean = false,
) {
    if (logoutRequested) {
        AlertDialog(
            onDismissRequest = onDismissLogout,
            icon = { Icon(if (localReset) AppIcons.Delete else AppIcons.Person, null, tint = AccentInk) },
            title = { Text(if (localReset) "Xóa phiên đăng nhập lưu trên máy?" else "Đăng xuất tài khoản Hongguo?") },
            text = {
                Text(if (localReset) "Sẽ xóa thông tin đăng nhập Hongguo đã lưu trên thiết bị này, bạn cần đăng nhập lại sau. Lịch sử khách chưa đăng nhập được giữ nguyên."
                    else "Sẽ đăng xuất ${accountLabel ?: "tài khoản Hongguo lưu trên máy"} và dừng đồng bộ, lịch sử khách chưa đăng nhập được giữ nguyên.", fontSize = 14.sp)
            },
            confirmButton = {
                TextButton(onClick = onLogout, modifier = Modifier.testTag("account_logout_confirm")) {
                    Text(if (localReset) "Xóa đăng nhập" else "Đăng xuất")
                }
            },
            dismissButton = { TextButton(onClick = onDismissLogout) { Text("Hủy") } },
        )
    }
    removeTarget?.let { entry ->
        AlertDialog(
            onDismissRequest = onDismissRemove,
            icon = { Icon(AppIcons.Delete, null, tint = AccentInk) },
            title = { Text("Bỏ lưu phim này?") },
            text = { Text("Sẽ bỏ lưu「${entry.card.title}」.", fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { onRemove(entry) }, modifier = Modifier.testTag("account_remove_favorite_confirm")) {
                    Text("Bỏ lưu")
                }
            },
            dismissButton = { TextButton(onClick = onDismissRemove) { Text("Giữ lại") } },
        )
    }
}
