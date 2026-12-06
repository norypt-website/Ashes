package com.norypt.ashes.platform.fs

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.norypt.ashes.engine.fs.BlockFile
import com.norypt.ashes.engine.fs.FileSystemPort
import com.norypt.ashes.engine.fs.SpaceInfo
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The engine's storage port on a real Android filesystem, implemented directly over
 * `android.system.Os` so that every failure keeps its errno. ENOSPC (and EDQUOT) become
 * `NoSpaceException`; everything else is an [IOException] with the errno name in its message.
 *
 * Files are opened with `O_NOFOLLOW`, directories are only ever removed with `rmdir`, and
 * `delete` refuses directories: small belts to go with the guard's braces.
 */
class AndroidFileSystemPort : FileSystemPort {

    override fun space(dir: Path): SpaceInfo = Errno.call {
        val st = Os.statvfs(dir.toString())
        SpaceInfo(availableBytes = st.f_bavail * st.f_frsize, blockSize = st.f_bsize, freeBytes = st.f_bfree * st.f_frsize)
    }

    override fun exists(path: Path): Boolean = File(path.toString()).exists()

    override fun isDirectory(path: Path): Boolean = File(path.toString()).isDirectory

    override fun realPath(path: Path): Path {
        val f = File(path.toString())
        if (!f.exists()) throw FileNotFoundException(path.toString())
        return Paths.get(f.canonicalPath)
    }

    override fun size(path: Path): Long = Errno.call {
        val st = Os.stat(path.toString())
        if (!OsConstants.S_ISREG(st.st_mode)) throw IOException("not a regular file: $path")
        st.st_size
    }

    override fun mkdir(dir: Path) = Errno.call {
        Os.mkdir(dir.toString(), OsConstants.S_IRWXU)
    }

    override fun list(dir: Path): List<Path> {
        val names = File(dir.toString()).list() ?: throw IOException("cannot list $dir")
        return names.map { dir.resolve(it) }
    }

    override fun create(path: Path): BlockFile = Errno.call {
        val fd = Os.open(
            path.toString(),
            OsConstants.O_RDWR or OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW,
            OsConstants.S_IRUSR or OsConstants.S_IWUSR,
        )
        OsBlockFile(fd) { Os.close(fd) }
    }

    override fun open(path: Path): BlockFile = Errno.call {
        val fd = Os.open(path.toString(), OsConstants.O_RDWR or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW, 0)
        OsBlockFile(fd) { Os.close(fd) }
    }

    override fun delete(path: Path) = Errno.call {
        val st = Os.lstat(path.toString())
        if (OsConstants.S_ISDIR(st.st_mode)) throw IOException("refusing to delete a directory: $path")
        Os.remove(path.toString())
    }

    override fun removeDir(dir: Path) = Errno.call {
        val st = Os.lstat(dir.toString())
        if (!OsConstants.S_ISDIR(st.st_mode)) throw IOException("not a directory: $dir")
        Os.remove(dir.toString()) // remove(3) is rmdir(2) for directories: fails unless empty
    }

    override fun fsyncDir(dir: Path) {
        // A directory opens read-only like any file; fsync on that descriptor flushes its entries.
        val fd = try {
            Os.open(dir.toString(), OsConstants.O_RDONLY or OsConstants.O_CLOEXEC, 0)
        } catch (e: ErrnoException) {
            return
        }
        try {
            Os.fsync(fd)
        } catch (e: ErrnoException) {
            // FUSE and FAT volumes may refuse; directory durability is best effort there.
        } finally {
            runCatching { Os.close(fd) }
        }
    }
}
