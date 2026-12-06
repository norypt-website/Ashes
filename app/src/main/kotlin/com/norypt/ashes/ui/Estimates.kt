package com.norypt.ashes.ui

import com.norypt.ashes.engine.job.Phase
import com.norypt.ashes.engine.job.Progress
import com.norypt.ashes.engine.job.VerifyMode

/** Time and wear arithmetic shown before and during a wipe. Honest ranges, not promises. */
object Estimates {
    /** Sustained sequential write of a typical UFS 2 phone; refined live once the job runs. */
    const val ASSUMED_BYTES_PER_SECOND = 300_000_000.0

    /** Program/erase cycles a TLC cell is rated for; the midpoint of the usual 1 000–3 000. */
    private const val RATED_CYCLES = 1500.0

    fun etaMillis(freeBytes: Long, passes: Int, verify: VerifyMode, bytesPerSecond: Double = ASSUMED_BYTES_PER_SECOND): Long {
        val work = freeBytes.toDouble() * passes + verifyBytes(freeBytes, verify)
        return (work / bytesPerSecond * 1000).toLong()
    }

    /** Share of the rated life spent by the cells in the free area: one pass ≈ one cycle. */
    fun wearPercent(passes: Int): Double = passes / RATED_CYCLES * 100.0

    fun wearLabel(passes: Int): String {
        val w = wearPercent(passes)
        return if (w < 0.1) "under 0.1 %" else String.format(java.util.Locale.US, "about %.1f %%", w)
    }

    /** Remaining time from live progress, or null until a rate is known. */
    fun remainingMillis(p: Progress, verify: VerifyMode): Long? {
        // Below 1 KB/s there is no meaningful rate (a stalled or just-started phase).
        if (p.bytesPerSecond < 1024 || p.passBytesTotal <= 0) return null
        val perPass = p.passBytesTotal.toDouble()
        val leftThisPhase = (p.passBytesTotal - p.passBytesDone).coerceAtLeast(0).toDouble()
        val passesLeft = when (p.phase) {
            Phase.VERIFYING, Phase.RELEASING, Phase.DONE -> 0
            else -> (p.passCount - p.passIndex).coerceAtLeast(0)
        }
        val verifyLeft = if (p.phase == Phase.VERIFYING || verify == VerifyMode.NONE) 0.0 else verifyBytes(p.passBytesTotal, verify).toDouble()
        val remaining = leftThisPhase + passesLeft * perPass + verifyLeft
        return (remaining / p.bytesPerSecond * 1000).toLong()
    }

    /** Whole-job fraction in [0, 1] across passes and the verify step. */
    fun overallFraction(p: Progress, verify: VerifyMode): Float {
        val steps = p.passCount + if (verify == VerifyMode.NONE) 0 else 1
        val done = when (p.phase) {
            Phase.PREPARING -> 0f
            Phase.FILLING, Phase.CRUMBS, Phase.NAME_SCRUB, Phase.OVERWRITING -> (p.passIndex - 1) + p.passFraction
            Phase.VERIFYING -> p.passCount + p.passFraction
            Phase.RELEASING, Phase.DONE -> steps.toFloat()
        }
        return (done / steps).coerceIn(0f, 1f)
    }

    private fun verifyBytes(freeBytes: Long, verify: VerifyMode): Long = when (verify) {
        VerifyMode.NONE -> 0
        VerifyMode.SAMPLED -> freeBytes / 50
        VerifyMode.FULL -> freeBytes
    }
}
