package com.hongguo.subengine.processing

import com.hongguo.subengine.model.SubtitleSegment

/**
 * Splits overly long ASR utterances at natural punctuation boundaries while preserving
 * the exact total time span of the original segment (`first.startMs == original.startMs`,
 * `last.endMs == original.endMs`). Never cuts arbitrarily mid-clause when no punctuation exists.
 */
class DefaultSentenceSplitter(
    private val maxCharsPerSegment: Int = 28,
    private val maxDurationMs: Long = 5_000L,
    private val minClauseChars: Int = 4,
    private val minPieceDurationMs: Long = 300L,
) : SentenceSplitter {

    override fun split(segments: List<SubtitleSegment>): List<SubtitleSegment> {
        if (segments.isEmpty()) return emptyList()
        val output = ArrayList<SubtitleSegment>(segments.size)
        for (segment in segments) {
            output.addAll(splitSingle(segment))
        }
        return output
    }

    private fun splitSingle(segment: SubtitleSegment): List<SubtitleSegment> {
        val text = segment.sourceText.trim()
        val totalDuration = segment.endMs - segment.startMs
        val needsSplit = text.length > maxCharsPerSegment || totalDuration > maxDurationMs
        if (!needsSplit || totalDuration < minPieceDurationMs * 2) {
            return listOf(segment)
        }

        // 1. Prefer strong sentence-ending punctuation first.
        var pieces = splitByDelimiters(text, STRONG_DELIMITERS)
        // 2. If still a single oversized sentence, fall back to clause commas.
        if (pieces.size <= 1) {
            pieces = splitByDelimiters(text, CLAUSE_DELIMITERS)
        } else {
            // Sub-split any individual piece that still exceeds maxCharsPerSegment on commas.
            pieces = pieces.flatMap { piece ->
                if (piece.length > maxCharsPerSegment) {
                    val sub = splitByDelimiters(piece, CLAUSE_DELIMITERS)
                    if (sub.size > 1) sub else listOf(piece)
                } else {
                    listOf(piece)
                }
            }
        }

        // Merge tiny trailing fragments back so we don't emit awkward 1-2 char cues.
        pieces = mergeShortFragments(pieces)
        if (pieces.size <= 1) {
            return listOf(segment)
        }

        // Ensure we have enough total duration to give every piece a strictly positive duration.
        if (totalDuration < pieces.size.toLong() * minPieceDurationMs) {
            return listOf(segment)
        }

        return allocateTimestamps(segment, pieces)
    }

    private fun splitByDelimiters(text: String, delimiters: Set<Char>): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        for (ch in text) {
            current.append(ch)
            if (ch in delimiters) {
                val trimmed = current.toString().trim()
                if (trimmed.isNotEmpty()) parts.add(trimmed)
                current.setLength(0)
            }
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts
    }

    private fun mergeShortFragments(pieces: List<String>): List<String> {
        if (pieces.size <= 1) return pieces
        val merged = ArrayList<String>(pieces.size)
        for (piece in pieces) {
            if (merged.isNotEmpty() && piece.length < minClauseChars) {
                merged[merged.lastIndex] = merged.last() + piece
            } else {
                merged.add(piece)
            }
        }
        if (merged.size > 1 && merged.first().length < minClauseChars) {
            merged[1] = merged[0] + merged[1]
            merged.removeAt(0)
        }
        return merged
    }

    private fun allocateTimestamps(
        original: SubtitleSegment,
        pieces: List<String>,
    ): List<SubtitleSegment> {
        val totalDuration = original.endMs - original.startMs
        val weights = pieces.map { it.length.coerceAtLeast(1) }
        val totalWeight = weights.sum().toDouble()

        val result = ArrayList<SubtitleSegment>(pieces.size)
        var cursorStart = original.startMs

        for (index in pieces.indices) {
            val remainingPieces = pieces.size - index - 1
            val pieceEnd = if (index == pieces.lastIndex) {
                original.endMs
            } else {
                val proportional = ((totalDuration * weights[index]) / totalWeight).toLong()
                val minEnd = cursorStart + minPieceDurationMs
                val maxEnd = original.endMs - (remainingPieces * minPieceDurationMs)
                (cursorStart + proportional).coerceIn(minEnd, maxEnd)
            }

            result.add(
                SubtitleSegment(
                    id = "${original.id}_${index + 1}",
                    startMs = cursorStart,
                    endMs = pieceEnd,
                    sourceText = pieces[index],
                    translatedText = null,
                ),
            )
            cursorStart = pieceEnd
        }

        return result
    }

    companion object {
        private val STRONG_DELIMITERS = setOf('。', '！', '？', '!', '?', '；', ';', '\n')
        private val CLAUSE_DELIMITERS = setOf('，', ',', '、')
    }
}
