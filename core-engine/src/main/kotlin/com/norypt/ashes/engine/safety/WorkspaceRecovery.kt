package com.norypt.ashes.engine.safety

import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.journal.Journal
import java.nio.file.Path
import java.util.UUID

/**
 * Runs at every app launch and after boot. Finds stale `.ashes-ws-<uuid>` directories left by a
 * job that did not reach the end of its Release phase (process killed, battery died, reboot) and
 * gives the space back. Uses the same guard and sweeper as a live job. Never throws.
 */
object WorkspaceRecovery {

    data class InterruptedJob(
        val jobId: UUID,
        val algorithmId: String?,
        val lastPhaseOrdinal: Int?,
        val lastPassIndex: Int?,
        val startedAtMillis: Long?,
    )

    data class Result(
        val workspacesFound: Int,
        val filesDeleted: Int,
        val bytesFreed: Long,
        val interrupted: List<InterruptedJob>,
        val problems: List<String>,
    ) {
        val anythingHappened: Boolean get() = workspacesFound > 0
    }

    fun sweep(fs: FileSystemPort, baseDir: Path, skipJobIds: Set<UUID> = emptySet()): Result {
        val interrupted = ArrayList<InterruptedJob>()
        val problems = ArrayList<String>()
        var found = 0
        var deleted = 0
        var bytes = 0L

        val candidates = try {
            if (!fs.exists(baseDir)) return Result(0, 0, 0, emptyList(), emptyList())
            fs.list(baseDir).mapNotNull { p ->
                val id = Workspace.parseJobId(p.fileName?.toString() ?: return@mapNotNull null) ?: return@mapNotNull null
                if (!fs.isDirectory(p) || id in skipJobIds) null else p to id
            }
        } catch (e: Exception) {
            return Result(0, 0, 0, emptyList(), listOf("cannot list ${baseDir.fileName}: ${e.message}"))
        }

        for ((dir, id) in candidates) {
            found++
            val journal = Journal.read(fs, dir.resolve(Workspace.JOURNAL))
            if (!journal.ended) {
                val phase = journal.lastPhase
                interrupted += InterruptedJob(
                    jobId = id,
                    algorithmId = journal.header?.algorithmId,
                    lastPhaseOrdinal = phase?.a,
                    lastPassIndex = phase?.b,
                    startedAtMillis = journal.header?.startedAtMillis,
                )
            }
            val guard = try {
                WorkspaceGuard(fs, dir, id)
            } catch (e: Exception) {
                problems += "cannot open workspace ${dir.fileName}: ${e.message}"
                continue
            }
            val r = try {
                WorkspaceSweeper.sweep(fs, guard, dir)
            } catch (e: Exception) {
                problems += "sweep of ${dir.fileName} failed: ${e.message}"
                continue
            }
            deleted += r.filesDeleted
            bytes += r.bytesFreed
            problems += r.problems.map { "${dir.fileName}: $it" }
        }
        if (found > 0) runCatching { fs.fsyncDir(baseDir) }
        return Result(found, deleted, bytes, interrupted, problems)
    }
}
