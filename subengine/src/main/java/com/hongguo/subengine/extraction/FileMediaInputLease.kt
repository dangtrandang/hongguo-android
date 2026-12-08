package com.hongguo.subengine.extraction

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [MediaInputLease] implementation backed by a local file (e.g. Hongguo's fallback `PreparedVideo.path`).
 *
 * Follows the full lease contract:
 * - Supports multiple concurrent readers (each with its own independent file handle).
 * - Closing the lease is idempotent, closes all open readers, and invokes [onRelease] exactly once.
 */
class FileMediaInputLease(
    private val file: File,
    private val onRelease: () -> Unit = {},
) : MediaInputLease {

    private val closed = AtomicBoolean(false)
    private val readers = CopyOnWriteArrayList<FileReader>()

    override val length: Long = file.length()

    override val isClosed: Boolean
        get() = closed.get()

    override fun openReader(): RandomAccessMediaReader {
        if (closed.get()) {
            throw IOException("MediaInputLease is already closed")
        }
        val reader = FileReader(file)
        readers.add(reader)
        // Guard against a race where close() ran while adding the reader.
        if (closed.get()) {
            readers.remove(reader)
            reader.close()
            throw IOException("MediaInputLease was closed while opening reader")
        }
        return reader
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val snapshot = readers.toList()
            readers.clear()
            snapshot.forEach { runCatching { it.close() } }
            runCatching { onRelease() }
        }
    }

    private inner class FileReader(sourceFile: File) : RandomAccessMediaReader {
        private val readerClosed = AtomicBoolean(false)
        private val raf = RandomAccessFile(sourceFile, "r")

        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (readerClosed.get() || closed.get()) {
                throw InterruptedIOException("Media reader closed")
            }
            if (position < 0L || position >= this@FileMediaInputLease.length) return -1
            if (length == 0) return 0
            return try {
                synchronized(raf) {
                    if (readerClosed.get() || closed.get()) {
                        throw InterruptedIOException("Media reader closed")
                    }
                    raf.seek(position)
                    raf.read(buffer, offset, length)
                }
            } catch (e: IOException) {
                if (readerClosed.get() || closed.get()) {
                    throw InterruptedIOException("Media reader aborted by close").apply { initCause(e) }
                }
                throw e
            }
        }

        override fun close() {
            if (readerClosed.compareAndSet(false, true)) {
                readers.remove(this)
                runCatching { raf.close() }
            }
        }
    }
}
