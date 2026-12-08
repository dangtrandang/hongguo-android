package com.hongguo.subengine.asr

import com.hongguo.subengine.extraction.AudioInput

/** Provenance of segment-level timestamps in [AsrResult]. Fake/fabricated timestamps are disallowed. */
enum class TimestampSource {
    /** Timestamps were returned directly by the ASR provider/model. */
    PROVIDER,

    /** Timestamps were derived by a real forced-alignment pass over the audio and transcript. */
    ALIGNMENT,
}

/**
 * Thrown by a [SpeechToTextEngine] adapter when a provider returns transcript text without usable
 * segment timestamps and no alignment fallback is configured.
 */
class UnsupportedTimestampOutputException(message: String) : IllegalStateException(message)

/** Raw timestamped segment returned by an ASR engine before sentence normalization. */
data class AsrSegment(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
) {
    init {
        require(id.isNotBlank()) { "AsrSegment id must not be blank" }
        require(startMs >= 0L) { "startMs must be >= 0 (was $startMs)" }
        require(endMs > startMs) { "endMs ($endMs) must be > startMs ($startMs)" }
    }
}

/**
 * Fixed intermediate ASR contract shared across all providers (Groq, OpenAI, Gemini, offline ASR).
 * Schema mirrors: { language, duration_ms, segments: [{ id, start_ms, end_ms, text }] }.
 */
data class AsrResult(
    val language: String,
    val durationMs: Long,
    val segments: List<AsrSegment>,
    val timestampSource: TimestampSource = TimestampSource.PROVIDER,
) {
    init {
        require(durationMs >= 0L) { "durationMs must be >= 0 (was $durationMs)" }
    }
}

/** Configuration for an ASR provider adapter (e.g. OpenAI-compatible multipart transcription API). */
data class AsrProviderConfig(
    val providerId: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val languageHint: String = "zh",
    val extraHeaders: Map<String, String> = emptyMap(),
)

/** Input contract for speech-to-text transcription. */
data class AsrRequest(
    val audio: AudioInput,
    val languageHint: String = "zh",
    val promptHint: String? = null,
)

/**
 * ASR engine abstraction.
 * Responsible solely for listening and determining real timestamps.
 * Implementations must never delete [AsrRequest.audio] files.
 */
interface SpeechToTextEngine {
    suspend fun transcribe(request: AsrRequest): AsrResult
}
