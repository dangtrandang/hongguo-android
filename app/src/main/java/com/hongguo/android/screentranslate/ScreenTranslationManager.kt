package com.hongguo.android.screentranslate

import android.app.Activity
import com.hongguo.android.subtitle.SubtitleSettings
import com.hongguo.subengine.translation.MultiFormatTranslationProvider
import com.hongguo.subengine.translation.TranslationApiFormat
import com.hongguo.subengine.translation.TranslationHttpException
import com.hongguo.subengine.translation.TranslationProvider
import com.hongguo.subengine.translation.TranslationProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/**
 * Coordinates on-demand screen scanning, deduplicated LLM batch translation, versioned caching,
 * cancellation/generation guarding, and fail-open error handling.
 */
internal class ScreenTranslationManager(
    private val scanner: ScreenScanner,
    private val cache: UiTranslationCache,
    private val settingsProvider: () -> SubtitleSettings,
    private val scope: CoroutineScope,
    private val providerFactory: (TranslationApiFormat) -> TranslationProvider = { MultiFormatTranslationProvider(it) },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow(
        ScreenTranslateUiState(unsupportedReason = scanner.unsupportedReason),
    )
    val state: StateFlow<ScreenTranslateUiState> = _state.asStateFlow()

    private val scanCounter = AtomicLong(0L)
    private val generationCounter = AtomicLong(0L)
    private var activeJob: Job? = null

    fun onScreenChanged() {
        generationCounter.incrementAndGet()
        cancelActiveJob()
        _state.value = ScreenTranslateUiState(unsupportedReason = scanner.unsupportedReason)
    }

    fun dismissOverlay() {
        scanCounter.incrementAndGet()
        cancelActiveJob()
        _state.value = ScreenTranslateUiState(unsupportedReason = scanner.unsupportedReason)
    }

    fun toggleFallbackPanel(visible: Boolean) {
        val current = _state.value
        if (current.items.isEmpty() && visible) return
        _state.value = current.copy(fallbackPanelVisible = visible)
    }

    fun consumeMessage() {
        val current = _state.value
        if (current.message != null) {
            _state.value = current.copy(message = null)
        }
    }

    fun clearCache() {
        cache.clear()
    }

    fun triggerScan(
        activity: Activity,
        hostLocX: Int,
        hostLocY: Int,
        hostWidth: Int,
        hostHeight: Int,
        forceRescan: Boolean = false,
    ) {
        val current = _state.value
        if (!forceRescan && (current.status == ScreenTranslateStatus.SCANNING || current.status == ScreenTranslateStatus.TRANSLATING)) {
            dismissOverlay()
            return
        }
        if (!forceRescan && current.status == ScreenTranslateStatus.READY && current.overlayVisible) {
            dismissOverlay()
            return
        }

        if (!scanner.isSupported) {
            _state.value = ScreenTranslateUiState(
                status = ScreenTranslateStatus.ERROR,
                message = scanner.unsupportedReason ?: "Thiết bị hiện chưa hỗ trợ quét khung hình.",
                unsupportedReason = scanner.unsupportedReason,
            )
            return
        }

        val settings = settingsProvider()
        if (!settings.isLlmConfigured) {
            _state.value = ScreenTranslateUiState(
                status = ScreenTranslateStatus.ERROR,
                message = "Chưa cấu hình LLM API Key. Mở trình phát › Cài đặt thêm › Phụ đề Việt (AI) để nhập key.",
                unsupportedReason = scanner.unsupportedReason,
            )
            return
        }

        cancelActiveJob()
        val scanId = scanCounter.incrementAndGet()
        val generation = generationCounter.get()
        _state.value = ScreenTranslateUiState(
            status = ScreenTranslateStatus.SCANNING,
            scanId = scanId,
            unsupportedReason = scanner.unsupportedReason,
        )

        val scanned = runCatching { scanner.scan(activity) }.getOrDefault(emptyList())
        if (!isCurrent(scanId, generation)) return

        val filtered = NodeFilter.filter(scanned)
        val normalized = BoundsNormalizer.normalize(filtered, hostLocX, hostLocY, hostWidth, hostHeight)
        if (normalized.isEmpty()) {
            _state.value = ScreenTranslateUiState(
                status = ScreenTranslateStatus.IDLE,
                message = "Không tìm thấy chữ tiếng Trung trên khung hình hiện tại.",
                scanId = scanId,
                unsupportedReason = scanner.unsupportedReason,
            )
            return
        }

        val model = settings.llmModel.trim()
        val uniqueTexts = normalized.map { it.sourceText }.distinct()
        val cachedMap = LinkedHashMap<String, String>()
        val misses = mutableListOf<String>()
        for (text in uniqueTexts) {
            val cached = cache.get(text, model)
            if (cached != null) cachedMap[text] = cached else misses += text
        }

        if (misses.isEmpty()) {
            val items = buildItems(normalized, cachedMap, emptyMap())
            _state.value = ScreenTranslateUiState(
                status = ScreenTranslateStatus.READY,
                items = items,
                overlayVisible = true,
                fallbackPanelVisible = items.none { it.reliablePosition },
                scanId = scanId,
                cacheHitCount = uniqueTexts.size,
                translatedCount = 0,
                unsupportedReason = scanner.unsupportedReason,
            )
            return
        }

        _state.value = ScreenTranslateUiState(
            status = ScreenTranslateStatus.TRANSLATING,
            scanId = scanId,
            cacheHitCount = cachedMap.size,
            unsupportedReason = scanner.unsupportedReason,
        )

        activeJob = scope.launch(ioDispatcher) {
            try {
                val config = TranslationProviderConfig(
                    providerId = settings.llmProviderId.trim(),
                    format = settings.llmFormat,
                    baseUrl = settings.llmBaseUrl.trim(),
                    apiKey = settings.llmApiKey.trim(),
                    model = model,
                )
                val userPrompt = buildBatchPrompt(misses)
                val rawResponse = providerFactory(settings.llmFormat)
                    .completeJson(config, SYSTEM_PROMPT, userPrompt)

                val translatedByText = parseBatchResponse(rawResponse, misses)
                if (translatedByText.isNotEmpty()) {
                    cache.putAll(translatedByText, model)
                }

                if (!isCurrent(scanId, generation)) return@launch

                val items = buildItems(normalized, cachedMap, translatedByText)
                val missingCount = misses.size - translatedByText.size
                _state.value = ScreenTranslateUiState(
                    status = ScreenTranslateStatus.READY,
                    items = items,
                    overlayVisible = true,
                    fallbackPanelVisible = items.none { it.reliablePosition },
                    message = if (missingCount > 0) "Đã dịch ${translatedByText.size}/${misses.size} mục mới." else null,
                    scanId = scanId,
                    cacheHitCount = cachedMap.size,
                    translatedCount = translatedByText.size,
                    unsupportedReason = scanner.unsupportedReason,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!isCurrent(scanId, generation)) return@launch
                _state.value = ScreenTranslateUiState(
                    status = ScreenTranslateStatus.ERROR,
                    message = friendlyError(error),
                    scanId = scanId,
                    unsupportedReason = scanner.unsupportedReason,
                )
            }
        }
    }

    private fun isCurrent(scanId: Long, generation: Long): Boolean =
        scanCounter.get() == scanId && generationCounter.get() == generation

    private fun cancelActiveJob() {
        activeJob?.cancel()
        activeJob = null
    }

    private fun buildItems(
        normalized: List<NormalizedNode>,
        cachedMap: Map<String, String>,
        freshMap: Map<String, String>,
    ): List<TranslatedItem> = normalized.map { node ->
        val cached = cachedMap[node.sourceText]
        val fresh = freshMap[node.sourceText]
        TranslatedItem(
            id = node.id,
            sourceText = node.sourceText,
            translatedText = cached ?: fresh ?: node.sourceText,
            hostBounds = node.hostBounds,
            reliablePosition = node.reliablePosition,
            fromCache = cached != null,
        )
    }

    internal companion object {
        private const val SYSTEM_PROMPT =
            "You translate Chinese short-drama app UI labels, titles, tags, and short synopses into natural, concise Vietnamese. " +
                "Preserve numbers, punctuation separators like '·', and any text already in Vietnamese. " +
                "Return ONLY valid JSON: {\"translations\": {\"0\": \"...\", \"1\": \"...\"}} with the exact same numeric string IDs. No markdown."

        internal fun buildBatchPrompt(texts: List<String>): String {
            val arr = JSONArray()
            texts.forEachIndexed { index, text ->
                arr.put(JSONObject().put("id", index.toString()).put("text", text))
            }
            return JSONObject().put("items", arr).toString()
        }

        internal fun parseBatchResponse(raw: String, sourceTexts: List<String>): Map<String, String> {
            val trimmed = raw.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = trimmed.indexOf('{')
            val end = trimmed.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyMap()
            val root = runCatching { JSONObject(trimmed.substring(start, end + 1)) }.getOrNull() ?: return emptyMap()
            val dict = root.optJSONObject("translations") ?: root
            val out = LinkedHashMap<String, String>()
            sourceTexts.forEachIndexed { index, source ->
                val value = dict.optString(index.toString(), "").trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                    out[source] = value
                }
            }
            return out
        }

        private fun friendlyError(error: Throwable): String {
            val causes = generateSequence(error) { it.cause }.take(6).toList()
            return when {
                causes.any { it is TranslationHttpException && it.statusCode in setOf(401, 403) } ->
                    "API Key không hợp lệ hoặc không có quyền truy cập."
                causes.any { it is TranslationHttpException && it.statusCode == 429 } ->
                    "Vượt giới hạn tốc độ API (429), vui lòng thử lại sau."
                causes.any { it is TranslationHttpException } ->
                    "Dịch thất bại (HTTP ${(causes.first { it is TranslationHttpException } as TranslationHttpException).statusCode})."
                causes.any { it is SocketTimeoutException } -> "Kết nối LLM quá hạn, vui lòng thử lại."
                causes.any { it is UnknownHostException || it is SSLException } -> "Không thể kết nối máy chủ LLM, hãy kiểm tra mạng."
                else -> "Dịch khung hình tạm thất bại, vui lòng thử lại."
            }
        }
    }
}
