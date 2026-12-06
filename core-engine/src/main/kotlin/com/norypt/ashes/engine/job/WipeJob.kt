package com.norypt.ashes.engine.job

import com.norypt.ashes.algorithms.WipeAlgorithm
import java.nio.file.Path
import java.util.UUID

/** How much of the final pass is read back. */
enum class VerifyMode {
    NONE,

    /** Every [WipeOptions.sampleEvery]-th buffer plus the last buffer of every file. */
    SAMPLED,

    /** Every byte. */
    FULL,
}

/**
 * Engine tuning. Production callers use the defaults. Tests shrink everything.
 *
 * @property maxFillBytes DEVELOPER CAP. Stops the fill after this many bytes even when space
 *   remains, and disables crumbs, name scrub and top-up because they would then fill the disk
 *   anyway. The result is a partial wipe and is reported as such. Never exposed in release builds.
 */
data class WipeOptions(
    val chunkBytes: Long? = null,
    val bufferBytes: Int = 16 * 1024 * 1024,
    val crumbs: Boolean = true,
    val crumbTiers: List<Long> = listOf(1L shl 20, 64L shl 10, 4096L, 512L, 64L),
    val crumbsPerTier: Int = 4096,
    val nameScrub: Boolean = true,
    val nameScrubFiles: Int = 50_000,
    val nameLength: Int = 200,
    val topUpOnLaterPasses: Boolean = true,
    /**
     * Rounds of "settle" after pass 1: if space became free while the device was full (Android
     * trims app caches under storage pressure, other apps delete files), fill and crumb it too.
     */
    val settleRounds: Int = 3,
    val sampleEvery: Int = 50,
    val journalCapacity: Long = 4L shl 20,
    val maxFillBytes: Long? = null,
) {
    init {
        require(bufferBytes >= 4096) { "buffer too small" }
        require(crumbTiers.all { it >= 64 }) { "a crumb must hold at least the 64-byte header" }
        require(crumbTiers.zipWithNext().all { (a, b) -> a > b }) { "crumb tiers must descend" }
        require(nameLength in 120..250) { "scrub name length must be 120..250" }
        require(sampleEvery >= 1)
        require(settleRounds >= 0)
        require(chunkBytes == null || chunkBytes >= 64) { "chunk must hold the header" }
        require(maxFillBytes == null || maxFillBytes >= 64)
    }
}

/**
 * One free-space wipe of one volume.
 *
 * @property baseDir a directory this app owns on the target volume (its private files dir). The
 *   engine creates its workspace inside it and never touches anything else in it.
 */
data class WipeJob(
    val id: UUID,
    val baseDir: Path,
    val volumeLabel: String,
    val algorithm: WipeAlgorithm,
    val verify: VerifyMode,
    val options: WipeOptions = WipeOptions(),
)
