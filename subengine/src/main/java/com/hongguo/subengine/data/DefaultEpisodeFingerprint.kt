package com.hongguo.subengine.data

import com.hongguo.subengine.asr.AsrResult
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Default SHA-256 fingerprinter for demuxed audio files and ASR source transcripts.
 *
 * Audio fingerprints combine demuxed audio metadata with head/middle/tail payload samples
 * (never relying solely on MP4 container headers) so identical container headers with different
 * audio tracks still produce distinct fingerprints at minimal I/O cost.
 */
class DefaultEpisodeFingerprint : EpisodeFingerprint {

    override fun computeAudioFingerprint(input: AudioFingerprintInput): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.updateUtf8("audio-fp-v1")
        digest.updateUtf8(input.mimeType)
        digest.updateLong(input.durationMs)
        digest.updateLong(input.byteLength)
        digest.updateInt(input.sampleRateHz ?: -1)
        digest.updateInt(input.channelCount ?: -1)
        digest.updateInt(input.sampledAudioChunks.size)
        for (chunk in input.sampledAudioChunks) {
            digest.updateInt(chunk.size)
            digest.update(chunk)
        }
        return digest.digest().toHex()
    }

    override fun computeAsrSourceFingerprint(asrKey: AsrCacheKey, asrResult: AsrResult): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.updateUtf8("asr-src-v1")
        digest.updateUtf8(asrKey.seriesId)
        digest.updateUtf8(asrKey.episodeId)
        digest.updateUtf8(asrKey.audioFingerprint)
        digest.updateUtf8(asrKey.asrProvider)
        digest.updateUtf8(asrKey.asrModel)
        digest.updateUtf8(asrKey.languageHint)
        digest.updateUtf8(asrKey.pipelineVersion)
        digest.updateUtf8(asrResult.language)
        digest.updateLong(asrResult.durationMs)
        digest.updateUtf8(asrResult.timestampSource.name)
        digest.updateInt(asrResult.segments.size)
        for (seg in asrResult.segments) {
            digest.updateUtf8(seg.id)
            digest.updateLong(seg.startMs)
            digest.updateLong(seg.endMs)
            digest.updateUtf8(seg.text)
        }
        return digest.digest().toHex()
    }

    companion object {
        private const val SAMPLE_CHUNK_BYTES = 8 * 1024

        /** Reads up to 3 bounded slices (head, middle, tail) from a demuxed audio file. */
        fun sampleFileChunks(file: File, chunkBytes: Int = SAMPLE_CHUNK_BYTES): List<ByteArray> {
            val total = file.length()
            if (total <= 0L) return emptyList()
            if (total <= chunkBytes.toLong() * 3L) {
                return listOf(file.readBytes())
            }
            val offsets = longArrayOf(
                0L,
                (total / 2L) - (chunkBytes / 2L),
                total - chunkBytes.toLong(),
            )
            val result = ArrayList<ByteArray>(3)
            RandomAccessFile(file, "r").use { raf ->
                for (offset in offsets) {
                    val buf = ByteArray(chunkBytes)
                    raf.seek(offset.coerceAtLeast(0L))
                    val read = raf.read(buf)
                    if (read > 0) {
                        result.add(if (read == buf.size) buf else buf.copyOf(read))
                    }
                }
            }
            return result
        }

        private fun MessageDigest.updateUtf8(value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            updateInt(bytes.size)
            update(bytes)
        }

        private fun MessageDigest.updateInt(value: Int) {
            update(ByteBuffer.allocate(4).putInt(value).array())
        }

        private fun MessageDigest.updateLong(value: Long) {
            update(ByteBuffer.allocate(8).putLong(value).array())
        }

        private fun ByteArray.toHex(): String {
            val chars = CharArray(size * 2)
            val hex = "0123456789abcdef"
            for (i in indices) {
                val v = this[i].toInt() and 0xFF
                chars[i * 2] = hex[v ushr 4]
                chars[i * 2 + 1] = hex[v and 0x0F]
            }
            return String(chars)
        }
    }
}
