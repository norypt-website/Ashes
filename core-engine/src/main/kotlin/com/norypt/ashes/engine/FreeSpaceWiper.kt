package com.norypt.ashes.engine

import com.norypt.ashes.algorithms.WipePass
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.fs.NoSpaceException
import com.norypt.ashes.engine.fs.preadFully
import com.norypt.ashes.engine.job.FillStop
import com.norypt.ashes.engine.job.OutcomeStatus
import com.norypt.ashes.engine.job.PassStats
import com.norypt.ashes.engine.job.Phase
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.job.VerifyStats
import com.norypt.ashes.engine.job.WipeJob
import com.norypt.ashes.engine.job.WipeOutcome
import com.norypt.ashes.engine.journal.Journal
import com.norypt.ashes.engine.journal.JournalHeader
import com.norypt.ashes.engine.journal.JournalRecord
import com.norypt.ashes.engine.journal.RecordType
import com.norypt.ashes.engine.pattern.ByteCompare
import com.norypt.ashes.engine.pattern.FileKind
import com.norypt.ashes.engine.pattern.JobKeys
import com.norypt.ashes.engine.pattern.PatternStream
import com.norypt.ashes.engine.pattern.PatternStreams
import com.norypt.ashes.engine.safety.FillHeader
import com.norypt.ashes.engine.safety.Workspace
import com.norypt.ashes.engine.safety.WorkspaceGuard
import com.norypt.ashes.engine.safety.WorkspaceSweeper
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.security.SecureRandom

/**
 * The free-space wipe, start to finish, for one volume.
 *
 * Mechanism: fill a directory we own with pattern files until the device reports no space,
 * then rewrite those same files in place for every further pass, verify, and delete them.
 * Nothing outside the workspace is ever opened, listed or deleted; see [WorkspaceGuard].
 *
 * Blocking; run it on a background thread. Cancellation and pause come through [control].
 * On cancel or any exception the workspace is released so free space returns. If the process
 * dies instead, [com.norypt.ashes.engine.safety.WorkspaceRecovery] cleans up on the next launch.
 */
class FreeSpaceWiper(
    private val fs: FileSystemPort,
    private val job: WipeJob,
    private val control: WipeControl = SimpleWipeControl(),
    private val onProgress: (Progress) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    random: SecureRandom = SecureRandom(),
) {
    private class Owned(val path: Path, val index: Int, val kind: FileKind, var length: Long, val createdInPass: Int)

    private class WriteResult(val length: Long, val noSpace: Boolean)

    private class Cancelled : RuntimeException("cancelled")

    private val opts = job.options
    private val algorithm = job.algorithm
    private val workspace: Path = Workspace.dir(job.baseDir, job.id)
    private val namesDir: Path = workspace.resolve(Workspace.NAMES_DIR)
    private val keys = JobKeys.generate(job.id, random)
    private val nameRandom = java.util.Random(random.nextLong())
    private val buffer: ByteBuffer = ByteBuffer.allocateDirect(opts.bufferBytes)
    private var verifyExpected: ByteArray? = null
    private var verifyActual: ByteArray? = null

    private var guard: WorkspaceGuard? = null
    private var journal: Journal? = null
    private val owned = ArrayList<Owned>()
    private val warnings = ArrayList<String>()
    private val passStats = ArrayList<PassStats>()
    private var nextFillIndex = 1
    private var nextCrumbIndex = 1
    private var fillStop = FillStop.NOT_RUN
    private var fillBytes = 0L
    private var crumbBytes = 0L
    private var crumbCount = 0
    private var nameScrubCount = 0
    private var settleBytes = 0L
    private var reservedBytes = 0L
    private var totalBytesWritten = 0L

    private val startedAt = clock()
    private var phase = Phase.PREPARING
    private var currentPass = 1
    private var passBytesDone = 0L
    private var passBytesTotal = 0L
    private var detail = ""
    private var lastEmitAt = 0L
    private var rateWindowStart = startedAt
    private var rateWindowBytes = 0L
    private var bytesPerSecond = 0.0

    fun run(): WipeOutcome {
        var status = OutcomeStatus.COMPLETED
        var error: String? = null
        var verify: VerifyStats? = null
        try {
            prepare()
            control.checkpoint(Checkpoint.AFTER_PREPARE)
            val first = algorithm.passes.first()
            val t0 = clock()
            fillStop = fill(first, Phase.FILLING)
            control.checkpoint(Checkpoint.AFTER_FILL)
            when (fillStop) {
                FillStop.NO_SPACE -> {
                    if (opts.crumbs) crumbs(first)
                    settle(first)
                    reservedBytes = runCatching { fs.space(workspace).reservedBytes }.getOrDefault(0L)
                    if (opts.nameScrub) nameScrubWithRoom(first)
                }
                FillStop.CAP_REACHED -> warnings += "Fill stopped at the developer cap: crumbs, name scrub and top-up were skipped. This was a partial wipe."
                FillStop.NOT_RUN -> Unit
            }
            if (fillBytes == 0L) warnings += "No free space was available to overwrite."
            passStats += PassStats(
                index = first.index,
                patternLabel = PatternStreams.label(first.pattern),
                bytesWritten = fillBytes + crumbBytes,
                durationMillis = clock() - t0,
                filesTouched = owned.size,
                topUpFiles = 0,
                topUpBytes = 0,
            )
            log(RecordType.PASS_DONE, a = first.index, value = fillBytes + crumbBytes)
            control.checkpoint(Checkpoint.AFTER_NAME_SCRUB)

            for (pass in algorithm.passes.drop(1)) overwritePass(pass)
            control.checkpoint(Checkpoint.AFTER_PASSES)

            if (job.verify != VerifyMode.NONE) {
                verify = verifyFinal()
                control.checkpoint(Checkpoint.AFTER_VERIFY)
            }
        } catch (c: Cancelled) {
            status = OutcomeStatus.CANCELLED
        } catch (e: Exception) {
            status = OutcomeStatus.FAILED
            error = describe(e)
        }

        val fillFiles = owned.count { it.kind == FileKind.FILL }
        try {
            release(status)
        } catch (e: Exception) {
            if (status != OutcomeStatus.FAILED) {
                status = OutcomeStatus.FAILED
                error = "release: " + describe(e)
            } else {
                warnings += "release: " + describe(e)
            }
        } finally {
            keys.destroy()
        }

        if (status == OutcomeStatus.COMPLETED && (warnings.isNotEmpty() || verify?.passed == false)) {
            status = OutcomeStatus.COMPLETED_WITH_WARNINGS
        }
        if (verify != null && !verify.passed) {
            warnings.add(0, "Verification found ${verify.mismatchedBytes} mismatched bytes in ${verify.filesWithMismatch} file(s).")
        }

        return WipeOutcome(
            jobId = job.id,
            volumeLabel = job.volumeLabel,
            algorithmId = algorithm.id,
            algorithmName = algorithm.name,
            passCount = algorithm.passCount,
            status = status,
            fillStop = fillStop,
            bytesFilled = fillBytes,
            fillFiles = fillFiles,
            crumbFiles = crumbCount,
            crumbBytes = crumbBytes,
            nameScrubFiles = nameScrubCount,
            settleBytes = settleBytes,
            reservedBytesUnreachable = reservedBytes,
            totalBytesWritten = totalBytesWritten,
            passes = passStats.toList(),
            verify = verify,
            startedAtMillis = startedAt,
            endedAtMillis = clock(),
            warnings = warnings.toList(),
            error = error,
        )
    }

    // ── Phases ───────────────────────────────────────────────────────────────────────────────

    private fun prepare() {
        setPhase(Phase.PREPARING, 1, total = 0)
        if (fs.exists(workspace)) throw IOException("workspace already exists: ${workspace.fileName}")
        fs.mkdir(workspace)
        val g = WorkspaceGuard(fs, workspace, job.id)
        guard = g
        fs.create(workspace.resolve(Workspace.NOMEDIA)).close()
        journal = try {
            Journal.create(fs, workspace.resolve(Workspace.JOURNAL), opts.journalCapacity).also {
                it.writeHeader(JournalHeader(job.id, algorithm.id, algorithm.passCount, job.verify.ordinal, startedAt))
            }
        } catch (e: NoSpaceException) {
            warnings += "Not enough space for the progress journal; continuing without it."
            runCatching { g.deleteOwned(workspace.resolve(Workspace.JOURNAL)) }
            null
        }
        fs.fsyncDir(workspace)
        log(RecordType.PHASE, a = Phase.PREPARING.ordinal, b = 1)
    }

    /**
     * Creates pattern files until the device is full (or the developer cap is reached).
     * With [phaseForProgress] other than FILLING it is a top-up inside another phase, and only
     * the progress detail changes.
     */
    private fun fill(pass: WipePass, phaseForProgress: Phase, topUpDetail: String = "topping up newly freed space"): FillStop {
        val available = fs.space(workspace).availableBytes
        val cap = opts.maxFillBytes
        if (phaseForProgress == Phase.FILLING) {
            setPhase(Phase.FILLING, pass.index, total = if (cap != null) minOf(available, cap) else available)
        } else {
            detail = topUpDetail
        }
        val chunk = opts.chunkBytes ?: autoChunk(available)
        while (true) {
            checkControl()
            control.checkpoint(Checkpoint.DURING_FILL)
            val target = if (cap != null) minOf(chunk, cap - fillBytes) else chunk
            if (target < FillHeader.SIZE) return FillStop.CAP_REACHED

            val index = nextFillIndex
            val path = workspace.resolve(Workspace.fillName(index))
            val file = try {
                fs.create(path)
            } catch (e: NoSpaceException) {
                return FillStop.NO_SPACE
            }
            nextFillIndex++
            val entry = Owned(path, index, FileKind.FILL, 0, pass.index)
            owned += entry
            val header = FillHeader(job.id, index, FileKind.FILL, pass.index, clock())
            val stream = PatternStreams.forPass(pass.pattern, keys, pass.index, FileKind.FILL, index)
            val r = writeAndClose(file, header, stream, target)
            entry.length = r.length
            if (r.length < FillHeader.SIZE) {
                // Not even the header fit: an empty stub. Remove it (the guard accepts stubs) and stop.
                requireGuard().deleteOwned(path)
                owned.remove(entry)
                return FillStop.NO_SPACE
            }
            fillBytes += r.length
            log(RecordType.FILE_CREATED, a = index, b = FileKind.FILL.code, value = r.length)
            if (r.noSpace) return FillStop.NO_SPACE
            if (cap != null && fillBytes >= cap) return FillStop.CAP_REACHED
        }
    }

    /** Small files, in descending sizes, to claim partial blocks the large files could not. */
    private fun crumbs(pass: WipePass) {
        setPhase(Phase.CRUMBS, pass.index, total = 0)
        tiers@ for (tier in opts.crumbTiers) {
            var made = 0
            while (made < opts.crumbsPerTier) {
                checkControl()
                control.checkpoint(Checkpoint.DURING_CRUMBS)
                detail = "crumbs of ${human(tier)}: $crumbCount files so far"
                val index = nextCrumbIndex
                val path = workspace.resolve(Workspace.crumbName(index))
                val file = try {
                    fs.create(path)
                } catch (e: NoSpaceException) {
                    break@tiers // no more directory entries or inodes: nothing smaller will fit either
                }
                nextCrumbIndex++
                val entry = Owned(path, index, FileKind.CRUMB, 0, pass.index)
                owned += entry
                val header = FillHeader(job.id, index, FileKind.CRUMB, pass.index, clock())
                val stream = PatternStreams.forPass(pass.pattern, keys, pass.index, FileKind.CRUMB, index)
                val r = writeAndClose(file, header, stream, tier)
                entry.length = r.length
                if (r.length < FillHeader.SIZE) {
                    requireGuard().deleteOwned(path)
                    owned.remove(entry)
                    break@tiers // the header itself did not fit: the device is full to the byte
                }
                crumbBytes += r.length
                crumbCount++
                made++
                log(RecordType.FILE_CREATED, a = index, b = FileKind.CRUMB.code, value = r.length)
                if (r.noSpace) continue@tiers // partial crumb: try the next, smaller tier
            }
        }
        emit(force = true)
    }

    /**
     * While the device sat full, Android may have freed space behind our back: under storage
     * pressure it trims other apps' caches, and other apps delete files. Those freshly freed
     * blocks held data a moment ago (cached thumbnails of a deleted photo, say), so they are
     * claimed with the same pattern. Bounded: a few rounds, each only while at least one whole
     * block is available again.
     */
    private fun settle(pass: WipePass) {
        repeat(opts.settleRounds) {
            checkControl()
            val space = fs.space(workspace)
            if (space.availableBytes < maxOf(space.blockSize, FillHeader.SIZE.toLong())) return
            val before = fillBytes + crumbBytes
            fill(pass, Phase.CRUMBS, topUpDetail = "claiming space freed while the device was full")
            if (opts.crumbs) crumbs(pass)
            val gained = fillBytes + crumbBytes - before
            settleBytes += gained
            if (gained == 0L) return
        }
    }

    /**
     * A device that is full to the last block cannot create even an empty directory (F2FS needs a
     * node block for each new inode), so on a real phone the scrub would be skipped on every full
     * wipe. When the scrub is blocked that way, one fill file is given back first (its blocks hold
     * only our pattern) and the scrub runs again. After it has deleted its names, a top-up claims
     * that space again, along with the blocks the scrub's own entries used.
     */
    private fun nameScrubWithRoom(pass: WipePass) {
        if (!nameScrub(blockedIsQuiet = true)) return
        val blockSize = runCatching { fs.space(workspace).blockSize }.getOrDefault(4096L)
        val room = (opts.nameScrubFiles.toLong() + 64) * blockSize
        val fills = owned.filter { it.kind == FileKind.FILL && it.createdInPass == pass.index }
        val victim = fills.filter { it.length >= room }.minByOrNull { it.length } ?: fills.maxByOrNull { it.length }
        var gaveBack = false
        if (victim != null) {
            try {
                requireGuard().deleteOwned(victim.path)
                owned.remove(victim)
                fillBytes -= victim.length
                gaveBack = true
            } catch (e: Exception) {
                warnings += "Could not make room for the name scrub: ${describe(e)}"
            }
        }
        if (!gaveBack) {
            warnings += "Name scrub skipped: the device is full and no room could be made."
            return
        }
        nameScrub(blockedIsQuiet = false)
        setPhase(Phase.CRUMBS, pass.index, total = 0)
        fill(pass, Phase.CRUMBS, topUpDetail = "reclaiming the room the name scrub used")
        if (opts.crumbs) crumbs(pass)
    }

    /**
     * Churns our own directory's slack with long random names, then deletes them all.
     * Returns true when no space stopped it before its first name; with [blockedIsQuiet] that is
     * left to the caller to handle instead of being reported as a warning.
     */
    private fun nameScrub(blockedIsQuiet: Boolean): Boolean {
        setPhase(Phase.NAME_SCRUB, 1, total = opts.nameScrubFiles.toLong())
        try {
            fs.mkdir(namesDir)
        } catch (e: NoSpaceException) {
            if (blockedIsQuiet) return true
            warnings += "Name scrub skipped: ${describe(e)}"
            return false
        } catch (e: IOException) {
            warnings += "Name scrub skipped: ${describe(e)}"
            return false
        }
        var blocked = false
        val created = ArrayList<Path>(minOf(opts.nameScrubFiles, 65_536))
        try {
            for (i in 0 until opts.nameScrubFiles) {
                if (i % 256 == 0) {
                    checkControl()
                    control.checkpoint(Checkpoint.DURING_NAME_SCRUB)
                    passBytesDone = i.toLong()
                    detail = "$i of ${opts.nameScrubFiles} names"
                    emit()
                }
                val p = namesDir.resolve(randomName())
                try {
                    fs.create(p).close()
                } catch (e: NoSpaceException) {
                    blocked = created.isEmpty() && blockedIsQuiet
                    break
                } catch (e: IOException) {
                    warnings += "Name scrub stopped early: ${describe(e)}"
                    break
                }
                created.add(p)
            }
        } finally {
            nameScrubCount = created.size
            log(RecordType.PHASE, a = Phase.NAME_SCRUB.ordinal, b = created.size)
            runCatching { fs.fsyncDir(namesDir) }
            val g = requireGuard()
            var failed = 0
            for (p in created) {
                try {
                    g.deleteOwned(p)
                } catch (e: Exception) {
                    failed++
                }
            }
            if (failed > 0) warnings += "$failed scrub names could not be deleted during the scrub; release will retry."
            runCatching { fs.fsyncDir(namesDir) }
            runCatching { g.removeNamesDir() }
        }
        emit(force = true)
        return blocked
    }

    /** Rewrites every owned file in place with the pass pattern, then tops up newly freed space. */
    private fun overwritePass(pass: WipePass) {
        control.checkpoint(Checkpoint.PASS_START)
        val t0 = clock()
        val bytesBefore = totalBytesWritten
        setPhase(Phase.OVERWRITING, pass.index, total = owned.sumOf { it.length })
        var touched = 0
        for (entry in ArrayList(owned)) {
            checkControl()
            control.checkpoint(Checkpoint.DURING_OVERWRITE)
            if (entry.length < FillHeader.SIZE) continue
            val header = FillHeader(job.id, entry.index, entry.kind, pass.index, clock())
            val stream = PatternStreams.forPass(pass.pattern, keys, pass.index, entry.kind, entry.index)
            val file = try {
                fs.open(entry.path)
            } catch (e: IOException) {
                warnings += "Pass ${pass.index}: cannot open ${entry.path.fileName}: ${describe(e)}"
                continue
            }
            val r = writeAndClose(file, header, stream, entry.length)
            if (r.noSpace || r.length < entry.length) {
                warnings += "Pass ${pass.index}: ${entry.path.fileName} rewritten only to ${r.length} of ${entry.length} bytes (device reported no space during an in-place write)."
            }
            touched++
            if (touched % 16 == 0) log(RecordType.PASS_PROGRESS, a = pass.index, b = touched, value = totalBytesWritten - bytesBefore)
        }

        var topUpFiles = 0
        var topUpBytes = 0L
        if (opts.topUpOnLaterPasses && fillStop == FillStop.NO_SPACE && opts.maxFillBytes == null) {
            val filesBefore = owned.size
            val fillBefore = fillBytes
            fill(pass, Phase.OVERWRITING)
            topUpFiles = owned.size - filesBefore
            topUpBytes = fillBytes - fillBefore
            detail = ""
        }

        passStats += PassStats(
            index = pass.index,
            patternLabel = PatternStreams.label(pass.pattern),
            bytesWritten = totalBytesWritten - bytesBefore,
            durationMillis = clock() - t0,
            filesTouched = touched,
            topUpFiles = topUpFiles,
            topUpBytes = topUpBytes,
        )
        log(RecordType.PASS_DONE, a = pass.index, value = totalBytesWritten - bytesBefore)
        emit(force = true)
    }

    /** Reads the final pass back and compares it with the regenerated expected stream. */
    private fun verifyFinal(): VerifyStats {
        val pass = algorithm.passes.last()
        val t0 = clock()
        setPhase(Phase.VERIFYING, pass.index, total = owned.sumOf { it.length })
        // Reading has its own speed: start the rate afresh instead of decaying the write rate.
        rateWindowStart = clock()
        rateWindowBytes = 0
        bytesPerSecond = 0.0
        // Heap arrays, not direct buffers: comparing is a tight loop over byte[] with a bulk
        // Arrays.equals fast path, instead of one native accessor call per long, which made
        // verification the slowest phase by a factor of three on a Pixel 9.
        val expected = verifyExpected ?: ByteArray(opts.bufferBytes).also { verifyExpected = it }
        val actual = verifyActual ?: ByteArray(opts.bufferBytes).also { verifyActual = it }
        val expectedBuf = ByteBuffer.wrap(expected)
        val rb = ByteBuffer.wrap(actual)
        var compared = 0L
        var mismatched = 0L
        var filesBad = 0

        for (entry in owned) {
            checkControl()
            control.checkpoint(Checkpoint.DURING_VERIFY)
            if (entry.length < FillHeader.SIZE) continue
            var bad = 0L
            val file = try {
                fs.open(entry.path)
            } catch (e: IOException) {
                warnings += "Verify: cannot open ${entry.path.fileName}: ${describe(e)}"
                filesBad++
                continue
            }
            try {
                file.dropCache()
                rb.clear()
                rb.limit(FillHeader.SIZE)
                val got = file.preadFully(0, rb)
                rb.flip()
                val hb = ByteArray(FillHeader.SIZE)
                if (got == FillHeader.SIZE) rb.get(hb)
                val h = FillHeader.decode(hb)
                if (h == null || h.jobId != job.id || h.fileIndex != entry.index || h.kind != entry.kind || h.passIndex != pass.index) {
                    bad += FillHeader.SIZE
                }
                compared += FillHeader.SIZE

                val stream = PatternStreams.forPass(pass.pattern, keys, pass.index, entry.kind, entry.index)
                var off = FillHeader.SIZE.toLong()
                var k = 0
                while (off < entry.length) {
                    val n = minOf(buffer.capacity().toLong(), entry.length - off).toInt()
                    val last = off + n >= entry.length
                    val check = job.verify == VerifyMode.FULL || k % opts.sampleEvery == 0 || last
                    if (check) {
                        rb.clear()
                        rb.limit(n)
                        val read = file.preadFully(off, rb)
                        expectedBuf.clear()
                        expectedBuf.limit(n)
                        stream.fill(expectedBuf, off - FillHeader.SIZE)
                        if (read < n) bad += (n - read)
                        bad += countMismatch(expected, actual, minOf(read, n))
                        compared += n
                    }
                    off += n
                    k++
                    passBytesDone += n
                    rateWindowBytes += n
                    emit()
                    checkControl()
                }
            } finally {
                file.close()
            }
            if (bad > 0) {
                filesBad++
                mismatched += bad
            }
        }
        log(RecordType.VERIFY_DONE, a = job.verify.ordinal, b = filesBad, value = mismatched)
        emit(force = true)
        return VerifyStats(job.verify, compared, mismatched, filesBad, clock() - t0)
    }

    /** Gives the space back. Runs on success, cancel and failure alike; never checks cancellation. */
    private fun release(statusSoFar: OutcomeStatus) {
        phase = Phase.RELEASING
        detail = "cleaning up"
        emit(force = true)
        log(RecordType.RELEASE_START)
        log(RecordType.JOB_END, a = statusSoFar.ordinal)
        journal?.close()
        journal = null
        // From here on the journal says the job ended; a crash now leaves only files to sweep.
        control.checkpoint(Checkpoint.RELEASE_START)

        val g = guard
        if (g == null) {
            if (fs.exists(workspace)) runCatching { fs.removeDir(workspace) }
            return
        }
        val result = WorkspaceSweeper.sweep(fs, g, workspace) { control.checkpoint(Checkpoint.DURING_RELEASE) }
        warnings += result.problems
        owned.clear()
        runCatching { fs.fsyncDir(job.baseDir) }
        phase = Phase.DONE
        detail = ""
        emit(force = true)
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────────────────

    /** Header at 0, then pattern to [targetLength]. Stops at ENOSPC and reports how far it got. */
    private fun writeAndClose(file: BlockFile, header: FillHeader, stream: PatternStream, targetLength: Long): WriteResult {
        var off = 0L
        var noSpace = false
        try {
            try {
                val hdr = ByteBuffer.wrap(header.encode())
                while (hdr.hasRemaining()) {
                    val n = file.pwrite(off, hdr)
                    off += n
                    account(n)
                }
                while (off < targetLength) {
                    checkControl()
                    val n = minOf(buffer.capacity().toLong(), targetLength - off).toInt()
                    buffer.clear()
                    buffer.limit(n)
                    stream.fill(buffer, off - FillHeader.SIZE)
                    buffer.flip()
                    while (buffer.hasRemaining()) {
                        val w = file.pwrite(off, buffer)
                        off += w
                        account(w)
                    }
                    emit()
                }
            } catch (e: NoSpaceException) {
                noSpace = true
            }
            if (off >= FillHeader.SIZE) {
                try {
                    file.fsync()
                } catch (e: IOException) {
                    // Data reached the kernel; only durability is in doubt. Record, do not abort.
                    warnings += "fsync failed after writing ${header.kind.name.lowercase()} ${header.fileIndex}: ${describe(e)}"
                }
                file.dropCache()
            }
        } finally {
            file.close()
        }
        return WriteResult(off, noSpace)
    }

    private fun countMismatch(a: ByteArray, b: ByteArray, n: Int): Long = ByteCompare.countMismatch(a, b, n)

    private fun randomName(): String {
        val sb = StringBuilder(opts.nameLength + 2)
        sb.append("n-")
        repeat(opts.nameLength) { sb.append(NAME_ALPHABET[nameRandom.nextInt(NAME_ALPHABET.length)]) }
        return sb.toString()
    }

    private fun autoChunk(available: Long): Long = (available / 64).coerceIn(64L shl 20, 1L shl 30)

    private fun requireGuard(): WorkspaceGuard = guard ?: throw IllegalStateException("guard not initialised")

    private fun checkControl() {
        if (control.isCancelled()) throw Cancelled()
        if (control.isPaused()) {
            emit(force = true)
            control.awaitIfPaused()
            rateWindowStart = clock()
            rateWindowBytes = 0
            if (control.isCancelled()) throw Cancelled()
            emit(force = true)
        }
    }

    private fun account(n: Int) {
        totalBytesWritten += n
        passBytesDone += n
        rateWindowBytes += n
    }

    private fun setPhase(p: Phase, pass: Int, total: Long) {
        phase = p
        currentPass = pass
        passBytesDone = 0
        passBytesTotal = total
        detail = ""
        log(RecordType.PHASE, a = p.ordinal, b = pass)
        emit(force = true)
    }

    private fun emit(force: Boolean = false) {
        val now = clock()
        if (!force && now - lastEmitAt < EMIT_INTERVAL_MS) return
        lastEmitAt = now
        val window = now - rateWindowStart
        if (window >= 1000) {
            val instant = rateWindowBytes * 1000.0 / window
            bytesPerSecond = if (bytesPerSecond == 0.0) instant else 0.7 * bytesPerSecond + 0.3 * instant
            rateWindowStart = now
            rateWindowBytes = 0
        }
        onProgress(
            Progress(
                phase = phase,
                passIndex = currentPass,
                passCount = algorithm.passCount,
                passBytesDone = passBytesDone,
                passBytesTotal = passBytesTotal,
                totalBytesWritten = totalBytesWritten,
                filesCreated = owned.size,
                bytesPerSecond = bytesPerSecond,
                elapsedMillis = now - startedAt,
                paused = control.isPaused(),
                detail = detail,
            ),
        )
    }

    private fun log(type: RecordType, a: Int = 0, b: Int = 0, value: Long = 0) {
        journal?.append(JournalRecord(type, a, b, value, clock()))
    }

    private fun describe(e: Throwable): String = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")

    private fun human(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "${bytes shr 30} GiB"
        bytes >= 1L shl 20 -> "${bytes shr 20} MiB"
        bytes >= 1L shl 10 -> "${bytes shr 10} KiB"
        else -> "$bytes B"
    }

    private companion object {
        const val EMIT_INTERVAL_MS = 200L
        const val NAME_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"
    }
}
