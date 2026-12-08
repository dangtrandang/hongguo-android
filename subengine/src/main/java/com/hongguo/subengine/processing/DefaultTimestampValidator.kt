package com.hongguo.subengine.processing

import com.hongguo.subengine.model.SubtitleSegment

/**
 * Validates and repairs episode segment timestamps with explicit audit logs.
 *
 * Design rules:
 * - Preserves legitimate overlapping dialogue (never drops or truncates overlapping cues).
 * - Repairs out-of-order start times and out-of-bounds end times (> episode duration) while
 *   recording every adjustment in [TimestampSanitizeResult.modifications].
 */
class DefaultTimestampValidator : TimestampValidator {

    override fun validate(segments: List<SubtitleSegment>, durationMs: Long): TimestampValidationReport {
        val issues = ArrayList<String>()
        var previousStart = Long.MIN_VALUE

        for (segment in segments) {
            if (segment.startMs < previousStart) {
                issues.add("Segment ${segment.id} startMs (${segment.startMs}) precedes previous startMs ($previousStart)")
            }
            previousStart = segment.startMs

            if (durationMs > 0L && segment.endMs > durationMs) {
                issues.add("Segment ${segment.id} endMs (${segment.endMs}) exceeds episode duration ($durationMs)")
            }
            if (durationMs > 0L && segment.startMs >= durationMs) {
                issues.add("Segment ${segment.id} startMs (${segment.startMs}) is at or beyond episode duration ($durationMs)")
            }
        }

        return TimestampValidationReport(valid = issues.isEmpty(), issues = issues)
    }

    override fun sanitize(segments: List<SubtitleSegment>, durationMs: Long): TimestampSanitizeResult {
        if (segments.isEmpty()) {
            return TimestampSanitizeResult(
                segments = emptyList(),
                report = TimestampValidationReport(valid = true),
                modifications = emptyList(),
            )
        }

        val modifications = ArrayList<TimestampModification>()

        // 1. Sort stably by (startMs, endMs) if out of order.
        val needsSort = segments.zipWithNext().any { (a, b) -> a.startMs > b.startMs }
        val ordered = if (needsSort) {
            val sorted = segments.sortedWith(compareBy<SubtitleSegment> { it.startMs }.thenBy { it.endMs })
            for (i in sorted.indices) {
                if (sorted[i].id != segments[i].id) {
                    modifications.add(
                        TimestampModification(
                            segmentId = sorted[i].id,
                            originalStartMs = sorted[i].startMs,
                            originalEndMs = sorted[i].endMs,
                            newStartMs = sorted[i].startMs,
                            newEndMs = sorted[i].endMs,
                            reason = "Reordered to maintain monotonic startMs",
                        ),
                    )
                }
            }
            sorted
        } else {
            segments
        }

        // 2. Clamp timestamps to episode duration (if durationMs > 0) without creating zero-duration cues.
        val sanitized = ArrayList<SubtitleSegment>(ordered.size)
        for (segment in ordered) {
            if (durationMs > 0L && segment.startMs >= durationMs) {
                modifications.add(
                    TimestampModification(
                        segmentId = segment.id,
                        originalStartMs = segment.startMs,
                        originalEndMs = segment.endMs,
                        newStartMs = durationMs,
                        newEndMs = durationMs,
                        reason = "Dropped segment starting at or beyond episode duration ($durationMs ms)",
                    ),
                )
                continue
            }

            if (durationMs > 0L && segment.endMs > durationMs) {
                val clampedEnd = durationMs
                if (clampedEnd > segment.startMs) {
                    modifications.add(
                        TimestampModification(
                            segmentId = segment.id,
                            originalStartMs = segment.startMs,
                            originalEndMs = segment.endMs,
                            newStartMs = segment.startMs,
                            newEndMs = clampedEnd,
                            reason = "Clamped endMs to episode duration ($durationMs ms)",
                        ),
                    )
                    sanitized.add(segment.copy(endMs = clampedEnd))
                }
            } else {
                sanitized.add(segment)
            }
        }

        val finalReport = validate(sanitized, durationMs)
        return TimestampSanitizeResult(
            segments = sanitized,
            report = finalReport,
            modifications = modifications,
        )
    }
}
