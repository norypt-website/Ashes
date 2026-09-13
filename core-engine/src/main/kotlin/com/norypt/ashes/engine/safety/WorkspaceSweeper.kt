package com.norypt.ashes.engine.safety

import com.norypt.ashes.engine.fs.FileSystemPort
import java.nio.file.Path

/**
 * Empties and removes a workspace directory using only [WorkspaceGuard.deleteOwned].
 * Shared by the engine's Release phase and by [WorkspaceRecovery], so there is exactly one
 * piece of code in the product that deletes files, and it cannot delete anything the guard
 * does not recognise. Anything unrecognised is left in place and named in [Result.problems].
 */
object WorkspaceSweeper {

    data class Result(
        val filesDeleted: Int,
        val bytesFreed: Long,
        val problems: List<String>,
        val workspaceRemoved: Boolean,
    )

    fun sweep(fs: FileSystemPort, guard: WorkspaceGuard, root: Path, onEach: () -> Unit = {}): Result {
        var deleted = 0
        var bytes = 0L
        val problems = ArrayList<String>()

        val namesDir = root.resolve(Workspace.NAMES_DIR)
        if (fs.exists(namesDir) && fs.isDirectory(namesDir)) {
            for (p in fs.list(namesDir)) {
                onEach()
                try {
                    guard.deleteOwned(p)
                    deleted++
                } catch (e: Exception) {
                    problems += "left in place: ${Workspace.NAMES_DIR}/${p.fileName} (${e.message})"
                }
            }
            runCatching { fs.fsyncDir(namesDir) }
            try {
                guard.removeNamesDir()
            } catch (e: Exception) {
                problems += "scrub directory not removed: ${e.message}"
            }
        }

        // The journal goes last, so a crash mid-sweep still leaves recovery an accurate record.
        for (p in fs.list(root).sortedBy { if (it.fileName?.toString() == Workspace.JOURNAL) 1 else 0 }) {
            onEach()
            if (fs.isDirectory(p)) {
                if (p.fileName.toString() != Workspace.NAMES_DIR) problems += "unexpected directory left in place: ${p.fileName}"
                continue
            }
            val size = runCatching { fs.size(p) }.getOrDefault(0L)
            try {
                guard.deleteOwned(p)
                deleted++
                bytes += size
            } catch (e: Exception) {
                problems += "left in place: ${p.fileName} (${e.message})"
            }
        }
        runCatching { fs.fsyncDir(root) }

        val removed = try {
            guard.removeRoot()
            true
        } catch (e: Exception) {
            problems += "workspace directory not removed: ${e.message}"
            false
        }
        return Result(deleted, bytes, problems, removed)
    }
}
