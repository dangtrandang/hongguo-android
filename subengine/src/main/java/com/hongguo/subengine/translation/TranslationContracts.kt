package com.hongguo.subengine.translation

import com.hongguo.subengine.context.SeriesContext
import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.model.TranslationResult

/** Supported LLM wire protocols for pluggable providers. */
enum class TranslationApiFormat {
    OPENAI_COMPATIBLE,
    GEMINI,
    ANTHROPIC,
}

/** Provider-agnostic configuration supplied by user settings. */
data class TranslationProviderConfig(
    val providerId: String,
    val format: TranslationApiFormat,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val extraHeaders: Map<String, String> = emptyMap(),
)

/** Single source line sent to the LLM; intentionally excludes timestamps so the LLM cannot alter them. */
data class TranslationSegmentInput(
    val id: String,
    val text: String,
)

/**
 * Batch translation request (typically 20-40 segments) with series context and display length guidance.
 */
data class TranslationRequest(
    val context: SeriesContext,
    val segments: List<TranslationSegmentInput>,
    val maxCharsPerCue: Int = 72,
    val promptVersion: String = "v1",
)

/** Builds system and user prompts enforcing natural, concise Vietnamese subtitles and strict JSON output. */
interface TranslationPrompt {
    val version: String
    fun buildSystemPrompt(request: TranslationRequest): String
    fun buildUserPrompt(request: TranslationRequest): String
}

/** Distinguishes wire/JSON parsing failures from post-parse segment validation failures. */
enum class TranslationErrorKind {
    /** Raw LLM response was not valid JSON or contained unrecoverable non-JSON text. */
    MALFORMED_JSON,

    /** JSON parsed, but expected top-level structure (e.g. `translations` array) was missing/wrong. */
    SCHEMA_MISMATCH,

    /** Parsed successfully, but zero usable translations were returned. */
    EMPTY_RESPONSE,

    /** Parsed successfully, but IDs failed validation with no reusable subset. */
    DATA_VALIDATION_FAILED,
}

/**
 * Three-state validation outcome for a batch translation response.
 *
 * Mapping rules:
 * - Segment [TranslatedSegment.id] is the sole mapping key; array reordering by the LLM is
 *   normalized back to request order without triggering a retry.
 * - [PartialValid] preserves all valid translations and lists the exact [retryIds] to re-request.
 */
sealed interface TranslationValidationResult {
    /** All requested IDs are present, unique, non-empty, and normalized to request order. */
    data class Valid(
        val normalizedTranslations: List<TranslatedSegment>,
    ) : TranslationValidationResult

    /**
     * A subset of the batch is valid and can be retained; only [retryIds] need to be retried.
     */
    data class PartialValid(
        val validTranslations: List<TranslatedSegment>,
        val missingIds: List<String> = emptyList(),
        val duplicateIds: List<String> = emptyList(),
        val unexpectedIds: List<String> = emptyList(),
        val retryIds: List<String> = emptyList(),
        val reason: String = "",
    ) : TranslationValidationResult

    /** Response cannot be safely used (e.g. malformed JSON or zero valid entries). */
    data class Invalid(
        val errorKind: TranslationErrorKind,
        val missingIds: List<String> = emptyList(),
        val duplicateIds: List<String> = emptyList(),
        val unexpectedIds: List<String> = emptyList(),
        val rawSnippet: String? = null,
        val reason: String = "",
    ) : TranslationValidationResult
}

interface TranslationValidator {
    fun validate(
        request: TranslationRequest,
        result: TranslationResult,
    ): TranslationValidationResult
}

/** Low-level transport adapter for one LLM API protocol. */
interface TranslationProvider {
    val format: TranslationApiFormat
    suspend fun completeJson(
        config: TranslationProviderConfig,
        systemPrompt: String,
        userPrompt: String,
    ): String
}

/**
 * High-level LLM translation contract.
 * Responsible solely for translating batched segments while preserving immutable segment IDs.
 */
interface LlmTranslator {
    suspend fun translate(request: TranslationRequest): TranslationResult
}
