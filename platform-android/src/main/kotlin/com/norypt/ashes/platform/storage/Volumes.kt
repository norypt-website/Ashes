package com.norypt.ashes.platform.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import java.io.File

/** One place a wipe can run: a directory this app owns on a mounted volume. */
data class StorageTarget(
    val id: String,
    val label: String,
    /** The app-owned directory the engine will create its workspace in. */
    val baseDir: File,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val totalBytes: Long,
    val availableBytes: Long,
    val filesystem: String?,
) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0)
    val copyOnWrite: Boolean get() = Mounts.isCopyOnWrite(filesystem)
}

/**
 * Finds every volume we can write to.
 *
 * Internal storage is reached through the app's private `filesDir`, a direct kernel path on the
 * `/data` partition rather than the FUSE view under `/storage/emulated/0`: same free-space pool,
 * faster, and errno-accurate. Removable and adopted cards come from `getExternalFilesDirs`.
 * The Phase 2 shared-pool probe will merge any two directories that turn out to share a partition.
 */
object Volumes {
    const val INTERNAL_ID = "internal"
    private const val SUBDIR = "ashes"

    fun discover(context: Context): List<StorageTarget> {
        val out = ArrayList<StorageTarget>()
        out += describe(INTERNAL_ID, "Internal storage", File(context.filesDir, SUBDIR), primary = true, removable = false)

        val sm = context.getSystemService(StorageManager::class.java)
        context.getExternalFilesDirs(null).forEachIndexed { i, dir ->
            if (dir == null || i == 0) return@forEachIndexed // index 0 is the emulated view of /data
            if (Environment.getExternalStorageState(dir) != Environment.MEDIA_MOUNTED) return@forEachIndexed
            val volume = runCatching { sm?.getStorageVolume(dir) }.getOrNull()
            val label = volume?.getDescription(context)?.takeIf { it.isNotBlank() } ?: "SD card"
            val id = volume?.uuid ?: "external-$i"
            out += describe(id, label, File(dir, SUBDIR), primary = false, removable = volume?.isRemovable ?: true)
        }
        return out
    }

    fun find(context: Context, id: String): StorageTarget? = discover(context).firstOrNull { it.id == id }

    private fun describe(id: String, label: String, baseDir: File, primary: Boolean, removable: Boolean): StorageTarget {
        baseDir.mkdirs()
        val stat = StatFs(baseDir.path)
        return StorageTarget(
            id = id,
            label = label,
            baseDir = baseDir,
            isPrimary = primary,
            isRemovable = removable,
            totalBytes = stat.totalBytes,
            availableBytes = stat.availableBytes,
            filesystem = Mounts.describe(baseDir),
        )
    }
}
