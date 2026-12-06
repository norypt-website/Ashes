package com.norypt.ashes.engine

import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.job.FillStop
import com.norypt.ashes.engine.job.OutcomeStatus
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.job.WipeJob
import com.norypt.ashes.engine.job.WipeOutcome
import com.norypt.ashes.engine.safety.FillHeader
import com.norypt.ashes.engine.safety.Workspace
import com.norypt.ashes.engine.safety.WorkspaceRecovery
import com.norypt.ashes.engine.testing.EngineFixtures
import com.norypt.ashes.engine.testing.EngineFixtures.KIB
import com.norypt.ashes.engine.testing.InMemoryFileSystem
import com.norypt.ashes.engine.testing.SimulatedProcessDeath
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FreeSpaceWiperTest {

    private val marker: Byte = 0xEE.toByte()

    private fun run(
        fs: InMemoryFileSystem,
        job: WipeJob,
        control: SimpleWipeControl = SimpleWipeControl(),
        progress: MutableList<Progress> = ArrayList(),
    ): WipeOutcome = FreeSpaceWiper(fs, job, control, { progress += it }).run()

    private fun assertSameFiles(expected: Map<String, ByteArray>, actual: Map<String, ByteArray>, ignoreWorkspace: Boolean = false) {
        val a = if (ignoreWorkspace) actual.filterKeys { !it.contains(Workspace.DIR_PREFIX) } else actual
        assertEquals(expected.keys, a.keys, "file set changed")
        for ((k, v) in expected) assertContentEquals(v, a[k], "content of $k changed")
    }

    private fun noWorkspaceLeft(fs: InMemoryFileSystem) =
        fs.list(EngineFixtures.appDir).none { it.fileName.toString().startsWith(Workspace.DIR_PREFIX) }

    @Test
    fun singlePassClaimsAllFreeSpaceAndLeavesUserFilesUntouched() {
        val fs = EngineFixtures.fs()
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes
        val freeIds = fs.freeBlockIds()
        fs.stainFreeBlocks(marker)
        assertTrue(fs.countBlocksContaining(marker) > 100, "test setup: stain must be present")

        val job = EngineFixtures.job()
        val outcome = run(fs, job)

        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertEquals(FillStop.NO_SPACE, outcome.fillStop)
        assertTrue(outcome.verify!!.passed, "verify: ${outcome.verify}")
        assertTrue(outcome.warnings.isEmpty(), outcome.warnings.toString())
        // The two promises, in order: nothing else changed, and the space came back.
        assertSameFiles(before, fs.snapshot())
        assertEquals(freeBefore, fs.freeBytes)
        assertTrue(noWorkspaceLeft(fs))
        // And the point of the exercise: no trace of the "deleted" data remains in any block that
        // was free when we started. (User files may legitimately contain the marker byte.)
        // A rewritten block may still hold a few coincidental marker bytes (job id, timestamps in a header);
        // a block that was never touched is still solid marker.
        assertEquals(0, freeIds.count { b -> fs.blockBytes(b).count { it == marker } > fs.blockSize / 2 }, "stained free blocks still carry the marker")
        // Every free block was claimed by fill or crumbs (only the journal's blocks are neither).
        assertTrue(
            outcome.bytesFilled + outcome.crumbBytes >= freeBefore - job.options.journalCapacity - fs.blockSize,
            "filled ${outcome.bytesFilled} + crumbs ${outcome.crumbBytes} of $freeBefore",
        )
        assertEquals(1, outcome.passes.size)
        assertTrue(outcome.nameScrubFiles > 0)
    }

    @Test
    fun nameScrubRunsEvenWhenAFullDeviceCannotCreateEntries() {
        // F2FS on a Pixel 9: once the fill has taken the last block, mkdir and create fail too.
        // The scrub must make room, run, and give the room back to the pattern afterwards.
        val fs = EngineFixtures.fs(entriesNeedSpace = true)
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes
        val freeIds = fs.freeBlockIds()
        fs.stainFreeBlocks(marker)

        val job = EngineFixtures.job()
        val outcome = run(fs, job)

        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertTrue(outcome.warnings.isEmpty(), outcome.warnings.toString())
        assertTrue(outcome.nameScrubFiles > 0, "name scrub created nothing")
        assertTrue(outcome.verify!!.passed, "verify: ${outcome.verify}")
        assertSameFiles(before, fs.snapshot())
        assertEquals(freeBefore, fs.freeBytes)
        assertTrue(noWorkspaceLeft(fs))
        assertEquals(0, freeIds.count { b -> fs.blockBytes(b).count { it == marker } > fs.blockSize / 2 }, "stained free blocks still carry the marker")
        assertTrue(
            outcome.bytesFilled + outcome.crumbBytes >= freeBefore - job.options.journalCapacity - fs.blockSize,
            "filled ${outcome.bytesFilled} + crumbs ${outcome.crumbBytes} of $freeBefore",
        )
    }

    @Test
    fun laterPassesRewriteEveryFormerlyFreeBlockInPlace() {
        val fs = EngineFixtures.fs()
        val freeIds = fs.freeBlockIds()
        fs.stainFreeBlocks(marker)

        val outcome = run(fs, EngineFixtures.job(algorithm = EngineFixtures.twoPassZeroThenAA))

        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertEquals(2, outcome.passes.size)
        assertTrue(outcome.passes[1].bytesWritten >= outcome.bytesFilled, "pass 2 must rewrite everything pass 1 wrote")
        assertTrue(outcome.verify!!.passed)
        val aa = 0xAA.toByte()
        var fullyAA = 0
        for (b in freeIds) {
            val bytes = fs.blockBytes(b)
            val isPattern = bytes.all { it == aa }
            val isHeaderBlock = bytes.copyOf(8).contentEquals(FillHeader.MAGIC)
            val isJournal = bytes.copyOf(8).contentEquals("ASHESJNL".toByteArray()) || bytes.all { it == 0.toByte() }
            assertTrue(isPattern || isHeaderBlock || isJournal, "block $b holds neither the final pattern nor a header")
            if (isPattern) fullyAA++
        }
        val journalBlocks = (EngineFixtures.options().journalCapacity / fs.blockSize).toInt()
        assertTrue(fullyAA >= freeIds.size - outcome.fillFiles - outcome.crumbFiles - journalBlocks)
    }

    @Test
    fun spaceFreedWhileTheDeviceIsFullIsClaimedToo() {
        // Android trims other apps' caches when storage runs out. Those blocks held data until a
        // moment ago, so the wipe must not stop at the first ENOSPC and leave them behind.
        val fs = EngineFixtures.fs()
        val cache = EngineFixtures.appDir.resolve("cache").resolve("thumb-of-a-deleted-photo.jpg")
        fs.putFile(cache, ByteArray(96 * 1024.toInt()) { marker })
        val cacheBlocks = fs.blocksOf(cache)
        var trimmed = false
        fs.opHook = { op, _ ->
            // The device has just run out of space: "the system" reacts by deleting a cache file.
            if (!trimmed && op == "fsync" && fs.freeBlocks == 0) {
                trimmed = true
                fs.opHook = null
                fs.delete(cache)
            }
        }
        val freeIds = fs.freeBlockIds()
        fs.stainFreeBlocks(marker)

        // Crumbs off, so only the settle phase can pick up the freed blocks.
        val outcome = run(fs, EngineFixtures.job(options = EngineFixtures.options(crumbs = false)))

        assertTrue(trimmed)
        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertTrue(outcome.settleBytes >= 64 * KIB, "settle claimed ${outcome.settleBytes} bytes")
        val stillMarked = (freeIds + cacheBlocks).count { b -> fs.blockBytes(b).count { it == marker } > fs.blockSize / 2 }
        assertEquals(0, stillMarked, "blocks freed during the fill still carry the old data")
        assertTrue(noWorkspaceLeft(fs))
    }

    @Test
    fun reservedSpaceIsReportedAsUnreachable() {
        val info = com.norypt.ashes.engine.fs.SpaceInfo(availableBytes = 1000, blockSize = 4096, freeBytes = 129_000)
        assertEquals(128_000, info.reservedBytes)
        assertEquals(0, com.norypt.ashes.engine.fs.SpaceInfo(availableBytes = 5, blockSize = 4096).reservedBytes)
    }

    @Test
    fun verificationDetectsTampering() {
        val fs = EngineFixtures.fs()
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes
        var tampered = false
        val control = object : SimpleWipeControl() {
            override fun checkpoint(point: Checkpoint) {
                if (point == Checkpoint.AFTER_PASSES && !tampered) {
                    tampered = true
                    val ws = fs.list(EngineFixtures.appDir).first { it.fileName.toString().startsWith(Workspace.DIR_PREFIX) }
                    val f = fs.list(ws).first { Workspace.FILL_NAME.matches(it.fileName.toString()) }
                    fs.open(f).use { it.pwrite(4096, ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))) }
                }
            }
        }

        val outcome = run(fs, EngineFixtures.job(), control)

        assertTrue(tampered)
        assertEquals(OutcomeStatus.COMPLETED_WITH_WARNINGS, outcome.status, outcome.toString())
        assertEquals(8, outcome.verify!!.mismatchedBytes)
        assertEquals(1, outcome.verify!!.filesWithMismatch)
        assertTrue(outcome.warnings.first().contains("Verification"), outcome.warnings.toString())
        assertSameFiles(before, fs.snapshot())
        assertEquals(freeBefore, fs.freeBytes)
    }

    @Test
    fun sampledVerificationStillCatchesTamperingInTheLastBuffer() {
        val fs = EngineFixtures.fs()
        var tampered = false
        val control = object : SimpleWipeControl() {
            override fun checkpoint(point: Checkpoint) {
                if (point == Checkpoint.AFTER_PASSES && !tampered) {
                    tampered = true
                    val ws = fs.list(EngineFixtures.appDir).first { it.fileName.toString().startsWith(Workspace.DIR_PREFIX) }
                    val f = fs.list(ws).first { it.fileName.toString() == Workspace.fillName(1) }
                    val len = fs.size(f)
                    fs.open(f).use { it.pwrite(len - 4, ByteBuffer.wrap(byteArrayOf(9, 9, 9, 9))) }
                }
            }
        }
        val outcome = run(fs, EngineFixtures.job(verify = VerifyMode.SAMPLED), control)
        assertEquals(4, outcome.verify!!.mismatchedBytes)
        assertTrue(outcome.verify!!.bytesCompared < outcome.bytesFilled, "sampled mode must read less than everything")
    }

    @Test
    fun cancelDuringOverwriteReleasesEverything() {
        val fs = EngineFixtures.fs()
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes
        val control = object : SimpleWipeControl() {
            override fun checkpoint(point: Checkpoint) {
                if (point == Checkpoint.DURING_OVERWRITE) cancel()
            }
        }

        val outcome = run(fs, EngineFixtures.job(algorithm = AlgorithmRegistry.byId("hmg-is5-enh")), control)

        assertEquals(OutcomeStatus.CANCELLED, outcome.status)
        assertEquals(1, outcome.passes.size, "only the fill pass completed")
        assertSameFiles(before, fs.snapshot())
        assertEquals(freeBefore, fs.freeBytes)
        assertTrue(noWorkspaceLeft(fs))
    }

    @Test
    fun pauseBlocksUntilResumed() {
        val fs = EngineFixtures.fs()
        val progress = ArrayList<Progress>()
        var pausedOnce = false
        val control = object : SimpleWipeControl() {
            override fun checkpoint(point: Checkpoint) {
                if (point == Checkpoint.DURING_FILL && !pausedOnce) {
                    pausedOnce = true
                    pause()
                    Thread {
                        Thread.sleep(300)
                        resume()
                    }.start()
                }
            }
        }
        val t0 = System.currentTimeMillis()
        val outcome = run(fs, EngineFixtures.job(), control, progress)
        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertTrue(System.currentTimeMillis() - t0 >= 250, "engine should have waited for resume")
        assertTrue(progress.any { it.paused }, "a paused progress snapshot must be emitted")
        assertTrue(progress.last().phase == com.norypt.ashes.engine.job.Phase.DONE)
    }

    @Test
    fun developerCapProducesAnHonestPartialWipe() {
        val fs = EngineFixtures.fs()
        val before = fs.snapshot()
        val freeBefore = fs.freeBytes

        val outcome = run(fs, EngineFixtures.job(options = EngineFixtures.options(maxFillBytes = 300 * KIB)))

        assertEquals(FillStop.CAP_REACHED, outcome.fillStop)
        assertEquals(300 * KIB, outcome.bytesFilled)
        assertEquals(2, outcome.fillFiles)
        assertEquals(0, outcome.crumbFiles)
        assertEquals(0, outcome.nameScrubFiles)
        assertEquals(OutcomeStatus.COMPLETED_WITH_WARNINGS, outcome.status)
        assertTrue(outcome.warnings.any { it.contains("partial", ignoreCase = true) })
        assertFalse(outcome.freeSpaceFullyClaimed)
        assertSameFiles(before, fs.snapshot())
        assertEquals(freeBefore, fs.freeBytes)
    }

    @Test
    fun nameScrubStopsQuietlyAtTheDirectoryEntryLimit() {
        val fs = EngineFixtures.fs(maxEntriesPerDir = 100)
        val outcome = run(fs, EngineFixtures.job(options = EngineFixtures.options(nameScrubFiles = 300)))
        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        assertEquals(100, outcome.nameScrubFiles)
        assertTrue(noWorkspaceLeft(fs))
    }

    @Test
    fun laterPassesTopUpSpaceFreedMeanwhile() {
        val fs = EngineFixtures.fs()
        val freeBefore = fs.freeBytes
        val img = EngineFixtures.userDir.resolve("DCIM").resolve("IMG_0001.jpg")
        val imgSize = fs.size(img)
        var freed = false
        val control = object : SimpleWipeControl() {
            override fun checkpoint(point: Checkpoint) {
                if (point == Checkpoint.PASS_START && !freed) {
                    freed = true
                    fs.delete(img) // the user deletes a photo while pass 2 is starting
                }
            }
        }

        val outcome = run(fs, EngineFixtures.job(algorithm = EngineFixtures.twoPassZeroThenAA), control)

        assertEquals(OutcomeStatus.COMPLETED, outcome.status, outcome.toString())
        val pass2 = outcome.passes[1]
        assertTrue(pass2.topUpFiles >= 1, "pass 2 should have created top-up files: $pass2")
        assertTrue(pass2.topUpBytes >= imgSize - 2 * fs.blockSize, "top-up should claim the freed photo's blocks: $pass2")
        assertEquals(freeBefore + fs.blockSize * ((imgSize + fs.blockSize - 1) / fs.blockSize), fs.freeBytes)
    }

    @Test
    fun processDeathAtAnyPointIsFullyRecoverable() {
        val points = listOf(
            Checkpoint.AFTER_PREPARE to 1,
            Checkpoint.DURING_FILL to 3,
            Checkpoint.AFTER_FILL to 1,
            Checkpoint.DURING_CRUMBS to 1,
            Checkpoint.DURING_NAME_SCRUB to 2,
            Checkpoint.AFTER_NAME_SCRUB to 1,
            Checkpoint.PASS_START to 1,
            Checkpoint.DURING_OVERWRITE to 3,
            Checkpoint.AFTER_PASSES to 1,
            Checkpoint.DURING_VERIFY to 3,
            Checkpoint.RELEASE_START to 1,
            Checkpoint.DURING_RELEASE to 3,
        )
        for ((point, dieOnHit) in points) {
            val fs = EngineFixtures.fs()
            val before = fs.snapshot()
            val freeBefore = fs.freeBytes
            var hits = 0
            val control = object : SimpleWipeControl() {
                override fun checkpoint(p: Checkpoint) {
                    if (p == point && ++hits == dieOnHit) {
                        fs.freeze()
                        throw SimulatedProcessDeath()
                    }
                }
            }
            val died = try {
                FreeSpaceWiper(fs, EngineFixtures.job(algorithm = AlgorithmRegistry.byId("hmg-is5-enh")), control).run()
                false
            } catch (e: SimulatedProcessDeath) {
                true
            }
            assertTrue(died, "$point: the fault did not fire (hits=$hits)")
            // At the moment of death the user's files are exactly as they were.
            assertSameFiles(before, fs.snapshot(), ignoreWorkspace = true)

            fs.unfreeze()
            val r = WorkspaceRecovery.sweep(fs, EngineFixtures.appDir)
            assertEquals(1, r.workspacesFound, "$point: stale workspace should be found")
            assertTrue(r.problems.isEmpty(), "$point: ${r.problems}")
            val reachedRelease = point == Checkpoint.RELEASE_START || point == Checkpoint.DURING_RELEASE
            assertEquals(if (reachedRelease) 0 else 1, r.interrupted.size, "$point: interrupted jobs")
            if (!reachedRelease) assertEquals("hmg-is5-enh", r.interrupted.single().algorithmId, "$point")
            assertEquals(freeBefore, fs.freeBytes, "$point: free space must be fully restored")
            assertSameFiles(before, fs.snapshot())
            assertTrue(noWorkspaceLeft(fs), "$point")
            // A second sweep is a no-op.
            assertEquals(0, WorkspaceRecovery.sweep(fs, EngineFixtures.appDir).workspacesFound)
        }
    }

    @Test
    fun aSecondJobCannotReuseALiveWorkspaceDirectory() {
        val fs = EngineFixtures.fs()
        val job = EngineFixtures.job()
        fs.mkdirs(Workspace.dir(EngineFixtures.appDir, job.id))
        val outcome = run(fs, job)
        assertEquals(OutcomeStatus.FAILED, outcome.status)
        assertTrue(outcome.error!!.contains("already exists"), outcome.error)
    }
}
