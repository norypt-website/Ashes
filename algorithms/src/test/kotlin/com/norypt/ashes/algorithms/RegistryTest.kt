package com.norypt.ashes.algorithms

import com.norypt.ashes.algorithms.PassPattern.Fixed
import com.norypt.ashes.algorithms.PassPattern.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RegistryTest {

    private fun patterns(id: String) = AlgorithmRegistry.byId(id).passes.map { it.pattern }

    @Test
    fun idsAreUniqueAndStable() {
        val ids = AlgorithmRegistry.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate ids")
        // Ids appear in certificates; this list may only grow.
        val frozen = listOf(
            "nist-clear", "zero-1", "hmg-is5-base", "hmg-is5-enh", "dod-5220-e", "dod-5220-ece",
            "afssi-5020", "schneier-7", "bsi-vsitr", "rcmp-tssit", "gost-r50739", "gutmann-35",
        )
        assertEquals(frozen, ids)
    }

    @Test
    fun passesAreSequentialFromOne() {
        AlgorithmRegistry.all.forEach { alg ->
            alg.passes.forEachIndexed { i, p -> assertEquals(i + 1, p.index, alg.id) }
            assertTrue(alg.name.isNotBlank() && alg.origin.isNotBlank() && alg.flashNote.isNotBlank(), alg.id)
        }
    }

    @Test
    fun presetsResolveAndCarryTheirPassCounts() {
        assertEquals(1, Preset.ONE_PASS.algorithm.passCount)
        assertEquals(3, Preset.THREE_PASS.algorithm.passCount)
        assertEquals(7, Preset.SEVEN_PASS.algorithm.passCount)
        assertEquals(35, Preset.THIRTY_FIVE_PASS.algorithm.passCount)
        Preset.entries.forEach { assertNotNull(AlgorithmRegistry.find(it.algorithmId), it.name) }
    }

    @Test
    fun goldenVectors() {
        assertEquals(listOf(Random), patterns("nist-clear"))
        assertEquals(listOf(Fixed.of(0x00)), patterns("zero-1"))
        assertEquals(listOf(Fixed.of(0x00)), patterns("hmg-is5-base"))
        assertEquals(listOf(Fixed.of(0x00), Fixed.of(0xFF), Random), patterns("hmg-is5-enh"))
        assertEquals(listOf(Fixed.of(0x00), Fixed.of(0xFF), Random), patterns("dod-5220-e"))
        assertEquals(
            listOf(Fixed.of(0x00), Fixed.of(0xFF), Random, Fixed.of(0x96), Fixed.of(0x00), Fixed.of(0xFF), Random),
            patterns("dod-5220-ece"),
        )
        assertEquals(listOf(Fixed.of(0x00), Fixed.of(0xFF), Random), patterns("afssi-5020"))
        assertEquals(listOf(Fixed.of(0xFF), Fixed.of(0x00)) + List(5) { Random }, patterns("schneier-7"))
        assertEquals(
            listOf(Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0xAA)),
            patterns("bsi-vsitr"),
        )
        assertEquals(
            listOf(Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Random),
            patterns("rcmp-tssit"),
        )
        assertEquals(listOf(Fixed.of(0x00), Random), patterns("gost-r50739"))
    }

    @Test
    fun verificationPolicies() {
        val mandatory = setOf("nist-clear", "hmg-is5-base", "hmg-is5-enh", "dod-5220-e", "dod-5220-ece", "afssi-5020", "rcmp-tssit")
        AlgorithmRegistry.all.forEach { alg ->
            val want = when (alg.id) {
                in mandatory -> VerifyPolicy.MANDATORY_FINAL
                "gutmann-35" -> VerifyPolicy.NONE
                else -> VerifyPolicy.OPTIONAL
            }
            assertEquals(want, alg.verify, alg.id)
        }
    }

    @Test
    fun invalidDefinitionsAreRejected() {
        assertFailsWith<IllegalArgumentException> { AlgorithmRegistry.byId("nope") }
        assertFailsWith<IllegalArgumentException> { Fixed(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { Fixed(ByteArray(9)) }
        assertFailsWith<IllegalArgumentException> {
            WipeAlgorithm("Bad Id", "x", "y", listOf(WipePass(1, Random)), VerifyPolicy.NONE, "n")
        }
        assertFailsWith<IllegalArgumentException> {
            WipeAlgorithm("ok", "x", "y", listOf(WipePass(2, Random)), VerifyPolicy.NONE, "n")
        }
    }

    @Test
    fun fixedPatternEqualityIsByContent() {
        assertEquals(Fixed.of(0x92, 0x49, 0x24), Fixed(byteArrayOf(0x92.toByte(), 0x49, 0x24)))
        assertEquals("92 49 24", Fixed.of(0x92, 0x49, 0x24).hex)
    }
}
