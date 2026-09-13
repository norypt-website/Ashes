package com.norypt.ashes.engine.pattern

/** Byte-array comparison with a whole-array fast path; the hot loop of verification. */
object ByteCompare {
    /** Mismatched bytes among the first [n] of both arrays. */
    fun countMismatch(a: ByteArray, b: ByteArray, n: Int): Long {
        if (n <= 0) return 0
        if (n == a.size && n == b.size && java.util.Arrays.equals(a, b)) return 0
        var bad = 0L
        var i = 0
        while (i < n) {
            if (a[i] != b[i]) bad++
            i++
        }
        return bad
    }
}
