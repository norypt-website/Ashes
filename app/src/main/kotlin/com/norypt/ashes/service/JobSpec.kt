package com.norypt.ashes.service

import android.content.Intent
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.job.VerifyMode
import java.util.UUID

/** Everything needed to start a wipe, small enough to ride in an Intent. */
data class JobSpec(
    val jobId: UUID,
    val targetId: String,
    val targetLabel: String,
    val algorithmId: String,
    val verify: VerifyMode,
    /** Developer cap; null in normal use. See WipeOptions.maxFillBytes. */
    val maxFillBytes: Long?,
    val keepScreenOn: Boolean,
) {
    val algorithm get() = AlgorithmRegistry.byId(algorithmId)

    fun writeTo(intent: Intent): Intent = intent
        .putExtra(EXTRA_JOB_ID, jobId.toString())
        .putExtra(EXTRA_TARGET, targetId)
        .putExtra(EXTRA_TARGET_LABEL, targetLabel)
        .putExtra(EXTRA_ALGORITHM, algorithmId)
        .putExtra(EXTRA_VERIFY, verify.name)
        .putExtra(EXTRA_MAX_FILL, maxFillBytes ?: -1L)
        .putExtra(EXTRA_KEEP_SCREEN_ON, keepScreenOn)

    companion object {
        const val EXTRA_JOB_ID = "jobId"
        const val EXTRA_TARGET = "target"
        const val EXTRA_TARGET_LABEL = "targetLabel"
        const val EXTRA_ALGORITHM = "algorithm"
        const val EXTRA_VERIFY = "verify"
        const val EXTRA_MAX_FILL = "maxFill"
        const val EXTRA_KEEP_SCREEN_ON = "keepScreenOn"

        /**
         * Lenient: only the algorithm is required, so a shell can start a test wipe with
         * `am start-foreground-service … --es algorithm nist-clear --el maxFill 2147483648`.
         */
        fun fromIntent(intent: Intent): JobSpec? {
            val algorithmId = intent.getStringExtra(EXTRA_ALGORITHM) ?: return null
            if (AlgorithmRegistry.find(algorithmId) == null) return null
            val verify = intent.getStringExtra(EXTRA_VERIFY)?.let { runCatching { VerifyMode.valueOf(it) }.getOrNull() }
                ?: VerifyMode.FULL
            val maxFill = intent.getLongExtra(EXTRA_MAX_FILL, -1L).takeIf { it > 0 }
            return JobSpec(
                jobId = intent.getStringExtra(EXTRA_JOB_ID)?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: UUID.randomUUID(),
                targetId = intent.getStringExtra(EXTRA_TARGET) ?: "internal",
                targetLabel = intent.getStringExtra(EXTRA_TARGET_LABEL) ?: "Internal storage",
                algorithmId = algorithmId,
                verify = verify,
                maxFillBytes = maxFill,
                keepScreenOn = intent.getBooleanExtra(EXTRA_KEEP_SCREEN_ON, false),
            )
        }
    }
}
