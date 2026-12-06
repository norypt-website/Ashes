package com.norypt.ashes.engine.shred

import com.norypt.ashes.algorithms.WipeAlgorithm
import com.norypt.ashes.engine.SimpleWipeControl
import com.norypt.ashes.engine.WipeControl
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.preadFully
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.job.VerifyStats
import com.norypt.ashes.engine.pattern.ByteCompare
import com.norypt.ashes.engine.pattern.FileKind
import com.norypt.ashes.engine.pattern.JobKeys
import com.norypt.ashes.engine.pattern.PatternStream
import com.norypt.ashes.engine.pattern.PatternStreams
import java.io.IOException
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * One document the user chose to destroy. The Android layer implements this over
 * `DocumentsContract`; tests implement it over the in-memory filesystem. The shredder never
 * sees a path and never lists anything: it can only act on targets it was handed.
 */
interface ShredTarget {
    val displayName: String

    /** Size as reported by the provider; the open file's own length is what is overwritten. */
    val sizeBytes: Long

    fun openReadWrite(): BlockFile

    /**
     * Whether the shredder may still reach the file after renaming it. When false the shredder
     * never renames: deleting the file matters more than changing its name first. Android's
     * document providers (Android 17, at least) withdraw the app's access to a document the
     * moment it is renamed, so a renamed document could no longer be deleted.
     */
    val renameKeepsAccess: Boolean get() = true

    /** Renames the document. Returns false when the provider cannot; never throws for that. */
    fun rename(newName: String): Boolean

    /** Deletes the document. Returns false when the provider refuses. */
    fun delete(): Boolean
}

enum class ShredPhase { OVERWRITING, VERIFYING, SCRUBBING, DELETING, DONE }

data class ShredProgress(
    val fileIndex: Int,
    val fileCount: Int,
    val name: String,
    val phase: ShredPhase,
    val passIndex: Int,
    val passCount: Int,
    val bytesDone: Long,
    val bytesTotal: Long,
)

enum class ShredStatus {
    SHREDDED,

    /** Overwritten and deleted, but read the notes: a rename or truncate the provider refused, or a verify mismatch. */
    SHREDDED_WITH_NOTES,

    /** The file still exists. Either it could not be opened for writing, or it was overwritten but not deleted. */
    FAILED,

    /** Stopped on request; the file exists and may be partly overwritten. */
    CANCELLED,

    /** Never started because an earlier file was cancelled. */
    SKIPPED,
}

data class ShredResult(
    val name: String,
    val bytes: Long,
    val status: ShredStatus,
    val passesDone: Int,
    val passCount: Int,
    val verify: VerifyStats?,
    val renamed: Boolean,
    val truncated: Boolean,
    val deleted: Boolean,
    val notes: List<String>,
    val error: String?,
)

/**
 * Overwrites a document in place for every pass of the algorithm, verifies the last pass,
 * truncates it, renames it twice when the target keeps access across a rename
 * ([ShredTarget.renameKeepsAccess]), and deletes it. Each step after the overwrite is best
 * effort and reported; the overwrite and the delete are the ones that decide success.
 *
 * On a copy-on-write filesystem (F2FS on most modern phones) an in-place rewrite may land in
 * new blocks. The engine cannot see that; the caller decides whether to recommend a
 * free-space pass afterwards (see `StorageTarget.copyOnWrite`).
 */
class FileShredder(
    private val algorithm: WipeAlgorithm,
    private val verify: VerifyMode,
    private val keys: JobKeys,
    private val control: WipeControl = SimpleWipeControl(),
    bufferBytes: Int = 4 * 1024 * 1024,
    private val onProgress: (ShredProgress) -> Unit = {},
    private val random: SecureRandom = SecureRandom(),
) {
    private class Cancelled : RuntimeException("cancelled")

    private val buffer: ByteBuffer = ByteBuffer.allocateDirect(bufferBytes)
    private val expected = ByteArray(bufferBytes)
    private val actual = ByteArray(bufferBytes)

    /** Shreds in order. After a cancellation the remaining targets are reported as [ShredStatus.SKIPPED]. */
    fun shredAll(targets: List<ShredTarget>): List<ShredResult> {
        val out = ArrayList<ShredResult>(targets.size)
        var cancelled = false
        targets.forEachIndexed { i, t ->
            if (cancelled || control.isCancelled()) {
                cancelled = true
                out += ShredResult(t.displayName, t.sizeBytes, ShredStatus.SKIPPED, 0, algorithm.passCount, null, false, false, false, emptyList(), null)
            } else {
                val r = shred(t, i, targets.size)
                if (r.status == ShredStatus.CANCELLED) cancelled = true
                out += r
            }
        }
        return out
    }

    fun shred(target: ShredTarget, index: Int, count: Int): ShredResult {
        val notes = ArrayList<String>()
        var passesDone = 0
        var verifyStats: VerifyStats? = null
        var truncated = false
        var length = target.sizeBytes

        fun result(status: ShredStatus, renamed: Boolean = false, deleted: Boolean = false, error: String? = null) =
            ShredResult(target.displayName, length, status, passesDone, algorithm.passCount, verifyStats, renamed, truncated, deleted, notes.toList(), error)

        try {
            val file = try {
                target.openReadWrite()
            } catch (e: Exception) {
                return result(ShredStatus.FAILED, error = "Cannot open for writing: ${describe(e)}")
            }
            try {
                length = file.length
                for (pass in algorithm.passes) {
                    if (length == 0L) break
                    checkControl()
                    val stream = PatternStreams.forPass(pass.pattern, keys, pass.index, FileKind.SHRED, index)
                    overwrite(file, stream, length) { done ->
                        onProgress(ShredProgress(index, count, target.displayName, ShredPhase.OVERWRITING, pass.index, algorithm.passCount, done, length))
                    }
                    try {
                        file.fsync()
                    } catch (e: IOException) {
                        notes += "fsync failed after pass ${pass.index}: ${describe(e)}"
                    }
                    passesDone++
                }
                if (verify != VerifyMode.NONE && length > 0) {
                    val last = algorithm.passes.last()
                    val stream = PatternStreams.forPass(last.pattern, keys, last.index, FileKind.SHRED, index)
                    val reportVerify = { done: Long ->
                        onProgress(ShredProgress(index, count, target.displayName, ShredPhase.VERIFYING, last.index, algorithm.passCount, done, length))
                    }
                    checkControl()
                    file.dropCache()
                    var stats = verifyBack(file, stream, length, reportVerify)
                    if (!stats.passed) {
                        // A mismatch means the medium does not hold what the final pass wrote. Do
                        // not delete on a doubt: rewrite the final pass once and read it back again.
                        val first = stats
                        checkControl()
                        overwrite(file, stream, length) { done ->
                            onProgress(ShredProgress(index, count, target.displayName, ShredPhase.OVERWRITING, last.index, algorithm.passCount, done, length))
                        }
                        try {
                            file.fsync()
                        } catch (e: IOException) {
                            notes += "fsync failed after rewriting the final pass: ${describe(e)}"
                        }
                        file.dropCache()
                        stats = verifyBack(file, stream, length, reportVerify)
                        notes += if (stats.passed) {
                            "Verification first found ${first.mismatchedBytes} mismatched bytes; the final pass was rewritten and then verified."
                        } else {
                            "Verification found ${stats.mismatchedBytes} mismatched bytes, also after rewriting the final pass."
                        }
                    }
                    verifyStats = stats
                }
                onProgress(ShredProgress(index, count, target.displayName, ShredPhase.SCRUBBING, algorithm.passCount, algorithm.passCount, length, length))
                try {
                    file.truncate(0)
                    truncated = true
                } catch (e: IOException) {
                    notes += "The provider refused to truncate the file: ${describe(e)}"
                }
            } finally {
                file.close()
            }

            var renamed = false
            if (target.renameKeepsAccess) {
                val first = try {
                    target.rename(randomName())
                } catch (e: Exception) {
                    false
                }
                renamed = first && try {
                    target.rename(randomName())
                } catch (e: Exception) {
                    false
                }
                if (!first) notes += "The provider does not allow renaming, so the original file name may stay in the directory until the slot is reused."
                else if (!renamed) notes += "Renamed once; the provider refused the second rename."
            }

            onProgress(ShredProgress(index, count, target.displayName, ShredPhase.DELETING, algorithm.passCount, algorithm.passCount, length, length))
            val deleted = try {
                target.delete()
            } catch (e: Exception) {
                notes += "Delete failed: ${describe(e)}"
                false
            }
            if (!deleted) return result(ShredStatus.FAILED, renamed = renamed, error = "The file was overwritten but could not be deleted.")

            onProgress(ShredProgress(index, count, target.displayName, ShredPhase.DONE, algorithm.passCount, algorithm.passCount, length, length))
            val clean = notes.isEmpty() && (verifyStats?.passed ?: true)
            return result(if (clean) ShredStatus.SHREDDED else ShredStatus.SHREDDED_WITH_NOTES, renamed = renamed, deleted = true)
        } catch (c: Cancelled) {
            return result(ShredStatus.CANCELLED)
        } catch (e: Exception) {
            return result(ShredStatus.FAILED, error = describe(e))
        }
    }

    private fun overwrite(file: BlockFile, stream: PatternStream, length: Long, progress: (Long) -> Unit) {
        var off = 0L
        while (off < length) {
            checkControl()
            val n = minOf(buffer.capacity().toLong(), length - off).toInt()
            buffer.clear()
            buffer.limit(n)
            stream.fill(buffer, off)
            buffer.flip()
            while (buffer.hasRemaining()) {
                val w = file.pwrite(off, buffer)
                if (w <= 0) throw IOException("short write")
                off += w
            }
            progress(off)
        }
    }

    private fun verifyBack(file: BlockFile, stream: PatternStream, length: Long, progress: (Long) -> Unit): VerifyStats {
        val t0 = System.currentTimeMillis()
        val expectedBuf = ByteBuffer.wrap(expected)
        val actualBuf = ByteBuffer.wrap(actual)
        var off = 0L
        var compared = 0L
        var bad = 0L
        var k = 0
        while (off < length) {
            checkControl()
            val n = minOf(expected.size.toLong(), length - off).toInt()
            val last = off + n >= length
            val check = verify == VerifyMode.FULL || k % SAMPLE_EVERY == 0 || last
            if (check) {
                actualBuf.clear()
                actualBuf.limit(n)
                val read = file.preadFully(off, actualBuf)
                expectedBuf.clear()
                expectedBuf.limit(n)
                stream.fill(expectedBuf, off)
                if (read < n) bad += (n - read)
                bad += ByteCompare.countMismatch(expected, actual, minOf(read, n))
                compared += n
            }
            off += n
            k++
            progress(off)
        }
        return VerifyStats(verify, compared, bad, if (bad > 0) 1 else 0, System.currentTimeMillis() - t0)
    }

    private fun checkControl() {
        if (control.isCancelled()) throw Cancelled()
        if (control.isPaused()) {
            control.awaitIfPaused()
            if (control.isCancelled()) throw Cancelled()
        }
    }

    private fun randomName(): String {
        val sb = StringBuilder(NAME_LENGTH)
        repeat(NAME_LENGTH) { sb.append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    private fun describe(e: Throwable): String = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")

    private companion object {
        const val SAMPLE_EVERY = 50
        const val NAME_LENGTH = 32
        const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"
    }
}
