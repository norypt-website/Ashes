package com.norypt.ashes.platform.fs

import android.system.ErrnoException
import android.system.OsConstants
import com.norypt.ashes.engine.fs.NoSpaceException
import java.io.IOException

/** Keeps errno in every failure: ENOSPC and EDQUOT become NoSpaceException, the rest keep their name. */
internal object Errno {
    inline fun <T> call(block: () -> T): T =
        try {
            block()
        } catch (e: ErrnoException) {
            throw e.toIo()
        }

    fun ErrnoException.toIo(): IOException = when (errno) {
        OsConstants.ENOSPC -> NoSpaceException()
        OsConstants.EDQUOT -> NoSpaceException("Disk quota exceeded")
        else -> IOException("${OsConstants.errnoName(errno) ?: errno}: $message", this)
    }
}
