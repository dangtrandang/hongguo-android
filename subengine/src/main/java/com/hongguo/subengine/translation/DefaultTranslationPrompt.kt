package com.hongguo.subengine.translation

import org.json.JSONArray
import org.json.JSONObject

/**
 * Default prompt builder for Chinese-to-Vietnamese short-drama subtitle translation.
 *
 * Enforces:
 * - Natural, concise Vietnamese dialogue bounded by [TranslationRequest.maxCharsPerCue].
 * - Consistent character pronouns and user-confirmed glossary terms.
 * - Strict JSON-only output preserving immutable segment IDs without inventing or omitting lines.
 */
class DefaultTranslationPrompt(
    override val version: String = "v1",
) : TranslationPrompt {

    override fun buildSystemPrompt(request: TranslationRequest): String {
        val from = request.context.languageFrom.ifBlank { "zh" }
        val to = request.context.languageTo.ifBlank { "vi" }
        val maxChars = request.maxCharsPerCue.coerceAtLeast(24)

        return buildString {
            appendLine("You are a professional subtitle translator specializing in short dramas ($from -> $to).")
            appendLine("Translate the dialogue segments naturally, idiomatically, and concisely for on-screen subtitles.")
            appendLine()
            appendLine("Mandatory rules:")
            appendLine("1. Return ONLY a single valid JSON object matching: {\"translations\": [{\"id\": \"...\", \"text\": \"...\"}]}.")
            appendLine("2. Preserve every input segment 'id' exactly. Never omit an ID, never invent new IDs, and never duplicate an ID.")
            appendLine("3. Keep each translated cue concise and readable on mobile screens (target <= $maxChars characters per cue). Summarize phrasing naturally instead of truncating meaning.")
            appendLine("4. Follow the provided series context, character relationships, and glossary strictly. User-confirmed glossary entries have highest priority.")
            appendLine("5. Keep Vietnamese pronouns consistent across the batch based on speaker-listener relationships and drama genre.")
            appendLine("6. Output no markdown fences, no commentary, and no extra keys outside the JSON object.")
        }.trim()
    }

    override fun buildUserPrompt(request: TranslationRequest): String {
        val ctx = request.context
        val contextObj = JSONObject().apply {
            put("language_from", ctx.languageFrom)
            put("language_to", ctx.languageTo)
            if (ctx.seriesTitle.isNotBlank()) put("series_title", ctx.seriesTitle)
            if (ctx.synopsis.isNotBlank()) put("synopsis", ctx.synopsis)

            val charactersArr = JSONArray()
            for (c in ctx.characters) {
                charactersArr.put(
                    JSONObject().apply {
                        put("source_name", c.sourceName)
                        put("localized_name", c.localizedName)
                        if (c.roleHint.isNotBlank()) put("role_hint", c.roleHint)
                        if (c.preferredSelfPronoun.isNotBlank()) put("self_pronoun", c.preferredSelfPronoun)
                    },
                )
            }
            put("characters", charactersArr)

            val relArr = JSONArray()
            for (r in ctx.relationships) {
                relArr.put(
                    JSONObject().apply {
                        put("speaker", r.speaker)
                        put("listener", r.listener)
                        put("speaker_pronoun", r.speakerPronoun)
                        put("listener_pronoun", r.listenerPronoun)
                    },
                )
            }
            put("relationships", relArr)

            // Prioritize user-confirmed glossary terms first so the LLM sees them with highest salience.
            val sortedGlossary = ctx.glossary.sortedByDescending { it.userConfirmed }
            val glossaryArr = JSONArray()
            for (g in sortedGlossary) {
                glossaryArr.put(
                    JSONObject().apply {
                        put("source", g.sourceTerm)
                        put("target", g.targetTerm)
                        put("confirmed", g.userConfirmed)
                        if (g.note.isNotBlank()) put("note", g.note)
                    },
                )
            }
            put("glossary", glossaryArr)
        }

        val segmentsArr = JSONArray()
        for (seg in request.segments) {
            segmentsArr.put(
                JSONObject().apply {
                    put("id", seg.id)
                    put("text", seg.text)
                },
            )
        }

        return JSONObject().apply {
            put("context", contextObj)
            put("segments", segmentsArr)
        }.toString()
    }
}
