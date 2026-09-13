package com.norypt.ashes.engine.safety

import com.norypt.ashes.engine.fs.FileSystemPort
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

/** Thrown when a path fails the ownership check. Nothing is touched. */
class GuardViolation(reason: String, val path: Path) : SecurityException("$reason: $path")

/**
 * The only route to `delete` in the engine. A path is deleted only if all of these hold:
 *
 * 1. its canonical parent is the canonical workspace root (or the `names/` scrub directory);
 *    symlinks resolve to their target, so a link pointing anywhere else fails here;
 * 2. its name is one of ours: `fill-NNNNNN.shred`, `crumb-NNNNNN.shred`, `journal.bin`,
 *    `.nomedia`, or an `n-…` scrub name inside `names/`;
 * 3. for fill and crumb files, the 64-byte header carries this workspace's job id.
 *
 * The engine holds no other deletion code path. `WorkspaceRecovery` reuses this class with the
 * job id parsed from a stale workspace directory's name.
 */
class WorkspaceGuard(private val fs: FileSystemPort, root: Path, val jobId: UUID) {
    val root: Path = fs.realPath(root)
    val namesDir: Path = this.root.resolve(Workspace.NAMES_DIR)

    /** Returns the canonical path if it is ours, otherwise throws [GuardViolation]. */
    fun assertOwned(candidate: Path): Path {
        val real = try {
            fs.realPath(candidate)
        } catch (e: IOException) {
            throw GuardViolation("cannot resolve", candidate)
        }
        val parent = real.parent ?: throw GuardViolation("no parent", candidate)
        val name = real.fileName?.toString() ?: throw GuardViolation("no name", candidate)

        when (parent) {
            root -> when {
                Workspace.FILL_NAME.matches(name) || Workspace.CRUMB_NAME.matches(name) -> requireHeader(real, candidate)
                name == Workspace.JOURNAL || name == Workspace.NOMEDIA -> Unit
                else -> throw GuardViolation("name is not ours", candidate)
            }
            realNamesDirOrNull() -> {
                if (!Workspace.SCRUB_NAME.matches(name)) throw GuardViolation("scrub name is not ours", candidate)
            }
            else -> throw GuardViolation("outside workspace", candidate)
        }
        return real
    }

    /** Deletes [candidate] if and only if [assertOwned] passes. */
    fun deleteOwned(candidate: Path) {
        fs.delete(assertOwned(candidate))
    }

    /** Removes the `names/` directory itself, only when empty and really ours. */
    fun removeNamesDir() {
        val real = realNamesDirOrNull() ?: return
        if (real.parent != root || real.fileName.toString() != Workspace.NAMES_DIR) {
            throw GuardViolation("names dir is not ours", real)
        }
        fs.removeDir(real)
    }

    /** Removes the workspace directory itself, only when empty. */
    fun removeRoot() {
        fs.removeDir(root)
    }

    private fun requireHeader(real: Path, candidate: Path) {
        val header = FillHeader.read(fs, real)
        if (header == null) {
            // A stub shorter than the header is a file we created but could not write into
            // because the device was already full to the byte. It holds nothing; it is ours.
            val size = try {
                fs.size(real)
            } catch (e: IOException) {
                throw GuardViolation("cannot stat", candidate)
            }
            if (size < FillHeader.SIZE) return
            throw GuardViolation("header missing or corrupt", candidate)
        }
        if (header.jobId != jobId) throw GuardViolation("header belongs to job ${header.jobId}", candidate)
    }

    private fun realNamesDirOrNull(): Path? =
        try {
            if (fs.exists(namesDir)) fs.realPath(namesDir) else null
        } catch (e: IOException) {
            null
        }
}
