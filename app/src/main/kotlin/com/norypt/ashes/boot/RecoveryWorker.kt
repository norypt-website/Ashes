package com.norypt.ashes.boot

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.norypt.ashes.AshesApp

/** Runs the workspace sweep off the main thread. Deletes only what the guard recognises. */
class RecoveryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext as? AshesApp ?: return Result.success()
        val summary = app.graph.runRecoveryBlocking()
        if (summary.worthMentioning) Log.i("Ashes", "boot recovery: $summary")
        return Result.success()
    }
}
