package com.norypt.ashes.service

import android.content.Intent
import android.net.Uri
import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.engine.job.VerifyMode
import java.util.UUID

/** A file-shredding job: the documents the user picked, the method, and whether the volume is copy-on-write. */
data class ShredSpec(
    val jobId: UUID,
    val uris: List<Uri>,
    val names: List<String>,
    val totalBytes: Long,
    val algorithmId: String,
    val verify: VerifyMode,
    /** True when files live on a copy-on-write volume: a free-space pass is recommended afterwards. */
    val recommendFreeSpacePass: Boolean,
) {
    val algorithm get() = AlgorithmRegistry.byId(algorithmId)

    fun writeTo(intent: Intent): Intent = intent
        .setAction(WipeService.ACTION_SHRED)
        .putExtra(EXTRA_JOB_ID, jobId.toString())
        .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map { it.toString() }))
        .putStringArrayListExtra(EXTRA_NAMES, ArrayList(names))
        .putExtra(EXTRA_TOTAL, totalBytes)
        .putExtra(EXTRA_ALGORITHM, algorithmId)
        .putExtra(EXTRA_VERIFY, verify.name)
        .putExtra(EXTRA_COW, recommendFreeSpacePass)

    companion object {
        const val EXTRA_JOB_ID = "shredJobId"
        const val EXTRA_URIS = "shredUris"
        const val EXTRA_NAMES = "shredNames"
        const val EXTRA_TOTAL = "shredTotal"
        const val EXTRA_ALGORITHM = "shredAlgorithm"
        const val EXTRA_VERIFY = "shredVerify"
        const val EXTRA_COW = "shredCow"

        fun fromIntent(intent: Intent): ShredSpec? {
            // The extras carry the list; a bare data URI is accepted too, which is how a shell test
            // starts a one-file shred with `am … -d <document uri> --grant-write-uri-permission`.
            val uris = intent.getStringArrayListExtra(EXTRA_URIS)?.map(Uri::parse)
                ?: intent.data?.let { listOf(it) }
                ?: return null
            if (uris.isEmpty()) return null
            val algorithmId = intent.getStringExtra(EXTRA_ALGORITHM) ?: return null
            if (AlgorithmRegistry.find(algorithmId) == null) return null
            val names = intent.getStringArrayListExtra(EXTRA_NAMES)?.toList() ?: uris.map { it.lastPathSegment ?: "file" }
            return ShredSpec(
                jobId = intent.getStringExtra(EXTRA_JOB_ID)?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: UUID.randomUUID(),
                uris = uris,
                names = names,
                totalBytes = intent.getLongExtra(EXTRA_TOTAL, 0L),
                algorithmId = algorithmId,
                verify = intent.getStringExtra(EXTRA_VERIFY)?.let { runCatching { VerifyMode.valueOf(it) }.getOrNull() } ?: VerifyMode.FULL,
                recommendFreeSpacePass = intent.getBooleanExtra(EXTRA_COW, false),
            )
        }
    }
}
