package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.asr.TimestampSource
import com.hongguo.subengine.model.SubtitleSegment
import com.hongguo.subengine.model.SubtitleSourceKind
import com.hongguo.subengine.model.SubtitleTrack
import com.hongguo.subengine.pipeline.PipelineState
import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for the two-tier local subtitle cache (`source.json`, `translated_<lang>.json`, `metadata.json`).
 * Uses Android's built-in `org.json` to keep :subengine free of extra serialization dependencies.
 */
internal object SubtitleCacheJsonCodec {

    private const val SCHEMA_VERSION = 1

    fun encodeAsrEntry(key: AsrCacheKey, asrResult: AsrResult): String {
        val root = JSONObject()
        root.put("schema_version", SCHEMA_VERSION)
        root.put("asr_key", encodeAsrKey(key))
        root.put("asr_result", encodeAsrResult(asrResult))
        return root.toString(2)
    }

    fun decodeAsrEntry(raw: String): Pair<AsrCacheKey, AsrResult>? = runCatching {
        val root = JSONObject(raw)
        if (root.optInt("schema_version", -1) != SCHEMA_VERSION) return null
        val key = decodeAsrKey(root.getJSONObject("asr_key"))
        val result = decodeAsrResult(root.getJSONObject("asr_result"))
        key to result
    }.getOrNull()

    fun encodeTranslatedEntry(key: TranslationCacheKey, track: SubtitleTrack): String {
        val root = JSONObject()
        root.put("schema_version", SCHEMA_VERSION)
        root.put("translation_key", encodeTranslationKey(key))
        root.put("track", encodeTrack(track))
        return root.toString(2)
    }

    fun decodeTranslatedEntry(raw: String): Pair<TranslationCacheKey, SubtitleTrack>? = runCatching {
        val root = JSONObject(raw)
        if (root.optInt("schema_version", -1) != SCHEMA_VERSION) return null
        val key = decodeTranslationKey(root.getJSONObject("translation_key"))
        val track = decodeTrack(root.getJSONObject("track"))
        key to track
    }.getOrNull()

    fun encodeMetadata(metadata: SubtitleCacheMetadata): String {
        val root = JSONObject()
        root.put("schema_version", SCHEMA_VERSION)
        root.put("asr_key", encodeAsrKey(metadata.asrKey))
        if (metadata.translationKey != null) {
            root.put("translation_key", encodeTranslationKey(metadata.translationKey))
        } else {
            root.put("translation_key", JSONObject.NULL)
        }
        root.put("state", metadata.state.name)
        root.put("translated_segment_count", metadata.translatedSegmentCount)
        root.put("total_segment_count", metadata.totalSegmentCount)
        root.put("updated_at_epoch_ms", metadata.updatedAtEpochMs)
        if (metadata.lastError != null) {
            root.put("last_error", metadata.lastError)
        } else {
            root.put("last_error", JSONObject.NULL)
        }
        return root.toString(2)
    }

    fun decodeMetadata(raw: String): SubtitleCacheMetadata? = runCatching {
        val root = JSONObject(raw)
        if (root.optInt("schema_version", -1) != SCHEMA_VERSION) return null
        val asrKey = decodeAsrKey(root.getJSONObject("asr_key"))
        val translationKey = if (root.isNull("translation_key")) {
            null
        } else {
            decodeTranslationKey(root.getJSONObject("translation_key"))
        }
        SubtitleCacheMetadata(
            asrKey = asrKey,
            translationKey = translationKey,
            state = PipelineState.valueOf(root.getString("state")),
            translatedSegmentCount = root.optInt("translated_segment_count", 0),
            totalSegmentCount = root.optInt("total_segment_count", 0),
            updatedAtEpochMs = root.optLong("updated_at_epoch_ms", 0L),
            lastError = if (root.isNull("last_error")) null else root.optString("last_error"),
        )
    }.getOrNull()

    private fun encodeAsrKey(key: AsrCacheKey): JSONObject = JSONObject().apply {
        put("series_id", key.seriesId)
        put("episode_id", key.episodeId)
        put("audio_fingerprint", key.audioFingerprint)
        put("asr_provider", key.asrProvider)
        put("asr_model", key.asrModel)
        put("language_hint", key.languageHint)
        put("pipeline_version", key.pipelineVersion)
    }

    private fun decodeAsrKey(obj: JSONObject): AsrCacheKey = AsrCacheKey(
        seriesId = obj.getString("series_id"),
        episodeId = obj.getString("episode_id"),
        audioFingerprint = obj.getString("audio_fingerprint"),
        asrProvider = obj.getString("asr_provider"),
        asrModel = obj.getString("asr_model"),
        languageHint = obj.getString("language_hint"),
        pipelineVersion = obj.getString("pipeline_version"),
    )

    private fun encodeTranslationKey(key: TranslationCacheKey): JSONObject = JSONObject().apply {
        put("asr_source_fingerprint", key.asrSourceFingerprint)
        put("target_language", key.targetLanguage)
        put("translation_provider", key.translationProvider)
        put("translation_model", key.translationModel)
        put("prompt_version", key.promptVersion)
        put("context_version", key.contextVersion)
        put("pipeline_version", key.pipelineVersion)
    }

    private fun decodeTranslationKey(obj: JSONObject): TranslationCacheKey = TranslationCacheKey(
        asrSourceFingerprint = obj.getString("asr_source_fingerprint"),
        targetLanguage = obj.getString("target_language"),
        translationProvider = obj.getString("translation_provider"),
        translationModel = obj.getString("translation_model"),
        promptVersion = obj.getString("prompt_version"),
        contextVersion = obj.getString("context_version"),
        pipelineVersion = obj.getString("pipeline_version"),
    )

    private fun encodeAsrResult(result: AsrResult): JSONObject = JSONObject().apply {
        put("language", result.language)
        put("duration_ms", result.durationMs)
        put("timestamp_source", result.timestampSource.name)
        val arr = JSONArray()
        for (seg in result.segments) {
            arr.put(
                JSONObject().apply {
                    put("id", seg.id)
                    put("start_ms", seg.startMs)
                    put("end_ms", seg.endMs)
                    put("text", seg.text)
                },
            )
        }
        put("segments", arr)
    }

    private fun decodeAsrResult(obj: JSONObject): AsrResult {
        val arr = obj.getJSONArray("segments")
        val segments = ArrayList<AsrSegment>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            segments.add(
                AsrSegment(
                    id = item.getString("id"),
                    startMs = item.getLong("start_ms"),
                    endMs = item.getLong("end_ms"),
                    text = item.getString("text"),
                ),
            )
        }
        return AsrResult(
            language = obj.getString("language"),
            durationMs = obj.getLong("duration_ms"),
            segments = segments,
            timestampSource = TimestampSource.valueOf(obj.getString("timestamp_source")),
        )
    }

    private fun encodeTrack(track: SubtitleTrack): JSONObject = JSONObject().apply {
        put("series_id", track.seriesId)
        put("episode_id", track.episodeId)
        put("source_language", track.sourceLanguage)
        put("target_language", track.targetLanguage)
        put("duration_ms", track.durationMs)
        put("source_kind", track.sourceKind.name)
        val arr = JSONArray()
        for (seg in track.segments) {
            arr.put(
                JSONObject().apply {
                    put("id", seg.id)
                    put("start_ms", seg.startMs)
                    put("end_ms", seg.endMs)
                    put("source_text", seg.sourceText)
                    if (seg.translatedText != null) {
                        put("translated_text", seg.translatedText)
                    } else {
                        put("translated_text", JSONObject.NULL)
                    }
                },
            )
        }
        put("segments", arr)
    }

    private fun decodeTrack(obj: JSONObject): SubtitleTrack {
        val arr = obj.getJSONArray("segments")
        val segments = ArrayList<SubtitleSegment>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            segments.add(
                SubtitleSegment(
                    id = item.getString("id"),
                    startMs = item.getLong("start_ms"),
                    endMs = item.getLong("end_ms"),
                    sourceText = item.getString("source_text"),
                    translatedText = if (item.isNull("translated_text")) null else item.optString("translated_text"),
                ),
            )
        }
        return SubtitleTrack(
            seriesId = obj.getString("series_id"),
            episodeId = obj.getString("episode_id"),
            sourceLanguage = obj.getString("source_language"),
            targetLanguage = obj.getString("target_language"),
            durationMs = obj.getLong("duration_ms"),
            sourceKind = SubtitleSourceKind.valueOf(obj.getString("source_kind")),
            segments = segments,
        )
    }
}
