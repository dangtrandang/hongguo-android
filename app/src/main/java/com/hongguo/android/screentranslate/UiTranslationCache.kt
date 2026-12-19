package com.hongguo.android.screentranslate

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Bounded, versioned LRU cache for UI/screen translations.
 *
 * Stores ONLY language pairs (`sourceText -> translatedText`). NEVER stores screen coordinates.
 * Cache key = sha256(sourceText | targetLang | model | promptVersion).
 */
internal class UiTranslationCache(
    cacheDir: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val targetLang: String = DEFAULT_TARGET_LANG,
    private val promptVersion: String = PROMPT_VERSION,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class CacheEntry(
        val key: String,
        val value: String,
        val updatedAtMs: Long,
    )

    private val lock = Any()
    private val cacheFile = File(cacheDir, CACHE_FILE_NAME)
    private val entries = object : LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > maxEntries
    }
    private var loaded = false

    fun get(sourceText: String, model: String): String? = synchronized(lock) {
        ensureLoadedLocked()
        val key = buildKey(sourceText, model)
        return entries[key]?.value
    }

    fun putAll(pairs: Map<String, String>, model: String) {
        if (pairs.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked()
            val timestamp = nowMs()
            pairs.forEach { (source, translated) ->
                val cleanSource = source.trim()
                val cleanTranslated = translated.trim()
                if (cleanSource.isNotEmpty() && cleanTranslated.isNotEmpty()) {
                    val key = buildKey(cleanSource, model)
                    entries[key] = CacheEntry(key = key, value = cleanTranslated, updatedAtMs = timestamp)
                }
            }
            trimToBudgetLocked()
            persistLocked()
        }
    }

    fun clear() = synchronized(lock) {
        entries.clear()
        loaded = true
        runCatching { if (cacheFile.exists()) cacheFile.delete() }
    }

    fun size(): Int = synchronized(lock) {
        ensureLoadedLocked()
        return entries.size
    }

    internal fun buildKey(sourceText: String, model: String): String {
        val raw = "${sourceText.trim()}|$targetLang|${model.trim()}|$promptVersion"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(StandardCharsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(((b.toInt() ushr 4) and 0xF).toString(16))
                append((b.toInt() and 0xF).toString(16))
            }
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!cacheFile.isFile) return
        try {
            val content = cacheFile.readText(StandardCharsets.UTF_8)
            val root = JSONObject(content)
            if (root.optInt("version", -1) != SCHEMA_VERSION) {
                entries.clear()
                return
            }
            val arr = root.optJSONArray("entries") ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("k", "").trim()
                val value = obj.optString("v", "").trim()
                val updatedAt = obj.optLong("t", 0L)
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    entries[key] = CacheEntry(key = key, value = value, updatedAtMs = updatedAt)
                }
            }
            trimToBudgetLocked()
        } catch (_: Throwable) {
            // Fail-open: corrupted cache starts clean.
            entries.clear()
        }
    }

    private fun trimToBudgetLocked() {
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun persistLocked() {
        try {
            cacheFile.parentFile?.mkdirs()
            var payload = serializeLocked()
            while (payload.toByteArray(StandardCharsets.UTF_8).size > maxBytes && entries.isNotEmpty()) {
                val iterator = entries.entries.iterator()
                iterator.next()
                iterator.remove()
                payload = serializeLocked()
            }
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.${UUID.randomUUID()}.tmp")
            tmp.writeText(payload, StandardCharsets.UTF_8)
            try {
                Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (_: Throwable) {
            // Fail-open: disk persistence errors never crash translation or host app.
        }
    }

    private fun serializeLocked(): String {
        val arr = JSONArray()
        for (entry in entries.values) {
            arr.put(
                JSONObject()
                    .put("k", entry.key)
                    .put("v", entry.value)
                    .put("t", entry.updatedAtMs),
            )
        }
        return JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("entries", arr)
            .toString()
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val PROMPT_VERSION = "st-v1"
        const val DEFAULT_TARGET_LANG = "vi"
        const val DEFAULT_MAX_ENTRIES = 1000
        const val DEFAULT_MAX_BYTES = 512 * 1024
        const val CACHE_FILE_NAME = "screen_translate_cache_v1.json"
    }
}
