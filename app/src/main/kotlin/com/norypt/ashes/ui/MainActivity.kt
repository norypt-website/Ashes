package com.norypt.ashes.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.norypt.ashes.AshesApp
import com.norypt.ashes.BuildConfig
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.service.WipeState
import com.norypt.ashes.ui.screens.HomeScreen
import com.norypt.ashes.ui.screens.MethodScreen
import com.norypt.ashes.ui.screens.PreflightScreen
import com.norypt.ashes.ui.screens.ResultScreen
import com.norypt.ashes.ui.screens.RunningScreen
import com.norypt.ashes.ui.screens.ShredConfirmScreen
import com.norypt.ashes.ui.screens.ShredFilesScreen
import com.norypt.ashes.ui.screens.ShredResultScreen
import com.norypt.ashes.ui.screens.ShredRunningScreen
import com.norypt.ashes.ui.theme.AshesTheme

/** The system picker, asking for grants that outlive this activity so the service can use them. */
private class PickDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels {
        viewModelFactory { initializer { AppViewModel((application as AshesApp).graph) } }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val pickDocuments = registerForActivityResult(PickDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.onDocumentsPicked(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The brand band at the top is navy in both themes, so status-bar icons are always light.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        // These screens name the files being shredded. The system saves a snapshot of every task
        // for Recents, as an image file on its own storage; keep ours blank. Release builds also
        // refuse screenshots and screen recording. Debug builds allow them, for documentation.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        askForNotifications()
        setContent {
            AshesTheme {
                AshesApp(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshTargets()
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @Composable
    private fun AshesApp(vm: AppViewModel) {
        val wipe by vm.wipeState.collectAsStateWithLifecycle()
        val screen by vm.screen.collectAsStateWithLifecycle()
        val targets by vm.targets.collectAsStateWithLifecycle()
        val recovery by vm.recovery.collectAsStateWithLifecycle()
        val preflight by vm.preflight.collectAsStateWithLifecycle()
        val keepScreenOn by vm.keepScreenOn.collectAsStateWithLifecycle()
        val acknowledged by vm.acknowledgedFullDisk.collectAsStateWithLifecycle()
        val debugCap by vm.debugCapGib.collectAsStateWithLifecycle()
        val shredFiles by vm.shredFiles.collectAsStateWithLifecycle()
        val refreshing by vm.refreshing.collectAsStateWithLifecycle()
        val lastRefreshed by vm.lastRefreshed.collectAsStateWithLifecycle()

        val keepOn = (wipe as? WipeState.Running)?.spec?.keepScreenOn == true || wipe is WipeState.Shredding
        LaunchedEffect(keepOn) {
            if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        when (val w = wipe) {
            is WipeState.Running -> RunningScreen(state = w, onPause = vm::pause, onResume = vm::resume, onCancel = vm::cancel)
            is WipeState.Finished -> ResultScreen(spec = w.spec, outcome = w.outcome, error = null, onDone = vm::acknowledgeResult)
            is WipeState.Failed -> ResultScreen(spec = w.spec, outcome = null, error = w.error, onDone = vm::acknowledgeResult)
            is WipeState.Shredding -> ShredRunningScreen(state = w, onCancel = vm::cancel)
            is WipeState.ShredFinished -> ShredResultScreen(
                spec = w.spec,
                results = w.results,
                onDone = vm::acknowledgeResult,
                onWipeFreeSpace = vm::wipeFreeSpaceAfterShred,
            )
            WipeState.Idle -> when (val s = screen) {
                Screen.Home -> HomeScreen(
                    targets = targets,
                    recovery = recovery,
                    onDismissRecovery = vm::dismissRecovery,
                    onWipe = vm::chooseTarget,
                    onPickFiles = { pickDocuments.launch(arrayOf("*/*")) },
                    onRefresh = vm::refreshTargets,
                    refreshing = refreshing,
                    lastRefreshed = lastRefreshed,
                )
                is Screen.Method -> {
                    BackHandler { vm.back() }
                    val target = vm.target(s.targetId)
                    if (target == null) vm.back() else MethodScreen(
                        subtitle = "${Bytes.human(target.availableBytes)} free on ${target.label}",
                        bytes = target.availableBytes,
                        onBack = vm::back,
                        onChoose = { choice -> vm.chooseMethod(s.targetId, choice) },
                    )
                }
                is Screen.Preflight -> {
                    BackHandler { vm.back() }
                    PreflightScreen(
                        screen = s,
                        report = preflight,
                        keepScreenOn = keepScreenOn,
                        onKeepScreenOn = { vm.keepScreenOn.value = it },
                        acknowledged = acknowledged,
                        onAcknowledge = { vm.acknowledgedFullDisk.value = it },
                        debugCapGib = if (BuildConfig.DEBUG) debugCap else null,
                        onDebugCap = { vm.debugCapGib.value = it },
                        onRecheck = { vm.runPreflight(s.targetId) },
                        onBack = vm::back,
                        onStart = { vm.start(s, BuildConfig.DEBUG) },
                    )
                }
                Screen.ShredFiles -> {
                    BackHandler { vm.back() }
                    ShredFilesScreen(
                        files = shredFiles,
                        onRemove = vm::removeShredFile,
                        onAddMore = { pickDocuments.launch(arrayOf("*/*")) },
                        onBack = vm::back,
                        onContinue = vm::continueToShredMethod,
                    )
                }
                Screen.ShredMethod -> {
                    BackHandler { vm.back() }
                    val total = shredFiles.filter { it.shreddable }.sumOf { it.sizeBytes.coerceAtLeast(0) }
                    MethodScreen(
                        subtitle = "${shredFiles.count { it.shreddable }} file(s) · ${Bytes.human(total)}",
                        bytes = total,
                        onBack = vm::back,
                        onChoose = vm::chooseShredMethod,
                    )
                }
                is Screen.ShredConfirm -> {
                    BackHandler { vm.back() }
                    ShredConfirmScreen(
                        files = shredFiles.filter { it.shreddable },
                        algorithmId = s.algorithmId,
                        verify = s.verify,
                        recommendFreeSpacePass = vm.recommendFreeSpacePassAfterShred(),
                        onBack = vm::back,
                        onStart = { vm.startShred(s) },
                    )
                }
            }
        }
    }
}
