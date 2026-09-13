package com.norypt.ashes.algorithms

/** What a standard says about reading the final pass back. */
enum class VerifyPolicy {
    /** The standard requires verification; the UI keeps it on and locked. */
    MANDATORY_FINAL,

    /** The standard allows it; on by default. */
    OPTIONAL,

    /** The standard specifies none; off by default, still available. */
    NONE,
}

/** One pass of an algorithm. [index] is 1-based and sequential within the algorithm. */
data class WipePass(val index: Int, val pattern: PassPattern) {
    init {
        require(index >= 1) { "pass index is 1-based" }
    }
}

/**
 * A sanitisation standard expressed as data.
 *
 * @property id stable machine identifier used in reports and job records; never renamed.
 * @property name display name.
 * @property origin who published it and when, for the certificate.
 * @property passes the ordered pass list.
 * @property verify what the standard says about read-back verification.
 * @property flashNote the honest one-liner shown in the picker about the effect on NAND flash.
 */
data class WipeAlgorithm(
    val id: String,
    val name: String,
    val origin: String,
    val passes: List<WipePass>,
    val verify: VerifyPolicy,
    val flashNote: String,
) {
    init {
        require(ID_PATTERN.matches(id)) { "algorithm id must be lower-case kebab: $id" }
        require(passes.isNotEmpty()) { "algorithm needs at least one pass" }
        passes.forEachIndexed { i, p ->
            require(p.index == i + 1) { "pass indices must be 1..n in order (got ${p.index} at $i)" }
        }
    }

    val passCount: Int get() = passes.size
    val randomPassCount: Int get() = passes.count { it.pattern is PassPattern.Random }

    companion object {
        private val ID_PATTERN = Regex("[a-z0-9]+(-[a-z0-9]+)*")

        fun of(
            id: String,
            name: String,
            origin: String,
            verify: VerifyPolicy,
            flashNote: String,
            patterns: List<PassPattern>,
        ): WipeAlgorithm = WipeAlgorithm(
            id = id,
            name = name,
            origin = origin,
            passes = patterns.mapIndexed { i, p -> WipePass(i + 1, p) },
            verify = verify,
            flashNote = flashNote,
        )
    }
}
