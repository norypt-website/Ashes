package com.norypt.ashes.algorithms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Golden vector: the 35 Gutmann passes, byte for byte, as published in 1996. */
class GutmannTableTest {

    private val expected: List<String?> = listOf(
        null, null, null, null,                           // 1–4 random
        "55", "AA", "92 49 24", "49 24 92", "24 92 49",   // 5–9
        "00", "11", "22", "33", "44", "55", "66", "77",   // 10–17
        "88", "99", "AA", "BB", "CC", "DD", "EE", "FF",   // 18–25
        "92 49 24", "49 24 92", "24 92 49",               // 26–28
        "6D B6 DB", "B6 DB 6D", "DB 6D B6",               // 29–31
        null, null, null, null,                           // 32–35 random
    )

    @Test
    fun hasThirtyFivePasses() {
        assertEquals(35, Gutmann.passes.size)
        assertEquals(35, expected.size)
    }

    @Test
    fun everyPassMatchesThePublishedTable() {
        Gutmann.passes.forEachIndexed { i, pattern ->
            val want = expected[i]
            if (want == null) {
                assertTrue(pattern is PassPattern.Random, "pass ${i + 1} should be random")
            } else {
                assertTrue(pattern is PassPattern.Fixed, "pass ${i + 1} should be fixed")
                assertEquals(want, pattern.hex, "pass ${i + 1}")
            }
        }
    }

    @Test
    fun registryEntryUsesTheTable() {
        val alg = AlgorithmRegistry.byId("gutmann-35")
        assertEquals(35, alg.passCount)
        assertEquals(8, alg.randomPassCount)
        assertEquals(Gutmann.passes, alg.passes.map { it.pattern })
    }
}
