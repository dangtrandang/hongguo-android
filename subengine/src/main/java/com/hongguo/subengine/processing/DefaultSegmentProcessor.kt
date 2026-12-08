package com.hongguo.subengine.processing

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.model.SubtitleSegment

/**
 * Normalizes raw [AsrResult] into clean, deduplicated, ID-assigned [SubtitleSegment]s
 * ready for batched LLM translation.
 */
class DefaultSegmentProcessor(
    private val sentenceSplitter: SentenceSplitter = DefaultSentenceSplitter(),
    private val timestampValidator: TimestampValidator = DefaultTimestampValidator(),
    private val duplicateGapThresholdMs: Long = 250L,
) : SegmentProcessor {

    override fun process(asrResult: AsrResult): List<SubtitleSegment> =
        processWithReport(asrResult).segments

    /** Exposes the full [TimestampSanitizeResult] for diagnostics and auditing. */
    fun processWithReport(asrResult: AsrResult): TimestampSanitizeResult {
        if (asrResult.segments.isEmpty()) {
            return TimestampSanitizeResult(
                segments = emptyList(),
                report = TimestampValidationReport(valid = true),
                modifications = emptyList(),
            )
        }

        // 1. Normalize whitespace and drop empty cues.
        val cleaned = asrResult.segments.mapNotNull { seg ->
            val normalizedText = normalizeText(seg.text)
            if (normalizedText.isEmpty()) {
                null
            } else {
                SubtitleSegment(
                    id = seg.id,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    sourceText = normalizedText,
                )
            }
        }

        // 2. Deduplicate adjacent identical cues (common ASR hallucination/overlap artifact).
        val deduped = deduplicateAdjacent(cleaned)

        // 3. Split overly long segments at natural punctuation while keeping total time span intact.
        val splitSegments = sentenceSplitter.split(deduped)

        // 4. Validate and sanitize timestamps with explicit audit log.
        val sanitizeResult = timestampValidator.sanitize(splitSegments, asrResult.durationMs)

        // 5. Assign stable, sequential immutable IDs (s001, s002, ...).
        val width = maxOf(3, sanitizeResult.segments.size.toString().length)
        val reindexed = sanitizeResult.segments.mapIndexed { index, segment ->
            val immutableId = "s" + (index + 1).toString().padStart(width, '0')
            segment.copy(id = immutableId)
        }

        return sanitizeResult.copy(segments = reindexed)
    }

    private fun normalizeText(raw: String): String =
        raw.trim().replace(Regex("[ \\t\\r]+"), " ")

    private fun deduplicateAdjacent(segments: List<SubtitleSegment>): List<SubtitleSegment> {
        if (segments.size <= 1) return segments
        val result = ArrayList<SubtitleSegment>(segments.size)
        for (segment in segments) {
            val prev = result.lastOrNull()
            if (prev != null &&
                prev.sourceText == segment.sourceText &&
                segment.startMs <= prev.endMs + duplicateGapThresholdMs
            ) {
                // Merge identical adjacent cue by extending endMs if needed.
                if (segment.endMs > prev.endMs) {
                    result[result.lastIndex] = prev.copy(endMs = segment.endMs)
                }
            } else {
                result.add(segment)
            }
        }
        return result
    }
}
