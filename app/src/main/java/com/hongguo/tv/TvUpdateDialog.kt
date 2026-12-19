package com.hongguo.tv

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hongguo.android.*
import java.util.Locale

private val tvDialogSurface = Color(0xFF211E22)
private val tvDialogBorder = Color(0xFF423A3E)
private val tvDialogMuted = Color(0xFFD0C6CA)
private val tvDialogAccent = Color(0xFFFFC6B4)
private val tvDialogWarn = Color(0xFFFFB48A)

/** D-pad friendly update dialog for TV, reusing UpdateViewModel and the same release manifest. */
@Composable
internal fun TvUpdateDialog(state: UpdateUiState, model: UpdateViewModel, activity: Activity) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) model.onResume(activity)
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) model.onResume(activity)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.pendingAutoInstall, state.downloadedFile) {
        if (state.pendingAutoInstall && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            model.deliverPendingAutoInstall(activity)
        }
    }
    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        model.consumeNotice()
        Toast.makeText(activity, notice, Toast.LENGTH_SHORT).show()
    }
    if (!state.visible) return

    val update = state.update
    val sections = remember(update?.notes) { parseUpdateNotes(update?.notes.orEmpty()) }
    val primaryFocus = remember { FocusRequester() }
    val focusKey = Triple(state.downloading, state.downloadedFile != null, state.error != null)

    Dialog(
        onDismissRequest = model::dismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        BackHandler(enabled = true) { model.dismiss() }
        LaunchedEffect(focusKey, state.checking, state.installPermissionRequired, update?.versionCode) {
            withFrameNanos { }
            runCatching { primaryFocus.requestFocus() }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 48.dp, vertical = 28.dp)
                .testTag("tv_update_dialog"),
            contentAlignment = Alignment.Center,
        ) {
            val shape = RoundedCornerShape(14.dp)
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(tvDialogSurface)
                    .border(1.dp, tvDialogBorder, shape)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (update != null) "Phát hiện bản mới v${update.versionName}" else "Kiểm tra cập nhật",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        val meta = buildList {
                            add("Hiện tại v${BuildConfig.VERSION_NAME}")
                            if (update != null && update.sizeBytes > 0) add(formatTvUpdateSize(update.sizeBytes))
                            add("Tuyến: ${(state.activeSource ?: state.source).label}")
                        }.joinToString(" · ")
                        Text(meta, color = tvDialogMuted, fontSize = 13.sp)
                    }
                    TvButton(
                        label = "Tuyến: ${state.source.label}",
                        onClick = {
                            val entries = UpdateSource.entries
                            val next = entries[(entries.indexOf(state.source) + 1) % entries.size]
                            model.selectSource(next)
                        },
                        enabled = !state.downloading,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.checking) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = tvDialogAccent)
                            Text(state.status.ifBlank { "Đang kiểm tra bản mới…" }, color = Color.White, fontSize = 15.sp)
                        }
                    } else if (update != null && sections.isNotEmpty()) {
                        sections.forEach { section ->
                            section.title?.let { heading ->
                                Text(heading, color = tvDialogAccent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            section.items.forEach { item ->
                                Text("• $item", color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp, lineHeight = 20.sp)
                            }
                        }
                    } else if (state.status.isNotBlank()) {
                        Text(state.status, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp)
                    }

                    if (state.downloading) {
                        val progress = state.downloadProgress?.coerceIn(0f, 1f)
                        if (progress != null) {
                            val pct = (progress * 100).toInt()
                            val detail = if (update != null && update.sizeBytes > 0) {
                                val done = (update.sizeBytes * progress).toLong()
                                "（${formatTvUpdateSize(done)} / ${formatTvUpdateSize(update.sizeBytes)}）"
                            } else ""
                            Text("Đang tải cập nhật $pct%$detail", color = Color.White, fontSize = 14.sp)
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        } else {
                            Text("Đang tải cập nhật…", color = Color.White, fontSize = 14.sp)
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (state.installPermissionRequired) {
                        Text(
                            text = "Cần cấp quyền「Cài đặt ứng dụng không rõ nguồn gốc」để tiếp tục; một số TV cần bật thủ công trong Cài đặt hệ thống.",
                            color = tvDialogWarn,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    }

                    state.error?.let { err ->
                        Text(err, color = tvDialogWarn, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        state.downloading -> {
                            TvButton(
                                "Tải ngầm",
                                model::minimizeToBackground,
                                Modifier.focusRequester(primaryFocus).testTag("tv_update_background"),
                                selected = true,
                            )
                            TvButton("Hủy tải", model::cancelDownload)
                        }
                        state.checking -> {
                            TvButton("Tiếp tục kiểm tra ngầm", model::dismiss, Modifier.focusRequester(primaryFocus))
                        }
                        state.installPermissionRequired -> {
                            TvButton(
                                "Cấp quyền và cài đặt",
                                { model.openInstaller(activity) },
                                Modifier.focusRequester(primaryFocus),
                                selected = true,
                            )
                            TvButton("Đóng", model::dismiss)
                        }
                        state.downloadedFile != null -> {
                            TvButton(
                                "Đã xác minh · Cài ngay",
                                { model.openInstaller(activity) },
                                Modifier.focusRequester(primaryFocus),
                                selected = true,
                            )
                            TvButton("Đóng", model::dismiss)
                        }
                        state.error != null -> {
                            val fallback = UpdateSources.nextProxy(state.source)
                            TvButton(
                                if (update != null) "Tải lại" else "Thử lại",
                                { if (update != null) model.downloadUpdate() else model.checkForUpdates() },
                                Modifier.focusRequester(primaryFocus),
                                selected = true,
                            )
                            if (update != null) {
                                TvButton("Thử tải ngầm lại", model::downloadUpdateInBackground)
                            }
                            TvButton("Đổi sang ${fallback.label}", {
                                model.selectSource(fallback)
                                if (update != null) model.downloadUpdate()
                            })
                            TvButton("Đóng", model::dismiss)
                        }
                        update != null -> {
                            TvButton(
                                "Tải bản cập nhật ngay",
                                model::downloadUpdate,
                                Modifier.focusRequester(primaryFocus).testTag("tv_update_download"),
                                selected = true,
                            )
                            TvButton(
                                "Tải ngầm",
                                model::downloadUpdateInBackground,
                                Modifier.testTag("tv_update_download_background"),
                            )
                            TvButton("Để sau", model::dismiss)
                        }
                        else -> {
                            TvButton("Đóng", model::dismiss, Modifier.focusRequester(primaryFocus), selected = true)
                        }
                    }
                }
            }
        }
    }
}

private fun formatTvUpdateSize(size: Long): String = if (size >= 1024 * 1024)
    String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024.0)) else "${size / 1024} KB"
