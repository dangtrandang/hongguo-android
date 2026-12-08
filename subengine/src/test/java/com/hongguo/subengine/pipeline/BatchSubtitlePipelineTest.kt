package com.hongguo.subengine.pipeline

import com.hongguo.subengine.asr.AsrRequest
import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.asr.SpeechToTextEngine
import com.hongguo.subengine.data.DefaultSubtitleRepository
import com.hongguo.subengine.data.LocalFileSubtitleCache
import com.hongguo.subengine.extraction.AudioExtractor
import com.hongguo.subengine.extraction.AudioFileOwnership
import com.hongguo.subengine.extraction.AudioInput
import com.hongguo.subengine.extraction.RandomAccessMediaInput
import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.model.TranslationResult
import com.hongguo.subengine.translation.LlmTranslator
import com.hongguo.subengine.translation.TranslationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BatchSubtitlePipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleAsrResult(): AsrResult = AsrResult(
        language = "zh",
        durationMs = 20_000L,
        segments = listOf(
            AsrSegment("r1", 1_000L, 3_000L, "你好"),
            AsrSegment("r2", 3_500L, 5_000L, "怎么了"),
            AsrSegment("r3", 6_000L, 8_000L, "快走吧"),
            AsrSegment("r4", 9_000L, 11_000L, "别回头"),
        ),
    )

    private fun fakeAudioExtractor(
        tempDir: File,
        fingerprint: String = "audio-fp-ep1",
        createdFiles: MutableList<File> = mutableListOf(),
    ): AudioExtractor = object : AudioExtractor {
        override suspend fun extract(source: RandomAccessMediaInput): AudioInput {
            val file = File(tempDir, "tmp_${source.episodeId}_${System.nanoTime()}.m4a").apply {
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            createdFiles.add(file)
            return AudioInput(
                file = file,
                mimeType = "audio/mp4",
                durationMs = 20_000L,
                fingerprint = fingerprint,
                ownership = AudioFileOwnership.TEMPORARY_PIPELINE,
            )
        }
    }

    private fun baseConfig(translationModel: String = "gpt-4o-mini") = SubtitlePipelineConfig(
        asrProviderId = "groq",
        asrModel = "whisper-large-v3-turbo",
        sourceLanguageHint = "zh",
        targetLanguage = "vi",
        translationProviderId = "openai",
        translationModel = translationModel,
        promptVersion = "v1",
        pipelineVersion = "v1",
    )

    @Test
    fun `runs full pipeline, retries only failed IDs on PartialValid, and deletes temp audio`() = runBlocking {
        val cacheRoot = tempFolder.newFolder("cache-retry")
        val tempAudioDir = tempFolder.newFolder("audio-retry")
        val createdFiles = CopyOnWriteArrayList<File>()
        val repo = DefaultSubtitleRepository(LocalFileSubtitleCache(cacheRoot, Dispatchers.IO))
        val asrCalls = AtomicInteger(0)
        val requestedBatches = CopyOnWriteArrayList<List<String>>()

        val asr = object : SpeechToTextEngine {
            override suspend fun transcribe(request: AsrRequest): AsrResult {
                asrCalls.incrementAndGet()
                return sampleAsrResult()
            }
        }

        // Batch size = 4: first call returns 2 valid (s001, s004), 1 missing (s002), 1 duplicate (s003).
        // Second call must ONLY retry [s002, s003]!
        val llm = object : LlmTranslator {
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                val ids = request.segments.map { it.id }
                requestedBatches.add(ids)
                val translations = if (requestedBatches.size == 1) {
                    listOf(
                        TranslatedSegment("s001", "Xin chào"),
                        TranslatedSegment("s003", "Đi nhanh A"),
                        TranslatedSegment("s003", "Đi nhanh B"),
                        TranslatedSegment("s004", "Đừng quay lại"),
                    )
                } else {
                    ids.map { id -> TranslatedSegment(id, "Dịch lại $id") }
                }
                return TranslationResult(translations, "openai", "gpt-4o-mini", "v1")
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val pipeline = BatchSubtitlePipeline(
                scope = scope,
                config = baseConfig(),
                audioExtractor = fakeAudioExtractor(tempAudioDir, createdFiles = createdFiles),
                asrEngine = asr,
                batchCoordinator = BatchTranslationCoordinator(llm, batchSize = 4, maxRetriesPerBatch = 2),
                repository = repo,
            )

            val mediaInput = RandomAccessMediaInput("series1", "ep1") { null }
            val outcome = pipeline.requestEpisode(mediaInput, TaskPriority.FOREGROUND_ACTIVE)
            assertEquals(TaskSubmitOutcome.STARTED, outcome)

            val finalSnapshot = withTimeout(5_000L) {
                pipeline.observe("series1", "ep1").first { it.state == PipelineState.READY }
            }

            assertEquals(1, asrCalls.get())
            assertEquals(
                listOf(listOf("s001", "s002", "s003", "s004"), listOf("s002", "s003")),
                requestedBatches,
            )
            assertEquals("Xin chào", finalSnapshot.track?.segments?.get(0)?.translatedText)
            assertEquals("Dịch lại s002", finalSnapshot.track?.segments?.get(1)?.translatedText)
            assertEquals("Dịch lại s003", finalSnapshot.track?.segments?.get(2)?.translatedText)
            assertEquals("Đừng quay lại", finalSnapshot.track?.segments?.get(3)?.translatedText)
            assertTrue(createdFiles.isNotEmpty())
            assertTrue("Temporary audio files must be deleted", createdFiles.all { !it.exists() })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resumes from PARTIAL cache after mid-episode network error without re-running ASR or completed batches`() = runBlocking {
        val cacheRoot = tempFolder.newFolder("cache-resume")
        val tempAudioDir = tempFolder.newFolder("audio-resume")
        val repo = DefaultSubtitleRepository(LocalFileSubtitleCache(cacheRoot, Dispatchers.IO))
        val asrCalls = AtomicInteger(0)
        val batchCallsRun1 = CopyOnWriteArrayList<List<String>>()
        val batchCallsRun2 = CopyOnWriteArrayList<List<String>>()

        val asr = object : SpeechToTextEngine {
            override suspend fun transcribe(request: AsrRequest): AsrResult {
                asrCalls.incrementAndGet()
                return sampleAsrResult()
            }
        }

        // Run 1: batchSize = 2 -> batch 1 [s001, s002] succeeds, batch 2 [s003, s004] fails network
        val failingLlm = object : LlmTranslator {
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                val ids = request.segments.map { it.id }
                batchCallsRun1.add(ids)
                if ("s003" in ids) throw IOException("Network dropped")
                return TranslationResult(ids.map { TranslatedSegment(it, "VN $it") }, "openai", "gpt-4o-mini", "v1")
            }
        }

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val pipeline1 = BatchSubtitlePipeline(
                scope = scope1,
                config = baseConfig(),
                audioExtractor = fakeAudioExtractor(tempAudioDir),
                asrEngine = asr,
                batchCoordinator = BatchTranslationCoordinator(failingLlm, batchSize = 2, maxRetriesPerBatch = 0),
                repository = repo,
            )
            pipeline1.requestEpisode(RandomAccessMediaInput("series1", "ep1") { null }, TaskPriority.FOREGROUND_ACTIVE)

            val partialSnapshot = withTimeout(5_000L) {
                pipeline1.observe("series1", "ep1").first {
                    it.state == PipelineState.PARTIAL && it.errorMessage != null
                }
            }
            assertEquals("VN s001", partialSnapshot.track?.segments?.get(0)?.translatedText)
            assertEquals(null, partialSnapshot.track?.segments?.get(2)?.translatedText)
        } finally {
            scope1.cancel()
        }

        // Run 2: network recovers -> ASR must NOT be called again, and only [s003, s004] are translated
        val healthyLlm = object : LlmTranslator {
            override suspend fun translate(request: TranslationRequest): TranslationResult {
                val ids = request.segments.map { it.id }
                batchCallsRun2.add(ids)
                return TranslationResult(ids.map { TranslatedSegment(it, "VN $it") }, "openai", "gpt-4o-mini", "v1")
            }
        }

        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val pipeline2 = BatchSubtitlePipeline(
                scope = scope2,
                config = baseConfig(),
                audioExtractor = fakeAudioExtractor(tempAudioDir),
                asrEngine = asr,
                batchCoordinator = BatchTranslationCoordinator(healthyLlm, batchSize = 2, maxRetriesPerBatch = 0),
                repository = repo,
            )
            pipeline2.requestEpisode(RandomAccessMediaInput("series1", "ep1") { null }, TaskPriority.FOREGROUND_ACTIVE)

            val readySnapshot = withTimeout(5_000L) {
                pipeline2.observe("series1", "ep1").first { it.state == PipelineState.READY }
            }
            assertEquals(1, asrCalls.get())
            assertEquals(listOf(listOf("s003", "s004")), batchCallsRun2)
            assertEquals(4, readySnapshot.track?.segments?.count { !it.translatedText.isNullOrBlank() })

            // Run 3: reopening with same config -> 0 ASR calls, 0 LLM calls
            val llmCallsBeforeReopen = batchCallsRun2.size
            val pipeline3 = BatchSubtitlePipeline(
                scope = scope2,
                config = baseConfig(),
                audioExtractor = fakeAudioExtractor(tempAudioDir),
                asrEngine = asr,
                batchCoordinator = BatchTranslationCoordinator(healthyLlm, batchSize = 2, maxRetriesPerBatch = 0),
                repository = repo,
            )
            pipeline3.requestEpisode(RandomAccessMediaInput("series1", "ep1") { null }, TaskPriority.FOREGROUND_ACTIVE)
            withTimeout(5_000L) {
                pipeline3.observe("series1", "ep1").first { it.state == PipelineState.READY }
            }
            assertEquals(1, asrCalls.get())
            assertEquals(llmCallsBeforeReopen, batchCallsRun2.size)

            // Run 4: switching LLM model -> still 0 extra ASR calls, only re-translates
            val pipeline4 = BatchSubtitlePipeline(
                scope = scope2,
                config = baseConfig(translationModel = "deepseek-chat"),
                audioExtractor = fakeAudioExtractor(tempAudioDir),
                asrEngine = asr,
                batchCoordinator = BatchTranslationCoordinator(healthyLlm, batchSize = 4, maxRetriesPerBatch = 0),
                repository = repo,
            )
            pipeline4.requestEpisode(RandomAccessMediaInput("series1", "ep1") { null }, TaskPriority.FOREGROUND_ACTIVE)
            withTimeout(5_000L) {
                pipeline4.observe("series1", "ep1").first { it.state == PipelineState.READY }
            }
            assertEquals(1, asrCalls.get())
            assertEquals(llmCallsBeforeReopen + 1, batchCallsRun2.size)
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun `DefaultTaskScheduler deduplicates tasks and promotes prefetch priority in place`() = runBlocking {
        val gate = CountDownLatch(1)
        val startedCount = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        try {
            val scheduler = DefaultTaskScheduler(scope = scope, maxConcurrentTasks = 1) {
                startedCount.incrementAndGet()
                gate.await(2, TimeUnit.SECONDS)
                delay(50)
            }

            val key = PipelineTaskKey("series1", "ep2")
            val media = RandomAccessMediaInput("series1", "ep2") { null }

            assertEquals(
                TaskSubmitOutcome.STARTED,
                scheduler.submit(SubtitleTask(key, TaskPriority.BACKGROUND_PREFETCH, media)),
            )
            // Duplicate with same priority -> deduped
            assertEquals(
                TaskSubmitOutcome.DEDUPED_EXISTING,
                scheduler.submit(SubtitleTask(key, TaskPriority.BACKGROUND_PREFETCH, media)),
            )
            // User switches to ep2 -> promotes existing task without creating a duplicate
            assertEquals(
                TaskSubmitOutcome.PROMOTED_PRIORITY,
                scheduler.submit(SubtitleTask(key, TaskPriority.FOREGROUND_ACTIVE, media)),
            )

            gate.countDown()
            delay(100)
            assertEquals(1, startedCount.get())
            assertFalse(scheduler.reprioritize(PipelineTaskKey("series1", "unknown"), TaskPriority.LOW))
        } finally {
            scope.cancel()
        }
    }
}
