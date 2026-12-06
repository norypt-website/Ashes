package com.norypt.ashes.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.norypt.ashes.AshesApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * After a reboot or an update, give back any space a killed wipe left claimed, and drop any
 * file grants a killed shred left behind.
 *
 * Starting the process for this broadcast already runs the launch-time recovery
 * ([AshesApp.onCreate]); the receiver only keeps the process alive until that sweep finishes,
 * or for a few seconds, whichever comes first. No WorkManager: nothing is scheduled, nothing is
 * written to a job database.
 */
class BootCleanupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        val app = context.applicationContext as? AshesApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(MAX_WAIT_MS) { app.graph.recoveryDone.await() }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        /** Well inside the broadcast deadline; an unfinished sweep simply resumes at next launch. */
        const val MAX_WAIT_MS = 8_000L
    }
}
