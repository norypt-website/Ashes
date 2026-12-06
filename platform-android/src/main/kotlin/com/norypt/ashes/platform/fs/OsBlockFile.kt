package com.norypt.ashes.platform.fs

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.NoSpaceException
import com.norypt.ashes.platform.fs.Errno.toIo
import java.io.FileDescriptor
import java.io.InterruptedIOException
import java.nio.ByteBuffer

/**
 * A [BlockFile] over a raw descriptor via `android.system.Os`: used for the engine's own files
 * (opened by [AndroidFileSystemPort]) and for user documents (a ParcelFileDescriptor from a
 * DocumentsProvider). [onClose] releases whatever owns the descriptor.
 */
internal class OsBlockFile(private val fd: FileDescriptor, private val onClose: () -> Unit) : BlockFile {

    override val length: Long
        get() = Errno.call { Os.fstat(fd).st_size }

    override fun pwrite(offset: Long, buf: ByteBuffer): Int {
        while (true) {
            try {
                return Os.pwrite(fd, buf, offset)
            } catch (e: ErrnoException) {
                when (e.errno) {
                    OsConstants.EINTR -> continue
                    OsConstants.ENOSPC -> throw NoSpaceException()
                    OsConstants.EDQUOT -> throw NoSpaceException("Disk quota exceeded")
                    else -> throw e.toIo()
                }
            } catch (e: InterruptedIOException) {
                continue
            }
        }
    }

    override fun pread(offset: Long, buf: ByteBuffer): Int {
        while (true) {
            try {
                return Os.pread(fd, buf, offset)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue
                throw e.toIo()
            } catch (e: InterruptedIOException) {
                continue
            }
        }
    }

    override fun fsync() = Errno.call { Os.fsync(fd) }

    /**
     * `posix_fadvise(DONTNEED)` through the native helper, so read-back verification hits the
     * medium instead of the page cache. Callers fsync first: only clean pages can be dropped.
     * Best effort: on a FUSE descriptor the lower filesystem may keep its own cached copy.
     */
    override fun dropCache() {
        NativeIo.dropCache(fd)
    }

    override fun preallocate(length: Long): Boolean =
        try {
            Os.posix_fallocate(fd, 0, length)
            true
        } catch (e: ErrnoException) {
            false
        }

    override fun truncate(length: Long) = Errno.call { Os.ftruncate(fd, length) }

    override fun close() {
        try {
            onClose()
        } catch (e: Exception) {
            // already closed
        }
    }
}
