package com.hongguo.android.subtitle

import com.hongguo.android.PreparedVideo
import com.hongguo.android.releaseSessionAsync
import com.hongguo.api.service.ProgressiveMedia
import com.hongguo.api.service.Stream
import com.hongguo.subengine.extraction.FileMediaInputLease
import com.hongguo.subengine.extraction.MediaInputLease
import com.hongguo.subengine.extraction.RandomAccessMediaInput
import com.hongguo.subengine.extraction.RandomAccessMediaReader
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Host-owned [MediaInputLease] backed by Hongguo's [ProgressiveMedia.Session].
 *
 * Lifecycle guarantees:
 * - Caller must have already called `session.retain()` before constructing this lease.
 * - Supports multiple concurrent [RandomAccessMediaReader] instances via `session.newReader()`.
 * - [close] is idempotent, closes all open readers (aborting any in-flight blocking Range read),
 *   and releases the retained session reference exactly once.
 */
internal class ProgressiveSessionMediaInputLease(
    private val session: ProgressiveMedia.Session,
) : MediaInputLease {

    private val closed = AtomicBoolean(false)
    private val readers = CopyOnWriteArrayList<SessionReader>()

    override val length: Long = session.length()

    override val isClosed: Boolean
        get() = closed.get()

    override fun openReader(): RandomAccessMediaReader {
        if (closed.get()) {
            throw IOException("ProgressiveSessionMediaInputLease is already closed")
        }
        val nativeReader = session.newReader()
        val wrapper = SessionReader(nativeReader)
        readers.add(wrapper)
        if (closed.get()) {
            readers.remove(wrapper)
            wrapper.close()
            throw IOException("ProgressiveSessionMediaInputLease closed while opening reader")
        }
        return wrapper
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val snapshot = readers.toList()
            readers.clear()
            snapshot.forEach { runCatching { it.close() } }
            releaseSessionAsync(session)
        }
    }

    private inner class SessionReader(
        private val nativeReader: ProgressiveMedia.Reader,
    ) : RandomAccessMediaReader {
        private val readerClosed = AtomicBoolean(false)

        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (readerClosed.get() || closed.get()) {
                throw InterruptedIOException("Session reader closed")
            }
            if (position < 0L || position >= this@ProgressiveSessionMediaInputLease.length) return -1
            if (length == 0) return 0
            return try {
                nativeReader.read(position, buffer, offset, length)
            } catch (e: IOException) {
                if (readerClosed.get() || closed.get()) {
                    throw InterruptedIOException("Session reader aborted by lease close").apply { initCause(e) }
                }
                throw e
            }
        }

        override fun close() {
            if (readerClosed.compareAndSet(false, true)) {
                readers.remove(this)
                runCatching { nativeReader.close() }
            }
        }
    }
}

/**
 * Creates a host-agnostic [RandomAccessMediaInput] from Hongguo's [PreparedVideo].
 * SubEngine borrows a lease only for the duration of audio extraction; Hongguo retains full
 * ownership of [ProgressiveMedia.Session] retain/release and [Stream] pin/unpin semantics.
 */
internal fun mediaInputForPreparedVideo(
    seriesId: String,
    video: PreparedVideo,
): RandomAccessMediaInput = RandomAccessMediaInput(
    seriesId = seriesId,
    episodeId = video.episodeId,
    mimeType = "video/mp4",
    leaseFactory = {
        val session = video.session
        if (session != null) {
            if (!session.retain()) {
                null
            } else {
                ProgressiveSessionMediaInputLease(session)
            }
        } else if (video.path.isNotBlank()) {
            val file = File(video.path)
            if (!file.isFile) {
                null
            } else {
                Stream.pin(video.path)
                FileMediaInputLease(file) { Stream.unpin(video.path) }
            }
        } else {
            null
        }
    },
)
