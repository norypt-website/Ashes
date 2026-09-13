package com.norypt.ashes.algorithms

/**
 * What one overwrite pass writes.
 *
 * Patterns are data. The engine turns a [Fixed] pattern into a tiled buffer and a [Random]
 * pattern into a keyed cryptographic stream (see `PatternStreams` in :core-engine), so nothing
 * here knows how bytes reach storage.
 */
sealed interface PassPattern {

    /** A short byte sequence (1..8 bytes) repeated across every block of the pass. */
    class Fixed(bytes: ByteArray) : PassPattern {
        val bytes: ByteArray = bytes.copyOf()

        init {
            require(this.bytes.size in 1..8) { "fixed pattern must be 1..8 bytes" }
        }

        /** Upper-case hex, space separated, e.g. `92 49 24`. */
        val hex: String
            get() = bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

        override fun equals(other: Any?): Boolean = other is Fixed && other.bytes.contentEquals(bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
        override fun toString(): String = "Fixed($hex)"

        companion object {
            fun of(vararg values: Int): Fixed = Fixed(ByteArray(values.size) { values[it].toByte() })
        }
    }

    /**
     * Cryptographically random bytes. The engine derives a distinct key per pass and per file
     * from the job's master seed, so a random pass can be regenerated for verification without
     * storing a single byte of it.
     */
    data object Random : PassPattern {
        override fun toString(): String = "Random"
    }
}
