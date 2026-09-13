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
     * Intentionally a no-op for now. `posix_fadvise(DONTNEED)` is not part of the public
     * `android.system.Os` surface and there is no public O_DIRECT, so the page cache keeps
     * recently written pages until memory pressure evicts them. A wipe writes far more than the
     * device has RAM, so everything but the tail has been evicted by the time it is read back.
     * An NDK helper calling posix_fadvise is planned so verification always hits the medium.
     */
    override fun dropCache() {}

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
