package com.hongguo.subengine.translation

import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.model.TranslationResult

/**
 * Validates a batch [TranslationResult] against its [TranslationRequest] using segment IDs as
 * the sole mapping key.
 *
 * Guarantees:
 * - Reordered LLM arrays with complete, unique IDs are normalized to request order and return [TranslationValidationResult.Valid].
 * - Duplicate IDs, missing/blank IDs, and unexpected IDs are reported accurately.
 * - Valid subsets are preserved via [TranslationValidationResult.PartialValid] so only [retryIds]
 *   need to be retried, never discarding already-valid translations.
 */
class DefaultTranslationValidator : TranslationValidator {

    override fun validate(
        request: TranslationRequest,
        result: TranslationResult,
    ): TranslationValidationResult {
        if (request.segments.isEmpty()) {
            return TranslationValidationResult.Valid(emptyList())
        }

        val expectedIds = request.segments.map { it.id }
        val expectedIdSet = expectedIds.toSet()

        val countsById = LinkedHashMap<String, Int>()
        val firstSeenById = LinkedHashMap<String, TranslatedSegment>()
        val unexpectedIds = LinkedHashSet<String>()

        for (item in result.translations) {
            if (item.id !in expectedIdSet) {
                unexpectedIds.add(item.id)
                continue
            }
            countsById[item.id] = (countsById[item.id] ?: 0) + 1
            if (item.id !in firstSeenById) {
                firstSeenById[item.id] = item
            }
        }

        val duplicateIds = expectedIds.filter { (countsById[it] ?: 0) > 1 }
        val duplicateSet = duplicateIds.toSet()

        val validTranslations = ArrayList<TranslatedSegment>(expectedIds.size)
        val missingIds = ArrayList<String>()

        for (expectedId in expectedIds) {
            if (expectedId in duplicateSet) continue
            val candidate = firstSeenById[expectedId]
            val cleanedText = candidate?.text?.trim().orEmpty()
            if (candidate == null || cleanedText.isEmpty()) {
                missingIds.add(expectedId)
            } else {
                validTranslations.add(TranslatedSegment(id = expectedId, text = cleanedText))
            }
        }

        val retryIds = expectedIds.filter { it in duplicateSet || it in missingIds }

        if (missingIds.isEmpty() && duplicateIds.isEmpty() && unexpectedIds.isEmpty()) {
            return TranslationValidationResult.Valid(normalizedTranslations = validTranslations)
        }

        val summary = buildString {
            val parts = ArrayList<String>(3)
            if (missingIds.isNotEmpty()) parts.add("${missingIds.size} missing/blank")
            if (duplicateIds.isNotEmpty()) parts.add("${duplicateIds.size} duplicate")
            if (unexpectedIds.isNotEmpty()) parts.add("${unexpectedIds.size} unexpected")
            append(parts.joinToString(", "))
        }

        if (validTranslations.isEmpty()) {
            return TranslationValidationResult.Invalid(
                errorKind = TranslationErrorKind.DATA_VALIDATION_FAILED,
                missingIds = missingIds,
                duplicateIds = duplicateIds,
                unexpectedIds = unexpectedIds.toList(),
                reason = "No usable translations in batch ($summary)",
            )
        }

        return TranslationValidationResult.PartialValid(
            validTranslations = validTranslations,
            missingIds = missingIds,
            duplicateIds = duplicateIds,
            unexpectedIds = unexpectedIds.toList(),
            retryIds = retryIds,
            reason = summary,
        )
    }

    /** Convenience helper combining raw JSON parsing and segment ID validation. */
    fun parseAndValidate(
        request: TranslationRequest,
        rawResponse: String,
        providerId: String,
        model: String,
        promptVersion: String,
    ): TranslationValidationResult {
        return when (val parsed = TranslationJsonParser.parse(rawResponse, providerId, model, promptVersion)) {
            is TranslationParseOutcome.Failed -> parsed.invalid
            is TranslationParseOutcome.Parsed -> validate(request, parsed.result)
        }
    }
}
