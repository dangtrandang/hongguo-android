package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.model.SubtitleTrack
import com.hongguo.subengine.pipeline.PipelineState

/**
 * Tier 1 cache key: identifies the Chinese ASR transcript (`source.json`).
 * Changing LLM provider, prompt, or character memory does NOT invalidate this key.
 */
data class AsrCacheKey(
    val seriesId: String,
    val episodeId: String,
    val audioFingerprint: String,
    val asrProvider: String,
    val asrModel: String,
    val languageHint: String,
    val pipelineVersion: String,
)

/**
 * Tier 2 cache key: identifies a translated subtitle track (`translated_<lang>.json`).
 * Bound to [asrSourceFingerprint] so changing ASR model invalidates translation, while changing
 * LLM model, prompt, or series context only re-runs translation and reuses cached ASR output.
 */
data class TranslationCacheKey(
    val asrSourceFingerprint: String,
    val targetLanguage: String,
    val translationProvider: String,
    val translationModel: String,
    val promptVersion: String,
    val contextVersion: String,
    val pipelineVersion: String,
)

/**
 * Inputs for computing a demuxed audio fingerprint without relying solely on MP4 container headers.
 * Derived from extracted audio metadata plus sampled audio payload chunks (e.g. head/middle/tail).
 */
data class AudioFingerprintInput(
    val mimeType: String,
    val durationMs: Long,
    val byteLength: Long,
    val sampleRateHz: Int? = null,
    val channelCount: Int? = null,
    val sampledAudioChunks: List<ByteArray> = emptyList(),
)

/** Metadata stored alongside `source.json` and `translated_<lang>.json` per episode. */
data class SubtitleCacheMetadata(
    val asrKey: AsrCacheKey,
    val translationKey: TranslationCacheKey? = null,
    val state: PipelineState,
    val translatedSegmentCount: Int = 0,
    val totalSegmentCount: Int = 0,
    val updatedAtEpochMs: Long = 0L,
    val lastError: String? = null,
)

/** Computes stable, low-cost fingerprints from demuxed audio data and ASR transcripts. */
interface EpisodeFingerprint {
    fun computeAudioFingerprint(input: AudioFingerprintInput): String
    fun computeAsrSourceFingerprint(asrKey: AsrCacheKey, asrResult: AsrResult): String
}

/** Local persistent cache mapped to `SubtitleCache/<series_id>/<episode_id>/`. */
interface SubtitleCache {
    suspend fun readMetadata(seriesId: String, episodeId: String): SubtitleCacheMetadata?
    suspend fun writeMetadata(metadata: SubtitleCacheMetadata)

    suspend fun readAsrSource(key: AsrCacheKey): AsrResult?
    suspend fun writeAsrSource(key: AsrCacheKey, asrResult: AsrResult)

    suspend fun readTranslatedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
    ): SubtitleTrack?

    suspend fun writeTranslatedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
        track: SubtitleTrack,
    )
}

/** Coordinates two-tier cache lookups and incremental saves (including PARTIAL translation progress). */
interface SubtitleRepository {
    suspend fun findCachedAsr(key: AsrCacheKey): AsrResult?
    suspend fun findCachedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
    ): SubtitleTrack?

    suspend fun saveAsrResult(key: AsrCacheKey, asrResult: AsrResult, metadata: SubtitleCacheMetadata)

    suspend fun saveTranslationProgress(
        seriesId: String,
        episodeId: String,
        translationKey: TranslationCacheKey,
        track: SubtitleTrack,
        metadata: SubtitleCacheMetadata,
    )
}
