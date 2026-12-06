package com.norypt.ashes.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.norypt.ashes.R
import com.norypt.ashes.engine.job.OutcomeStatus
import com.norypt.ashes.engine.job.Phase
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.job.WipeOutcome
import com.norypt.ashes.platform.device.Bytes
import com.norypt.ashes.ui.MainActivity

object Notifications {
    const val CHANNEL_PROGRESS = "wipe_progress"
    const val CHANNEL_RESULT = "wipe_result"
    const val ID_PROGRESS = 1001
    const val ID_RESULT = 1002

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, context.getString(R.string.channel_progress_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = context.getString(R.string.channel_progress_description)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULT, context.getString(R.string.channel_result_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.channel_result_description)
            },
        )
    }

    fun progress(context: Context, spec: JobSpec, p: Progress?, pauseReason: String?): Notification {
        val text = when {
            p == null -> context.getString(R.string.notif_preparing)
            p.paused -> context.getString(R.string.notif_paused, pauseReason ?: "by you")
            else -> context.getString(R.string.notif_pass, p.passIndex, p.passCount, phaseLine(p))
        }
        val builder = Notification.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_ashes)
            .setContentTitle(context.getString(R.string.notif_running_title, spec.targetLabel))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(action(context, WipeService.ACTION_CANCEL, context.getString(R.string.notif_cancel)))
        if (p != null && p.phase != Phase.RELEASING && p.phase != Phase.DONE) {
            builder.addAction(
                if (p.paused) action(context, WipeService.ACTION_RESUME, context.getString(R.string.notif_resume))
                else action(context, WipeService.ACTION_PAUSE, context.getString(R.string.notif_pause)),
            )
        }
        if (p != null && p.passBytesTotal > 0 && p.phase != Phase.RELEASING) {
            builder.setProgress(1000, (p.passFraction * 1000).toInt(), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.private(context, CHANNEL_PROGRESS).build()
    }

    /** Shown for the instant the service needs to be in the foreground without a job (see WipeService.refuseStart). */
    fun starting(context: Context): Notification =
        Notification.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_ashes)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notif_preparing))
            .setOnlyAlertOnce(true)
            .private(context, CHANNEL_PROGRESS)
            .build()

    fun result(context: Context, spec: JobSpec, outcome: WipeOutcome?): Notification {
        val title = when (outcome?.status) {
            OutcomeStatus.COMPLETED -> context.getString(R.string.notif_done_title)
            OutcomeStatus.COMPLETED_WITH_WARNINGS -> context.getString(R.string.notif_done_warnings_title)
            OutcomeStatus.CANCELLED -> context.getString(R.string.notif_cancelled_title)
            OutcomeStatus.FAILED, null -> context.getString(R.string.notif_failed_title)
        }
        val text = if (outcome != null) {
            context.getString(R.string.notif_result_text, Bytes.human(outcome.totalBytesWritten), Bytes.duration(outcome.durationMillis))
        } else {
            spec.targetLabel
        }
        return Notification.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_ashes)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .private(context, CHANNEL_RESULT)
            .build()
    }

    fun shredProgress(context: Context, spec: ShredSpec, p: com.norypt.ashes.engine.shred.ShredProgress?): Notification {
        val text = if (p == null) {
            context.getString(R.string.notif_preparing)
        } else {
            // Never the file name: notifications are mirrored to watches, shown on the lock screen
            // and kept in the system's notification history long after the file is gone.
            "File ${p.fileIndex + 1} of ${p.fileCount} · " + when (p.phase) {
                com.norypt.ashes.engine.shred.ShredPhase.OVERWRITING -> "pass ${p.passIndex} of ${p.passCount}"
                com.norypt.ashes.engine.shred.ShredPhase.VERIFYING -> "verifying"
                com.norypt.ashes.engine.shred.ShredPhase.SCRUBBING -> "scrubbing"
                com.norypt.ashes.engine.shred.ShredPhase.DELETING -> "deleting"
                com.norypt.ashes.engine.shred.ShredPhase.DONE -> "done"
            }
        }
        val builder = Notification.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_ashes)
            .setContentTitle(context.getString(R.string.notif_shredding_title, spec.uris.size))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(action(context, WipeService.ACTION_CANCEL, context.getString(R.string.notif_cancel)))
        if (p != null && p.bytesTotal > 0) builder.setProgress(1000, ((p.bytesDone.toDouble() / p.bytesTotal) * 1000).toInt(), false) else builder.setProgress(0, 0, true)
        return builder.private(context, CHANNEL_PROGRESS).build()
    }

    fun shredResult(context: Context, spec: ShredSpec, results: List<com.norypt.ashes.engine.shred.ShredResult>?): Notification {
        val ok = results?.count { it.status == com.norypt.ashes.engine.shred.ShredStatus.SHREDDED || it.status == com.norypt.ashes.engine.shred.ShredStatus.SHREDDED_WITH_NOTES } ?: 0
        val title = when {
            results == null -> context.getString(R.string.notif_failed_title)
            ok == results.size -> context.getString(R.string.notif_shred_done_title, ok)
            else -> context.getString(R.string.notif_shred_partial_title, ok, results.size)
        }
        return Notification.Builder(context, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_stat_ashes)
            .setContentTitle(title)
            .setContentText(spec.algorithm.name)
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .private(context, CHANNEL_RESULT)
            .build()
    }

    private fun phaseLine(p: Progress): String = when (p.phase) {
        Phase.PREPARING -> "preparing"
        Phase.FILLING -> "filling ${Bytes.human(p.passBytesDone)} of ${Bytes.human(p.passBytesTotal)} · ${Bytes.rate(p.bytesPerSecond)}"
        Phase.CRUMBS -> "claiming the last blocks"
        Phase.NAME_SCRUB -> "scrubbing directory slack"
        Phase.OVERWRITING -> "overwriting ${(p.passFraction * 100).toInt()} % · ${Bytes.rate(p.bytesPerSecond)}"
        Phase.VERIFYING -> "verifying ${(p.passFraction * 100).toInt()} %"
        Phase.RELEASING -> "giving the space back"
        Phase.DONE -> "done"
    }

    /**
     * Details only on an unlocked screen. On the lock screen, and wherever the system shows the
     * public version, all that appears is that Ashes is working or has finished.
     */
    private fun Notification.Builder.private(context: Context, channel: String): Notification.Builder =
        setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(
            Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_ashes)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(context.getString(R.string.notif_public_text))
                .build(),
        )

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, action: String, label: String): Notification.Action {
        val pi = PendingIntent.getService(
            context,
            action.hashCode(),
            Intent(context, WipeService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(null, label, pi).build()
    }
}
