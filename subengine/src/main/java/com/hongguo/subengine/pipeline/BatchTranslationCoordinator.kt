package com.hongguo.subengine.pipeline

import com.hongguo.subengine.context.SeriesContext
import com.hongguo.subengine.model.SubtitleSegment
import com.hongguo.subengine.translation.DefaultTranslationValidator
import com.hongguo.subengine.translation.LlmTranslator
import com.hongguo.subengine.translation.TranslationRequest
import com.hongguo.subengine.translation.TranslationResponseException
import com.hongguo.subengine.translation.TranslationSegmentInput
import com.hongguo.subengine.translation.TranslationValidationResult
import com.hongguo.subengine.translation.TranslationValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Outcome of executing batched translations across an episode's pending segments. */
data class BatchTranslationOutcome(
    val segments: List<SubtitleSegment>,
    val completedBatches: Int,
    val totalBatches: Int,
    val translatedCount: Int,
    val totalCount: Int,
    val lastError: String? = null,
) {
    val isComplete: Boolean get() = translatedCount == totalCount
}

/**
 * Splits pending (untranslated) segments into bounded batches, preserves valid translations on
 * [TranslationValidationResult.PartialValid], retries only missing/invalid IDs (`retryIds`),
 * and reports incremental progress after every batch so partial results are persisted safely.
 */
class BatchTranslationCoordinator(
    private val translator: LlmTranslator,
    private val validator: TranslationValidator = DefaultTranslationValidator(),
    private val batchSize: Int = 25,
    private val maxCharsPerBatch: Int = 1_800,
    private val maxRetriesPerBatch: Int = 2,
    private val maxCharsPerCue: Int = 72,
    private val promptVersion: String = "v1",
) {
    init {
        require(batchSize > 0) { "batchSize must be > 0" }
        require(maxCharsPerBatch > 0) { "maxCharsPerBatch must be > 0" }
        require(maxRetriesPerBatch >= 0) { "maxRetriesPerBatch must be >= 0" }
    }

    suspend fun translateAll(
        segments: List<SubtitleSegment>,
        context: SeriesContext,
        onProgress: suspend (BatchTranslationOutcome) -> Unit = {},
    ): BatchTranslationOutcome {
        if (segments.isEmpty()) {
            return BatchTranslationOutcome(
                segments = emptyList(),
                completedBatches = 0,
                totalBatches = 0,
                translatedCount = 0,
                totalCount = 0,
            )
        }

        val translatedById = LinkedHashMap<String, String>(segments.size)
        for (seg in segments) {
            val existing = seg.translatedText?.trim()
            if (!existing.isNullOrEmpty()) {
                translatedById[seg.id] = existing
            }
        }

        val pending = segments.filter { it.id !in translatedById }
        if (pending.isEmpty()) {
            return BatchTranslationOutcome(
                segments = mergeTranslations(segments, translatedById),
                completedBatches = 0,
                totalBatches = 0,
                translatedCount = segments.size,
                totalCount = segments.size,
            )
        }

        val batches = partitionIntoBatches(pending)
        var completedBatches = 0
        var lastError: String? = null

        for (batch in batches) {
            currentCoroutineContext().ensureActive()
            val batchError = executeBatchWithTargetedRetries(batch, context, translatedById)
            if (batchError != null) {
                lastError = batchError
            }
            if (batch.all { it.id in translatedById }) {
                completedBatches++
            }

            val snapshot = BatchTranslationOutcome(
                segments = mergeTranslations(segments, translatedById),
                completedBatches = completedBatches,
                totalBatches = batches.size,
                translatedCount = translatedById.size,
                totalCount = segments.size,
                lastError = lastError,
            )
            onProgress(snapshot)
        }

        return BatchTranslationOutcome(
            segments = mergeTranslations(segments, translatedById),
            completedBatches = completedBatches,
            totalBatches = batches.size,
            translatedCount = translatedById.size,
            totalCount = segments.size,
            lastError = lastError,
        )
    }

    private suspend fun executeBatchWithTargetedRetries(
        batch: List<SubtitleSegment>,
        context: SeriesContext,
        translatedById: MutableMap<String, String>,
    ): String? {
        var remaining = batch
        var attempts = 0
        var lastError: String? = null

        while (remaining.isNotEmpty() && attempts <= maxRetriesPerBatch) {
            currentCoroutineContext().ensureActive()
            attempts++

            val request = TranslationRequest(
                context = context,
                segments = remaining.map { TranslationSegmentInput(it.id, it.sourceText) },
                maxCharsPerCue = maxCharsPerCue,
                promptVersion = promptVersion,
            )

            val validation = try {
                val result = translator.translate(request)
                validator.validate(request, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (responseErr: TranslationResponseException) {
                responseErr.invalid
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                lastError = e.message ?: e::class.java.simpleName
                continue
            }

            when (validation) {
                is TranslationValidationResult.Valid -> {
                    for (item in validation.normalizedTranslations) {
                        translatedById[item.id] = item.text
                    }
                    return null
                }

                is TranslationValidationResult.PartialValid -> {
                    for (item in validation.validTranslations) {
                        translatedById[item.id] = item.text
                    }
                    if (validation.retryIds.isEmpty()) {
                        return null
                    }
                    val retrySet = validation.retryIds.toSet()
                    remaining = remaining.filter { it.id in retrySet }
                    lastError = validation.reason.ifBlank { "Partial batch validation failure" }
                }

                is TranslationValidationResult.Invalid -> {
                    lastError = validation.reason.ifBlank { "Batch validation failed (${validation.errorKind})" }
                }
            }
        }

        return if (remaining.isEmpty()) null else lastError
    }

    private fun partitionIntoBatches(pending: List<SubtitleSegment>): List<List<SubtitleSegment>> {
        val batches = ArrayList<List<SubtitleSegment>>()
        var current = ArrayList<SubtitleSegment>(batchSize)
        var currentChars = 0

        for (seg in pending) {
            val segChars = seg.sourceText.length
            val wouldExceedSize = current.size >= batchSize
            val wouldExceedChars = current.isNotEmpty() && (currentChars + segChars > maxCharsPerBatch)
            if (wouldExceedSize || wouldExceedChars) {
                batches.add(current)
                current = ArrayList(batchSize)
                currentChars = 0
            }
            current.add(seg)
            currentChars += segChars
        }
        if (current.isNotEmpty()) {
            batches.add(current)
        }
        return batches
    }

    private fun mergeTranslations(
        original: List<SubtitleSegment>,
        translatedById: Map<String, String>,
    ): List<SubtitleSegment> = original.map { seg ->
        val translated = translatedById[seg.id]
        if (translated != null) seg.copy(translatedText = translated) else seg
    }
}
