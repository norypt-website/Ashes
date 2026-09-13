package com.norypt.ashes.engine.job

enum class Phase {
    PREPARING,
    FILLING,
    CRUMBS,
    NAME_SCRUB,
    OVERWRITING,
    VERIFYING,
    RELEASING,
    DONE,
}

/** A snapshot for the UI and the notification. Emitted at most a few times per second. */
data class Progress(
    val phase: Phase,
    val passIndex: Int,
    val passCount: Int,
    /** Bytes handled so far in the current phase of the current pass (written, or read when verifying). */
    val passBytesDone: Long,
    /** Best estimate of the phase total; 0 when unknown. */
    val passBytesTotal: Long,
    val totalBytesWritten: Long,
    val filesCreated: Int,
    val bytesPerSecond: Double,
    val elapsedMillis: Long,
    val paused: Boolean,
    val detail: String = "",
) {
    val passFraction: Float
        get() = if (passBytesTotal <= 0) 0f else (passBytesDone.toDouble() / passBytesTotal).coerceIn(0.0, 1.0).toFloat()
}
