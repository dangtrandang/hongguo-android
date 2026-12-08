package com.hongguo.android.subtitle

import com.hongguo.subengine.translation.MultiFormatTranslationProvider
import com.hongguo.subengine.translation.TranslationProviderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class MetadataTranslationStatus {
    IDLE,
    TRANSLATING,
    READY,
    FAILED,
}

internal data class TranslatedDramaMetadata(
    val seriesId: String,
    val titleVi: String? = null,
    val summaryVi: String? = null,
    val status: MetadataTranslationStatus = MetadataTranslationStatus.IDLE,
    val errorMessage: String? = null,
)

/**
 * Translates drama title and synopsis (Chinese -> Vietnamese) using the user's configured LLM
 * and caches the result permanently on disk per `seriesId + sourceHash + model`.
 */
internal class DramaMetadataTranslator(
    private val cacheDir: File,
    private val scope: CoroutineScope,
) {
    private val states = ConcurrentHashMap<String, MutableStateFlow<TranslatedDramaMetadata>>()
    private val inFlight = ConcurrentHashMap<String, Boolean>()

    fun observe(seriesId: String): StateFlow<TranslatedDramaMetadata> =
        stateFlow(seriesId).asStateFlow()

    fun translateIfNeeded(
        seriesId: String,
        title: String,
        summary: String,
        settings: SubtitleSettings,
    ) {
        if (seriesId.isBlank() || (title.isBlank() && summary.isBlank())) return
        if (!settings.isLlmConfigured) return

        val flow = stateFlow(seriesId)
        val sourceHash = computeHash("$title\n---\n$summary|${settings.llmModel}")

        // 1. Check disk cache synchronously inside IO coroutine first.
        if (inFlight.putIfAbsent(seriesId, true) != null) return

        scope.launch(Dispatchers.IO) {
            try {
                val cached = readCache(seriesId, sourceHash)
                if (cached != null) {
                    flow.value = cached
                    return@launch
                }

                flow.value = flow.value.copy(
                    status = MetadataTranslationStatus.TRANSLATING,
                    errorMessage = null,
                )

                val provider = MultiFormatTranslationProvider(settings.llmFormat)
                val config = TranslationProviderConfig(
                    providerId = settings.llmProviderId.trim(),
                    format = settings.llmFormat,
                    baseUrl = settings.llmBaseUrl.trim(),
                    apiKey = settings.llmApiKey.trim(),
                    model = settings.llmModel.trim(),
                )
                val systemPrompt =
                    "You translate Chinese short-drama titles and synopses into natural, engaging Vietnamese. " +
                        "Return ONLY a valid JSON object: {\"title\": \"...\", \"summary\": \"...\"} with no markdown or extra text."
                val userPrompt = JSONObject().apply {
                    put("title", title)
                    put("summary", summary)
                }.toString()

                val raw = provider.completeJson(config, systemPrompt, userPrompt)
                val parsed = parseJsonObject(raw)
                val titleVi = parsed.optString("title", "").trim().ifEmpty { title }
                val summaryVi = parsed.optString("summary", "").trim().ifEmpty { summary }

                val ready = TranslatedDramaMetadata(
                    seriesId = seriesId,
                    titleVi = titleVi,
                    summaryVi = summaryVi,
                    status = MetadataTranslationStatus.READY,
                )
                writeCacheAtomically(seriesId, sourceHash, titleVi, summaryVi)
                flow.value = ready
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                flow.value = flow.value.copy(
                    status = MetadataTranslationStatus.FAILED,
                    errorMessage = e.message ?: e::class.java.simpleName,
                )
            } finally {
                inFlight.remove(seriesId)
            }
        }
    }

    private fun parseJsonObject(raw: String): JSONObject {
        val trimmed = raw.trim()
        val first = trimmed.indexOf('{')
        val last = trimmed.lastIndexOf('}')
        val candidate = if (first >= 0 && last > first) trimmed.substring(first, last + 1) else trimmed
        return JSONObject(candidate)
    }

    private fun readCache(seriesId: String, expectedHash: String): TranslatedDramaMetadata? {
        val file = cacheFile(seriesId)
        if (!file.isFile) return null
        return runCatching {
            val obj = JSONObject(file.readText(StandardCharsets.UTF_8))
            if (obj.optString("source_hash") != expectedHash) return null
            TranslatedDramaMetadata(
                seriesId = seriesId,
                titleVi = obj.optString("title_vi", "").ifBlank { null },
                summaryVi = obj.optString("summary_vi", "").ifBlank { null },
                status = MetadataTranslationStatus.READY,
            )
        }.getOrNull()
    }

    private fun writeCacheAtomically(
        seriesId: String,
        sourceHash: String,
        titleVi: String,
        summaryVi: String,
    ) {
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val target = cacheFile(seriesId)
        val tmp = File(cacheDir, "${target.name}.${UUID.randomUUID()}.tmp")
        val json = JSONObject().apply {
            put("source_hash", sourceHash)
            put("title_vi", titleVi)
            put("summary_vi", summaryVi)
        }.toString(2)
        var moved = false
        try {
            tmp.writeText(json, StandardCharsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            moved = true
        } finally {
            if (!moved) runCatching { tmp.delete() }
        }
    }

    private fun cacheFile(seriesId: String): File {
        val safe = seriesId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "unknown" }
        return File(cacheDir, "$safe.json")
    }

    private fun stateFlow(seriesId: String): MutableStateFlow<TranslatedDramaMetadata> =
        states.computeIfAbsent(seriesId) { MutableStateFlow(TranslatedDramaMetadata(seriesId)) }

    private fun computeHash(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
