package com.hongguo.android.subtitle

import android.content.Context
import com.hongguo.subengine.asr.OpenAiCompatibleAsrEngine
import com.hongguo.subengine.translation.TranslationApiFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class SubtitleSettings(
    val enabled: Boolean = false,
    val translateMetadataEnabled: Boolean = false,
    val asrProviderId: String = "groq",
    val asrBaseUrl: String = OpenAiCompatibleAsrEngine.GROQ_BASE_URL,
    val asrApiKey: String = "",
    val asrModel: String = OpenAiCompatibleAsrEngine.GROQ_DEFAULT_MODEL,
    val llmProviderId: String = "openai",
    val llmFormat: TranslationApiFormat = TranslationApiFormat.OPENAI_COMPATIBLE,
    val llmBaseUrl: String = "https://api.openai.com/v1",
    val llmApiKey: String = "",
    val llmModel: String = "gpt-4o-mini",
    val fontSizeSp: Float = 16f,
    val backdropAlpha: Float = 0.78f,
    val bottomOffsetPercent: Float = 0.08f,
) {
    val isLlmConfigured: Boolean
        get() = llmApiKey.isNotBlank() && llmBaseUrl.isNotBlank() && llmModel.isNotBlank()

    val isConfigured: Boolean
        get() = asrApiKey.isNotBlank() &&
            asrBaseUrl.isNotBlank() &&
            asrModel.isNotBlank() &&
            isLlmConfigured

    fun pipelineFingerprint(): String = listOf(
        asrProviderId,
        asrBaseUrl,
        asrApiKey.hashCode(),
        asrModel,
        llmProviderId,
        llmFormat.name,
        llmBaseUrl,
        llmApiKey.hashCode(),
        llmModel,
    ).joinToString("|")
}

internal class SubtitleSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<SubtitleSettings> = _settings.asStateFlow()

    fun update(transform: (SubtitleSettings) -> SubtitleSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        save(updated)
    }

    private fun load(): SubtitleSettings {
        val formatName = prefs.getString(KEY_LLM_FORMAT, TranslationApiFormat.OPENAI_COMPATIBLE.name)
        val format = runCatching { TranslationApiFormat.valueOf(formatName.orEmpty()) }
            .getOrDefault(TranslationApiFormat.OPENAI_COMPATIBLE)
        return SubtitleSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            translateMetadataEnabled = prefs.getBoolean(KEY_TRANSLATE_METADATA, false),
            asrProviderId = prefs.getString(KEY_ASR_PROVIDER, "groq") ?: "groq",
            asrBaseUrl = prefs.getString(KEY_ASR_BASE_URL, OpenAiCompatibleAsrEngine.GROQ_BASE_URL)
                ?: OpenAiCompatibleAsrEngine.GROQ_BASE_URL,
            asrApiKey = prefs.getString(KEY_ASR_API_KEY, "") ?: "",
            asrModel = prefs.getString(KEY_ASR_MODEL, OpenAiCompatibleAsrEngine.GROQ_DEFAULT_MODEL)
                ?: OpenAiCompatibleAsrEngine.GROQ_DEFAULT_MODEL,
            llmProviderId = prefs.getString(KEY_LLM_PROVIDER, "openai") ?: "openai",
            llmFormat = format,
            llmBaseUrl = prefs.getString(KEY_LLM_BASE_URL, "https://api.openai.com/v1")
                ?: "https://api.openai.com/v1",
            llmApiKey = prefs.getString(KEY_LLM_API_KEY, "") ?: "",
            llmModel = prefs.getString(KEY_LLM_MODEL, "gpt-4o-mini") ?: "gpt-4o-mini",
            fontSizeSp = prefs.getFloat(KEY_FONT_SIZE, 16f).coerceIn(12f, 26f),
            backdropAlpha = prefs.getFloat(KEY_BACKDROP_ALPHA, 0.78f).coerceIn(0f, 1f),
            bottomOffsetPercent = prefs.getFloat(KEY_BOTTOM_OFFSET, 0.08f).coerceIn(0.01f, 0.75f),
        )
    }

    private fun save(value: SubtitleSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, value.enabled)
            .putBoolean(KEY_TRANSLATE_METADATA, value.translateMetadataEnabled)
            .putString(KEY_ASR_PROVIDER, value.asrProviderId)
            .putString(KEY_ASR_BASE_URL, value.asrBaseUrl)
            .putString(KEY_ASR_API_KEY, value.asrApiKey)
            .putString(KEY_ASR_MODEL, value.asrModel)
            .putString(KEY_LLM_PROVIDER, value.llmProviderId)
            .putString(KEY_LLM_FORMAT, value.llmFormat.name)
            .putString(KEY_LLM_BASE_URL, value.llmBaseUrl)
            .putString(KEY_LLM_API_KEY, value.llmApiKey)
            .putString(KEY_LLM_MODEL, value.llmModel)
            .putFloat(KEY_FONT_SIZE, value.fontSizeSp)
            .putFloat(KEY_BACKDROP_ALPHA, value.backdropAlpha)
            .putFloat(KEY_BOTTOM_OFFSET, value.bottomOffsetPercent)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "hongguo_vi_sub_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_TRANSLATE_METADATA = "translate_metadata_enabled"
        private const val KEY_ASR_PROVIDER = "asr_provider"
        private const val KEY_ASR_BASE_URL = "asr_base_url"
        private const val KEY_ASR_API_KEY = "asr_api_key"
        private const val KEY_ASR_MODEL = "asr_model"
        private const val KEY_LLM_PROVIDER = "llm_provider"
        private const val KEY_LLM_FORMAT = "llm_format"
        private const val KEY_LLM_BASE_URL = "llm_base_url"
        private const val KEY_LLM_API_KEY = "llm_api_key"
        private const val KEY_LLM_MODEL = "llm_model"
        private const val KEY_FONT_SIZE = "font_size_sp"
        private const val KEY_BACKDROP_ALPHA = "backdrop_alpha"
        private const val KEY_BOTTOM_OFFSET = "bottom_offset_pct"
    }
}
