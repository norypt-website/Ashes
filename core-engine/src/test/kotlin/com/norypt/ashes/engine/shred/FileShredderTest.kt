package com.norypt.ashes.engine.shred

import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.SimpleWipeControl
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.pattern.JobKeys
import com.norypt.ashes.engine.testing.EngineFixtures
import com.norypt.ashes.engine.testing.InMemoryFileSystem
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileShredderTest {

    /** A document over the in-memory filesystem, with switches to model a stingy provider. */
    private class MemTarget(
        private val fs: InMemoryFileSystem,
        var path: Path,
        private val canRename: Boolean = true,
        private val canDelete: Boolean = true,
    ) : ShredTarget {
        override val displayName: String = path.fileName.toString()
        override val sizeBytes: Long get() = runCatching { fs.size(path) }.getOrDefault(0L)
        override fun openReadWrite(): BlockFile = fs.open(path)
        override fun rename(newName: String): Boolean {
            if (!canRename) return false
            val to = path.parent.resolve(newName)
            fs.rename(path, to)
            path = to
            return true
        }
        override fun delete(): Boolean {
            if (!canDelete) return false
            fs.delete(path)
            return true
        }
    }

    private fun shredder(
        algorithmId: String = "nist-clear",
        verify: VerifyMode = VerifyMode.FULL,
        control: SimpleWipeControl = SimpleWipeControl(),
        progress: MutableList<ShredProgress> = ArrayList(),
    ) = FileShredder(
        algorithm = if (algorithmId == "test-00-aa") EngineFixtures.twoPassZeroThenAA else AlgorithmRegistry.byId(algorithmId),
        verify = verify,
        keys = JobKeys.generate(UUID.randomUUID()),
        control = control,
        bufferBytes = 64 * 1024,
        onProgress = { progress += it },
    )

    @Test
    fun twoPassShredLeavesTheFinalPatternInTheFreedBlocksAndDeletesTheFile() {
        val fs = EngineFixtures.fs()
        val img = EngineFixtures.userDir.resolve("DCIM").resolve("IMG_0001.jpg")
        val blocks = fs.blocksOf(img)
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes

        val r = shredder("test-00-aa").shred(MemTarget(fs, img), 0, 1)

        assertEquals(ShredStatus.SHREDDED, r.status, r.toString())
        assertEquals(2, r.passesDone)
        assertTrue(r.renamed && r.truncated && r.deleted)
        assertTrue(r.verify!!.passed)
        assertFalse(fs.exists(img))
        assertEquals(freeBefore + blocks.size.toLong() * fs.blockSize, fs.freeBytes)
        val aa = 0xAA.toByte()
        for (b in blocks) assertTrue(fs.blockBytes(b).all { it == aa }, "block $b still holds old content")
        // Everything else is exactly as it was.
        val after = fs.snapshot()
        assertEquals(before.keys - "/vol/user/DCIM/IMG_0001.jpg", after.keys)
        for ((k, v) in after) assertContentEquals(before[k], v, k)
    }

    @Test
    fun randomPassIsVerifiedAndReported() {
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        val size = fs.size(notes)
        val progress = ArrayList<ShredProgress>()
        val r = shredder("nist-clear", progress = progress).shred(MemTarget(fs, notes), 0, 1)
        assertEquals(ShredStatus.SHREDDED, r.status, r.toString())
        assertEquals(size, r.bytes)
        assertEquals(size, r.verify!!.bytesCompared)
        assertTrue(progress.any { it.phase == ShredPhase.OVERWRITING } && progress.any { it.phase == ShredPhase.VERIFYING })
        assertEquals(ShredPhase.DONE, progress.last().phase)
    }

    @Test
    fun providerThatCannotRenameStillShredsWithANote() {
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        val r = shredder().shred(MemTarget(fs, notes, canRename = false), 0, 1)
        assertEquals(ShredStatus.SHREDDED_WITH_NOTES, r.status)
        assertFalse(r.renamed)
        assertTrue(r.deleted)
        assertTrue(r.notes.any { it.contains("renaming") })
        assertFalse(fs.exists(notes))
    }

    @Test
    fun providerThatCannotDeleteIsAFailureWithTheFileStillThere() {
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        val target = MemTarget(fs, notes, canDelete = false)
        val r = shredder("test-00-aa").shred(target, 0, 1)
        assertEquals(ShredStatus.FAILED, r.status)
        assertEquals(2, r.passesDone)
        assertTrue(r.error!!.contains("could not be deleted"))
        assertTrue(fs.exists(target.path), "the (renamed, emptied) file remains")
        assertEquals(0L, fs.size(target.path), "it was truncated before the delete attempt")
    }

    @Test
    fun emptyFileIsJustDeleted() {
        val fs = EngineFixtures.fs()
        val empty = EngineFixtures.userDir.resolve("empty.bin")
        fs.putFile(empty, ByteArray(0))
        val r = shredder().shred(MemTarget(fs, empty), 0, 1)
        assertEquals(ShredStatus.SHREDDED, r.status, r.toString())
        assertEquals(0, r.passesDone)
        assertEquals(null, r.verify)
        assertFalse(fs.exists(empty))
    }

    @Test
    fun cancellationStopsAndSkipsTheRest() {
        val fs = EngineFixtures.fs()
        val a = EngineFixtures.userDir.resolve("DCIM").resolve("IMG_0001.jpg")
        val b = EngineFixtures.userDir.resolve("notes.txt")
        val control = SimpleWipeControl()
        var ticks = 0
        val s = FileShredder(
            algorithm = AlgorithmRegistry.byId("gutmann-35"),
            verify = VerifyMode.NONE,
            keys = JobKeys.generate(UUID.randomUUID()),
            control = control,
            bufferBytes = 64 * 1024,
            onProgress = { if (++ticks == 3) control.cancel() },
        )
        val results = s.shredAll(listOf(MemTarget(fs, a), MemTarget(fs, b)))
        assertEquals(listOf(ShredStatus.CANCELLED, ShredStatus.SKIPPED), results.map { it.status })
        assertTrue(fs.exists(a), "a cancelled file is left in place")
        assertTrue(fs.exists(b))
        assertTrue(results[0].passesDone < 35)
    }

    @Test
    fun aTargetThatWouldLoseAccessIsNeverRenamedButIsDeleted() {
        // Android 17's document providers withdraw access to a renamed document. The shredder
        // must go straight from the overwrite to the delete, and call that a clean shred.
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        var renameCalls = 0
        val inner = MemTarget(fs, notes)
        val target = object : ShredTarget by inner {
            override val renameKeepsAccess: Boolean = false
            override fun rename(newName: String): Boolean {
                renameCalls++
                return inner.rename(newName)
            }
        }
        val r = shredder().shred(target, 0, 1)
        assertEquals(ShredStatus.SHREDDED, r.status, r.toString())
        assertEquals(0, renameCalls)
        assertFalse(r.renamed)
        assertTrue(r.deleted)
        assertTrue(r.notes.isEmpty(), r.notes.toString())
        assertFalse(fs.exists(notes))
    }

    /** A medium whose next [badReads] reads come back with one flipped byte. */
    private class FlakyReads(private val inner: BlockFile, var badReads: Int) : BlockFile by inner {
        override fun pread(offset: Long, buf: java.nio.ByteBuffer): Int {
            val start = buf.position()
            val n = inner.pread(offset, buf)
            if (n > 0 && badReads > 0) {
                badReads--
                buf.put(start, (buf.get(start).toInt() xor 0x5A).toByte())
            }
            return n
        }
    }

    @Test
    fun aVerifyMismatchRewritesTheFinalPassOnceAndVerifiesAgain() {
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        val target = object : ShredTarget by MemTarget(fs, notes) {
            override fun openReadWrite(): BlockFile = FlakyReads(fs.open(notes), badReads = 1)
        }
        val r = shredder().shred(target, 0, 1)
        assertEquals(ShredStatus.SHREDDED_WITH_NOTES, r.status, r.toString())
        assertTrue(r.verify!!.passed, "the second read-back passed")
        assertTrue(r.notes.any { it.contains("rewritten and then verified") }, r.notes.toString())
        assertTrue(r.deleted)
    }

    @Test
    fun aPersistentMismatchIsReportedAfterTheRetry() {
        val fs = EngineFixtures.fs()
        val notes = EngineFixtures.userDir.resolve("notes.txt")
        val target = object : ShredTarget by MemTarget(fs, notes) {
            override fun openReadWrite(): BlockFile = FlakyReads(fs.open(notes), badReads = Int.MAX_VALUE)
        }
        val r = shredder().shred(target, 0, 1)
        assertEquals(ShredStatus.SHREDDED_WITH_NOTES, r.status, r.toString())
        assertFalse(r.verify!!.passed)
        assertTrue(r.notes.any { it.contains("also after rewriting") }, r.notes.toString())
    }

    @Test
    fun unopenableTargetFailsCleanly() {
        val fs = EngineFixtures.fs()
        val missing = MemTarget(fs, EngineFixtures.userDir.resolve("nope.txt"))
        val r = shredder().shred(missing, 0, 1)
        assertEquals(ShredStatus.FAILED, r.status)
        assertTrue(r.error!!.startsWith("Cannot open"))
    }
}
