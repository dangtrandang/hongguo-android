package com.hongguo.subengine.extraction

import android.media.MediaDataSource
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bridges a [MediaInputLease] to Android's [MediaDataSource] for [android.media.MediaExtractor].
 *
 * Uses one dedicated [RandomAccessMediaReader] per MediaDataSource instance and closes that reader
 * when [close] is invoked. Ownership of the parent [lease] stays with [AndroidAudioExtractor].
 */
internal class LeaseMediaDataSource(
    private val lease: MediaInputLease,
) : MediaDataSource() {

    private val closed = AtomicBoolean(false)
    private val readerLock = Any()
    @Volatile private var reader: RandomAccessMediaReader? = null

    override fun getSize(): Long = lease.length

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed.get() || lease.isClosed) {
            throw InterruptedIOException("LeaseMediaDataSource closed")
        }
        val totalLength = lease.length
        if (position < 0L || position >= totalLength) return -1
        if (size <= 0) return 0

        val activeReader = getOrOpenReader()
        val toRead = minOf(size.toLong(), totalLength - position).toInt()
        return activeReader.read(position, buffer, offset, toRead)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val toClose = synchronized(readerLock) {
                reader.also { reader = null }
            }
            runCatching { toClose?.close() }
        }
    }

    private fun getOrOpenReader(): RandomAccessMediaReader {
        reader?.let { return it }
        return synchronized(readerLock) {
            if (closed.get() || lease.isClosed) {
                throw InterruptedIOException("LeaseMediaDataSource closed")
            }
            reader ?: lease.openReader().also { reader = it }
        }
    }
}
