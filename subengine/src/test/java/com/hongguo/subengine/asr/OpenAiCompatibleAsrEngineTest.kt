package com.hongguo.subengine.asr

import com.hongguo.subengine.extraction.AudioFileOwnership
import com.hongguo.subengine.extraction.AudioInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OpenAiCompatibleAsrEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun `sends multipart verbose_json request, parses segment timestamps, and preserves audio file`() = runBlocking {
        val audioFile = tempFolder.newFile("ep01.m4a").apply { writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03)) }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "task": "transcribe",
                      "language": "chinese",
                      "duration": 12.5,
                      "text": "你到底想干什么我已经告诉过你了",
                      "segments": [
                        {"id": 0, "start": 1.25, "end": 2.8, "text": " 你到底想干什么 "},
                        {"id": 1, "start": 3.0, "end": 4.6, "text": "我已经告诉过你了"}
                      ]
                    }
                    """.trimIndent(),
                ),
        )

        val engine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "groq",
                baseUrl = server.url("/openai/v1").toString(),
                apiKey = "gsk_test_123",
                model = "whisper-large-v3-turbo",
                languageHint = "zh",
                extraHeaders = mapOf("X-Custom-Trace" to "subengine-c4"),
            ),
        )

        val result = engine.transcribe(
            AsrRequest(
                audio = AudioInput(
                    file = audioFile,
                    mimeType = "audio/mp4",
                    durationMs = 12_000L,
                    fingerprint = "fp-1",
                    ownership = AudioFileOwnership.TEMPORARY_PIPELINE,
                ),
                languageHint = "zh",
                promptHint = "霸道总裁短剧",
            ),
        )

        val recorded = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("/openai/v1/audio/transcriptions", recorded.path)
        assertEquals("Bearer gsk_test_123", recorded.getHeader("Authorization"))
        assertEquals("subengine-c4", recorded.getHeader("X-Custom-Trace"))
        val bodyText = recorded.body.readUtf8()
        assertTrue(bodyText.contains("name=\"model\""))
        assertTrue(bodyText.contains("whisper-large-v3-turbo"))
        assertTrue(bodyText.contains("name=\"response_format\""))
        assertTrue(bodyText.contains("verbose_json"))
        assertTrue(bodyText.contains("name=\"timestamp_granularities[]\""))
        assertTrue(bodyText.contains("segment"))
        assertTrue(bodyText.contains("name=\"language\""))
        assertTrue(bodyText.contains("name=\"prompt\""))
        assertTrue(bodyText.contains("霸道总裁短剧"))

        assertEquals("chinese", result.language)
        assertEquals(12_500L, result.durationMs)
        assertEquals(TimestampSource.PROVIDER, result.timestampSource)
        assertEquals(2, result.segments.size)
        assertEquals(1_250L, result.segments[0].startMs)
        assertEquals(2_800L, result.segments[0].endMs)
        assertEquals("你到底想干什么", result.segments[0].text)
        assertEquals(3_000L, result.segments[1].startMs)
        assertEquals(4_600L, result.segments[1].endMs)

        // Contract rule: ASR must never delete AudioInput.file
        assertTrue(audioFile.exists())
    }

    @Test
    fun `throws UnsupportedTimestampOutputException when provider omits segment timestamps`() = runBlocking {
        val audioFile = tempFolder.newFile("ep02.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"text": "你到底想干什么"}"""),
        )

        val engine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "custom",
                baseUrl = server.url("/v1").toString(),
                apiKey = "key",
                model = "plain-transcribe",
            ),
        )

        try {
            engine.transcribe(
                AsrRequest(
                    audio = AudioInput(audioFile, "audio/mp4", 5_000L, fingerprint = "fp-2"),
                ),
            )
            fail("Expected UnsupportedTimestampOutputException")
        } catch (_: UnsupportedTimestampOutputException) {
            // expected: never fabricate fake timestamps
        }
        assertTrue(audioFile.exists())
    }

    @Test
    fun `throws AsrHttpException with status code on HTTP error`() = runBlocking {
        val audioFile = tempFolder.newFile("ep03.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setBody("""{"error": {"message": "Rate limit exceeded"}}"""),
        )

        val engine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "groq",
                baseUrl = server.url("/openai/v1").toString(),
                apiKey = "key",
                model = "whisper-large-v3-turbo",
            ),
        )

        try {
            engine.transcribe(
                AsrRequest(
                    audio = AudioInput(audioFile, "audio/mp4", 5_000L, fingerprint = "fp-3"),
                ),
            )
            fail("Expected AsrHttpException")
        } catch (e: AsrHttpException) {
            assertEquals(429, e.statusCode)
            assertTrue(e.responseBody.contains("Rate limit exceeded"))
        }
    }

    @Test
    fun `cancelling coroutine aborts in-flight HTTP call promptly`() = runBlocking {
        val audioFile = tempFolder.newFile("ep04.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val requestReceived = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestReceived.countDown()
                return MockResponse()
                    .setResponseCode(200)
                    .setHeadersDelay(5, TimeUnit.SECONDS)
                    .setBody("""{"segments": []}""")
            }
        }

        val engine = OpenAiCompatibleAsrEngine(
            config = AsrProviderConfig(
                providerId = "groq",
                baseUrl = server.url("/openai/v1").toString(),
                apiKey = "key",
                model = "whisper-large-v3-turbo",
            ),
        )

        val startMs = System.currentTimeMillis()
        val job = launch(Dispatchers.Default) {
            engine.transcribe(
                AsrRequest(
                    audio = AudioInput(audioFile, "audio/mp4", 5_000L, fingerprint = "fp-4"),
                ),
            )
        }

        assertTrue(requestReceived.await(2, TimeUnit.SECONDS))
        job.cancel(CancellationException("Episode changed"))
        job.join()
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Cancellation should abort well before 5s delay (took ${elapsedMs}ms)", elapsedMs < 2_500L)
        assertTrue(audioFile.exists())
    }
}
