package com.hongguo.subengine.asr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToLong

/** HTTP error returned by an ASR provider endpoint. */
class AsrHttpException(
    val statusCode: Int,
    val responseBody: String,
    message: String = "ASR request failed with HTTP $statusCode",
) : IOException(message)

/**
 * OpenAI-compatible multipart `/audio/transcriptions` ASR adapter supporting Groq, OpenAI,
 * and any compatible transcription endpoint.
 *
 * Contract guarantees:
 * - Requests `verbose_json` with segment-level timestamps.
 * - Throws [UnsupportedTimestampOutputException] if a provider omits usable segment timestamps
 *   (never fabricates fake timestamps).
 * - Cancels the underlying OkHttp call immediately when the calling coroutine is cancelled.
 * - Never deletes [AsrRequest.audio] files.
 */
class OpenAiCompatibleAsrEngine(
    private val config: AsrProviderConfig,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val includeTimestampGranularities: Boolean = true,
) : SpeechToTextEngine {

    override suspend fun transcribe(request: AsrRequest): AsrResult = withContext(ioDispatcher) {
        val audioFile = request.audio.file
        if (!audioFile.isFile || audioFile.length() <= 0L) {
            throw IOException("ASR audio file is missing or empty: ${audioFile.absolutePath}")
        }

        val url = resolveTranscriptionUrl(config.baseUrl)
        val mediaType = (request.audio.mimeType.ifBlank { "audio/mp4" }).toMediaTypeOrNull()
        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = audioFile.name.ifBlank { "audio.m4a" },
                body = audioFile.asRequestBody(mediaType),
            )
            .addFormDataPart("model", config.model)
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("temperature", "0")

        val language = request.languageHint.ifBlank { config.languageHint }.trim()
        if (language.isNotEmpty()) {
            multipartBuilder.addFormDataPart("language", language)
        }
        if (includeTimestampGranularities) {
            multipartBuilder.addFormDataPart("timestamp_granularities[]", "segment")
        }
        val promptHint = request.promptHint?.trim().orEmpty()
        if (promptHint.isNotEmpty()) {
            multipartBuilder.addFormDataPart("prompt", promptHint)
        }

        val httpRequestBuilder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Accept", "application/json")
            .post(multipartBuilder.build())

        for ((headerName, headerValue) in config.extraHeaders) {
            httpRequestBuilder.header(headerName, headerValue)
        }

        val call = httpClient.newCall(httpRequestBuilder.build())
        val (statusCode, responseBody) = executeCancellable(call)

        if (statusCode !in 200..299) {
            throw AsrHttpException(
                statusCode = statusCode,
                responseBody = responseBody.take(512),
                message = "ASR provider '${config.providerId}' failed with HTTP $statusCode: ${responseBody.take(200)}",
            )
        }

        parseVerboseJson(responseBody, request, language)
    }

    private suspend fun executeCancellable(call: Call): Pair<Int, String> =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation {
                call.cancel()
            }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isCancelled) return
                        continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            try {
                                val bodyText = res.body?.string().orEmpty()
                                if (continuation.isActive) {
                                    continuation.resume(res.code to bodyText)
                                }
                            } catch (e: IOException) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(e)
                                }
                            }
                        }
                    }
                },
            )
        }

    private fun parseVerboseJson(
        rawBody: String,
        request: AsrRequest,
        requestedLanguage: String,
    ): AsrResult {
        val root = try {
            JSONObject(rawBody)
        } catch (e: JSONException) {
            throw IOException("ASR provider '${config.providerId}' returned invalid JSON: ${e.message}", e)
        }

        val segmentsArray = root.optJSONArray("segments")
            ?: throw UnsupportedTimestampOutputException(
                "ASR provider '${config.providerId}' (model '${config.model}') did not return segment-level timestamps.",
            )

        val detectedLanguage = root.optString("language", "")
            .trim()
            .ifEmpty { requestedLanguage.ifEmpty { "zh" } }

        val providerDurationSec = root.optDouble("duration", Double.NaN)
        val durationMsFromProvider = if (!providerDurationSec.isNaN() && providerDurationSec > 0.0) {
            (providerDurationSec * 1_000.0).roundToLong()
        } else {
            0L
        }

        val parsedSegments = ArrayList<AsrSegment>(segmentsArray.length())
        var maxEndMs = 0L

        for (i in 0 until segmentsArray.length()) {
            val item = segmentsArray.optJSONObject(i) ?: continue
            val text = item.optString("text", "").trim()
            if (text.isEmpty()) continue

            val startSec = item.optDouble("start", Double.NaN)
            val endSec = item.optDouble("end", Double.NaN)
            if (startSec.isNaN() || endSec.isNaN()) {
                throw UnsupportedTimestampOutputException(
                    "ASR segment at index $i from '${config.providerId}' is missing numeric start/end timestamps.",
                )
            }

            val startMs = (startSec * 1_000.0).roundToLong().coerceAtLeast(0L)
            val endMs = (endSec * 1_000.0).roundToLong()
            if (endMs <= startMs) {
                continue
            }

            if (endMs > maxEndMs) maxEndMs = endMs
            val segId = "seg_" + (parsedSegments.size + 1).toString().padStart(3, '0')
            parsedSegments.add(
                AsrSegment(
                    id = segId,
                    startMs = startMs,
                    endMs = endMs,
                    text = text,
                ),
            )
        }

        if (segmentsArray.length() > 0 && parsedSegments.isEmpty() && root.optString("text", "").isNotBlank()) {
            throw UnsupportedTimestampOutputException(
                "ASR provider '${config.providerId}' returned segments without valid positive-duration timestamps.",
            )
        }

        val finalDurationMs = when {
            durationMsFromProvider > 0L -> durationMsFromProvider
            request.audio.durationMs > 0L -> request.audio.durationMs
            else -> maxEndMs
        }

        return AsrResult(
            language = detectedLanguage,
            durationMs = finalDurationMs,
            segments = parsedSegments,
            timestampSource = TimestampSource.PROVIDER,
        )
    }

    private fun resolveTranscriptionUrl(baseUrl: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith("/audio/transcriptions")) {
            trimmed
        } else {
            "$trimmed/audio/transcriptions"
        }
    }

    companion object {
        const val GROQ_BASE_URL = "https://api.groq.com/openai/v1"
        const val GROQ_DEFAULT_MODEL = "whisper-large-v3-turbo"
        const val OPENAI_BASE_URL = "https://api.openai.com/v1"
        const val OPENAI_DEFAULT_MODEL = "whisper-1"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()

        fun forGroq(
            apiKey: String,
            model: String = GROQ_DEFAULT_MODEL,
            languageHint: String = "zh",
            httpClient: OkHttpClient = defaultHttpClient(),
        ): OpenAiCompatibleAsrEngine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "groq",
                baseUrl = GROQ_BASE_URL,
                apiKey = apiKey,
                model = model,
                languageHint = languageHint,
            ),
            httpClient = httpClient,
        )

        fun forOpenAi(
            apiKey: String,
            model: String = OPENAI_DEFAULT_MODEL,
            languageHint: String = "zh",
            httpClient: OkHttpClient = defaultHttpClient(),
        ): OpenAiCompatibleAsrEngine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "openai",
                baseUrl = OPENAI_BASE_URL,
                apiKey = apiKey,
                model = model,
                languageHint = languageHint,
            ),
            httpClient = httpClient,
        )
    }
}
