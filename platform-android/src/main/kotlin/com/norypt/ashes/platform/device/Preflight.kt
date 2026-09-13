package com.norypt.ashes.platform.device

import android.content.Context
import com.norypt.ashes.platform.storage.StorageTarget
import java.io.File
import java.util.UUID

data class PreflightCheck(
    val id: String,
    val title: String,
    val detail: String,
    val ok: Boolean,
    /** A failing blocking check disables Start; a failing advisory one only warns. */
    val blocking: Boolean,
)

data class PreflightReport(val checks: List<PreflightCheck>, val target: StorageTarget) {
    val canStart: Boolean get() = checks.none { it.blocking && !it.ok }
}

/** The checks run before a wipe may start. Pure data out; the UI decides how to show it. */
object Preflight {
    const val MIN_BATTERY_PERCENT = 30

    fun evaluate(context: Context, target: StorageTarget, anotherJobRunning: Boolean): PreflightReport {
        val checks = ArrayList<PreflightCheck>()

        val battery = DeviceSensors.battery(context)
        checks += if (battery == null) {
            PreflightCheck("battery", "Battery", "Battery level unavailable", ok = true, blocking = false)
        } else {
            val ok = battery.charging || battery.percent >= MIN_BATTERY_PERCENT
            PreflightCheck(
                "battery",
                "Battery",
                if (battery.charging) "${battery.percent} %, charging" else "${battery.percent} %, not charging (need $MIN_BATTERY_PERCENT % or a charger)",
                ok = ok,
                blocking = true,
            )
        }

        val thermal = DeviceSensors.thermalStatus(context)
        checks += PreflightCheck(
            "thermal",
            "Temperature",
            DeviceSensors.thermalLabel(thermal),
            ok = thermal < 0 || DeviceSensors.isCoolEnoughToStart(thermal),
            blocking = true,
        )

        checks += PreflightCheck(
            "space",
            "Free space to overwrite",
            if (target.availableBytes > 0) "${Bytes.human(target.availableBytes)} on ${target.label}" else "Nothing free to overwrite",
            ok = target.availableBytes > 0,
            blocking = true,
        )

        val writable = probeWritable(target.baseDir)
        checks += PreflightCheck(
            "writable",
            "Workspace",
            if (writable) "Can write to ${target.baseDir.path}" else "Cannot write to ${target.baseDir.path}",
            ok = writable,
            blocking = true,
        )

        checks += PreflightCheck(
            "single",
            "No other wipe running",
            if (anotherJobRunning) "Another wipe is still running" else "Ready",
            ok = !anotherJobRunning,
            blocking = true,
        )

        checks += PreflightCheck(
            "full-disk",
            "While it runs, the phone will be full",
            "Android will show a storage warning, other apps cannot save, and the system may clear other apps' caches. The space returns the moment the wipe finishes or is cancelled.",
            ok = true,
            blocking = false,
        )

        if (target.copyOnWrite) {
            checks += PreflightCheck(
                "cow",
                "Filesystem: ${target.filesystem}",
                "Copy-on-write filesystem. Free-space wiping works normally; single-file shredding on this volume needs a free-space pass afterwards.",
                ok = true,
                blocking = false,
            )
        }
        return PreflightReport(checks, target)
    }

    private fun probeWritable(dir: File): Boolean {
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val probe = File(dir, ".probe-" + UUID.randomUUID())
        return try {
            probe.writeBytes(ByteArray(64))
            probe.delete()
        } catch (e: Exception) {
            probe.delete()
            false
        }
    }
}

/** Byte formatting shared by pre-flight, progress and reports. */
object Bytes {
    fun human(bytes: Long): String {
        if (bytes < 0) return "?"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var u = 0
        while (v >= 1000 && u < units.size - 1) {
            v /= 1000
            u++
        }
        return if (u == 0) "$bytes B" else String.format(java.util.Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, units[u])
    }

    fun rate(bytesPerSecond: Double): String = human(bytesPerSecond.toLong()) + "/s"

    fun duration(millis: Long): String {
        if (millis < 0) return "?"
        if (millis in 1 until 1000) return "under 1 s"
        val s = millis / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> "${h} h ${m} min"
            m > 0 -> "${m} min ${sec} s"
            else -> "${sec} s"
        }
    }
}
