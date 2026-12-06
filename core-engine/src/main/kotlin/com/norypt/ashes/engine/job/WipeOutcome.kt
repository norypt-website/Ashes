package com.norypt.ashes.engine.job

import java.util.UUID

enum class OutcomeStatus {
    COMPLETED,

    /** Finished, but something needs the user's attention: a verify mismatch, a skipped step, a leftover. */
    COMPLETED_WITH_WARNINGS,
    CANCELLED,
    FAILED,
}

/** Why the fill stopped creating files. Only [NO_SPACE] means the free space was fully claimed. */
enum class FillStop {
    NO_SPACE,
    CAP_REACHED,
    NOT_RUN,
}

data class PassStats(
    val index: Int,
    val patternLabel: String,
    val bytesWritten: Long,
    val durationMillis: Long,
    val filesTouched: Int,
    /** Files created during this pass because space freed up meanwhile (later passes only). */
    val topUpFiles: Int,
    val topUpBytes: Long,
)

data class VerifyStats(
    val mode: VerifyMode,
    val bytesCompared: Long,
    val mismatchedBytes: Long,
    val filesWithMismatch: Int,
    val durationMillis: Long = 0,
) {
    val passed: Boolean get() = mismatchedBytes == 0L && filesWithMismatch == 0
}

/** Everything the report needs. Built once, after release. */
data class WipeOutcome(
    val jobId: UUID,
    val volumeLabel: String,
    val algorithmId: String,
    val algorithmName: String,
    val passCount: Int,
    val status: OutcomeStatus,
    val fillStop: FillStop,
    val bytesFilled: Long,
    val fillFiles: Int,
    val crumbFiles: Int,
    val crumbBytes: Long,
    val nameScrubFiles: Int,
    /** Bytes claimed after the first fill because space was freed while the device was full. */
    val settleBytes: Long = 0,
    /**
     * Free blocks reserved for privileged processes when the fill ended (`f_bfree - f_bavail`).
     * No app can write there, so deleted data in those blocks is beyond this wipe's reach.
     */
    val reservedBytesUnreachable: Long = 0,
    val totalBytesWritten: Long,
    val passes: List<PassStats>,
    val verify: VerifyStats?,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val warnings: List<String>,
    val error: String?,
) {
    val durationMillis: Long get() = endedAtMillis - startedAtMillis
    val freeSpaceFullyClaimed: Boolean get() = fillStop == FillStop.NO_SPACE
}
