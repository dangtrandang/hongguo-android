package com.hongguo.subengine.translation

import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.model.TranslationResult
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Outcome of parsing raw LLM response text into a [TranslationResult]. */
sealed interface TranslationParseOutcome {
    data class Parsed(val result: TranslationResult) : TranslationParseOutcome
    data class Failed(val invalid: TranslationValidationResult.Invalid) : TranslationParseOutcome
}

/**
 * Parses raw LLM text output into [TranslationResult], tolerating markdown code fences or
 * surrounding chatter while strictly separating JSON syntax errors from schema mismatches.
 */
object TranslationJsonParser {

    private const val MAX_SNIPPET_CHARS = 240

    fun parse(
        rawResponse: String,
        providerId: String,
        model: String,
        promptVersion: String,
    ): TranslationParseOutcome {
        val trimmed = rawResponse.trim()
        if (trimmed.isEmpty()) {
            return TranslationParseOutcome.Failed(
                TranslationValidationResult.Invalid(
                    errorKind = TranslationErrorKind.EMPTY_RESPONSE,
                    rawSnippet = "",
                    reason = "LLM returned an empty response",
                ),
            )
        }

        val jsonCandidate = extractJsonObjectCandidate(trimmed)
            ?: return TranslationParseOutcome.Failed(
                TranslationValidationResult.Invalid(
                    errorKind = TranslationErrorKind.MALFORMED_JSON,
                    rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                    reason = "No JSON object found in LLM response",
                ),
            )

        val root = try {
            JSONObject(jsonCandidate)
        } catch (e: JSONException) {
            return TranslationParseOutcome.Failed(
                TranslationValidationResult.Invalid(
                    errorKind = TranslationErrorKind.MALFORMED_JSON,
                    rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                    reason = "Malformed JSON: ${e.message}",
                ),
            )
        }

        val translationsArray: JSONArray = root.optJSONArray("translations")
            ?: return TranslationParseOutcome.Failed(
                TranslationValidationResult.Invalid(
                    errorKind = TranslationErrorKind.SCHEMA_MISMATCH,
                    rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                    reason = "Missing required 'translations' array",
                ),
            )

        if (translationsArray.length() == 0) {
            return TranslationParseOutcome.Failed(
                TranslationValidationResult.Invalid(
                    errorKind = TranslationErrorKind.EMPTY_RESPONSE,
                    rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                    reason = "'translations' array is empty",
                ),
            )
        }

        val items = ArrayList<TranslatedSegment>(translationsArray.length())
        for (i in 0 until translationsArray.length()) {
            val entry = translationsArray.optJSONObject(i)
                ?: return TranslationParseOutcome.Failed(
                    TranslationValidationResult.Invalid(
                        errorKind = TranslationErrorKind.SCHEMA_MISMATCH,
                        rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                        reason = "Element at index $i in 'translations' is not a JSON object",
                    ),
                )
            val id = entry.optString("id", "").trim()
            if (id.isEmpty()) {
                return TranslationParseOutcome.Failed(
                    TranslationValidationResult.Invalid(
                        errorKind = TranslationErrorKind.SCHEMA_MISMATCH,
                        rawSnippet = trimmed.take(MAX_SNIPPET_CHARS),
                        reason = "Element at index $i is missing a non-blank 'id'",
                    ),
                )
            }
            val text = if (entry.isNull("text")) "" else entry.optString("text", "")
            items.add(TranslatedSegment(id = id, text = text))
        }

        return TranslationParseOutcome.Parsed(
            TranslationResult(
                translations = items,
                providerId = providerId,
                model = model,
                promptVersion = promptVersion,
            ),
        )
    }

    /**
     * Extracts the outermost `{ ... }` JSON object if the LLM wrapped JSON in markdown fences
     * or added prose before/after the JSON payload.
     */
    private fun extractJsonObjectCandidate(raw: String): String? {
        val unfenced = stripCodeFence(raw)
        val firstBrace = unfenced.indexOf('{')
        val lastBrace = unfenced.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return null
        return unfenced.substring(firstBrace, lastBrace + 1)
    }

    private fun stripCodeFence(raw: String): String {
        val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val match = fenceRegex.find(raw)
        return match?.groupValues?.getOrNull(1)?.trim() ?: raw
    }
}
