package com.norypt.ashes.di

import android.app.Application
import android.util.Log
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.safety.WorkspaceRecovery
import com.norypt.ashes.platform.fs.AndroidFileSystemPort
import com.norypt.ashes.platform.storage.Volumes
import com.norypt.ashes.service.WipeController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the last recovery sweep found; shown once on the home screen. */
data class RecoverySummary(
    val workspacesCleaned: Int,
    val bytesFreed: Long,
    val interruptedJobs: Int,
    val problems: List<String>,
) {
    val worthMentioning: Boolean get() = workspacesCleaned > 0 || problems.isNotEmpty()
}

/**
 * Hand-wired object graph. Small enough that a DI framework would cost more than it saves in
 * Phase 1; the constructor seams are the same ones Hilt would use later.
 */
class AppGraph(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val fs: FileSystemPort = AndroidFileSystemPort()
    val controller = WipeController(app, fs)

    private val _recovery = MutableStateFlow<RecoverySummary?>(null)
    val recovery: StateFlow<RecoverySummary?> = _recovery

    /** Completes once the launch sweep has finished; a job start waits for it. */
    val recoveryDone = CompletableDeferred<Unit>()

    fun startupRecovery() {
        scope.launch(Dispatchers.IO) {
            try {
                // No shred survives its process, so any persisted document grant still held now
                // was left by a killed job or an abandoned selection. Drop it first, before the
                // UI can pick anything new.
                if (!controller.isRunning) runCatching { WipeController.releaseAllGrants(app) }
                _recovery.value = runRecoveryBlocking()
            } finally {
                recoveryDone.complete(Unit)
            }
        }
    }

    /** Sweeps every volume's app directory. Safe to call from a Worker or receiver as well. */
    fun runRecoveryBlocking(): RecoverySummary {
        var workspaces = 0
        var bytes = 0L
        var interrupted = 0
        val problems = ArrayList<String>()
        for (target in runCatching { Volumes.discover(app) }.getOrDefault(emptyList())) {
            val r = WorkspaceRecovery.sweep(fs, target.baseDir.toPath(), skipJobIds = controller.activeJobIds())
            workspaces += r.workspacesFound
            bytes += r.bytesFreed
            interrupted += r.interrupted.size
            problems.addAll(r.problems.map { "${target.label}: $it" })
            if (r.anythingHappened) Log.i(TAG, "recovery on ${target.label}: $r")
        }
        return RecoverySummary(workspaces, bytes, interrupted, problems)
    }

    fun dismissRecoveryNotice() {
        _recovery.value = null
    }

    private companion object {
        const val TAG = "Ashes"
    }
}
