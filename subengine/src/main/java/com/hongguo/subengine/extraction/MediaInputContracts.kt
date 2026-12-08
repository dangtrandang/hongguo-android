package com.hongguo.subengine.extraction

import java.io.File

/**
 * Random-access byte reader backed by a host-owned media source (e.g. ProgressiveMedia.Reader or File).
 *
 * Contract rules:
 * - Owns only its read cursor, never the underlying host session.
 * - Not required to be thread-safe; callers must serialize calls on a single reader instance.
 * - Multiple readers may be opened concurrently from the same [MediaInputLease].
 * - [close] must be idempotent and must unblock any in-flight blocking [read] call (e.g. network wait).
 */
interface RandomAccessMediaReader : AutoCloseable {
    /**
     * Reads up to [length] bytes starting at [position] into [buffer] at [offset].
     * Returns the number of bytes read, or -1 at end of input.
     * Throws an IOException/InterruptedIOException if aborted by [close] or [MediaInputLease.close].
     */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

/**
 * Time-bounded lease granted by the host media owner (e.g. HongguoViewModel / media layer).
 *
 * Ownership & lifecycle contract:
 * - The host retains/pins the underlying media resource when creating the lease and releases/unpins it
 *   only when this lease is closed.
 * - This lease owns the lifecycle of every [RandomAccessMediaReader] opened from it.
 * - Multiple readers may be opened concurrently from one lease.
 * - Calling [close] must be idempotent (safe to call multiple times), must close all still-open
 *   readers opened from this lease, and must interrupt any blocking [RandomAccessMediaReader.read]
 *   so coroutine cancellation unblocks promptly.
 */
interface MediaInputLease : AutoCloseable {
    val length: Long
    val isClosed: Boolean

    /** Opens a new independent reader bound to this lease. Throws if the lease is already closed. */
    fun openReader(): RandomAccessMediaReader
}

/**
 * Host-agnostic descriptor for an episode media source.
 * Calling [acquireLease] borrows a fresh [MediaInputLease] from the host without exposing
 * ProgressiveMedia.Session or PreparedVideo lifecycle to :subengine.
 */
class RandomAccessMediaInput(
    val seriesId: String,
    val episodeId: String,
    val mimeType: String = "video/mp4",
    private val leaseFactory: () -> MediaInputLease?,
) {
    fun acquireLease(): MediaInputLease? = leaseFactory()
}

/** Declares who owns the lifecycle of an extracted audio file on disk. */
enum class AudioFileOwnership {
    /** Owned by :subengine pipeline; must be deleted on pipeline completion or cancellation. */
    TEMPORARY_PIPELINE,

    /** Promoted into persistent cache storage with explicit cache eviction rules. */
    PERSISTENT_CACHE,
}

/**
 * Extracted compressed audio artifact (M4A/AAC) ready for ASR upload or local inference.
 *
 * File ownership contract:
 * - The file is owned by :subengine; ASR engines must never delete [file].
 * - Files with [AudioFileOwnership.TEMPORARY_PIPELINE] must be cleaned up when the pipeline finishes
 *   or is cancelled.
 * - If audio needs to be retained across runs, it must be explicitly moved/promoted to
 *   [AudioFileOwnership.PERSISTENT_CACHE].
 */
data class AudioInput(
    val file: File,
    val mimeType: String,
    val durationMs: Long,
    val sampleRateHz: Int? = null,
    val channelCount: Int? = null,
    val fingerprint: String,
    val ownership: AudioFileOwnership = AudioFileOwnership.TEMPORARY_PIPELINE,
)

/** Demuxes compressed audio samples from a leased [RandomAccessMediaInput] without decoding video frames. */
interface AudioExtractor {
    suspend fun extract(source: RandomAccessMediaInput): AudioInput
}

/** Validates or normalizes extracted audio constraints (container, size limit, duration) before ASR. */
interface AudioNormalizer {
    suspend fun normalize(input: AudioInput): AudioInput
}
