package com.hongguo.subengine.processing

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.model.SubtitleSegment

/** Result of checking segment timestamps for ordering, bounds, and zero/negative duration issues. */
data class TimestampValidationReport(
    val valid: Boolean,
    val issues: List<String> = emptyList(),
)

/** Auditable record of a single timestamp adjustment made during sanitization. */
data class TimestampModification(
    val segmentId: String,
    val originalStartMs: Long,
    val originalEndMs: Long,
    val newStartMs: Long,
    val newEndMs: Long,
    val reason: String,
)

/** Output of [TimestampValidator.sanitize], ensuring timestamp repairs are never silent. */
data class TimestampSanitizeResult(
    val segments: List<SubtitleSegment>,
    val report: TimestampValidationReport,
    val modifications: List<TimestampModification>,
)

/**
 * Splits overly long ASR utterances by punctuation and timing without cutting mid-clause arbitrarily.
 * Contract rule: splitting must preserve the total time span covered by the original utterance.
 */
interface SentenceSplitter {
    fun split(segments: List<SubtitleSegment>): List<SubtitleSegment>
}

/** Validates and repairs monotonic, non-negative timestamps bounded by episode duration. */
interface TimestampValidator {
    fun validate(segments: List<SubtitleSegment>, durationMs: Long): TimestampValidationReport
    fun sanitize(segments: List<SubtitleSegment>, durationMs: Long): TimestampSanitizeResult
}

/**
 * Converts raw [AsrResult] into normalized, deduplicated, ID-assigned [SubtitleSegment]s
 * ready for batched LLM translation.
 */
interface SegmentProcessor {
    fun process(asrResult: AsrResult): List<SubtitleSegment>
}
