package com.hongguo.subengine.processing

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.model.SubtitleSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentProcessorTest {

    @Test
    fun `DefaultSentenceSplitter splits long utterance on punctuation and preserves total time span`() {
        val splitter = DefaultSentenceSplitter(maxCharsPerSegment = 16, maxDurationMs = 4_000L)
        val original = SubtitleSegment(
            id = "raw1",
            startMs = 1_000L,
            endMs = 7_000L,
            sourceText = "你到底想干什么？我已经告诉过你很多次了！不要再来找我。",
        )

        val split = splitter.split(listOf(original))

        assertEquals(3, split.size)
        assertEquals(original.startMs, split.first().startMs)
        assertEquals(original.endMs, split.last().endMs)
        assertEquals("你到底想干什么？", split[0].sourceText)
        assertEquals("我已经告诉过你很多次了！", split[1].sourceText)
        assertEquals("不要再来找我。", split[2].sourceText)
        for (seg in split) {
            assertTrue("Each split piece must have positive duration", seg.endMs > seg.startMs)
        }
        assertEquals(split[0].endMs, split[1].startMs)
        assertEquals(split[1].endMs, split[2].startMs)
    }

    @Test
    fun `DefaultSentenceSplitter does not cut arbitrarily when no punctuation exists`() {
        val splitter = DefaultSentenceSplitter(maxCharsPerSegment = 10, maxDurationMs = 2_000L)
        val original = SubtitleSegment(
            id = "raw1",
            startMs = 0L,
            endMs = 5_000L,
            sourceText = "这是一句完全没有标点符号的长句子不能随便截断",
        )

        val split = splitter.split(listOf(original))

        assertEquals(1, split.size)
        assertEquals(original, split.first())
    }

    @Test
    fun `DefaultTimestampValidator audits reorder and clamping while preserving overlapping cues`() {
        val validator = DefaultTimestampValidator()
        val input = listOf(
            SubtitleSegment("a", 2_500L, 3_000L, "插话"),
            SubtitleSegment("b", 1_000L, 4_000L, "长句台词"),
            SubtitleSegment("c", 9_000L, 12_000L, "超出片尾"),
        )

        val preReport = validator.validate(input, durationMs = 10_000L)
        assertFalse(preReport.valid)
        assertTrue(preReport.issues.size >= 2)

        val result = validator.sanitize(input, durationMs = 10_000L)
        assertTrue(result.report.valid)
        assertEquals(listOf("b", "a", "c"), result.segments.map { it.id })
        // Overlap between b (1000..4000) and a (2500..3000) is preserved intact
        assertEquals(1_000L, result.segments[0].startMs)
        assertEquals(4_000L, result.segments[0].endMs)
        assertEquals(2_500L, result.segments[1].startMs)
        assertEquals(3_000L, result.segments[1].endMs)
        // Clamped endMs for c is recorded explicitly in modifications
        assertEquals(10_000L, result.segments[2].endMs)
        assertTrue(result.modifications.any { it.segmentId == "c" && it.newEndMs == 10_000L })
        assertTrue(result.modifications.any { it.reason.contains("Reordered") })
    }

    @Test
    fun `DefaultSegmentProcessor cleans, deduplicates, splits, clamps, and assigns immutable IDs`() {
        val processor = DefaultSegmentProcessor(
            sentenceSplitter = DefaultSentenceSplitter(maxCharsPerSegment = 14, maxDurationMs = 4_000L),
        )
        val asr = AsrResult(
            language = "zh",
            durationMs = 10_000L,
            segments = listOf(
                AsrSegment("x1", 500L, 1_500L, "   "),
                AsrSegment("x2", 1_000L, 2_000L, " 你好 "),
                AsrSegment("x3", 2_100L, 2_600L, "你好"),
                AsrSegment("x4", 3_000L, 11_000L, "你到底想干什么？我已经告诉过你了。"),
            ),
        )

        val result = processor.processWithReport(asr)
        val segments = result.segments

        assertEquals(3, segments.size)
        assertEquals(listOf("s001", "s002", "s003"), segments.map { it.id })
        // x2 and x3 merged into s001
        assertEquals("你好", segments[0].sourceText)
        assertEquals(1_000L, segments[0].startMs)
        assertEquals(2_600L, segments[0].endMs)
        // x4 split into s002 & s003 and clamped to 10_000ms
        assertEquals("你到底想干什么？", segments[1].sourceText)
        assertEquals("我已经告诉过你了。", segments[2].sourceText)
        assertEquals(10_000L, segments[2].endMs)
        assertTrue(result.modifications.isNotEmpty())
    }
}
