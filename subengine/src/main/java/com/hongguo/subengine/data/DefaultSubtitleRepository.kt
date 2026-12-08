package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.model.SubtitleTrack

/**
 * Default two-tier [SubtitleRepository] coordinating persistent ASR and translation cache reads/writes.
 */
class DefaultSubtitleRepository(
    private val cache: SubtitleCache,
) : SubtitleRepository {

    override suspend fun findCachedAsr(key: AsrCacheKey): AsrResult? =
        cache.readAsrSource(key)

    override suspend fun findCachedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
    ): SubtitleTrack? = cache.readTranslatedTrack(seriesId, episodeId, key)

    override suspend fun saveAsrResult(
        key: AsrCacheKey,
        asrResult: AsrResult,
        metadata: SubtitleCacheMetadata,
    ) {
        cache.writeAsrSource(key, asrResult)
        cache.writeMetadata(metadata)
    }

    override suspend fun saveTranslationProgress(
        seriesId: String,
        episodeId: String,
        translationKey: TranslationCacheKey,
        track: SubtitleTrack,
        metadata: SubtitleCacheMetadata,
    ) {
        cache.writeTranslatedTrack(seriesId, episodeId, translationKey, track)
        cache.writeMetadata(metadata)
    }
}
