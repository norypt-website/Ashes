package com.norypt.ashes.engine.pattern

import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PatternStreamsTest {

    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private fun PatternStream.take(n: Int, offset: Long): ByteArray {
        val buf = ByteBuffer.allocate(n)
        fill(buf, offset)
        assertFalse(buf.hasRemaining(), "fill must fill the whole buffer")
        return buf.array()
    }

    @Test
    fun hkdfMatchesRfc5869TestCase1() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")
        val prk = Hkdf.extract(salt, ikm)
        assertEquals("077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5", prk.hex())
        val okm = Hkdf.expand(prk, info, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.hex())
        assertContentEquals(okm, Hkdf.derive(ikm, salt, info, 42))
    }

    @Test
    fun keyedStreamIsDeterministicAndSeekable() {
        val key = ByteArray(32) { (it * 7).toByte() }
        val nonce = ByteArray(8) { it.toByte() }
        val whole = KeyedRandomStream(key, nonce).take(1000, 0)
        val again = KeyedRandomStream(key, nonce).take(1000, 0)
        assertContentEquals(whole, again)

        val s = KeyedRandomStream(key, nonce)
        val split = s.take(300, 0) + s.take(700, 300)
        assertContentEquals(whole, split)

        // Unaligned seek, both within a block and across many.
        assertContentEquals(whole.copyOfRange(7, 107), s.take(100, 7))
        assertContentEquals(whole.copyOfRange(513, 1000), s.take(487, 513))

        assertFalse(KeyedRandomStream(key, ByteArray(8) { 9 }).take(1000, 0).contentEquals(whole))
        assertFalse(KeyedRandomStream(ByteArray(32) { 1 }, nonce).take(1000, 0).contentEquals(whole))
    }

    @Test
    fun keyedStreamLooksUniform() {
        val bytes = KeyedRandomStream(ByteArray(32) { 3 }, ByteArray(8)).take(256 * 1024, 0)
        val hist = IntArray(256)
        for (b in bytes) hist[b.toInt() and 0xFF]++
        // Expected 1024 per value; a fair stream stays comfortably within ±25 %.
        assertTrue(hist.all { it in 768..1280 }, "histogram out of range: min=${hist.min()} max=${hist.max()}")
    }

    @Test
    fun fixedTilerKeepsAlignmentAcrossCalls() {
        val pattern = byteArrayOf(0x92.toByte(), 0x49, 0x24)
        val expected = ByteArray(1000) { pattern[it % 3] }
        val tiler = FixedTiler(pattern)
        assertContentEquals(expected, tiler.take(1000, 0))
        assertContentEquals(expected.copyOfRange(7, 17), tiler.take(10, 7))
        assertContentEquals(expected.copyOfRange(2, 1000), tiler.take(998, 2))
        // Across an internal tile boundary (64 KiB tile rounded to a multiple of 3).
        val big = FixedTiler(pattern).take(200_000, 0)
        for (i in big.indices) assertEquals(pattern[i % 3], big[i], "index $i")
        assertContentEquals(ByteArray(50) { 0x55 }, FixedTiler(byteArrayOf(0x55)).take(50, 12345))
    }

    @Test
    fun jobKeysArePerPassAndDestroyable() {
        val id = UUID.randomUUID()
        val seed = ByteArray(32) { 5 }
        val a = JobKeys.fromSeed(seed, id)
        val b = JobKeys.fromSeed(seed, id)
        assertContentEquals(a.passKey(1), b.passKey(1))
        assertFalse(a.passKey(1).contentEquals(a.passKey(2)))
        assertFalse(a.passKey(1).contentEquals(JobKeys.fromSeed(seed, UUID.randomUUID()).passKey(1)), "job id salts the derivation")
        assertFalse(a.fileNonce(FileKind.FILL, 1).contentEquals(a.fileNonce(FileKind.CRUMB, 1)))
        assertFalse(a.fileNonce(FileKind.FILL, 1).contentEquals(a.fileNonce(FileKind.FILL, 2)))
        a.destroy()
        assertFailsWith<IllegalStateException> { a.passKey(1) }
        val g = JobKeys.generate(id)
        assertFalse(g.passKey(1).contentEquals(JobKeys.generate(id).passKey(1)), "fresh seeds differ")
    }

    @Test
    fun labelsAreReadable() {
        assertEquals("random", PatternStreams.label(com.norypt.ashes.algorithms.PassPattern.Random))
        assertEquals("0x92 0x49 0x24", PatternStreams.label(com.norypt.ashes.algorithms.PassPattern.Fixed.of(0x92, 0x49, 0x24)))
    }
}
