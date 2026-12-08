package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.model.SubtitleTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent two-tier file cache laid out as:
 * `SubtitleCache/<series_id>/<episode_id>/source.json`
 * `SubtitleCache/<series_id>/<episode_id>/translated_<lang>.json`
 * `SubtitleCache/<series_id>/<episode_id>/metadata.json`
 *
 * Guarantees:
 * - Atomic temp-file-and-rename writes so mid-write failures never corrupt saved data.
 * - Strict key matching per tier: changing LLM model/prompt/context invalidates only the
 *   translated file while keeping `source.json` valid.
 * - Corrupt JSON files are treated as cache misses (`null`) instead of throwing crashes.
 */
class LocalFileSubtitleCache(
    private val cacheRootDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SubtitleCache {

    private val episodeLocks = ConcurrentHashMap<String, Mutex>()

    override suspend fun readMetadata(seriesId: String, episodeId: String): SubtitleCacheMetadata? =
        withEpisodeLock(seriesId, episodeId) { dir ->
            val file = File(dir, METADATA_FILE)
            if (!file.isFile) return@withEpisodeLock null
            val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return@withEpisodeLock null
            SubtitleCacheJsonCodec.decodeMetadata(raw)
        }

    override suspend fun writeMetadata(metadata: SubtitleCacheMetadata) {
        val seriesId = metadata.asrKey.seriesId
        val episodeId = metadata.asrKey.episodeId
        withEpisodeLock(seriesId, episodeId) { dir ->
            val json = SubtitleCacheJsonCodec.encodeMetadata(metadata)
            writeAtomically(dir, METADATA_FILE, json)
        }
    }

    override suspend fun readAsrSource(key: AsrCacheKey): AsrResult? =
        withEpisodeLock(key.seriesId, key.episodeId) { dir ->
            val file = File(dir, SOURCE_FILE)
            if (!file.isFile) return@withEpisodeLock null
            val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return@withEpisodeLock null
            val (storedKey, result) = SubtitleCacheJsonCodec.decodeAsrEntry(raw) ?: return@withEpisodeLock null
            if (storedKey == key) result else null
        }

    override suspend fun writeAsrSource(key: AsrCacheKey, asrResult: AsrResult) {
        withEpisodeLock(key.seriesId, key.episodeId) { dir ->
            val json = SubtitleCacheJsonCodec.encodeAsrEntry(key, asrResult)
            writeAtomically(dir, SOURCE_FILE, json)
        }
    }

    override suspend fun readTranslatedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
    ): SubtitleTrack? = withEpisodeLock(seriesId, episodeId) { dir ->
        val file = File(dir, translatedFileName(key.targetLanguage))
        if (!file.isFile) return@withEpisodeLock null
        val raw = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return@withEpisodeLock null
        val (storedKey, track) = SubtitleCacheJsonCodec.decodeTranslatedEntry(raw) ?: return@withEpisodeLock null
        if (storedKey == key) track else null
    }

    override suspend fun writeTranslatedTrack(
        seriesId: String,
        episodeId: String,
        key: TranslationCacheKey,
        track: SubtitleTrack,
    ) {
        withEpisodeLock(seriesId, episodeId) { dir ->
            val json = SubtitleCacheJsonCodec.encodeTranslatedEntry(key, track)
            writeAtomically(dir, translatedFileName(key.targetLanguage), json)
        }
    }

    private suspend fun <T> withEpisodeLock(
        seriesId: String,
        episodeId: String,
        block: (File) -> T,
    ): T = withContext(ioDispatcher) {
        val safeSeries = sanitizeToken(seriesId)
        val safeEpisode = sanitizeToken(episodeId)
        val lock = episodeLocks.computeIfAbsent("$safeSeries/$safeEpisode") { Mutex() }
        lock.withLock {
            val dir = File(File(cacheRootDir, safeSeries), safeEpisode)
            block(dir)
        }
    }

    private fun writeAtomically(dir: File, fileName: String, content: String) {
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            throw IOException("Unable to create cache directory: ${dir.absolutePath}")
        }
        val target = File(dir, fileName)
        val temp = File(dir, "$fileName.${UUID.randomUUID()}.tmp")
        var moved = false
        try {
            temp.writeText(content, StandardCharsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            moved = true
        } finally {
            if (!moved) {
                runCatching { temp.delete() }
            }
        }
    }

    private fun translatedFileName(language: String): String =
        "translated_${sanitizeToken(language.lowercase())}.json"

    private fun sanitizeToken(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }

    companion object {
        private const val SOURCE_FILE = "source.json"
        private const val METADATA_FILE = "metadata.json"
    }
}
