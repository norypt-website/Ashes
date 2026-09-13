package com.norypt.ashes.engine.pattern

import com.norypt.ashes.algorithms.PassPattern
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A deterministic, seekable byte stream: the content of one pass for one file.
 * `fill` must produce exactly the same bytes for the same [streamOffset] every time, which is
 * what lets verification regenerate a random pass instead of storing it.
 */
interface PatternStream {
    /** Fills `buf` from its position to its limit with the stream's bytes starting at [streamOffset]. */
    fun fill(buf: ByteBuffer, streamOffset: Long)
}

/** Repeats a 1..8 byte pattern; alignment follows the stream offset so blocks tile seamlessly. */
class FixedTiler(pattern: ByteArray) : PatternStream {
    private val pattern = pattern.copyOf()
    private val tile: ByteArray

    init {
        require(pattern.isNotEmpty())
        // One tile of a size divisible by the pattern length, so it can be copied in whole pieces.
        val n = (TILE_BYTES / pattern.size) * pattern.size
        tile = ByteArray(n) { pattern[it % pattern.size] }
    }

    override fun fill(buf: ByteBuffer, streamOffset: Long) {
        var phase = (streamOffset % pattern.size).toInt()
        while (buf.hasRemaining()) {
            val take = minOf(buf.remaining(), tile.size - phase)
            buf.put(tile, phase, take)
            phase = (phase + take) % pattern.size
        }
    }

    private companion object {
        const val TILE_BYTES = 64 * 1024
    }
}

/**
 * AES-256 in counter mode over zeros: a cryptographic keystream with random access.
 * The 16-byte counter block is `nonce (8 bytes) || blockIndex (8 bytes, big-endian)`, and the
 * JCE/Conscrypt CTR implementations increment the whole block big-endian, so seeking to block k
 * is just initialising with counter k. Hardware AES on ARMv8 runs far above flash write speed.
 */
class KeyedRandomStream(key: ByteArray, nonce: ByteArray) : PatternStream {
    private val key = SecretKeySpec(key.copyOf(), "AES")
    private val nonce = nonce.copyOf()
    private val cipher: Cipher = Cipher.getInstance("AES/CTR/NoPadding")
    private val zeros: ByteBuffer = ByteBuffer.allocate(ZERO_CHUNK)
    private val block = ByteArray(16)

    init {
        require(key.size == 32) { "AES-256 key required" }
        require(nonce.size == 8)
    }

    override fun fill(buf: ByteBuffer, streamOffset: Long) {
        if (!buf.hasRemaining()) return
        val blockIndex = streamOffset ushr 4
        val skip = (streamOffset and 15L).toInt()
        cipher.init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(counterBlock(blockIndex)))
        if (skip != 0) {
            cipher.update(ZERO16, 0, 16, block, 0)
            val take = minOf(16 - skip, buf.remaining())
            buf.put(block, skip, take)
        }
        while (buf.hasRemaining()) {
            val n = minOf(buf.remaining(), ZERO_CHUNK)
            zeros.clear().limit(n)
            cipher.update(zeros, buf)
        }
    }

    private fun counterBlock(blockIndex: Long): ByteArray {
        val iv = ByteArray(16)
        System.arraycopy(nonce, 0, iv, 0, 8)
        for (i in 0 until 8) iv[15 - i] = (blockIndex ushr (8 * i)).toByte()
        return iv
    }

    private companion object {
        const val ZERO_CHUNK = 64 * 1024
        val ZERO16 = ByteArray(16)
    }
}

/** Which kind of workspace file a stream belongs to; part of the per-file nonce. */
enum class FileKind(val code: Int) {
    FILL(1),
    CRUMB(2),

    /** A user's document being shredded in place; never carries a header. */
    SHRED(3),
    ;

    companion object {
        fun fromCode(code: Int): FileKind? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The job's cryptographic material: a 256-bit master seed that never leaves memory, from which
 * each pass gets an independent AES key and each file its own nonce. Call [destroy] at release.
 */
class JobKeys private constructor(private val masterSeed: ByteArray, val jobId: UUID) {
    private var destroyed = false

    fun passKey(passIndex: Int): ByteArray {
        check(!destroyed) { "keys destroyed" }
        val info = "ashes/v1/pass/$passIndex".toByteArray(Charsets.US_ASCII)
        return Hkdf.derive(masterSeed, uuidBytes(jobId), info, 32)
    }

    fun fileNonce(kind: FileKind, fileIndex: Int): ByteArray {
        val n = ByteArray(8)
        n[0] = kind.code.toByte()
        n[4] = (fileIndex ushr 24).toByte()
        n[5] = (fileIndex ushr 16).toByte()
        n[6] = (fileIndex ushr 8).toByte()
        n[7] = fileIndex.toByte()
        return n
    }

    fun destroy() {
        masterSeed.fill(0)
        destroyed = true
    }

    companion object {
        fun generate(jobId: UUID, random: SecureRandom = SecureRandom()): JobKeys =
            JobKeys(ByteArray(32).also(random::nextBytes), jobId)

        /** For tests and, later, for resuming a job whose seed was persisted under a Keystore key. */
        fun fromSeed(seed: ByteArray, jobId: UUID): JobKeys {
            require(seed.size == 32)
            return JobKeys(seed.copyOf(), jobId)
        }

        fun uuidBytes(id: UUID): ByteArray {
            val b = ByteArray(16)
            for (i in 0 until 8) {
                b[7 - i] = (id.mostSignificantBits ushr (8 * i)).toByte()
                b[15 - i] = (id.leastSignificantBits ushr (8 * i)).toByte()
            }
            return b
        }
    }
}

/** Builds the stream for one (pass, file) pair. */
object PatternStreams {
    fun forPass(pattern: PassPattern, keys: JobKeys, passIndex: Int, kind: FileKind, fileIndex: Int): PatternStream =
        when (pattern) {
            is PassPattern.Fixed -> FixedTiler(pattern.bytes)
            is PassPattern.Random -> KeyedRandomStream(keys.passKey(passIndex), keys.fileNonce(kind, fileIndex))
        }

    fun label(pattern: PassPattern): String = when (pattern) {
        is PassPattern.Fixed -> "0x" + pattern.hex.replace(" ", " 0x")
        is PassPattern.Random -> "random"
    }
}
