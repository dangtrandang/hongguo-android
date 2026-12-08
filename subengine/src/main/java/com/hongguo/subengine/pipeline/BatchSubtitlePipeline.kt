package com.hongguo.subengine.pipeline

import com.hongguo.subengine.asr.AsrRequest
import com.hongguo.subengine.asr.SpeechToTextEngine
import com.hongguo.subengine.context.CharacterMemory
import com.hongguo.subengine.context.SeriesContext
import com.hongguo.subengine.data.AsrCacheKey
import com.hongguo.subengine.data.DefaultEpisodeFingerprint
import com.hongguo.subengine.data.EpisodeFingerprint
import com.hongguo.subengine.data.SubtitleCacheMetadata
import com.hongguo.subengine.data.SubtitleRepository
import com.hongguo.subengine.data.TranslationCacheKey
import com.hongguo.subengine.extraction.AudioExtractor
import com.hongguo.subengine.extraction.AudioFileOwnership
import com.hongguo.subengine.extraction.AudioInput
import com.hongguo.subengine.extraction.RandomAccessMediaInput
import com.hongguo.subengine.model.SubtitleSourceKind
import com.hongguo.subengine.model.SubtitleTrack
import com.hongguo.subengine.processing.DefaultSegmentProcessor
import com.hongguo.subengine.processing.SegmentProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** Runtime configuration describing the active ASR + LLM providers and cache versioning. */
data class SubtitlePipelineConfig(
    val asrProviderId: String,
    val asrModel: String,
    val sourceLanguageHint: String = "zh",
    val targetLanguage: String = "vi",
    val translationProviderId: String,
    val translationModel: String,
    val promptVersion: String = "v1",
    val pipelineVersion: String = "v1",
)

/**
 * End-to-end [SubtitlePipeline] orchestrating:
 * 1. Audio extraction via leased [RandomAccessMediaInput] (always cleaning temporary `.m4a` files).
 * 2. Tier 1 ASR cache lookup (`source.json`) before invoking [SpeechToTextEngine].
 * 3. Segment normalization via [SegmentProcessor].
 * 4. Tier 2 translation cache lookup / `PARTIAL` resume before invoking [BatchTranslationCoordinator].
 * 5. Reactive [EpisodeSubtitleSnapshot] updates and safe cancellation that preserves cached progress.
 */
class BatchSubtitlePipeline(
    scope: CoroutineScope,
    private val config: SubtitlePipelineConfig,
    private val audioExtractor: AudioExtractor,
    private val asrEngine: SpeechToTextEngine,
    private val batchCoordinator: BatchTranslationCoordinator,
    private val repository: SubtitleRepository,
    private val segmentProcessor: SegmentProcessor = DefaultSegmentProcessor(),
    private val fingerprinter: EpisodeFingerprint = DefaultEpisodeFingerprint(),
    private val characterMemory: CharacterMemory? = null,
    maxConcurrentTasks: Int = 1,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : SubtitlePipeline {

    private val snapshots = ConcurrentHashMap<String, MutableStateFlow<EpisodeSubtitleSnapshot>>()
    private val scheduler = DefaultTaskScheduler(
        scope = scope,
        maxConcurrentTasks = maxConcurrentTasks,
        runner = ::runEpisodeTask,
    )

    override fun observe(seriesId: String, episodeId: String): StateFlow<EpisodeSubtitleSnapshot> =
        snapshotFlow(seriesId, episodeId).asStateFlow()

    override fun requestEpisode(
        mediaInput: RandomAccessMediaInput,
        priority: TaskPriority,
    ): TaskSubmitOutcome {
        val key = PipelineTaskKey(seriesId = mediaInput.seriesId, episodeId = mediaInput.episodeId)
        // Ensure snapshot flow exists before scheduling.
        snapshotFlow(mediaInput.seriesId, mediaInput.episodeId)
        return scheduler.submit(SubtitleTask(key = key, priority = priority, mediaInput = mediaInput))
    }

    override fun demoteEpisode(seriesId: String, episodeId: String) {
        scheduler.reprioritize(PipelineTaskKey(seriesId, episodeId), TaskPriority.LOW)
    }

    override fun cancelEpisode(seriesId: String, episodeId: String) {
        scheduler.cancel(PipelineTaskKey(seriesId, episodeId))
    }

    override fun stopAll() {
        scheduler.cancelAll()
    }

    private suspend fun runEpisodeTask(task: SubtitleTask) {
        val seriesId = task.key.seriesId
        val episodeId = task.key.episodeId
        val flow = snapshotFlow(seriesId, episodeId)
        var extractedAudio: AudioInput? = null

        try {
            currentCoroutineContext().ensureActive()
            flow.value = flow.value.copy(state = PipelineState.EXTRACTING, errorMessage = null)

            val audio = audioExtractor.extract(task.mediaInput)
            extractedAudio = audio

            val asrKey = AsrCacheKey(
                seriesId = seriesId,
                episodeId = episodeId,
                audioFingerprint = audio.fingerprint,
                asrProvider = config.asrProviderId,
                asrModel = config.asrModel,
                languageHint = config.sourceLanguageHint,
                pipelineVersion = config.pipelineVersion,
            )

            // Tier 1: reuse cached ASR transcript if audio + ASR model match.
            val asrResult = repository.findCachedAsr(asrKey) ?: run {
                currentCoroutineContext().ensureActive()
                flow.value = flow.value.copy(state = PipelineState.TRANSCRIBING, errorMessage = null)
                val fresh = asrEngine.transcribe(
                    AsrRequest(
                        audio = audio,
                        languageHint = config.sourceLanguageHint,
                    ),
                )
                repository.saveAsrResult(
                    key = asrKey,
                    asrResult = fresh,
                    metadata = SubtitleCacheMetadata(
                        asrKey = asrKey,
                        translationKey = null,
                        state = PipelineState.TRANSLATING,
                        translatedSegmentCount = 0,
                        totalSegmentCount = fresh.segments.size,
                        updatedAtEpochMs = clockMs(),
                    ),
                )
                fresh
            }

            // Temporary audio file is no longer needed once ASR is cached/completed.
            cleanupTempAudio(extractedAudio)
            extractedAudio = null

            val normalizedSegments = segmentProcessor.process(asrResult)
            val context = characterMemory?.load(seriesId) ?: SeriesContext(
                seriesId = seriesId,
                languageFrom = config.sourceLanguageHint,
                languageTo = config.targetLanguage,
            )

            val asrSourceFingerprint = fingerprinter.computeAsrSourceFingerprint(asrKey, asrResult)
            val translationKey = TranslationCacheKey(
                asrSourceFingerprint = asrSourceFingerprint,
                targetLanguage = config.targetLanguage,
                translationProvider = config.translationProviderId,
                translationModel = config.translationModel,
                promptVersion = config.promptVersion,
                contextVersion = context.contextVersion,
                pipelineVersion = config.pipelineVersion,
            )

            // Tier 2: check existing complete or PARTIAL translation cache.
            val cachedTrack = repository.findCachedTrack(seriesId, episodeId, translationKey)
            val baseSegments = if (cachedTrack != null && cachedTrack.segments.size == normalizedSegments.size) {
                val cachedMap = cachedTrack.segments.associateBy { it.id }
                normalizedSegments.map { seg ->
                    val existingText = cachedMap[seg.id]?.translatedText?.takeIf { it.isNotBlank() }
                    if (existingText != null) seg.copy(translatedText = existingText) else seg
                }
            } else {
                normalizedSegments
            }

            if (baseSegments.isNotEmpty() && baseSegments.all { !it.translatedText.isNullOrBlank() }) {
                val readyTrack = SubtitleTrack(
                    seriesId = seriesId,
                    episodeId = episodeId,
                    sourceLanguage = asrResult.language,
                    targetLanguage = config.targetLanguage,
                    durationMs = asrResult.durationMs,
                    sourceKind = SubtitleSourceKind.ASR,
                    segments = baseSegments,
                )
                flow.value = EpisodeSubtitleSnapshot(
                    seriesId = seriesId,
                    episodeId = episodeId,
                    state = PipelineState.READY,
                    track = readyTrack,
                    completedBatches = 0,
                    totalBatches = 0,
                    errorMessage = null,
                )
                return
            }

            val initialTranslatedCount = baseSegments.count { !it.translatedText.isNullOrBlank() }
            val initialTrack = SubtitleTrack(
                seriesId = seriesId,
                episodeId = episodeId,
                sourceLanguage = asrResult.language,
                targetLanguage = config.targetLanguage,
                durationMs = asrResult.durationMs,
                sourceKind = SubtitleSourceKind.ASR,
                segments = baseSegments,
            )
            flow.value = flow.value.copy(
                state = if (initialTranslatedCount > 0) PipelineState.PARTIAL else PipelineState.TRANSLATING,
                track = if (initialTranslatedCount > 0) initialTrack else flow.value.track,
                errorMessage = null,
            )

            val finalOutcome = batchCoordinator.translateAll(
                segments = baseSegments,
                context = context,
                onProgress = { progress ->
                    val progressTrack = SubtitleTrack(
                        seriesId = seriesId,
                        episodeId = episodeId,
                        sourceLanguage = asrResult.language,
                        targetLanguage = config.targetLanguage,
                        durationMs = asrResult.durationMs,
                        sourceKind = SubtitleSourceKind.ASR,
                        segments = progress.segments,
                    )
                    val progressState = when {
                        progress.isComplete -> PipelineState.READY
                        progress.translatedCount > 0 -> PipelineState.PARTIAL
                        else -> PipelineState.TRANSLATING
                    }
                    repository.saveTranslationProgress(
                        seriesId = seriesId,
                        episodeId = episodeId,
                        translationKey = translationKey,
                        track = progressTrack,
                        metadata = SubtitleCacheMetadata(
                            asrKey = asrKey,
                            translationKey = translationKey,
                            state = progressState,
                            translatedSegmentCount = progress.translatedCount,
                            totalSegmentCount = progress.totalCount,
                            updatedAtEpochMs = clockMs(),
                            lastError = progress.lastError,
                        ),
                    )
                    flow.value = EpisodeSubtitleSnapshot(
                        seriesId = seriesId,
                        episodeId = episodeId,
                        state = progressState,
                        track = if (progress.translatedCount > 0) progressTrack else null,
                        completedBatches = progress.completedBatches,
                        totalBatches = progress.totalBatches,
                        errorMessage = progress.lastError,
                    )
                },
            )

            val finalTrack = SubtitleTrack(
                seriesId = seriesId,
                episodeId = episodeId,
                sourceLanguage = asrResult.language,
                targetLanguage = config.targetLanguage,
                durationMs = asrResult.durationMs,
                sourceKind = SubtitleSourceKind.ASR,
                segments = finalOutcome.segments,
            )
            val finalState = when {
                finalOutcome.isComplete -> PipelineState.READY
                finalOutcome.translatedCount > 0 -> PipelineState.PARTIAL
                else -> PipelineState.FAILED
            }
            repository.saveTranslationProgress(
                seriesId = seriesId,
                episodeId = episodeId,
                translationKey = translationKey,
                track = finalTrack,
                metadata = SubtitleCacheMetadata(
                    asrKey = asrKey,
                    translationKey = translationKey,
                    state = finalState,
                    translatedSegmentCount = finalOutcome.translatedCount,
                    totalSegmentCount = finalOutcome.totalCount,
                    updatedAtEpochMs = clockMs(),
                    lastError = if (finalState == PipelineState.READY) null else finalOutcome.lastError,
                ),
            )
            flow.value = EpisodeSubtitleSnapshot(
                seriesId = seriesId,
                episodeId = episodeId,
                state = finalState,
                track = if (finalOutcome.translatedCount > 0) finalTrack else null,
                completedBatches = finalOutcome.completedBatches,
                totalBatches = finalOutcome.totalBatches,
                errorMessage = if (finalState == PipelineState.READY) null else finalOutcome.lastError,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val current = flow.value
            val nextState = if (current.track != null &&
                current.track.segments.any { !it.translatedText.isNullOrBlank() }
            ) {
                PipelineState.PARTIAL
            } else {
                PipelineState.FAILED
            }
            flow.value = current.copy(
                state = nextState,
                errorMessage = error.message ?: error::class.java.simpleName,
            )
        } finally {
            cleanupTempAudio(extractedAudio)
        }
    }

    private fun cleanupTempAudio(audio: AudioInput?) {
        if (audio != null && audio.ownership == AudioFileOwnership.TEMPORARY_PIPELINE) {
            runCatching { audio.file.delete() }
        }
    }

    private fun snapshotFlow(seriesId: String, episodeId: String): MutableStateFlow<EpisodeSubtitleSnapshot> =
        snapshots.computeIfAbsent("$seriesId/$episodeId") {
            MutableStateFlow(EpisodeSubtitleSnapshot(seriesId = seriesId, episodeId = episodeId))
        }
}
