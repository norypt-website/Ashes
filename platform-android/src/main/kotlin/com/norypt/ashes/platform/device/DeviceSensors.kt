package com.norypt.ashes.platform.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

data class BatteryState(val percent: Int, val charging: Boolean)

/** Battery and thermal readings used by pre-flight and by the running job. */
object DeviceSensors {

    fun battery(context: Context): BatteryState? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryState((level * 100) / scale, charging)
    }

    /** `PowerManager.THERMAL_STATUS_*`, or -1 when the platform cannot say (below Android 10). */
    fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        val pm = context.getSystemService(PowerManager::class.java) ?: return -1
        return runCatching { pm.currentThermalStatus }.getOrDefault(-1)
    }

    fun thermalLabel(status: Int): String = when (status) {
        -1 -> "not reported by this device"
        PowerManager.THERMAL_STATUS_NONE -> "normal"
        PowerManager.THERMAL_STATUS_LIGHT -> "light throttling"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate throttling"
        PowerManager.THERMAL_STATUS_SEVERE -> "severe throttling"
        PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown imminent"
        else -> "unknown ($status)"
    }

    /** Pause threshold while running: severe or worse. */
    fun isTooHotToWrite(status: Int): Boolean = status >= PowerManager.THERMAL_STATUS_SEVERE

    /** Start threshold: moderate or better. */
    fun isCoolEnoughToStart(status: Int): Boolean = status <= PowerManager.THERMAL_STATUS_MODERATE
}
