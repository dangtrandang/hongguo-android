package com.hongguo.subengine.extraction

import com.hongguo.subengine.asr.AsrResult
import com.hongguo.subengine.asr.AsrSegment
import com.hongguo.subengine.data.AsrCacheKey
import com.hongguo.subengine.data.AudioFingerprintInput
import com.hongguo.subengine.data.DefaultEpisodeFingerprint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AndroidAudioExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `FileMediaInputLease supports concurrent readers and idempotent close`() {
        val data = ByteArray(1024) { (it % 251).toByte() }
        val file = tempFolder.newFile("sample.mp4").apply { writeBytes(data) }
        val releaseCalls = AtomicInteger(0)

        val lease = FileMediaInputLease(file) { releaseCalls.incrementAndGet() }
        assertEquals(1024L, lease.length)
        assertFalse(lease.isClosed)

        val r1 = lease.openReader()
        val r2 = lease.openReader()

        val buf1 = ByteArray(16)
        val buf2 = ByteArray(16)
        assertEquals(16, r1.read(0L, buf1, 0, 16))
        assertEquals(16, r2.read(500L, buf2, 0, 16))
        assertArrayEquals(data.copyOfRange(0, 16), buf1)
        assertArrayEquals(data.copyOfRange(500, 516), buf2)
        assertEquals(-1, r1.read(1024L, buf1, 0, 16))

        lease.close()
        lease.close() // idempotent

        assertTrue(lease.isClosed)
        assertEquals(1, releaseCalls.get())

        // Readers opened from the closed lease must fail immediately
        try {
            r1.read(0L, buf1, 0, 16)
            fail("Expected InterruptedIOException after lease close")
        } catch (_: InterruptedIOException) {
            // expected
        }

        try {
            lease.openReader()
            fail("Expected IOException when opening reader on closed lease")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun `DefaultEpisodeFingerprint distinguishes same-size audio with different middle payload`() {
        val fingerprinter = DefaultEpisodeFingerprint()
        val fileA = tempFolder.newFile("a.m4a")
        val fileB = tempFolder.newFile("b.m4a")

        val bytesA = ByteArray(40_000) { 0x11 }
        val bytesB = ByteArray(40_000) { 0x11 }
        // Identical head and tail, only middle differs
        bytesB[20_000] = 0x22
        fileA.writeBytes(bytesA)
        fileB.writeBytes(bytesB)

        val fpA1 = fingerprinter.computeAudioFingerprint(
            AudioFingerprintInput(
                mimeType = "audio/mp4",
                durationMs = 60_000L,
                byteLength = fileA.length(),
                sampleRateHz = 44100,
                channelCount = 2,
                sampledAudioChunks = DefaultEpisodeFingerprint.sampleFileChunks(fileA),
            ),
        )
        val fpA2 = fingerprinter.computeAudioFingerprint(
            AudioFingerprintInput(
                mimeType = "audio/mp4",
                durationMs = 60_000L,
                byteLength = fileA.length(),
                sampleRateHz = 44100,
                channelCount = 2,
                sampledAudioChunks = DefaultEpisodeFingerprint.sampleFileChunks(fileA),
            ),
        )
        val fpB = fingerprinter.computeAudioFingerprint(
            AudioFingerprintInput(
                mimeType = "audio/mp4",
                durationMs = 60_000L,
                byteLength = fileB.length(),
                sampleRateHz = 44100,
                channelCount = 2,
                sampledAudioChunks = DefaultEpisodeFingerprint.sampleFileChunks(fileB),
            ),
        )

        assertEquals(64, fpA1.length)
        assertEquals(fpA1, fpA2)
        assertNotEquals(fpA1, fpB)

        val asrKey1 = AsrCacheKey("s1", "e1", fpA1, "groq", "whisper-large-v3-turbo", "zh", "v1")
        val asrKey2 = asrKey1.copy(asrModel = "whisper-1")
        val asrResult = AsrResult("zh", 60_000L, listOf(AsrSegment("s001", 100L, 1_500L, "你好")))
        assertNotEquals(
            fingerprinter.computeAsrSourceFingerprint(asrKey1, asrResult),
            fingerprinter.computeAsrSourceFingerprint(asrKey2, asrResult),
        )
    }

    @Test
    fun `AndroidAudioExtractor produces AudioInput, computes fingerprint, and closes lease`() = runBlocking {
        val tempDir = tempFolder.newFolder("audio-out")
        val mediaFile = tempFolder.newFile("ep1.mp4").apply { writeBytes(ByteArray(2048) { 7 }) }
        val leaseReleased = AtomicInteger(0)

        val source = RandomAccessMediaInput("series 1", "ep/01") {
            FileMediaInputLease(mediaFile) { leaseReleased.incrementAndGet() }
        }

        val fakeDemuxer = object : AudioTrackDemuxer {
            override suspend fun demuxAudioTrack(lease: MediaInputLease, outputFile: File): DemuxedAudioMetadata {
                lease.openReader().use { reader ->
                    val buf = ByteArray(128)
                    val read = reader.read(0L, buf, 0, buf.size)
                    assertTrue(read > 0)
                    outputFile.writeBytes(buf.copyOf(read))
                }
                return DemuxedAudioMetadata(
                    mimeType = "audio/mp4",
                    durationMs = 12_500L,
                    sampleRateHz = 48_000,
                    channelCount = 2,
                    sampleCount = 42,
                )
            }
        }

        val extractor = AndroidAudioExtractor(
            tempDir = tempDir,
            ioDispatcher = Dispatchers.IO,
            demuxer = fakeDemuxer,
        )

        val audio = extractor.extract(source)

        assertTrue(audio.file.exists())
        assertTrue(audio.file.name.endsWith(".m4a"))
        assertEquals("audio/mp4", audio.mimeType)
        assertEquals(12_500L, audio.durationMs)
        assertEquals(48_000, audio.sampleRateHz)
        assertEquals(2, audio.channelCount)
        assertEquals(64, audio.fingerprint.length)
        assertEquals(AudioFileOwnership.TEMPORARY_PIPELINE, audio.ownership)
        assertEquals(1, leaseReleased.get())
    }

    @Test
    fun `AndroidAudioExtractor deletes temp file and closes lease when demux fails`() = runBlocking {
        val tempDir = tempFolder.newFolder("audio-fail")
        val mediaFile = tempFolder.newFile("no-audio.mp4").apply { writeBytes(ByteArray(64)) }
        val leaseReleased = AtomicInteger(0)

        val source = RandomAccessMediaInput("series1", "ep2") {
            FileMediaInputLease(mediaFile) { leaseReleased.incrementAndGet() }
        }

        val failingDemuxer = object : AudioTrackDemuxer {
            override suspend fun demuxAudioTrack(lease: MediaInputLease, outputFile: File): DemuxedAudioMetadata {
                // Create partial output file before failing
                outputFile.writeBytes(byteArrayOf(1, 2, 3))
                throw IOException("No audio track found")
            }
        }

        val extractor = AndroidAudioExtractor(
            tempDir = tempDir,
            ioDispatcher = Dispatchers.IO,
            demuxer = failingDemuxer,
        )

        try {
            extractor.extract(source)
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("No audio track"))
        }

        assertEquals(1, leaseReleased.get())
        assertTrue("Temp directory must be clean after failure", tempDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `AndroidAudioExtractor aborts blocking read, closes lease, and deletes temp file on cancellation`() = runBlocking {
        val tempDir = tempFolder.newFolder("audio-cancel")
        val enteredBlockingRead = CountDownLatch(1)
        val leaseClosed = AtomicBoolean(false)
        val readerAborted = AtomicBoolean(false)

        val source = RandomAccessMediaInput("series1", "ep3") {
            object : MediaInputLease {
                private val readers = CopyOnWriteArrayList<BlockingReader>()
                override val length: Long = 4096L
                override val isClosed: Boolean get() = leaseClosed.get()

                override fun openReader(): RandomAccessMediaReader {
                    return BlockingReader(enteredBlockingRead).also { readers.add(it) }
                }

                override fun close() {
                    if (leaseClosed.compareAndSet(false, true)) {
                        readers.forEach { it.close() }
                        readers.clear()
                    }
                }
            }
        }

        val blockingDemuxer = object : AudioTrackDemuxer {
            override suspend fun demuxAudioTrack(lease: MediaInputLease, outputFile: File): DemuxedAudioMetadata {
                outputFile.writeBytes(byteArrayOf(9, 9, 9))
                lease.openReader().use { reader ->
                    try {
                        reader.read(0L, ByteArray(16), 0, 16)
                    } catch (e: InterruptedIOException) {
                        readerAborted.set(true)
                        throw e
                    }
                }
                error("Should have been aborted")
            }
        }

        val extractor = AndroidAudioExtractor(
            tempDir = tempDir,
            ioDispatcher = Dispatchers.IO,
            demuxer = blockingDemuxer,
        )

        val job = launch(Dispatchers.Default) {
            extractor.extract(source)
        }

        assertTrue(enteredBlockingRead.await(2, TimeUnit.SECONDS))
        job.cancel(CancellationException("User switched episode"))
        job.join()

        assertTrue(leaseClosed.get())
        assertTrue(readerAborted.get())
        assertTrue("Temp file must be deleted after cancellation", tempDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `AndroidAudioExtractor throws when host cannot grant lease without creating temp files`() = runBlocking {
        val tempDir = tempFolder.newFolder("audio-null-lease")
        val source = RandomAccessMediaInput("series1", "ep4") { null }
        val extractor = AndroidAudioExtractor(tempDir = tempDir, ioDispatcher = Dispatchers.IO)

        try {
            extractor.extract(source)
            fail("Expected IOException when lease is null")
        } catch (_: IOException) {
            // expected
        }
        assertTrue(tempDir.listFiles().orEmpty().isEmpty())
    }

    private class BlockingReader(
        private val entered: CountDownLatch,
    ) : RandomAccessMediaReader {
        private val closed = AtomicBoolean(false)
        @Volatile private var readingThread: Thread? = null

        override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            if (closed.get()) throw InterruptedIOException("Closed")
            readingThread = Thread.currentThread()
            entered.countDown()
            try {
                Thread.sleep(5_000L)
                return 0
            } catch (_: InterruptedException) {
                throw InterruptedIOException("Unblocked by lease close")
            } finally {
                readingThread = null
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                readingThread?.interrupt()
            }
        }
    }
}
