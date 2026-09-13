package com.norypt.ashes.engine.safety

import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.fs.preadFully
import com.norypt.ashes.engine.pattern.FileKind
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.util.UUID
import java.util.zip.CRC32

/**
 * The first 64 bytes of every fill and crumb file. It is the third ownership factor
 * (after "inside our workspace" and "our name") and survives a crash at any pass, because it is
 * rewritten with each pass. 64 bytes per file; the rest of the file is pure pattern.
 *
 * ```
 *  0..8   magic "ASHESFIL"      26..30  fileIndex  u32
 *  8..10  version u16 = 1       30      kind       u8
 * 10..26  job UUID               31..35  passIndex  u32
 *                                35..43  createdAt  i64 (epoch ms)
 *                                43..47  CRC32 of bytes 0..43
 *                                47..64  zero
 * ```
 */
data class FillHeader(
    val jobId: UUID,
    val fileIndex: Int,
    val kind: FileKind,
    val passIndex: Int,
    val createdAtMillis: Long,
) {
    fun encode(): ByteArray {
        val b = ByteBuffer.allocate(SIZE)
        b.put(MAGIC)
        b.putShort(VERSION)
        b.putLong(jobId.mostSignificantBits)
        b.putLong(jobId.leastSignificantBits)
        b.putInt(fileIndex)
        b.put(kind.code.toByte())
        b.putInt(passIndex)
        b.putLong(createdAtMillis)
        val crc = CRC32().apply { update(b.array(), 0, CRC_OFFSET) }
        b.putInt(crc.value.toInt())
        return b.array()
    }

    companion object {
        const val SIZE = 64
        const val VERSION: Short = 1
        private const val CRC_OFFSET = 43
        val MAGIC: ByteArray = "ASHESFIL".toByteArray(Charsets.US_ASCII)

        /** Returns null when the bytes are not a valid header (wrong magic, version or CRC). */
        fun decode(bytes: ByteArray): FillHeader? {
            if (bytes.size < SIZE) return null
            val b = ByteBuffer.wrap(bytes, 0, SIZE)
            val magic = ByteArray(8).also(b::get)
            if (!magic.contentEquals(MAGIC)) return null
            if (b.short != VERSION) return null
            val msb = b.long
            val lsb = b.long
            val fileIndex = b.int
            val kind = FileKind.fromCode(b.get().toInt()) ?: return null
            val passIndex = b.int
            val createdAt = b.long
            val crc = b.int
            val expected = CRC32().apply { update(bytes, 0, CRC_OFFSET) }.value.toInt()
            if (crc != expected) return null
            return FillHeader(UUID(msb, lsb), fileIndex, kind, passIndex, createdAt)
        }

        fun read(file: BlockFile): FillHeader? {
            val buf = ByteBuffer.allocate(SIZE)
            return try {
                if (file.preadFully(0, buf) < SIZE) null else decode(buf.array())
            } catch (e: IOException) {
                null
            }
        }

        fun read(fs: FileSystemPort, path: Path): FillHeader? =
            try {
                fs.open(path).use { read(it) }
            } catch (e: IOException) {
                null
            }
    }
}
