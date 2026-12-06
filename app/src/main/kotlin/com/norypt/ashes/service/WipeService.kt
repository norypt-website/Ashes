package com.norypt.ashes.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import com.norypt.ashes.AshesApp
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.shred.ShredProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Hosts one job (a free-space wipe or a file shred) as a foreground service so Android keeps
 * the process alive while the screen is off. The engines run on an IO thread; this class only
 * wires them to the controller, the notification and a partial wake lock.
 */
class WipeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationAt = 0L

    private val graph get() = (application as AshesApp).graph

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL, ACTION_PAUSE, ACTION_RESUME -> {
                when (intent.action) {
                    ACTION_CANCEL -> graph.controller.cancel()
                    ACTION_PAUSE -> graph.controller.pause()
                    else -> graph.controller.resume()
                }
                // A stale notification button with no job behind it must not leave the service started.
                if (running == null) stopSelf(startId)
            }
            ACTION_SHRED -> {
                val spec = ShredSpec.fromIntent(intent)
                when {
                    spec == null -> refuseStart(startId, "shred start without a valid spec")
                    running != null -> Log.w(TAG, "a job is already running; ignoring shred start")
                    else -> startShredJob(spec)
                }
            }
            else -> {
                val spec = intent?.let { JobSpec.fromIntent(it) }
                when {
                    spec == null -> refuseStart(startId, "start without a valid job spec")
                    running != null -> Log.w(TAG, "a job is already running; ignoring second start")
                    else -> startJob(spec)
                }
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Turns down a start request that names no valid job. Starts always arrive through
     * startForegroundService, and Android kills the whole app if such a service stops without
     * having called startForeground. So it enters the foreground first, then leaves at once.
     * While a job runs, the service is already in the foreground and keeps going untouched.
     */
    private fun refuseStart(startId: Int, why: String) {
        Log.w(TAG, "$why; ignoring")
        if (running != null) return
        try {
            ServiceCompat.startForeground(
                this,
                Notifications.ID_PROGRESS,
                Notifications.starting(this),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Exception) {
            Log.w(TAG, "could not enter the foreground to refuse a start: ${e.javaClass.simpleName}")
        }
        stopSelf(startId)
    }

    private fun startJob(spec: JobSpec) {
        val controller = graph.controller
        controller.attach(spec)
        goForeground(Notifications.progress(this, spec, null, null))
        running = scope.launch(Dispatchers.IO) {
            runBlocking { graph.recoveryDone.await() } // never race the launch-time recovery sweep
            val outcome = try {
                controller.runBlocking(spec) { p -> onProgress(spec, p) }
            } catch (t: Throwable) {
                controller.fail(spec, t)
                null
            }
            if (outcome != null) controller.finish(spec, outcome)
            finishWith(Notifications.result(this@WipeService, spec, outcome))
        }
    }

    private fun startShredJob(spec: ShredSpec) {
        val controller = graph.controller
        controller.attachShred(spec)
        goForeground(Notifications.shredProgress(this, spec, null))
        running = scope.launch(Dispatchers.IO) {
            val results = try {
                controller.runShredBlocking(spec) { p -> onShredProgress(spec, p) }
            } catch (t: Throwable) {
                controller.failShred(spec, t)
                null
            }
            if (results != null) controller.finishShred(spec, results)
            finishWith(Notifications.shredResult(this@WipeService, spec, results))
        }
    }

    private fun goForeground(notification: Notification) {
        ServiceCompat.startForeground(
            this,
            Notifications.ID_PROGRESS,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        acquireWakeLock()
    }

    private suspend fun finishWith(result: Notification) {
        withContext(Dispatchers.Main) {
            getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_RESULT, result)
            releaseWakeLock()
            ServiceCompat.stopForeground(this@WipeService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            running = null
            stopSelf()
        }
    }

    private fun onProgress(spec: JobSpec, p: Progress) {
        val controller = graph.controller
        controller.publish(spec, p)
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotificationAt >= 1_000 || p.paused) {
            lastNotificationAt = now
            val reason = (controller.state.value as? WipeState.Running)?.pauseReason
            getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_PROGRESS, Notifications.progress(this, spec, p, reason))
        }
    }

    private fun onShredProgress(spec: ShredSpec, p: ShredProgress) {
        graph.controller.publishShred(spec, p)
        val now = SystemClock.elapsedRealtime()
        if (now - lastNotificationAt >= 1_000) {
            lastNotificationAt = now
            getSystemService(NotificationManager::class.java)?.notify(Notifications.ID_PROGRESS, Notifications.shredProgress(this, spec, p))
        }
    }

    /** Android 15+: the dataSync budget (about six hours a day) ran out. Release and stop cleanly. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground service time budget exhausted; cancelling so the space is released")
        graph.controller.cancel()
    }

    override fun onDestroy() {
        if (running != null) graph.controller.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ashes:wipe").also {
            it.setReferenceCounted(false)
            it.acquire(WAKE_LOCK_MAX_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    companion object {
        const val TAG = "Ashes"
        const val ACTION_CANCEL = "com.norypt.ashes.action.CANCEL"
        const val ACTION_PAUSE = "com.norypt.ashes.action.PAUSE"
        const val ACTION_RESUME = "com.norypt.ashes.action.RESUME"
        const val ACTION_SHRED = "com.norypt.ashes.action.SHRED"
        private const val WAKE_LOCK_MAX_MS = 12L * 60 * 60 * 1000
    }
}
