package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.asr.TimestampSource
import com.hongguo.subengine.model.SubtitleSegment
import com.hongguo.subengine.model.SubtitleSourceKind
import com.hongguo.subengine.model.SubtitleTrack
import com.hongguo.subengine.pipeline.PipelineState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalFileSubtitleCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `round-trips ASR source, translated track, and metadata with expected directory layout`() = runBlocking {
        val root = tempFolder.newFolder("SubtitleCache")
        val cache = LocalFileSubtitleCache(root, Dispatchers.IO)
        val repo = DefaultSubtitleRepository(cache)

        val asrKey = AsrCacheKey(
            seriesId = "series_100",
            episodeId = "ep_01",
            audioFingerprint = "audio-fp-1",
            asrProvider = "groq",
            asrModel = "whisper-large-v3-turbo",
            languageHint = "zh",
            pipelineVersion = "v1",
        )
        val asrResult = AsrResult(
            language = "zh",
            durationMs = 125_000L,
            segments = listOf(
                AsrSegment("s001", 1_250L, 2_800L, "你到底想干什么"),
                AsrSegment("s002", 3_000L, 4_600L, "我已经告诉过你了"),
            ),
            timestampSource = TimestampSource.PROVIDER,
        )
        val asrFp = DefaultEpisodeFingerprint().computeAsrSourceFingerprint(asrKey, asrResult)
        val txKey = TranslationCacheKey(
            asrSourceFingerprint = asrFp,
            targetLanguage = "vi",
            translationProvider = "openai",
            translationModel = "gpt-4o-mini",
            promptVersion = "v1",
            contextVersion = "ctx-1",
            pipelineVersion = "v1",
        )
        val track = SubtitleTrack(
            seriesId = "series_100",
            episodeId = "ep_01",
            sourceLanguage = "zh",
            targetLanguage = "vi",
            durationMs = 125_000L,
            sourceKind = SubtitleSourceKind.ASR,
            segments = listOf(
                SubtitleSegment("s001", 1_250L, 2_800L, "你到底想干什么", "Rốt cuộc ngươi muốn gì?"),
                SubtitleSegment("s002", 3_000L, 4_600L, "我已经告诉过你了", "Ta đã nói với ngươi rồi."),
            ),
        )
        val metadata = SubtitleCacheMetadata(
            asrKey = asrKey,
            translationKey = txKey,
            state = PipelineState.READY,
            translatedSegmentCount = 2,
            totalSegmentCount = 2,
            updatedAtEpochMs = 1_700_000_000_000L,
            lastError = null,
        )

        repo.saveAsrResult(asrKey, asrResult, metadata.copy(translationKey = null, state = PipelineState.TRANSLATING, translatedSegmentCount = 0))
        repo.saveTranslationProgress("series_100", "ep_01", txKey, track, metadata)

        val epDir = File(File(root, "series_100"), "ep_01")
        assertTrue(File(epDir, "source.json").isFile)
        assertTrue(File(epDir, "translated_vi.json").isFile)
        assertTrue(File(epDir, "metadata.json").isFile)
        assertTrue("No leftover .tmp files", epDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

        assertEquals(asrResult, repo.findCachedAsr(asrKey))
        assertEquals(track, repo.findCachedTrack("series_100", "ep_01", txKey))
        assertEquals(metadata, cache.readMetadata("series_100", "ep_01"))
    }

    @Test
    fun `two-tier invalidation preserves ASR cache when LLM model, prompt, or context changes`() = runBlocking {
        val root = tempFolder.newFolder("SubtitleCache-invalidation")
        val cache = LocalFileSubtitleCache(root, Dispatchers.IO)
        val repo = DefaultSubtitleRepository(cache)

        val asrKey = AsrCacheKey("s1", "e1", "fp-1", "groq", "whisper-large-v3-turbo", "zh", "v1")
        val asrResult = AsrResult("zh", 10_000L, listOf(AsrSegment("s001", 0L, 2_000L, "你好")))
        val asrFp = DefaultEpisodeFingerprint().computeAsrSourceFingerprint(asrKey, asrResult)

        val txKey = TranslationCacheKey(asrFp, "vi", "openai", "gpt-4o-mini", "v1", "ctx-1", "v1")
        val track = SubtitleTrack(
            seriesId = "s1",
            episodeId = "e1",
            sourceLanguage = "zh",
            targetLanguage = "vi",
            durationMs = 10_000L,
            segments = listOf(SubtitleSegment("s001", 0L, 2_000L, "你好", "Xin chào")),
        )
        val meta = SubtitleCacheMetadata(asrKey, txKey, PipelineState.READY, 1, 1, 123L)

        repo.saveAsrResult(asrKey, asrResult, meta.copy(translationKey = null, state = PipelineState.TRANSLATING))
        repo.saveTranslationProgress("s1", "e1", txKey, track, meta)

        // Changing LLM model, prompt, or context invalidates translation only; ASR stays a cache HIT
        assertNotNull(repo.findCachedAsr(asrKey))
        assertNull(repo.findCachedTrack("s1", "e1", txKey.copy(translationModel = "deepseek-chat")))
        assertNull(repo.findCachedTrack("s1", "e1", txKey.copy(promptVersion = "v2")))
        assertNull(repo.findCachedTrack("s1", "e1", txKey.copy(contextVersion = "ctx-2")))

        // Changing ASR model or audio fingerprint invalidates ASR cache
        assertNull(repo.findCachedAsr(asrKey.copy(asrModel = "whisper-1")))
        assertNull(repo.findCachedAsr(asrKey.copy(audioFingerprint = "fp-2")))
    }

    @Test
    fun `preserves PARTIAL translation progress and atomically upgrades to READY`() = runBlocking {
        val root = tempFolder.newFolder("SubtitleCache-partial")
        val cache = LocalFileSubtitleCache(root, Dispatchers.IO)
        val repo = DefaultSubtitleRepository(cache)

        val asrKey = AsrCacheKey("s1", "e2", "fp-2", "groq", "whisper-large-v3-turbo", "zh", "v1")
        val txKey = TranslationCacheKey("asr-fp-2", "vi", "openai", "gpt-4o-mini", "v1", "ctx-1", "v1")

        val partialTrack = SubtitleTrack(
            seriesId = "s1",
            episodeId = "e2",
            sourceLanguage = "zh",
            targetLanguage = "vi",
            durationMs = 20_000L,
            segments = listOf(
                SubtitleSegment("s001", 0L, 2_000L, "你好", "Xin chào"),
                SubtitleSegment("s002", 2_500L, 4_000L, "再见", null),
            ),
        )
        val partialMeta = SubtitleCacheMetadata(
            asrKey = asrKey,
            translationKey = txKey,
            state = PipelineState.PARTIAL,
            translatedSegmentCount = 1,
            totalSegmentCount = 2,
            updatedAtEpochMs = 100L,
            lastError = "Batch 2 timed out",
        )

        repo.saveTranslationProgress("s1", "e2", txKey, partialTrack, partialMeta)

        val restoredPartial = repo.findCachedTrack("s1", "e2", txKey)
        assertEquals("Xin chào", restoredPartial?.segments?.get(0)?.translatedText)
        assertNull(restoredPartial?.segments?.get(1)?.translatedText)
        assertEquals(PipelineState.PARTIAL, cache.readMetadata("s1", "e2")?.state)

        // Upgrade to READY after retrying batch 2
        val readyTrack = partialTrack.copy(
            segments = listOf(
                SubtitleSegment("s001", 0L, 2_000L, "你好", "Xin chào"),
                SubtitleSegment("s002", 2_500L, 4_000L, "再见", "Tạm biệt"),
            ),
        )
        val readyMeta = partialMeta.copy(
            state = PipelineState.READY,
            translatedSegmentCount = 2,
            updatedAtEpochMs = 200L,
            lastError = null,
        )
        repo.saveTranslationProgress("s1", "e2", txKey, readyTrack, readyMeta)

        assertEquals(readyTrack, repo.findCachedTrack("s1", "e2", txKey))
        assertEquals(PipelineState.READY, cache.readMetadata("s1", "e2")?.state)
        assertNull(cache.readMetadata("s1", "e2")?.lastError)
    }

    @Test
    fun `corrupt JSON files degrade safely to cache miss without throwing`() = runBlocking {
        val root = tempFolder.newFolder("SubtitleCache-corrupt")
        val epDir = File(File(root, "s1"), "e3").apply { mkdirs() }
        File(epDir, "source.json").writeText("{truncated-json")
        File(epDir, "translated_vi.json").writeText("not json at all")
        File(epDir, "metadata.json").writeText("{}")

        val cache = LocalFileSubtitleCache(root, Dispatchers.IO)
        val asrKey = AsrCacheKey("s1", "e3", "fp-3", "groq", "whisper-large-v3-turbo", "zh", "v1")
        val txKey = TranslationCacheKey("asr-fp-3", "vi", "openai", "gpt-4o-mini", "v1", "ctx-1", "v1")

        assertNull(cache.readAsrSource(asrKey))
        assertNull(cache.readTranslatedTrack("s1", "e3", txKey))
        assertNull(cache.readMetadata("s1", "e3"))
    }
}
