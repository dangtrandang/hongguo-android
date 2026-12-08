package com.hongguo.subengine.translation

import com.hongguo.subengine.context.CharacterProfile
import com.hongguo.subengine.context.CharacterRelationship
import com.hongguo.subengine.context.GlossaryEntry
import com.hongguo.subengine.context.SeriesContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DefaultLlmTranslatorTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleRequest(): TranslationRequest = TranslationRequest(
        context = SeriesContext(
            seriesId = "series-1",
            seriesTitle = "霸道总裁爱上我",
            synopsis = "豪门爱情短剧",
            characters = listOf(CharacterProfile("顾总", "Cố tổng", "CEO", "tôi")),
            relationships = listOf(CharacterRelationship("顾总", "林晚", "tôi", "cô")),
            glossary = listOf(
                GlossaryEntry("集团", "tập đoàn", userConfirmed = false),
                GlossaryEntry("顾氏", "Cố thị", userConfirmed = true),
            ),
        ),
        segments = listOf(
            TranslationSegmentInput("s001", "你到底想干什么"),
            TranslationSegmentInput("s002", "我已经告诉过你了"),
        ),
        maxCharsPerCue = 64,
    )

    @Test
    fun `translates via OPENAI_COMPATIBLE with json_object mode, prioritized glossary, and no timestamps`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "{\"translations\":[{\"id\":\"s002\",\"text\":\"Tôi đã nói với cô rồi.\"},{\"id\":\"s001\",\"text\":\"Rốt cuộc cô muốn gì?\"}]}"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val config = TranslationProviderConfig(
            providerId = "deepseek",
            format = TranslationApiFormat.OPENAI_COMPATIBLE,
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test-openai",
            model = "deepseek-chat",
            extraHeaders = mapOf("X-App" to "hongguo-sub"),
        )
        val translator = DefaultLlmTranslator(config)
        val outcome = translator.translateAndValidate(sampleRequest())

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-test-openai", recorded.getHeader("Authorization"))
        assertEquals("hongguo-sub", recorded.getHeader("X-App"))

        val body = JSONObject(recorded.body.readUtf8())
        assertEquals("deepseek-chat", body.getString("model"))
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))

        val userContent = JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
        val glossary = userContent.getJSONObject("context").getJSONArray("glossary")
        // User-confirmed glossary entry ("顾氏") must appear first
        assertEquals("顾氏", glossary.getJSONObject(0).getString("source"))
        assertTrue(glossary.getJSONObject(0).getBoolean("confirmed"))

        // Segments payload must not leak timestamps
        val seg0 = userContent.getJSONArray("segments").getJSONObject(0)
        assertFalse(seg0.has("start_ms"))
        assertFalse(seg0.has("end_ms"))

        // Reordered LLM output is normalized to Valid in request order
        val valid = outcome as TranslationValidationResult.Valid
        assertEquals(listOf("s001", "s002"), valid.normalizedTranslations.map { it.id })
        assertEquals("Rốt cuộc cô muốn gì?", valid.normalizedTranslations[0].text)
    }

    @Test
    fun `translates via GEMINI protocol with responseMimeType application json`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "candidates": [
                        {
                          "content": {
                            "parts": [
                              {
                                "text": "{\"translations\":[{\"id\":\"s001\",\"text\":\"Cô muốn gì?\"},{\"id\":\"s002\",\"text\":\"Tôi nói rồi.\"}]}"
                              }
                            ]
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val config = TranslationProviderConfig(
            providerId = "gemini",
            format = TranslationApiFormat.GEMINI,
            baseUrl = server.url("/v1beta").toString(),
            apiKey = "AIza-test-key",
            model = "gemini-2.5-flash",
        )
        val translator = DefaultLlmTranslator(config)
        val outcome = translator.translateAndValidate(sampleRequest())

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", recorded.path)
        assertEquals("AIza-test-key", recorded.getHeader("x-goog-api-key"))
        val body = JSONObject(recorded.body.readUtf8())
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"))

        val valid = outcome as TranslationValidationResult.Valid
        assertEquals(2, valid.normalizedTranslations.size)
    }

    @Test
    fun `translates via ANTHROPIC messages protocol`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "content": [
                        {
                          "type": "text",
                          "text": "{\"translations\":[{\"id\":\"s001\",\"text\":\"Rốt cuộc cô muốn gì?\"},{\"id\":\"s002\",\"text\":\"Tôi đã nói rồi.\"}]}"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val config = TranslationProviderConfig(
            providerId = "anthropic",
            format = TranslationApiFormat.ANTHROPIC,
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-ant-test",
            model = "claude-3-5-haiku-latest",
        )
        val translator = DefaultLlmTranslator(config)
        val outcome = translator.translateAndValidate(sampleRequest())

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/v1/messages", recorded.path)
        assertEquals("sk-ant-test", recorded.getHeader("x-api-key"))
        assertEquals("2023-06-01", recorded.getHeader("anthropic-version"))

        val valid = outcome as TranslationValidationResult.Valid
        assertEquals("Rốt cuộc cô muốn gì?", valid.normalizedTranslations[0].text)
    }

    @Test
    fun `returns Invalid MALFORMED_JSON when LLM returns broken JSON and throws TranslationHttpException on 429`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"choices":[{"message":{"content":"Not valid json at all"}}]}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setBody("""{"error":{"message":"Quota exceeded"}}"""),
        )

        val config = TranslationProviderConfig(
            providerId = "openai",
            format = TranslationApiFormat.OPENAI_COMPATIBLE,
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            model = "gpt-4o-mini",
        )
        val translator = DefaultLlmTranslator(config)

        val malformed = translator.translateAndValidate(sampleRequest())
        assertTrue(malformed is TranslationValidationResult.Invalid)
        assertEquals(
            TranslationErrorKind.MALFORMED_JSON,
            (malformed as TranslationValidationResult.Invalid).errorKind,
        )

        try {
            translator.translateAndValidate(sampleRequest())
            fail("Expected TranslationHttpException on HTTP 429")
        } catch (e: TranslationHttpException) {
            assertEquals(429, e.statusCode)
            assertTrue(e.responseBody.contains("Quota exceeded"))
        }
    }

    @Test
    fun `cancelling coroutine aborts in-flight LLM HTTP call promptly`() = runBlocking {
        val requestReceived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestReceived.countDown()
                return MockResponse()
                    .setResponseCode(200)
                    .setHeadersDelay(5, TimeUnit.SECONDS)
                    .setBody("""{"choices":[{"message":{"content":"{\"translations\":[]}"}}]}""")
            }
        }

        val config = TranslationProviderConfig(
            providerId = "openai",
            format = TranslationApiFormat.OPENAI_COMPATIBLE,
            baseUrl = server.url("/v1").toString(),
            apiKey = "sk-test",
            model = "gpt-4o-mini",
        )
        val translator = DefaultLlmTranslator(config)

        val startMs = System.currentTimeMillis()
        val job = launch(Dispatchers.Default) {
            translator.translateAndValidate(sampleRequest())
        }

        assertTrue(requestReceived.await(2, TimeUnit.SECONDS))
        job.cancel(CancellationException("User left episode"))
        job.join()

        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("Cancellation must abort HTTP request promptly (took ${elapsedMs}ms)", elapsedMs < 2_500L)
    }
}
