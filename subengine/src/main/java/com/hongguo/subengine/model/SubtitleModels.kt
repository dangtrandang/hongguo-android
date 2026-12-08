package com.hongguo.subengine.model

/** Origin of the source cue text so OCR can be plugged in later without changing translation. */
enum class SubtitleSourceKind {
    ASR,
    OCR,
}

/** Tie-breaker when a single-line consumer requests one cue from overlapping active segments. */
enum class OverlapSelectionPolicy {
    /** Prefer the cue that started most recently (typical for interrupting dialogue). */
    LATEST_STARTED,

    /** Prefer the cue that started earliest. */
    EARLIEST_STARTED,
}

/**
 * Immutable cue unit anchored to episode playback timestamps.
 * Translation engines must never mutate [id], [startMs], or [endMs].
 */
data class SubtitleSegment(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val sourceText: String,
    val translatedText: String? = null,
) {
    init {
        require(id.isNotBlank()) { "SubtitleSegment id must not be blank" }
        require(startMs >= 0L) { "startMs must be >= 0 (was $startMs)" }
        require(endMs > startMs) { "endMs ($endMs) must be > startMs ($startMs)" }
    }
}

/** Complete or partial subtitle track bound to a single episode. */
data class SubtitleTrack(
    val seriesId: String,
    val episodeId: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val durationMs: Long,
    val sourceKind: SubtitleSourceKind = SubtitleSourceKind.ASR,
    val segments: List<SubtitleSegment>,
) {
    /**
     * Returns all cues active at [positionMs] (`startMs <= positionMs < endMs`), supporting
     * overlapping dialogue without dropping still-active earlier cues.
     * Returned in ascending `(startMs, endMs)` order for deterministic multi-line rendering.
     */
    fun activeSegmentsAt(positionMs: Long): List<SubtitleSegment> {
        if (positionMs < 0L || segments.isEmpty()) return emptyList()
        val active = ArrayList<SubtitleSegment>(2)
        for (segment in segments) {
            if (segment.startMs <= positionMs && positionMs < segment.endMs) {
                active.add(segment)
            }
        }
        if (active.size > 1) {
            active.sortWith(compareBy<SubtitleSegment> { it.startMs }.thenBy { it.endMs })
        }
        return active
    }

    /**
     * Convenience lookup for single-line consumers; resolves overlaps deterministically via [policy].
     */
    fun activeSegmentAt(
        positionMs: Long,
        policy: OverlapSelectionPolicy = OverlapSelectionPolicy.LATEST_STARTED,
    ): SubtitleSegment? {
        val active = activeSegmentsAt(positionMs)
        if (active.isEmpty()) return null
        return when (policy) {
            OverlapSelectionPolicy.EARLIEST_STARTED -> active.first()
            OverlapSelectionPolicy.LATEST_STARTED -> active.last()
        }
    }
}

/** Single translated line mapped back to its immutable source segment [id]. */
data class TranslatedSegment(
    val id: String,
    val text: String,
) {
    init {
        require(id.isNotBlank()) { "TranslatedSegment id must not be blank" }
    }
}

/** Output of a single batch translation request. */
data class TranslationResult(
    val translations: List<TranslatedSegment>,
    val providerId: String,
    val model: String,
    val promptVersion: String,
)
