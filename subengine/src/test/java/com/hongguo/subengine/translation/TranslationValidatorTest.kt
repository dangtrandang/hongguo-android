package com.hongguo.subengine.translation

import com.hongguo.subengine.context.SeriesContext
import com.hongguo.subengine.model.TranslatedSegment
import com.hongguo.subengine.model.TranslationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationValidatorTest {

    private val validator = DefaultTranslationValidator()
    private val context = SeriesContext(seriesId = "series-1")

    @Test
    fun `reordered LLM response with complete unique IDs is normalized to Valid without retry`() {
        val request = TranslationRequest(
            context = context,
            segments = listOf(
                TranslationSegmentInput("s001", "你到底想干什么"),
                TranslationSegmentInput("s002", "我已经告诉过你了"),
                TranslationSegmentInput("s003", "快走吧"),
            ),
        )
        val result = TranslationResult(
            translations = listOf(
                TranslatedSegment("s003", "Đi nhanh đi."),
                TranslatedSegment("s001", "Rốt cuộc ngươi muốn gì?"),
                TranslatedSegment("s002", "Ta đã nói với ngươi rồi."),
            ),
            providerId = "openai",
            model = "gpt-4o-mini",
            promptVersion = "v1",
        )

        val outcome = validator.validate(request, result)
        assertTrue(outcome is TranslationValidationResult.Valid)
        val valid = outcome as TranslationValidationResult.Valid
        assertEquals(listOf("s001", "s002", "s003"), valid.normalizedTranslations.map { it.id })
        assertEquals("Rốt cuộc ngươi muốn gì?", valid.normalizedTranslations[0].text)
    }

    @Test
    fun `20-segment batch with 18 valid, 1 missing, and 1 duplicate returns PartialValid with exact retryIds`() {
        val inputs = (1..20).map { i ->
            val id = "s" + i.toString().padStart(3, '0')
            TranslationSegmentInput(id, "台词$i")
        }
        val request = TranslationRequest(context = context, segments = inputs)

        val returned = mutableListOf<TranslatedSegment>()
        for (i in 1..20) {
            val id = "s" + i.toString().padStart(3, '0')
            when (i) {
                5 -> continue // missing s005
                12 -> {
                    // duplicate s012
                    returned.add(TranslatedSegment(id, "Bản dịch 12A"))
                    returned.add(TranslatedSegment(id, "Bản dịch 12B"))
                }
                else -> returned.add(TranslatedSegment(id, "Lời thoại $i"))
            }
        }

        val outcome = validator.validate(
            request,
            TranslationResult(returned, "deepseek", "deepseek-chat", "v1"),
        )

        assertTrue(outcome is TranslationValidationResult.PartialValid)
        val partial = outcome as TranslationValidationResult.PartialValid
        assertEquals(18, partial.validTranslations.size)
        assertEquals(listOf("s005"), partial.missingIds)
        assertEquals(listOf("s012"), partial.duplicateIds)
        assertEquals(listOf("s005", "s012"), partial.retryIds)
    }

    @Test
    fun `parses JSON wrapped in markdown fences and extra prose cleanly`() {
        val request = TranslationRequest(
            context = context,
            segments = listOf(
                TranslationSegmentInput("s001", "你好"),
                TranslationSegmentInput("s002", "再见"),
            ),
        )
        val raw = """
            Here is the Vietnamese translation you requested:
            ```json
            {
              "translations": [
                {"id": "s002", "text": "Tạm biệt."},
                {"id": "s001", "text": "Xin chào."}
              ]
            }
            ```
            Hope this helps!
        """.trimIndent()

        val outcome = validator.parseAndValidate(request, raw, "openai", "gpt-4o-mini", "v1")
        assertTrue(outcome is TranslationValidationResult.Valid)
        val valid = outcome as TranslationValidationResult.Valid
        assertEquals(listOf("s001", "s002"), valid.normalizedTranslations.map { it.id })
        assertEquals("Xin chào.", valid.normalizedTranslations[0].text)
    }

    @Test
    fun `distinguishes MALFORMED_JSON, SCHEMA_MISMATCH, EMPTY_RESPONSE, and DATA_VALIDATION_FAILED`() {
        val request = TranslationRequest(
            context = context,
            segments = listOf(TranslationSegmentInput("s001", "你好")),
        )

        val malformed = validator.parseAndValidate(request, "Sure! {\"translations\": [broken", "p", "m", "v1")
        assertEquals(
            TranslationErrorKind.MALFORMED_JSON,
            (malformed as TranslationValidationResult.Invalid).errorKind,
        )

        val schemaMismatch = validator.parseAndValidate(request, "{\"items\": []}", "p", "m", "v1")
        assertEquals(
            TranslationErrorKind.SCHEMA_MISMATCH,
            (schemaMismatch as TranslationValidationResult.Invalid).errorKind,
        )

        val empty = validator.parseAndValidate(request, "{\"translations\": []}", "p", "m", "v1")
        assertEquals(
            TranslationErrorKind.EMPTY_RESPONSE,
            (empty as TranslationValidationResult.Invalid).errorKind,
        )

        val allWrongIds = validator.parseAndValidate(
            request,
            "{\"translations\": [{\"id\": \"s999\", \"text\": \"Sai ID\"}]}",
            "p",
            "m",
            "v1",
        )
        val invalidData = allWrongIds as TranslationValidationResult.Invalid
        assertEquals(TranslationErrorKind.DATA_VALIDATION_FAILED, invalidData.errorKind)
        assertEquals(listOf("s001"), invalidData.missingIds)
        assertEquals(listOf("s999"), invalidData.unexpectedIds)
    }
}
