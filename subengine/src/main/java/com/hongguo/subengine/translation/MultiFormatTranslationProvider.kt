package com.hongguo.subengine.translation

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** HTTP error returned by an LLM translation provider endpoint. */
class TranslationHttpException(
    val statusCode: Int,
    val responseBody: String,
    message: String = "Translation request failed with HTTP $statusCode",
) : IOException(message)

/**
 * Multi-protocol HTTP transport supporting OpenAI-compatible (`/chat/completions`),
 * Gemini (`/models/{model}:generateContent`), and Anthropic (`/messages`) APIs.
 *
 * Cancels the underlying OkHttp call immediately when the calling coroutine is cancelled.
 */
class MultiFormatTranslationProvider(
    override val format: TranslationApiFormat,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val temperature: Double = 0.2,
    private val maxTokens: Int = 4096,
) : TranslationProvider {

    override suspend fun completeJson(
        config: TranslationProviderConfig,
        systemPrompt: String,
        userPrompt: String,
    ): String = withContext(ioDispatcher) {
        val request = when (config.format) {
            TranslationApiFormat.OPENAI_COMPATIBLE -> buildOpenAiRequest(config, systemPrompt, userPrompt)
            TranslationApiFormat.GEMINI -> buildGeminiRequest(config, systemPrompt, userPrompt)
            TranslationApiFormat.ANTHROPIC -> buildAnthropicRequest(config, systemPrompt, userPrompt)
        }

        val call = httpClient.newCall(request)
        val (statusCode, responseBody) = executeCancellable(call)

        if (statusCode !in 200..299) {
            throw TranslationHttpException(
                statusCode = statusCode,
                responseBody = responseBody.take(512),
                message = "Translation provider '${config.providerId}' failed with HTTP $statusCode: ${responseBody.take(200)}",
            )
        }

        when (config.format) {
            TranslationApiFormat.OPENAI_COMPATIBLE -> extractOpenAiContent(responseBody, config.providerId)
            TranslationApiFormat.GEMINI -> extractGeminiContent(responseBody, config.providerId)
            TranslationApiFormat.ANTHROPIC -> extractAnthropicContent(responseBody, config.providerId)
        }
    }

    private fun buildOpenAiRequest(
        config: TranslationProviderConfig,
        systemPrompt: String,
        userPrompt: String,
    ): Request {
        val url = resolveEndpoint(config.baseUrl, "/chat/completions")
        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", temperature)
            put("response_format", JSONObject().put("type", "json_object"))
            put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt)),
            )
        }
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .applyExtraHeaders(config.extraHeaders)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun buildGeminiRequest(
        config: TranslationProviderConfig,
        systemPrompt: String,
        userPrompt: String,
    ): Request {
        val trimmedBase = config.baseUrl.trim().trimEnd('/')
        val url = if (trimmedBase.contains(":generateContent")) {
            trimmedBase
        } else {
            "$trimmedBase/models/${config.model}:generateContent"
        }

        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))),
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userPrompt))),
                ),
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", temperature)
                    .put("responseMimeType", "application/json"),
            )
        }
        return Request.Builder()
            .url(url)
            .header("x-goog-api-key", config.apiKey)
            .header("Content-Type", "application/json")
            .applyExtraHeaders(config.extraHeaders)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun buildAnthropicRequest(
        config: TranslationProviderConfig,
        systemPrompt: String,
        userPrompt: String,
    ): Request {
        val url = resolveEndpoint(config.baseUrl, "/messages")
        val payload = JSONObject().apply {
            put("model", config.model)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("system", systemPrompt)
            put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", userPrompt)),
            )
        }
        return Request.Builder()
            .url(url)
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", ANTHROPIC_API_VERSION)
            .header("Content-Type", "application/json")
            .applyExtraHeaders(config.extraHeaders)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun extractOpenAiContent(rawBody: String, providerId: String): String {
        val root = parseEnvelope(rawBody, providerId)
        val choices = root.optJSONArray("choices")
            ?: throw IOException("Provider '$providerId' response missing 'choices'")
        val first = choices.optJSONObject(0)
            ?: throw IOException("Provider '$providerId' returned empty 'choices'")
        val message = first.optJSONObject("message")
            ?: throw IOException("Provider '$providerId' response missing 'message'")
        return message.optString("content", "")
    }

    private fun extractGeminiContent(rawBody: String, providerId: String): String {
        val root = parseEnvelope(rawBody, providerId)
        val candidates = root.optJSONArray("candidates")
            ?: throw IOException("Provider '$providerId' response missing 'candidates'")
        val first = candidates.optJSONObject(0)
            ?: throw IOException("Provider '$providerId' returned empty 'candidates'")
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
            ?: throw IOException("Provider '$providerId' response missing 'content.parts'")
        val combined = StringBuilder()
        for (i in 0 until parts.length()) {
            val text = parts.optJSONObject(i)?.optString("text", "").orEmpty()
            if (text.isNotEmpty()) combined.append(text)
        }
        return combined.toString()
    }

    private fun extractAnthropicContent(rawBody: String, providerId: String): String {
        val root = parseEnvelope(rawBody, providerId)
        val content = root.optJSONArray("content")
            ?: throw IOException("Provider '$providerId' response missing 'content'")
        val combined = StringBuilder()
        for (i in 0 until content.length()) {
            val block = content.optJSONObject(i) ?: continue
            if (block.optString("type") == "text") {
                combined.append(block.optString("text", ""))
            }
        }
        return combined.toString()
    }

    private fun parseEnvelope(rawBody: String, providerId: String): JSONObject = try {
        JSONObject(rawBody)
    } catch (e: JSONException) {
        throw IOException("Provider '$providerId' returned invalid HTTP JSON envelope: ${e.message}", e)
    }

    private fun resolveEndpoint(baseUrl: String, suffix: String): String {
        val trimmed = baseUrl.trim().trimEnd('/')
        return if (trimmed.endsWith(suffix)) trimmed else "$trimmed$suffix"
    }

    private fun Request.Builder.applyExtraHeaders(headers: Map<String, String>): Request.Builder {
        for ((name, value) in headers) {
            header(name, value)
        }
        return this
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

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val ANTHROPIC_API_VERSION = "2023-06-01"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
