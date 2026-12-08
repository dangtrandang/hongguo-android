package com.hongguo.subengine.pipeline

import com.hongguo.subengine.extraction.RandomAccessMediaInput
import com.hongguo.subengine.model.SubtitleTrack
import kotlinx.coroutines.flow.StateFlow

/** Processing lifecycle state for a single episode's subtitle generation. */
enum class PipelineState {
    /** No extraction/ASR/translation has started for this episode. */
    NOT_STARTED,

    /** Demuxing compressed audio from the leased media input. */
    EXTRACTING,

    /** Running ASR to obtain source Chinese segments with timestamps. */
    TRANSCRIBING,

    /** Running batched LLM translation with no displayable translated cues yet. */
    TRANSLATING,

    /**
     * At least one batch of Vietnamese translations is available and displayable,
     * while remaining batches are still in progress or pending retry.
     * Never used when only raw ASR transcript exists without translations.
     */
    PARTIAL,

    /** Complete translated subtitle track is ready and cached. */
    READY,

    /** Processing failed; any previously saved ASR or partial translations remain preserved in cache. */
    FAILED,
}

/** Scheduling priority distinguishing active episode (N) from prefetched next episode (N+1). */
enum class TaskPriority {
    FOREGROUND_ACTIVE,
    BACKGROUND_PREFETCH,
    LOW,
}

/** Deduplication key ensuring at most one active pipeline runs per episode + media fingerprint. */
data class PipelineTaskKey(
    val seriesId: String,
    val episodeId: String,
    val mediaFingerprint: String? = null,
)

/** Outcome of submitting a task to [TaskScheduler]. */
enum class TaskSubmitOutcome {
    /** A new task was created and scheduled. */
    STARTED,

    /** An equivalent task is already active; no duplicate was created. */
    DEDUPED_EXISTING,

    /** An existing lower-priority task (e.g. N+1 prefetch) was promoted in place without duplication. */
    PROMOTED_PRIORITY,
}

/** Observable status snapshot consumed by the Player UI without coupling UI to ASR/LLM internals. */
data class EpisodeSubtitleSnapshot(
    val seriesId: String,
    val episodeId: String,
    val state: PipelineState = PipelineState.NOT_STARTED,
    val track: SubtitleTrack? = null,
    val completedBatches: Int = 0,
    val totalBatches: Int = 0,
    val errorMessage: String? = null,
)

/** Unit of work managed by [TaskScheduler]. */
data class SubtitleTask(
    val key: PipelineTaskKey,
    val priority: TaskPriority,
    val mediaInput: RandomAccessMediaInput,
)

/**
 * Manages concurrency, task deduplication, priority promotion, and deterministic cancellation.
 *
 * Contract rules:
 * - Deduplication: never run two pipelines concurrently for the same [PipelineTaskKey].
 * - Priority promotion: submitting an already-running task with higher priority promotes it in place.
 * - Cancellation: cancelling a task must abort in-flight ASR/LLM requests when possible, close any
 *   borrowed [com.hongguo.subengine.extraction.MediaInputLease], delete temporary extracted audio
 *   files, and preserve all already-completed cache entries.
 */
interface TaskScheduler {
    fun submit(task: SubtitleTask): TaskSubmitOutcome
    fun reprioritize(key: PipelineTaskKey, priority: TaskPriority): Boolean
    fun cancel(key: PipelineTaskKey)
    fun cancelAll()
}

/** Top-level orchestrator exposing reactive subtitle state per episode. */
interface SubtitlePipeline {
    fun observe(seriesId: String, episodeId: String): StateFlow<EpisodeSubtitleSnapshot>
    fun requestEpisode(mediaInput: RandomAccessMediaInput, priority: TaskPriority): TaskSubmitOutcome
    fun demoteEpisode(seriesId: String, episodeId: String)
    fun cancelEpisode(seriesId: String, episodeId: String)
    fun stopAll()
}
