package com.norypt.ashes.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.algorithms.VerifyPolicy
import com.norypt.ashes.di.AppGraph
import com.norypt.ashes.di.RecoverySummary
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.platform.device.Preflight
import com.norypt.ashes.platform.device.PreflightReport
import com.norypt.ashes.platform.shred.DocumentInfo
import com.norypt.ashes.platform.shred.Documents
import com.norypt.ashes.platform.storage.StorageTarget
import com.norypt.ashes.platform.storage.Volumes
import com.norypt.ashes.service.JobSpec
import com.norypt.ashes.service.ShredSpec
import com.norypt.ashes.service.WipeController
import com.norypt.ashes.service.WipeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Where the user is in the pre-job flows. Running and result screens come from WipeState. */
sealed interface Screen {
    data object Home : Screen
    data class Method(val targetId: String) : Screen
    data class Preflight(val targetId: String, val algorithmId: String, val verify: VerifyMode) : Screen
    data object ShredFiles : Screen
    data object ShredMethod : Screen
    data class ShredConfirm(val algorithmId: String, val verify: VerifyMode) : Screen
}

data class MethodChoice(val algorithmId: String, val verify: VerifyMode)

class AppViewModel(private val graph: AppGraph) : ViewModel() {

    val wipeState: StateFlow<WipeState> = graph.controller.state
    val recovery: StateFlow<RecoverySummary?> = graph.recovery

    private val _targets = MutableStateFlow<List<StorageTarget>>(emptyList())
    val targets: StateFlow<List<StorageTarget>> = _targets

    private val _screen = MutableStateFlow<Screen>(Screen.Home)
    val screen: StateFlow<Screen> = _screen

    private val _preflight = MutableStateFlow<PreflightReport?>(null)
    val preflight: StateFlow<PreflightReport?> = _preflight

    private val _shredFiles = MutableStateFlow<List<DocumentInfo>>(emptyList())
    val shredFiles: StateFlow<List<DocumentInfo>> = _shredFiles

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** Wall-clock time of the last successful storage read, for the "updated at" label. */
    private val _lastRefreshed = MutableStateFlow<Long?>(null)
    val lastRefreshed: StateFlow<Long?> = _lastRefreshed

    val keepScreenOn = MutableStateFlow(true)
    val acknowledgedFullDisk = MutableStateFlow(false)

    /** Developer cap in GiB as typed; only read in debug builds. */
    val debugCapGib = MutableStateFlow("")

    init {
        refreshTargets()
    }

    /**
     * Re-reads every volume's used and free bytes. Runs on launch, on every return to the
     * foreground and after each job; the header control lets the user force it in between.
     * The read takes milliseconds, so the spinner is held briefly to make the refresh visible.
     */
    fun refreshTargets() {
        viewModelScope.launch {
            _refreshing.value = true
            val started = System.currentTimeMillis()
            val fresh = withContext(Dispatchers.IO) { runCatching { Volumes.discover(graph.app) }.getOrDefault(emptyList()) }
            val elapsed = System.currentTimeMillis() - started
            if (elapsed < MIN_REFRESH_FEEDBACK_MS) delay(MIN_REFRESH_FEEDBACK_MS - elapsed)
            _targets.value = fresh
            _lastRefreshed.value = System.currentTimeMillis()
            _refreshing.value = false
        }
    }

    fun target(id: String): StorageTarget? = _targets.value.firstOrNull { it.id == id }

    // ── Free-space wipe flow ─────────────────────────────────────────────────────────────────

    fun chooseTarget(target: StorageTarget) {
        _screen.value = Screen.Method(target.id)
    }

    fun chooseMethod(targetId: String, choice: MethodChoice) {
        acknowledgedFullDisk.value = false
        _screen.value = Screen.Preflight(targetId, choice.algorithmId, choice.verify)
        runPreflight(targetId)
    }

    fun runPreflight(targetId: String) {
        viewModelScope.launch {
            _preflight.value = withContext(Dispatchers.IO) {
                val fresh = runCatching { Volumes.find(graph.app, targetId) }.getOrNull() ?: return@withContext null
                Preflight.evaluate(graph.app, fresh, graph.controller.isRunning)
            }
        }
    }

    fun start(screen: Screen.Preflight, debug: Boolean) {
        val target = target(screen.targetId) ?: return
        val cap = if (debug) debugCapGib.value.trim().toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * (1L shl 30)).toLong() } else null
        val spec = JobSpec(
            jobId = UUID.randomUUID(),
            targetId = target.id,
            targetLabel = target.label,
            algorithmId = screen.algorithmId,
            verify = screen.verify,
            maxFillBytes = cap,
            keepScreenOn = keepScreenOn.value,
        )
        if (graph.controller.start(spec)) _screen.value = Screen.Home
    }

    // ── File shred flow ─────────────────────────────────────────────────────────────────────

    /** Called with the picker's result. Reads each document's name, size and capabilities. */
    fun onDocumentsPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val described = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        graph.app.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                    Documents.describe(graph.app, uri)
                }
            }
            val merged = (_shredFiles.value + described).distinctBy { it.uri }
            _shredFiles.value = merged
            if (merged.isNotEmpty()) _screen.value = Screen.ShredFiles
        }
    }

    fun removeShredFile(uri: Uri) {
        _shredFiles.value = _shredFiles.value.filterNot { it.uri == uri }
        releaseGrants(listOf(uri))
        if (_shredFiles.value.isEmpty()) _screen.value = Screen.Home
    }

    /** Forgets the selection and gives back its grants, so no trail of picked files remains. */
    fun clearShredFiles() {
        val uris = _shredFiles.value.map { it.uri }
        _shredFiles.value = emptyList()
        releaseGrants(uris)
    }

    private fun releaseGrants(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { WipeController.releaseGrants(graph.app, uris) }
    }

    override fun onCleared() {
        // The activity is going away for good with files still picked: release their grants.
        if (!graph.controller.isRunning) WipeController.releaseGrants(graph.app, _shredFiles.value.map { it.uri })
        super.onCleared()
    }

    fun continueToShredMethod() {
        _screen.value = Screen.ShredMethod
    }

    fun chooseShredMethod(choice: MethodChoice) {
        _screen.value = Screen.ShredConfirm(choice.algorithmId, choice.verify)
    }

    fun recommendFreeSpacePassAfterShred(): Boolean =
        _shredFiles.value.any { it.onPrimaryStorage } && (target(Volumes.INTERNAL_ID)?.copyOnWrite == true)

    fun startShred(screen: Screen.ShredConfirm) {
        val files = _shredFiles.value.filter { it.shreddable }
        if (files.isEmpty()) return
        val unusable = _shredFiles.value.filterNot { it.shreddable }.map { it.uri }
        val spec = ShredSpec(
            jobId = UUID.randomUUID(),
            uris = files.map { it.uri },
            names = files.map { it.name },
            totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0) },
            algorithmId = screen.algorithmId,
            verify = screen.verify,
            recommendFreeSpacePass = recommendFreeSpacePassAfterShred(),
        )
        if (graph.controller.startShred(spec)) {
            // The service now owns the grants of the files it shreds and releases them at the end.
            _shredFiles.value = emptyList()
            releaseGrants(unusable)
            _screen.value = Screen.Home
        }
    }

    // ── Shared ───────────────────────────────────────────────────────────────────────────────

    fun back() {
        _screen.value = when (val s = _screen.value) {
            is Screen.Home -> Screen.Home
            is Screen.Method -> Screen.Home
            is Screen.Preflight -> Screen.Method(s.targetId)
            is Screen.ShredFiles -> {
                clearShredFiles()
                Screen.Home
            }
            is Screen.ShredMethod -> Screen.ShredFiles
            is Screen.ShredConfirm -> Screen.ShredMethod
        }
    }

    fun pause() = graph.controller.pause()
    fun resume() = graph.controller.resume()
    fun cancel() = graph.controller.cancel()

    /** Dismisses a result and returns to the home screen, whatever screen the flow was on. */
    fun acknowledgeResult() {
        graph.controller.acknowledge()
        _screen.value = Screen.Home
        refreshTargets()
    }

    /** From a shred result on a copy-on-write volume: straight into the free-space flow. */
    fun wipeFreeSpaceAfterShred() {
        acknowledgeResult()
        target(Volumes.INTERNAL_ID)?.let { chooseTarget(it) }
    }

    fun dismissRecovery() = graph.dismissRecoveryNotice()

    companion object {
        private const val MIN_REFRESH_FEEDBACK_MS = 450L

        /** Default verify mode the picker proposes for an algorithm. */
        fun defaultVerify(algorithmId: String): VerifyMode = when (AlgorithmRegistry.byId(algorithmId).verify) {
            VerifyPolicy.MANDATORY_FINAL, VerifyPolicy.OPTIONAL -> VerifyMode.FULL
            VerifyPolicy.NONE -> VerifyMode.NONE
        }
    }
}
