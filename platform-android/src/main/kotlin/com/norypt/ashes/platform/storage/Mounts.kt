package com.norypt.ashes.platform.storage

import java.io.File

/** Reads `/proc/self/mounts`, which every app may read, to name the filesystem under a path. */
object Mounts {

    data class Entry(val device: String, val mountPoint: String, val type: String, val options: String)

    fun read(): List<Entry> =
        try {
            File("/proc/self/mounts").readLines().mapNotNull { line ->
                val p = line.split(' ')
                if (p.size < 4) null else Entry(p[0], unescape(p[1]), p[2], p[3])
            }
        } catch (e: Exception) {
            emptyList()
        }

    /** Longest mount-point prefix of the path's canonical form. */
    fun entryFor(path: File, entries: List<Entry> = read()): Entry? {
        val real = try {
            path.canonicalPath
        } catch (e: Exception) {
            path.absolutePath
        }
        return entries
            .filter { e -> real == e.mountPoint || real.startsWith(e.mountPoint.trimEnd('/') + "/") || e.mountPoint == "/" }
            .maxByOrNull { it.mountPoint.length }
    }

    /**
     * A human label such as `f2fs`, `ext4`, `vfat`, or `fuse over f2fs` for the emulated
     * user-storage view, whose data really lives on the `/data` partition.
     */
    fun describe(path: File): String? {
        val entries = read()
        val e = entryFor(path, entries) ?: return null
        if (e.type == "fuse" || e.type == "sdcardfs") {
            val real = runCatching { path.canonicalPath }.getOrDefault(path.path)
            if (real.startsWith("/storage/emulated") || real.startsWith("/mnt/user")) {
                val data = entries.firstOrNull { it.mountPoint == "/data" }
                if (data != null) return "${e.type} over ${data.type}"
            }
        }
        return e.type
    }

    /** True when the filesystem relocates rewritten data instead of updating it in place. */
    fun isCopyOnWrite(type: String?): Boolean = type != null && (type.contains("f2fs") || type.contains("btrfs"))

    private fun unescape(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 3 < s.length && s.substring(i + 1, i + 4).all { it in '0'..'7' }) {
                sb.append(s.substring(i + 1, i + 4).toInt(8).toChar())
                i += 4
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
