package com.hongguo.subengine

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.asr.TimestampSource
import com.hongguo.subengine.data.AsrCacheKey
import com.hongguo.subengine.data.TranslationCacheKey
import com.hongguo.subengine.extraction.AudioFileOwnership
import com.hongguo.subengine.extraction.AudioInput
import com.hongguo.subengine.extraction.MediaInputLease
import com.hongguo.subengine.extraction.RandomAccessMediaInput
import com.hongguo.subengine.extraction.RandomAccessMediaReader
import com.hongguo.subengine.model.OverlapSelectionPolicy
import com.hongguo.subengine.model.SubtitleSegment
import com.hongguo.subengine.model.SubtitleTrack
import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.processing.TimestampModification
import com.hongguo.subengine.processing.TimestampSanitizeResult
import com.hongguo.subengine.processing.TimestampValidationReport
import com.hongguo.subengine.translation.TranslationErrorKind
import com.hongguo.subengine.translation.TranslationValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SubEngineContractsTest {

    @Test
    fun `SubtitleTrack handles overlapping cues without dropping earlier still-active cue`() {
        val track = SubtitleTrack(
            seriesId = "series-1",
            episodeId = "ep-1",
            sourceLanguage = "zh",
            targetLanguage = "vi",
            durationMs = 10_000L,
            segments = listOf(
                SubtitleSegment("A", 1_000L, 4_000L, "长句台词", "Câu thoại dài"),
                SubtitleSegment("B", 2_500L, 3_000L, "插话", "Câu chen ngang"),
            ),
        )

        // Before A starts
        assertTrue(track.activeSegmentsAt(999L).isEmpty())
        assertNull(track.activeSegmentAt(999L))

        // Only A active
        assertEquals(listOf("A"), track.activeSegmentsAt(1_500L).map { it.id })

        // Both A and B active at 2700ms
        assertEquals(listOf("A", "B"), track.activeSegmentsAt(2_700L).map { it.id })
        assertEquals("B", track.activeSegmentAt(2_700L, OverlapSelectionPolicy.LATEST_STARTED)?.id)
        assertEquals("A", track.activeSegmentAt(2_700L, OverlapSelectionPolicy.EARLIEST_STARTED)?.id)

        // Critical overlap edge case: B ended at 3000ms, but A is still active at 3500ms!
        assertEquals(listOf("A"), track.activeSegmentsAt(3_500L).map { it.id })
        assertEquals("A", track.activeSegmentAt(3_500L)?.id)

        // After A ends
        assertTrue(track.activeSegmentsAt(4_000L).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `AsrSegment rejects zero-duration timestamp`() {
        AsrSegment(id = "s001", startMs = 1_000L, endMs = 1_000L, text = "你好")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `SubtitleSegment rejects zero-duration timestamp`() {
        SubtitleSegment(id = "s001", startMs = 2_000L, endMs = 2_000L, sourceText = "你好")
    }

    @Test
    fun `AsrResult records timestamp provenance`() {
        val result = AsrResult(
            language = "zh",
            durationMs = 60_000L,
            segments = listOf(AsrSegment("s001", 500L, 2_000L, "你好")),
            timestampSource = TimestampSource.PROVIDER,
        )
        assertEquals(TimestampSource.PROVIDER, result.timestampSource)
        assertEquals(1, result.segments.size)
    }

    @Test
    fun `MediaInputLease supports multiple readers, idempotent close, and unblocks read on cancellation`() = runBlocking {
        val hostReleaseCount = AtomicInteger(0)
        val closedReaders = AtomicInteger(0)
        val blockingReadEntered = CountDownLatch(1)
        val tempFile = File.createTempFile("subengine-test-", ".m4a")
        assertTrue(tempFile.exists())

        val input = RandomAccessMediaInput(
            seriesId = "series-1",
            episodeId = "ep-1",
            leaseFactory = {
                object : MediaInputLease {
                    private val closed = AtomicBoolean(false)
                    private val readers = CopyOnWriteArrayList<BlockingTestReader>()

                    override val length: Long = 1024L
                    override val isClosed: Boolean get() = closed.get()

                    override fun openReader(): RandomAccessMediaReader {
                        check(!closed.get()) { "Lease already closed" }
                        return BlockingTestReader(blockingReadEntered, closedReaders).also { readers.add(it) }
                    }

                    override fun close() {
                        if (closed.compareAndSet(false, true)) {
                            readers.forEach { it.close() }
                            readers.clear()
                            hostReleaseCount.incrementAndGet()
                        }
                    }
                }
            },
        )

        val audio = AudioInput(
            file = tempFile,
            mimeType = "audio/mp4",
            durationMs = 10_000L,
            fingerprint = "fp-1",
            ownership = AudioFileOwnership.TEMPORARY_PIPELINE,
        )

        val lease = input.acquireLease()!!
        val reader1 = lease.openReader()
        val reader2 = lease.openReader()
        val readAborted = AtomicBoolean(false)

        val job = launch(Dispatchers.IO) {
            try {
                lease.use {
                    // Simulate blocking read while coroutine gets cancelled
                    reader1.read(0L, ByteArray(16), 0, 16)
                }
            } catch (_: InterruptedIOException) {
                readAborted.set(true)
            } finally {
                if (audio.ownership == AudioFileOwnership.TEMPORARY_PIPELINE) {
                    audio.file.delete()
                }
            }
        }

        // Wait until reader1 is blocked inside read()
        assertTrue(blockingReadEntered.await(2, TimeUnit.SECONDS))

        // Cancel job and close lease to interrupt blocking read
        job.cancel(CancellationException("Episode switched"))
        lease.close()
        // Idempotent second close must not double-release host session
        lease.close()
        job.join()

        assertTrue(lease.isClosed)
        assertTrue(readAborted.get())
        assertEquals(1, hostReleaseCount.get())
        assertEquals(2, closedReaders.get())
        assertFalse(tempFile.exists())
        // Explicit reference to reader2 to confirm both readers were closed by lease
        reader2.close()
    }

    @Test
    fun `Two-tier cache keys isolate translation changes from ASR cache`() {
        val asrKey = AsrCacheKey(
            seriesId = "s1",
            episodeId = "e1",
            audioFingerprint = "audio-fp-abc",
            asrProvider = "groq",
            asrModel = "whisper-large-v3-turbo",
            languageHint = "zh",
            pipelineVersion = "v1",
        )

        val txKeyModelA = TranslationCacheKey(
            asrSourceFingerprint = "asr-fp-xyz",
            targetLanguage = "vi",
            translationProvider = "openai",
            translationModel = "gpt-4o-mini",
            promptVersion = "v1",
            contextVersion = "ctx-1",
            pipelineVersion = "v1",
        )

        val txKeyModelB = txKeyModelA.copy(translationModel = "deepseek-chat")
        val txKeyPromptV2 = txKeyModelA.copy(promptVersion = "v2")
        val txKeyContextV2 = txKeyModelA.copy(contextVersion = "ctx-2")
        val asrKeyDifferentModel = asrKey.copy(asrModel = "whisper-1")

        // Changing LLM, prompt, or context invalidates only TranslationCacheKey, not AsrCacheKey
        assertNotEquals(txKeyModelA, txKeyModelB)
        assertNotEquals(txKeyModelA, txKeyPromptV2)
        assertNotEquals(txKeyModelA, txKeyContextV2)
        assertEquals(asrKey, asrKey.copy())
        assertNotEquals(asrKey, asrKeyDifferentModel)
    }

    @Test
    fun `TranslationValidationResult supports Valid, PartialValid retry subset, and Invalid JSON errors`() {
        val valid = TranslationValidationResult.Valid(
            normalizedTranslations = listOf(TranslatedSegment("s001", "Xin chào")),
        )
        assertEquals(1, valid.normalizedTranslations.size)

        val partial = TranslationValidationResult.PartialValid(
            validTranslations = listOf(TranslatedSegment("s001", "Xin chào")),
            missingIds = listOf("s002"),
            duplicateIds = listOf("s003"),
            retryIds = listOf("s002", "s003"),
            reason = "1 missing, 1 duplicate",
        )
        assertEquals(listOf("s002", "s003"), partial.retryIds)
        assertEquals(1, partial.validTranslations.size)

        val invalid = TranslationValidationResult.Invalid(
            errorKind = TranslationErrorKind.MALFORMED_JSON,
            rawSnippet = "Sure! Here is your JSON: {broken",
            reason = "Non-JSON preamble and truncated body",
        )
        assertEquals(TranslationErrorKind.MALFORMED_JSON, invalid.errorKind)
    }

    @Test
    fun `TimestampSanitizeResult records explicit modifications`() {
        val result = TimestampSanitizeResult(
            segments = listOf(SubtitleSegment("s001", 0L, 1_500L, "你好")),
            report = TimestampValidationReport(valid = true),
            modifications = listOf(
                TimestampModification(
                    segmentId = "s001",
                    originalStartMs = 0L,
                    originalEndMs = 1_600L,
                    newStartMs = 0L,
                    newEndMs = 1_500L,
                    reason = "Clamped to episode duration",
                ),
            ),
        )
        assertEquals(1, result.modifications.size)
        assertEquals(1_500L, result.modifications.first().newEndMs)
    }

    private class BlockingTestReader(
        private val enteredLatch: CountDownLatch,
        private val closeCounter: AtomicInteger,
    ) : RandomAccessMediaReader {
        private val closed = AtomicBoolean(false)
        @Volatile private var readingThread: Thread? = null

        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (closed.get()) throw InterruptedIOException("Reader closed")
            readingThread = Thread.currentThread()
            enteredLatch.countDown()
            try {
                Thread.sleep(5_000L)
                return 0
            } catch (_: InterruptedException) {
                throw InterruptedIOException("Aborted by lease close")
            } finally {
                readingThread = null
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                closeCounter.incrementAndGet()
                readingThread?.interrupt()
            }
        }
    }
}
