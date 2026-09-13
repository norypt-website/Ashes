package com.norypt.ashes.service

import android.app.Application
import android.content.Intent
import android.os.SystemClock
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

    data class Shredding(val spec: ShredSpec, val progress: ShredProgress?, val done: List<ShredResult>) : WipeState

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
    private var lastThermalCheck = 0L

    val isRunning: Boolean get() = _state.value.let { it is WipeState.Running || it is WipeState.Shredding }

    fun activeJobIds(): Set<UUID> = activeJobId?.let { setOf(it) } ?: emptySet()

    /** Starts the foreground service for a free-space wipe. Returns false if a job is already running. */
    fun start(spec: JobSpec): Boolean {
        if (isRunning) return false
        _state.value = WipeState.Running(spec, null, null)
        ContextCompat.startForegroundService(app, spec.writeTo(Intent(app, WipeService::class.java)))
        return true
    }

    /** Starts the foreground service for a file shred. Returns false if a job is already running. */
    fun startShred(spec: ShredSpec): Boolean {
        if (isRunning) return false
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

    /** Clears a finished or failed result so the home screen shows again. */
    fun acknowledge() {
        if (!isRunning) _state.value = WipeState.Idle
    }

    // ── Free-space wipe, called by WipeService on its worker thread ───────────────────────────

    internal fun attach(spec: JobSpec) {
        activeJobId = spec.jobId
        thermalPaused = false
        _state.value = WipeState.Running(spec, null, null)
    }

    internal fun runBlocking(spec: JobSpec, onProgress: (Progress) -> Unit): WipeOutcome {
        val target = Volumes.find(app, spec.targetId) ?: throw IllegalStateException("Storage '${spec.targetId}' is not available")
        val c = SimpleWipeControl()
        control = c
        val job = WipeJob(
            id = spec.jobId,
            baseDir = target.baseDir.toPath(),
            volumeLabel = target.label,
            algorithm = spec.algorithm,
            verify = spec.verify,
            options = WipeOptions(maxFillBytes = spec.maxFillBytes),
        )
        Log.i(TAG, "starting ${spec.algorithmId} on ${target.label} (${target.filesystem}), cap=${spec.maxFillBytes}")
        val wiper = FreeSpaceWiper(fs, job, c, onProgress = { p ->
            throttleForHeat(c)
            onProgress(p)
        })
        return wiper.run()
    }

    internal fun publish(spec: JobSpec, progress: Progress) {
        val current = _state.value
        val reason = (current as? WipeState.Running)?.pauseReason
        _state.value = WipeState.Running(spec, progress, if (progress.paused) reason else null)
    }

    internal fun finish(spec: JobSpec, outcome: WipeOutcome) {
        control = null
        activeJobId = null
        Log.i(
            TAG,
            "finished: ${outcome.status} filled=${outcome.bytesFilled} in ${outcome.durationMillis} ms; " +
                "passes=" + outcome.passes.joinToString { "#${it.index} ${it.bytesWritten} B/${it.durationMillis} ms" } +
                "; verify=${outcome.verify?.let { "${it.bytesCompared} B/${it.durationMillis} ms, mismatched=${it.mismatchedBytes}" } ?: "off"}" +
                "; warnings=${outcome.warnings}",
        )
        _state.value = WipeState.Finished(spec, outcome)
    }

    internal fun fail(spec: JobSpec, error: Throwable) {
        control = null
        activeJobId = null
        Log.e(TAG, "failed", error)
        _state.value = WipeState.Failed(spec, error.message ?: error.javaClass.simpleName)
    }

    // ── File shred, called by WipeService on its worker thread ────────────────────────────────

    internal fun attachShred(spec: ShredSpec) {
        activeJobId = spec.jobId
        thermalPaused = false
        _state.value = WipeState.Shredding(spec, null, emptyList())
    }

    internal fun runShredBlocking(spec: ShredSpec, onProgress: (ShredProgress) -> Unit): List<ShredResult> {
        val c = SimpleWipeControl()
        control = c
        val keys = JobKeys.generate(spec.jobId)
        val shredder = FileShredder(spec.algorithm, spec.verify, keys, c, onProgress = { p ->
            throttleForHeat(c)
            onProgress(p)
        })
        Log.i(TAG, "shredding ${spec.uris.size} file(s) with ${spec.algorithmId}")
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
                val current = _state.value as? WipeState.Shredding
                _state.value = WipeState.Shredding(spec, current?.progress, results.toList())
            }
        } finally {
            keys.destroy()
            spec.uris.forEach { uri ->
                runCatching {
                    app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
            }
        }
        return results
    }

    internal fun publishShred(spec: ShredSpec, progress: ShredProgress) {
        val current = _state.value as? WipeState.Shredding
        _state.value = WipeState.Shredding(spec, progress, current?.done ?: emptyList())
    }

    internal fun finishShred(spec: ShredSpec, results: List<ShredResult>) {
        control = null
        activeJobId = null
        Log.i(TAG, "shred finished: " + results.joinToString { "${it.name}=${it.status}" })
        _state.value = WipeState.ShredFinished(spec, results)
    }

    internal fun failShred(spec: ShredSpec, error: Throwable) {
        control = null
        activeJobId = null
        Log.e(TAG, "shred failed", error)
        val results = spec.names.map { ShredResult(it, 0, ShredStatus.FAILED, 0, spec.algorithm.passCount, null, false, false, false, emptyList(), error.message ?: error.javaClass.simpleName) }
        _state.value = WipeState.ShredFinished(spec, results)
    }

    /** Pauses on severe heat and resumes when the device has cooled. Checked every few seconds. */
    private fun throttleForHeat(c: SimpleWipeControl) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastThermalCheck < THERMAL_CHECK_MS) return
        lastThermalCheck = now
        val status = DeviceSensors.thermalStatus(app)
        if (!thermalPaused && DeviceSensors.isTooHotToWrite(status)) {
            thermalPaused = true
            c.pause()
            publishPauseReason("Paused: the device is too hot (${DeviceSensors.thermalLabel(status)}). Writing resumes when it cools.")
        } else if (thermalPaused && DeviceSensors.isCoolEnoughToStart(status)) {
            thermalPaused = false
            c.resume()
            publishPauseReason(null)
        }
    }

    private fun publishPauseReason(reason: String?) {
        val current = _state.value as? WipeState.Running ?: return
        _state.value = current.copy(pauseReason = reason)
    }

    private companion object {
        const val TAG = "Ashes"
        const val THERMAL_CHECK_MS = 5_000L
    }
}
