package dev.readonmob.reader.lookup

import dev.readonmob.reader.toSha256Hex
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal class ChunkChecksumFailedException(
    val error: DictionaryError.ChecksumMismatch,
) : IOException(error.message)

internal class ChunkVerifyingInputStream(
    private val chunks: List<BuiltInChunkSpec>,
    private val assetSource: DictionaryAssetSource,
    private val combinedDigest: MessageDigest,
) : InputStream() {
    private var chunkIndex = -1
    private var currentStream: InputStream? = null
    private var currentChunkDigest: MessageDigest? = null
    private var currentChunkBytes = 0L
    var totalBytesRead: Long = 0L
        private set

    override fun read(): Int {
        val single = ByteArray(1)
        val n = read(single, 0, 1)
        return if (n < 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            val stream = ensureCurrentStream() ?: return -1
            val n = stream.read(b, off, len)
            if (n >= 0) {
                currentChunkBytes += n
                totalBytesRead += n
                currentChunkDigest?.update(b, off, n)
                combinedDigest.update(b, off, n)
                return n
            }
            finishCurrentChunk()
        }
    }

    fun drainAndVerifyRemaining() {
        val scratch = ByteArray(8 * 1024)
        while (read(scratch, 0, scratch.size) >= 0) {
            // Drain remaining chunk bytes so per-chunk and combined digests verify completely.
        }
    }

    fun asNonClosingView(): InputStream = object : InputStream() {
        override fun read(): Int = this@ChunkVerifyingInputStream.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = this@ChunkVerifyingInputStream.read(b, off, len)
        override fun close() {
            // Keep underlying ChunkVerifyingInputStream open so remaining chunk bytes can be drained & verified.
        }
    }

    override fun close() {
        runCatching { currentStream?.close() }
        currentStream = null
    }

    private fun ensureCurrentStream(): InputStream? {
        currentStream?.let { return it }
        val nextIndex = chunkIndex + 1
        if (nextIndex >= chunks.size) return null
        chunkIndex = nextIndex
        val spec = chunks[chunkIndex]
        currentChunkDigest = MessageDigest.getInstance("SHA-256")
        currentChunkBytes = 0L
        currentStream = assetSource.open(spec.file)
        return currentStream
    }

    private fun finishCurrentChunk() {
        val spec = chunks[chunkIndex]
        runCatching { currentStream?.close() }
        currentStream = null
        val actualSha = currentChunkDigest?.digest()?.toSha256Hex().orEmpty()
        currentChunkDigest = null
        if (currentChunkBytes != spec.sizeBytes || actualSha != spec.sha256) {
            throw ChunkChecksumFailedException(
                DictionaryError.ChecksumMismatch(
                    stage = "chunk ${spec.file}",
                    expectedSha256 = spec.sha256,
                    actualSha256 = actualSha,
                ),
            )
        }
    }
}
