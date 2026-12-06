package com.norypt.ashes.platform.fs

import android.os.ParcelFileDescriptor
import java.io.FileDescriptor

/**
 * The native helper in `src/main/cpp`: `posix_fadvise(POSIX_FADV_DONTNEED)`, the one storage
 * call `android.system.Os` does not expose. Loading is lazy and failure-tolerant: if the library
 * is missing (a stripped build, an exotic ABI) every call reports false and the caller carries
 * on, exactly as before the helper existed.
 */
internal object NativeIo {
    private val loaded: Boolean by lazy {
        try {
            System.loadLibrary("ashes_io")
            true
        } catch (e: Throwable) {
            false
        }
    }

    @JvmStatic
    private external fun fadviseDontNeed(fd: Int): Int

    /**
     * Asks the kernel to drop the cached pages of the file behind [fd]. Only clean pages can be
     * dropped, so call it after `fsync`. Returns true when the kernel accepted the advice.
     *
     * The descriptor's integer is reached through a short-lived `dup`, the only public route
     * from a [FileDescriptor] to its number; advice applies to the file, so the duplicate is as
     * good as the original.
     */
    fun dropCache(fd: FileDescriptor): Boolean {
        if (!loaded) return false
        return try {
            ParcelFileDescriptor.dup(fd).use { dup -> fadviseDontNeed(dup.fd) == 0 }
        } catch (e: Throwable) {
            false
        }
    }
}
