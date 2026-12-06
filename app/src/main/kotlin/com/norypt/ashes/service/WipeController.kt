package com.norypt.ashes.service

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.norypt.ashes.engine.FreeSpaceWiper
import com.norypt.ashes.engine.SimpleWipeControl
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.job.WipeJob
import com.norypt.ashes.engine.job.WipeOptions
import com.norypt.ashes.engine.job.WipeOutcome
import com.norypt.ashes.engine.pattern.JobKeys
import com.norypt.ashes.engine.shred.FileShredder
import com.norypt.ashes.engine.shred.ShredProgress
import com.norypt.ashes.engine.shred.ShredResult
import com.norypt.ashes.engine.shred.ShredStatus
import com.norypt.ashes.platform.device.DeviceSensors
import com.norypt.ashes.platform.shred.DocumentShredTarget
import com.norypt.ashes.platform.shred.Documents
import com.norypt.ashes.platform.storage.Volumes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

sealed interface WipeState {
    data object Idle : WipeState

    data class Running(
        val spec: JobSpec,
        val progress: Progress?,
        /** Set while paused for a reason other than the user asking, e.g. heat. */
        val pauseReason: String?,
    ) : WipeState

    data class Finished(val spec: JobSpec, val outcome: WipeOutcome) : WipeState

    data class Failed(val spec: JobSpec, val error: String) : WipeState

    data class Shredding(
        val spec: ShredSpec,
        val progress: ShredProgress?,
        val done: List<ShredResult>,
        /** Set while paused because the device is too hot. */
        val pauseReason: String? = null,
    ) : WipeState

    data class ShredFinished(val spec: ShredSpec, val results: List<ShredResult>) : WipeState
}

/**
 * Single source of truth for "is a job running and how far is it". The service drives the
 * engines and reports here; the UI and the notification only read. One job at a time.
 */
class WipeController(private val app: Application, private val fs: FileSystemPort) {

    private val _state = MutableStateFlow<WipeState>(WipeState.Idle)
    val state: StateFlow<WipeState> = _state

    @Volatile
    private var control: SimpleWipeControl? = null

    @Volatile
    private var activeJobId: UUID? = null

    @Volatile
    private var thermalPaused = false

    @Volatile
    private var pauseReason: String? = null

    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    val isRunning: Boolean get() = _state.value.let { it is WipeState.Running || it is WipeState.Shredding }

    fun activeJobIds(): Set<UUID> = activeJobId?.let { setOf(it) } ?: emptySet()

    /** Starts the foreground service for a free-space wipe. Returns false if a job is already running. */
    fun start(spec: JobSpec): Boolean {
        if (isRunning) return false
        newControl()
        _state.value = WipeState.Running(spec, null, null)
        ContextCompat.startForegroundService(app, spec.writeTo(Intent(app, WipeService::class.java)))
        return true
    }

    /** Starts the foreground service for a file shred. Returns false if a job is already running. */
    fun startShred(spec: ShredSpec): Boolean {
        if (isRunning) return false
        newControl()
        _state.value = WipeState.Shredding(spec, null, emptyList())
        ContextCompat.startForegroundService(app, spec.writeTo(Intent(app, WipeService::class.java)))
        return true
    }

    fun cancel() {
        control?.cancel()
    }

    fun pause() {
        control?.pause()
        thermalPaused = false
        publishPauseReason(null)
    }

    fun resume() {
        control?.resume()
        thermalPaused = false
        publishPauseReason(null)
    }

    /**
     * The control exists from the moment a job is requested, before the service has even
     * started, so a cancel tapped during start-up (while the recovery sweep finishes, or while
     * the volume is looked up) is never lost.
     */
    private fun newControl(): SimpleWipeControl = SimpleWipeControl().also {
        control = it
        thermalPaused = false
        pauseReason = null
    }

    /** Clears a finished or failed result so the home screen shows again. */
    fun acknowledge() {
        if (!isRunning) _state.value = WipeState.Idle
    }

    // ── Free-space wipe, called by WipeService on its worker thread ───────────────────────────

    internal fun attach(spec: JobSpec) {
        activeJobId = spec.jobId
        if (control == null) newControl() // started from the shell (debug builds) rather than the UI
        _state.value = WipeState.Running(spec, null, null)
    }

    internal fun runBlocking(spec: JobSpec, onProgress: (Progress) -> Unit): WipeOutcome {
        // A cancel that arrived during start-up is already set on this control; the engine sees it
        // at its first check and reports a clean CANCELLED outcome.
        val c = control ?: newControl()
        val target = Volumes.find(app, spec.targetId) ?: throw IllegalStateException("Storage '${spec.targetId}' is not available")
        val job = WipeJob(
            id = spec.jobId,
            baseDir = target.baseDir.toPath(),
            volumeLabel = target.label,
            algorithm = spec.algorithm,
            verify = spec.verify,
            options = WipeOptions(maxFillBytes = spec.maxFillBytes),
        )
        Log.i(TAG, "starting ${spec.algorithmId} (${target.filesystem}), cap=${spec.maxFillBytes}")
        startThermalWatch(c)
        try {
            return FreeSpaceWiper(fs, job, c, onProgress = onProgress).run()
        } finally {
            stopThermalWatch()
        }
    }

    internal fun publish(spec: JobSpec, progress: Progress) {
        _state.value = WipeState.Running(spec, progress, if (progress.paused) pauseReason else null)
    }

    internal fun finish(spec: JobSpec, outcome: WipeOutcome) {
        control = null
        activeJobId = null
        Log.i(
            TAG,
            "finished: ${outcome.status} filled=${outcome.bytesFilled} in ${outcome.durationMillis} ms; " +
                "passes=" + outcome.passes.joinToString { "#${it.index} ${it.bytesWritten} B/${it.durationMillis} ms" } +
                "; verify=${outcome.verify?.let { "${it.bytesCompared} B/${it.durationMillis} ms, mismatched=${it.mismatchedBytes}" } ?: "off"}" +
                "; warnings=${outcome.warnings.size}",
        )
        _state.value = WipeState.Finished(spec, outcome)
    }

    internal fun fail(spec: JobSpec, error: Throwable) {
        control = null
        activeJobId = null
        stopThermalWatch()
        Log.e(TAG, "failed: ${error.javaClass.simpleName}")
        _state.value = WipeState.Failed(spec, error.message ?: error.javaClass.simpleName)
    }

    // ── File shred, called by WipeService on its worker thread ────────────────────────────────

    internal fun attachShred(spec: ShredSpec) {
        activeJobId = spec.jobId
        if (control == null) newControl()
        _state.value = WipeState.Shredding(spec, null, emptyList())
    }

    internal fun runShredBlocking(spec: ShredSpec, onProgress: (ShredProgress) -> Unit): List<ShredResult> {
        val c = control ?: newControl()
        val keys = JobKeys.generate(spec.jobId)
        val shredder = FileShredder(spec.algorithm, spec.verify, keys, c, onProgress = onProgress)
        // Never log names or URIs: logcat outlives the files and ends up in bug reports.
        Log.i(TAG, "shredding ${spec.uris.size} file(s) with ${spec.algorithmId}")
        startThermalWatch(c)
        val results = ArrayList<ShredResult>(spec.uris.size)
        var cancelled = false
        try {
            spec.uris.forEachIndexed { i, uri ->
                val name = spec.names.getOrElse(i) { uri.lastPathSegment ?: "file" }
                val result = when {
                    cancelled || c.isCancelled() -> {
                        cancelled = true
                        ShredResult(name, 0, ShredStatus.SKIPPED, 0, spec.algorithm.passCount, null, false, false, false, emptyList(), null)
                    }
                    else -> {
                        val info = Documents.describe(app, uri)
                        if (info == null) {
                            ShredResult(name, 0, ShredStatus.FAILED, 0, spec.algorithm.passCount, null, false, false, false, emptyList(), "No longer reachable through its provider.")
                        } else {
                            shredder.shred(DocumentShredTarget(app.contentResolver, info), i, spec.uris.size)
                        }
                    }
                }
                if (result.status == ShredStatus.CANCELLED) cancelled = true
                results += result
                val done = results.toList()
                _state.update { current ->
                    val s = current as? WipeState.Shredding
                    WipeState.Shredding(spec, s?.progress, done, s?.pauseReason)
                }
            }
        } finally {
            stopThermalWatch()
            keys.destroy()
            releaseGrants(app, spec.uris)
        }
        return results
    }

    internal fun publishShred(spec: ShredSpec, progress: ShredProgress) {
        _state.update { current ->
            val s = current as? WipeState.Shredding
            WipeState.Shredding(spec, progress, s?.done ?: emptyList(), if (control?.isPaused() == true) pauseReason else null)
        }
    }

    internal fun finishShred(spec: ShredSpec, results: List<ShredResult>) {
        control = null
        activeJobId = null
        Log.i(TAG, "shred finished: " + results.groupingBy { it.status }.eachCount())
        _state.value = WipeState.ShredFinished(spec, results)
    }

    internal fun failShred(spec: ShredSpec, error: Throwable) {
        control = null
        activeJobId = null
        stopThermalWatch()
        releaseGrants(app, spec.uris)
        Log.e(TAG, "shred failed: ${error.javaClass.simpleName}")
        val results = spec.names.map { ShredResult(it, 0, ShredStatus.FAILED, 0, spec.algorithm.passCount, null, false, false, false, emptyList(), error.message ?: error.javaClass.simpleName) }
        _state.value = WipeState.ShredFinished(spec, results)
    }

    /**
     * Pauses on severe heat and resumes when the device has cooled. Driven by the platform's
     * thermal listener rather than by engine progress: a paused engine emits no progress, so a
     * progress-driven check could pause a job but never resume it.
     */
    private fun startThermalWatch(c: SimpleWipeControl) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = app.getSystemService(PowerManager::class.java) ?: return
        stopThermalWatch()
        val listener = PowerManager.OnThermalStatusChangedListener { status -> onThermalStatus(c, status) }
        runCatching { pm.addThermalStatusListener(ContextCompat.getMainExecutor(app), listener) }
            .onSuccess { thermalListener = listener }
        onThermalStatus(c, DeviceSensors.thermalStatus(app))
    }

    private fun stopThermalWatch() {
        val listener = thermalListener ?: return
        thermalListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { app.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(listener) }
        }
    }

    @Synchronized
    private fun onThermalStatus(c: SimpleWipeControl, status: Int) {
        if (control !== c || status < 0) return
        if (!thermalPaused && DeviceSensors.isTooHotToWrite(status)) {
            thermalPaused = true
            // Reason first, so the engine's "paused" progress already carries it.
            publishPauseReason("Paused: the device is too hot (${DeviceSensors.thermalLabel(status)}). Writing resumes when it cools.")
            c.pause()
        } else if (thermalPaused && DeviceSensors.isCoolEnoughToStart(status)) {
            thermalPaused = false
            c.resume()
            publishPauseReason(null)
        }
    }

    private fun publishPauseReason(reason: String?) {
        pauseReason = reason
        _state.update { current ->
            when (current) {
                is WipeState.Running -> current.copy(pauseReason = reason)
                is WipeState.Shredding -> current.copy(pauseReason = reason)
                else -> current
            }
        }
    }

    companion object {
        private const val TAG = "Ashes"

        /**
         * Gives back the persisted grants for picked documents. The system records persisted
         * grants, document ids included (which spell out folder and file names), in its own
         * storage; holding them a moment longer than needed leaves that trail behind.
         */
        fun releaseGrants(app: Application, uris: Collection<android.net.Uri>) {
            for (uri in uris) {
                runCatching {
                    app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
            }
        }

        /** Releases every persisted grant this app holds; used when no shred can be using them. */
        fun releaseAllGrants(app: Application) {
            releaseGrants(app, app.contentResolver.persistedUriPermissions.map { it.uri })
        }
    }
}
