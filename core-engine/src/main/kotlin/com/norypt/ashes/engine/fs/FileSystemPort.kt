package com.norypt.ashes.engine.fs

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path

/** The device is full: nothing more could be written at this position. */
class NoSpaceException(message: String = "No space left on device") : IOException(message)

/**
 * Free space as seen by an unprivileged process ([availableBytes], statvfs `f_bavail`), the
 * filesystem block size, and the free space including blocks reserved for privileged processes
 * ([freeBytes], `f_bfree`). The difference is space an app can never write to, so a free-space
 * wipe cannot cover it; the outcome reports it instead of pretending otherwise.
 */
data class SpaceInfo(val availableBytes: Long, val blockSize: Long, val freeBytes: Long = availableBytes) {
    val reservedBytes: Long get() = (freeBytes - availableBytes).coerceAtLeast(0)
}

/**
 * Everything the engine may do to storage. This is the only seam between the pure engine and a
 * real filesystem, and it is deliberately small: there is no "list arbitrary directory", no
 * "open any file for reading", no rename. The engine can only work inside the workspace it
 * created, and the Android implementation is a thin errno-preserving wrapper around
 * `android.system.Os`, so an ENOSPC is an ENOSPC and never a guessed IOException.
 */
interface FileSystemPort {
    fun space(dir: Path): SpaceInfo
    fun exists(path: Path): Boolean
    fun isDirectory(path: Path): Boolean

    /** Canonical path with every symlink resolved. Throws [IOException] when it does not exist. */
    fun realPath(path: Path): Path

    /** Length of a regular file in bytes. Throws [IOException] if it is missing or not a file. */
    fun size(path: Path): Long

    /** Creates one directory level. Fails if it already exists. */
    fun mkdir(dir: Path)

    /** Absolute paths of the direct children of [dir]. */
    fun list(dir: Path): List<Path>

    /** `O_RDWR | O_CREAT | O_EXCL`: fails if the file exists. May throw [NoSpaceException]. */
    fun create(path: Path): BlockFile

    /** Opens an existing regular file read-write. */
    fun open(path: Path): BlockFile

    /** Unlinks a file (or a symlink itself, never its target). */
    fun delete(path: Path)

    /** Removes an empty directory. Fails if it is not empty. */
    fun removeDir(dir: Path)

    /** Makes the directory's entries durable. */
    fun fsyncDir(dir: Path)
}

/** An open file. Offsets are explicit so callers never depend on a shared position. */
interface BlockFile : Closeable {
    val length: Long

    /**
     * Writes from [buf]'s position up to its limit at [offset]. Returns the count written, which
     * may be less than requested. Throws [NoSpaceException] when nothing could be written because
     * the device is full, and [IOException] for any other failure.
     */
    fun pwrite(offset: Long, buf: ByteBuffer): Int

    /** Reads into [buf] at [offset]. Returns the count read, or 0 at end of file. */
    fun pread(offset: Long, buf: ByteBuffer): Int

    fun fsync()

    /** Asks the kernel to drop this file's cached pages. Best effort; never throws. */
    fun dropCache()

    /** Reserves [length] bytes (fallocate). Returns false when the filesystem cannot; best effort. */
    fun preallocate(length: Long): Boolean

    fun truncate(length: Long)
}

/** Writes the whole buffer at [offset], looping over partial writes. Returns bytes written. */
@Throws(IOException::class)
fun BlockFile.pwriteFully(offset: Long, buf: ByteBuffer): Int {
    var off = offset
    var total = 0
    while (buf.hasRemaining()) {
        val n = pwrite(off, buf)
        if (n <= 0) throw IOException("short write returned $n")
        off += n
        total += n
    }
    return total
}

/** Reads until the buffer is full or end of file. Returns bytes read. */
@Throws(IOException::class)
fun BlockFile.preadFully(offset: Long, buf: ByteBuffer): Int {
    var off = offset
    var total = 0
    while (buf.hasRemaining()) {
        val n = pread(off, buf)
        if (n <= 0) break
        off += n
        total += n
    }
    return total
}
