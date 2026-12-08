package com.hongguo.subengine.translation

import com.hongguo.subengine.model.TranslationResult
import java.io.IOException

/**
 * Thrown by [DefaultLlmTranslator.translate] when the LLM returns malformed JSON, a schema mismatch,
 * or an empty response. Preserves the structured [invalid] report so callers can decide retry policy.
 */
class TranslationResponseException(
    val invalid: TranslationValidationResult.Invalid,
) : IOException(invalid.reason.ifBlank { "Invalid LLM translation response (${invalid.errorKind})" })

/**
 * Default pluggable [LlmTranslator] supporting OpenAI-compatible, Gemini, and Anthropic models.
 *
 * Keeps responsibilities cleanly separated:
 * - [prompt] formats context and segments (without timestamps).
 * - [provider] handles HTTP transport and coroutine cancellation.
 * - [TranslationJsonParser] parses JSON safely.
 * - [validator] checks IDs and normalizes ordering when calling [translateAndValidate].
 */
class DefaultLlmTranslator(
    private val config: TranslationProviderConfig,
    private val provider: TranslationProvider = MultiFormatTranslationProvider(config.format),
    private val prompt: TranslationPrompt = DefaultTranslationPrompt(),
    private val validator: TranslationValidator = DefaultTranslationValidator(),
) : LlmTranslator {

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        if (request.segments.isEmpty()) {
            return TranslationResult(
                translations = emptyList(),
                providerId = config.providerId,
                model = config.model,
                promptVersion = prompt.version,
            )
        }

        val systemPrompt = prompt.buildSystemPrompt(request)
        val userPrompt = prompt.buildUserPrompt(request)
        val rawText = provider.completeJson(config, systemPrompt, userPrompt)

        return when (
            val parsed = TranslationJsonParser.parse(
                rawResponse = rawText,
                providerId = config.providerId,
                model = config.model,
                promptVersion = prompt.version,
            )
        ) {
            is TranslationParseOutcome.Parsed -> parsed.result
            is TranslationParseOutcome.Failed -> throw TranslationResponseException(parsed.invalid)
        }
    }

    /**
     * Executes one translation call and immediately runs [TranslationValidator], returning
     * [TranslationValidationResult.Valid], [TranslationValidationResult.PartialValid], or
     * [TranslationValidationResult.Invalid] (including JSON parse failures) without throwing parse errors.
     */
    suspend fun translateAndValidate(request: TranslationRequest): TranslationValidationResult {
        if (request.segments.isEmpty()) {
            return TranslationValidationResult.Valid(emptyList())
        }
        return try {
            val result = translate(request)
            validator.validate(request, result)
        } catch (e: TranslationResponseException) {
            e.invalid
        }
    }
}
