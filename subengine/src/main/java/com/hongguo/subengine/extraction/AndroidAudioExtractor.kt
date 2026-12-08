package com.hongguo.subengine.extraction

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.hongguo.subengine.data.AudioFingerprintInput
import com.hongguo.subengine.data.DefaultEpisodeFingerprint
import com.hongguo.subengine.data.EpisodeFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID

/** Metadata reported after demuxing the selected audio track into an M4A/MP4 container. */
data class DemuxedAudioMetadata(
    val mimeType: String,
    val durationMs: Long,
    val sampleRateHz: Int?,
    val channelCount: Int?,
    val sampleCount: Int,
)

/** Internal demuxing seam so [AndroidAudioExtractor] lifecycle & cleanup can be unit-tested on JVM. */
internal interface AudioTrackDemuxer {
    suspend fun demuxAudioTrack(lease: MediaInputLease, outputFile: File): DemuxedAudioMetadata
}

/**
 * Demuxes compressed audio samples from a leased MP4 directly into an M4A container using
 * Android's [MediaExtractor] + [MediaMuxer]. Video frames are never decoded; audio is never re-encoded.
 */
internal class AndroidMediaTrackDemuxer : AudioTrackDemuxer {

    override suspend fun demuxAudioTrack(lease: MediaInputLease, outputFile: File): DemuxedAudioMetadata {
        val dataSource = LeaseMediaDataSource(lease)
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            currentCoroutineContext().ensureActive()
            extractor.setDataSource(dataSource)

            val (trackIndex, format) = selectAudioTrack(extractor)
                ?: throw IOException("No audio track found in media source")
            extractor.selectTrack(trackIndex)

            val trackMime = format.getString(MediaFormat.KEY_MIME) ?: "audio/mp4a-latm"
            val sampleRate = format.getIntegerOrNull(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.getIntegerOrNull(MediaFormat.KEY_CHANNEL_COUNT)
            val declaredDurationUs = format.getLongOrNull(MediaFormat.KEY_DURATION) ?: 0L

            val maxInputSize = format.getIntegerOrNull(MediaFormat.KEY_MAX_INPUT_SIZE)
                ?.coerceAtLeast(DEFAULT_BUFFER_BYTES)
                ?: DEFAULT_BUFFER_BYTES
            var buffer = ByteBuffer.allocateDirect(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerTrackIndex = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true

            var sampleCount = 0
            var maxPtsUs = 0L

            while (true) {
                currentCoroutineContext().ensureActive()
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                if (ptsUs > maxPtsUs) maxPtsUs = ptsUs

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = ptsUs
                bufferInfo.flags = mapSampleFlags(extractor.sampleFlags)

                muxer.writeSampleData(muxerTrackIndex, buffer, bufferInfo)
                sampleCount++

                if (!extractor.advance()) break
            }

            if (sampleCount == 0) {
                throw IOException("Audio track contained zero readable samples ($trackMime)")
            }

            val resolvedDurationMs = when {
                declaredDurationUs > 0L -> declaredDurationUs / 1_000L
                maxPtsUs > 0L -> maxPtsUs / 1_000L
                else -> 0L
            }

            return DemuxedAudioMetadata(
                mimeType = OUTPUT_MIME_TYPE,
                durationMs = resolvedDurationMs,
                sampleRateHz = sampleRate,
                channelCount = channelCount,
                sampleCount = sampleCount,
            )
        } finally {
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer.stop() }
                }
                runCatching { muxer.release() }
            }
            runCatching { extractor.release() }
            runCatching { dataSource.close() }
        }
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Pair<Int, MediaFormat>? {
        var fallback: Pair<Int, MediaFormat>? = null
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                // Prefer AAC (MP4A-LATM) when multiple audio tracks exist since it muxes cleanly into M4A.
                if (mime.equals("audio/mp4a-latm", ignoreCase = true)) {
                    return index to format
                }
                if (fallback == null) {
                    fallback = index to format
                }
            }
        }
        return fallback
    }

    private fun mapSampleFlags(extractorFlags: Int): Int {
        var flags = 0
        if ((extractorFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        return flags
    }

    private fun MediaFormat.getIntegerOrNull(key: String): Int? =
        if (containsKey(key)) getInteger(key) else null

    private fun MediaFormat.getLongOrNull(key: String): Long? =
        if (containsKey(key)) getLong(key) else null

    companion object {
        private const val DEFAULT_BUFFER_BYTES = 256 * 1024
        private const val OUTPUT_MIME_TYPE = "audio/mp4"
    }
}

/**
 * Extracts compressed M4A/AAC audio from a host-leased [RandomAccessMediaInput].
 *
 * Resource & cancellation guarantees:
 * - Borrows a [MediaInputLease] only for the duration of [extract] and always closes it.
 * - Hooks coroutine cancellation to close the lease immediately so blocking reads abort promptly.
 * - Deletes the temporary `.m4a` output file if extraction fails or is cancelled.
 */
class AndroidAudioExtractor internal constructor(
    private val tempDir: File,
    private val fingerprinter: EpisodeFingerprint = DefaultEpisodeFingerprint(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val demuxer: AudioTrackDemuxer = AndroidMediaTrackDemuxer(),
) : AudioExtractor {

    constructor(
        tempDir: File,
        fingerprinter: EpisodeFingerprint = DefaultEpisodeFingerprint(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(tempDir, fingerprinter, ioDispatcher, AndroidMediaTrackDemuxer())

    override suspend fun extract(source: RandomAccessMediaInput): AudioInput = withContext(ioDispatcher) {
        currentCoroutineContext().ensureActive()

        val lease = source.acquireLease()
            ?: throw IOException("Unable to acquire MediaInputLease for ${source.seriesId}/${source.episodeId}")

        if (!tempDir.exists() && !tempDir.mkdirs() && !tempDir.exists()) {
            runCatching { lease.close() }
            throw IOException("Unable to create audio temp directory: ${tempDir.absolutePath}")
        }

        val safeSeries = sanitizeFileToken(source.seriesId)
        val safeEpisode = sanitizeFileToken(source.episodeId)
        val outputFile = File(tempDir, "subengine_${safeSeries}_${safeEpisode}_${UUID.randomUUID()}.m4a")

        var succeeded = false
        try {
            val metadata = coroutineScope {
                // Close lease immediately upon cancellation (before the blocking I/O completes).
                val cancelWatcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } catch (cancelled: CancellationException) {
                        runCatching { lease.close() }
                        throw cancelled
                    }
                }
                try {
                    lease.use { activeLease ->
                        demuxer.demuxAudioTrack(activeLease, outputFile)
                    }
                } finally {
                    cancelWatcher.cancel()
                }
            }
            currentCoroutineContext().ensureActive()

            if (!outputFile.isFile || outputFile.length() <= 0L) {
                throw IOException("Demuxed audio file is missing or empty: ${outputFile.name}")
            }

            val sampledChunks = DefaultEpisodeFingerprint.sampleFileChunks(outputFile)
            val fingerprint = fingerprinter.computeAudioFingerprint(
                AudioFingerprintInput(
                    mimeType = metadata.mimeType,
                    durationMs = metadata.durationMs,
                    byteLength = outputFile.length(),
                    sampleRateHz = metadata.sampleRateHz,
                    channelCount = metadata.channelCount,
                    sampledAudioChunks = sampledChunks,
                ),
            )

            succeeded = true
            AudioInput(
                file = outputFile,
                mimeType = metadata.mimeType,
                durationMs = metadata.durationMs,
                sampleRateHz = metadata.sampleRateHz,
                channelCount = metadata.channelCount,
                fingerprint = fingerprint,
                ownership = AudioFileOwnership.TEMPORARY_PIPELINE,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // If blocking I/O failed with IOException/InterruptedIOException because the coroutine
            // was cancelled and closed the lease, rethrow CancellationException instead of a failure.
            currentCoroutineContext().ensureActive()
            throw error
        } finally {
            runCatching { lease.close() }
            if (!succeeded) {
                runCatching { outputFile.delete() }
            }
        }
    }

    private fun sanitizeFileToken(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifBlank { "unknown" }
}
