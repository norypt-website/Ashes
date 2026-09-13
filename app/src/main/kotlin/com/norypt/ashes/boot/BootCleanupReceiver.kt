package com.norypt.ashes.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/** After a reboot or an update, give back any space a killed wipe left claimed. */
class BootCleanupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<RecoveryWorker>().build())
        }
    }
}
