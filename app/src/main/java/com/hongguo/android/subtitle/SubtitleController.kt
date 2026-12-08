package com.hongguo.android.subtitle

import android.content.Context
import com.hongguo.android.PreparedVideo
import com.hongguo.subengine.asr.AsrProviderConfig
import com.hongguo.subengine.asr.OpenAiCompatibleAsrEngine
import com.hongguo.subengine.context.CharacterMemory
import com.hongguo.subengine.context.SeriesContext
import com.hongguo.subengine.data.DefaultSubtitleRepository
import com.hongguo.subengine.data.LocalFileSubtitleCache
import com.hongguo.subengine.extraction.AndroidAudioExtractor
import com.hongguo.subengine.pipeline.BatchSubtitlePipeline
import com.hongguo.subengine.pipeline.BatchTranslationCoordinator
import com.hongguo.subengine.pipeline.EpisodeSubtitleSnapshot
import com.hongguo.subengine.pipeline.PipelineState
import com.hongguo.subengine.pipeline.SubtitlePipelineConfig
import com.hongguo.subengine.pipeline.TaskPriority
import com.hongguo.subengine.translation.DefaultLlmTranslator
import com.hongguo.subengine.translation.TranslationProviderConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * App-scoped coordinator bridging Hongguo's Player UI and `:subengine`.
 *
 * Stage C5.3 scope: processes only the currently playing episode on demand (no N+1 background
 * prefetch yet) so real-device extraction, ASR, translation, caching, and overlay sync can be verified cleanly.
 */
internal class SubtitleController private constructor(
    private val appContext: Context,
) {
    val settingsStore = SubtitleSettingsStore(appContext)
    val settings: StateFlow<SubtitleSettings> = settingsStore.settings

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheRoot = File(appContext.filesDir, "SubtitleCache")
    private val audioTempDir = File(appContext.cacheDir, "subengine_audio_tmp")
    private val repository = DefaultSubtitleRepository(LocalFileSubtitleCache(cacheRoot))
    private val audioExtractor = AndroidAudioExtractor(tempDir = audioTempDir)
    private val metadataTranslator = DramaMetadataTranslator(File(cacheRoot, "metadata_vi"), scope)
    private val seriesMetadata = ConcurrentHashMap<String, SeriesContext>()

    private val pipelineLock = Any()
    private var pipelineFingerprint: String? = null
    private var pipeline: BatchSubtitlePipeline? = null

    private val fallbackIdleFlow = MutableStateFlow(EpisodeSubtitleSnapshot("", "", PipelineState.NOT_STARTED))

    fun registerSeriesContext(seriesId: String, title: String, synopsis: String) {
        seriesMetadata[seriesId] = SeriesContext(
            seriesId = seriesId,
            seriesTitle = title,
            synopsis = synopsis,
            languageFrom = "zh",
            languageTo = "vi",
        )
    }

    fun observeEpisode(seriesId: String, episodeId: String): StateFlow<EpisodeSubtitleSnapshot> {
        val activePipeline = getOrBuildPipeline(settings.value) ?: return fallbackIdleFlow
        return activePipeline.observe(seriesId, episodeId)
    }

    fun observeMetadata(seriesId: String): StateFlow<TranslatedDramaMetadata> =
        metadataTranslator.observe(seriesId)

    fun translateMetadataIfNeeded(seriesId: String, title: String, summary: String) {
        val current = settings.value
        if (!current.translateMetadataEnabled || !current.isLlmConfigured) return
        metadataTranslator.translateIfNeeded(seriesId, title, summary, current)
    }

    fun setTranslateMetadataEnabled(enabled: Boolean) {
        settingsStore.update { it.copy(translateMetadataEnabled = enabled) }
    }

    fun requestActiveEpisode(seriesId: String, video: PreparedVideo) {
        val current = settings.value
        if (!current.enabled || !current.isConfigured) return
        val activePipeline = getOrBuildPipeline(current) ?: return
        val mediaInput = mediaInputForPreparedVideo(seriesId, video)
        activePipeline.requestEpisode(mediaInput, TaskPriority.FOREGROUND_ACTIVE)
    }

    fun retryEpisode(seriesId: String, video: PreparedVideo) {
        val current = settings.value
        if (!current.isConfigured) return
        val activePipeline = getOrBuildPipeline(current) ?: return
        activePipeline.cancelEpisode(seriesId, video.episodeId)
        val mediaInput = mediaInputForPreparedVideo(seriesId, video)
        activePipeline.requestEpisode(mediaInput, TaskPriority.FOREGROUND_ACTIVE)
    }

    fun cancelAll() {
        synchronized(pipelineLock) {
            pipeline?.stopAll()
        }
    }

    fun updateSettings(transform: (SubtitleSettings) -> SubtitleSettings) {
        val previous = settings.value
        settingsStore.update(transform)
        val updated = settings.value
        if (!updated.enabled && previous.enabled) {
            cancelAll()
        } else if (updated.pipelineFingerprint() != previous.pipelineFingerprint()) {
            synchronized(pipelineLock) {
                pipeline?.stopAll()
                pipeline = null
                pipelineFingerprint = null
            }
        }
    }

    private fun getOrBuildPipeline(current: SubtitleSettings): BatchSubtitlePipeline? {
        if (!current.isConfigured) return null
        val fp = current.pipelineFingerprint()
        synchronized(pipelineLock) {
            if (pipeline != null && pipelineFingerprint == fp) {
                return pipeline
            }
            pipeline?.stopAll()

            val asrEngine = OpenAiCompatibleAsrEngine(
                config = AsrProviderConfig(
                    providerId = current.asrProviderId.trim(),
                    baseUrl = current.asrBaseUrl.trim(),
                    apiKey = current.asrApiKey.trim(),
                    model = current.asrModel.trim(),
                    languageHint = "zh",
                ),
            )
            val translator = DefaultLlmTranslator(
                config = TranslationProviderConfig(
                    providerId = current.llmProviderId.trim(),
                    format = current.llmFormat,
                    baseUrl = current.llmBaseUrl.trim(),
                    apiKey = current.llmApiKey.trim(),
                    model = current.llmModel.trim(),
                ),
            )
            val memory = object : CharacterMemory {
                override suspend fun load(seriesId: String): SeriesContext =
                    seriesMetadata[seriesId] ?: SeriesContext(seriesId = seriesId)

                override suspend fun save(context: SeriesContext) {
                    seriesMetadata[context.seriesId] = context
                }
            }

            val created = BatchSubtitlePipeline(
                scope = scope,
                config = SubtitlePipelineConfig(
                    asrProviderId = current.asrProviderId.trim(),
                    asrModel = current.asrModel.trim(),
                    sourceLanguageHint = "zh",
                    targetLanguage = "vi",
                    translationProviderId = current.llmProviderId.trim(),
                    translationModel = current.llmModel.trim(),
                    promptVersion = "v1",
                    pipelineVersion = "v1",
                ),
                audioExtractor = audioExtractor,
                asrEngine = asrEngine,
                batchCoordinator = BatchTranslationCoordinator(
                    translator = translator,
                    batchSize = 25,
                    maxRetriesPerBatch = 2,
                ),
                repository = repository,
                characterMemory = memory,
                maxConcurrentTasks = 1,
            )
            pipeline = created
            pipelineFingerprint = fp
            return created
        }
    }

    companion object {
        @Volatile
        private var instance: SubtitleController? = null

        fun getInstance(context: Context): SubtitleController =
            instance ?: synchronized(this) {
                instance ?: SubtitleController(context.applicationContext).also { instance = it }
            }
    }
}
