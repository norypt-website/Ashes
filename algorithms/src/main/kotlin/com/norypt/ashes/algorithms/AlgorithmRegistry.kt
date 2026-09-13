package com.norypt.ashes.algorithms

import com.norypt.ashes.algorithms.PassPattern.Fixed
import com.norypt.ashes.algorithms.PassPattern.Random
import com.norypt.ashes.algorithms.VerifyPolicy.MANDATORY_FINAL
import com.norypt.ashes.algorithms.VerifyPolicy.NONE
import com.norypt.ashes.algorithms.VerifyPolicy.OPTIONAL

/** The four quick picks shown first in the method picker. */
enum class Preset(val label: String, val algorithmId: String, val tagline: String) {
    ONE_PASS(
        "1-Pass",
        "nist-clear",
        "Correct for phone storage. Fastest. Verified.",
    ),
    THREE_PASS(
        "3-Pass",
        "hmg-is5-enh",
        "UK government legacy standard (HMG IS5 Enhanced).",
    ),
    SEVEN_PASS(
        "7-Pass",
        "schneier-7",
        "Classic seven passes from Applied Cryptography.",
    ),
    THIRTY_FIVE_PASS(
        "35-Pass",
        "gutmann-35",
        "Maximum passes. Designed for 1990s magnetic disks; no extra effect on flash. Long and wearing.",
    ),
    ;

    val algorithm: WipeAlgorithm get() = AlgorithmRegistry.byId(algorithmId)
}

/**
 * Every standard Ashes can run. Algorithms are data: adding one is an entry here plus a golden
 * test vector in `RegistryTest`. Ids are stable forever because they appear in certificates.
 */
object AlgorithmRegistry {

    private const val FLASH_ONE_PASS =
        "The right choice for flash storage: one complete overwrite plus verification. Extra passes add wear, not security."
    private const val FLASH_LEGACY =
        "Written for magnetic disks. On a phone's flash the passes after the first add wear and time, not security."
    private const val FLASH_LEGACY_LONG =
        "Written for 1990s magnetic disks. On flash, every pass after the first adds wear and hours, not security."

    val all: List<WipeAlgorithm> = listOf(
        WipeAlgorithm.of(
            id = "nist-clear",
            name = "Single pass, random, verified",
            origin = "NIST SP 800-88 Rev. 1, Clear (2014)",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_ONE_PASS,
            patterns = listOf(Random),
        ),
        WipeAlgorithm.of(
            id = "zero-1",
            name = "Single pass, zeros",
            origin = "Common practice",
            verify = OPTIONAL,
            flashNote = "One pass of zeros. Fast; some flash controllers compress or skip all-zero writes, so random is preferred.",
            patterns = listOf(Fixed.of(0x00)),
        ),
        WipeAlgorithm.of(
            id = "hmg-is5-base",
            name = "HMG Infosec Standard 5, Baseline",
            origin = "UK CESG, HMG IS5 (historical)",
            verify = MANDATORY_FINAL,
            flashNote = "One verified pass of zeros. Historical UK government baseline.",
            patterns = listOf(Fixed.of(0x00)),
        ),
        WipeAlgorithm.of(
            id = "hmg-is5-enh",
            name = "HMG Infosec Standard 5, Enhanced",
            origin = "UK CESG, HMG IS5 (historical)",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(Fixed.of(0x00), Fixed.of(0xFF), Random),
        ),
        WipeAlgorithm.of(
            id = "dod-5220-e",
            name = "DoD 5220.22-M (E), 3-pass",
            origin = "US NISPOM 1995 convention; the 2006 NISPOM no longer specifies overwrite patterns",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(Fixed.of(0x00), Fixed.of(0xFF), Random),
        ),
        WipeAlgorithm.of(
            id = "dod-5220-ece",
            name = "DoD 5220.22-M (ECE), 7-pass",
            origin = "Industry convention named after DoD 5220.22-M",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(
                Fixed.of(0x00), Fixed.of(0xFF), Random,
                Fixed.of(0x96),
                Fixed.of(0x00), Fixed.of(0xFF), Random,
            ),
        ),
        WipeAlgorithm.of(
            id = "afssi-5020",
            name = "US Air Force AFSSI-5020",
            origin = "AFSSI-5020 (1996)",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(Fixed.of(0x00), Fixed.of(0xFF), Random),
        ),
        WipeAlgorithm.of(
            id = "schneier-7",
            name = "Bruce Schneier, 7-pass",
            origin = "Applied Cryptography, 2nd ed. (1996)",
            verify = OPTIONAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(Fixed.of(0xFF), Fixed.of(0x00), Random, Random, Random, Random, Random),
        ),
        WipeAlgorithm.of(
            id = "bsi-vsitr",
            name = "German BSI VSITR",
            origin = "Bundesamt für Sicherheit in der Informationstechnik",
            verify = OPTIONAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(
                Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF),
                Fixed.of(0xAA),
            ),
        ),
        WipeAlgorithm.of(
            id = "rcmp-tssit",
            name = "Canadian RCMP TSSIT OPS-II",
            origin = "Royal Canadian Mounted Police, TSSIT OPS-II",
            verify = MANDATORY_FINAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(
                Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF), Fixed.of(0x00), Fixed.of(0xFF),
                Random,
            ),
        ),
        WipeAlgorithm.of(
            id = "gost-r50739",
            name = "Russian GOST R 50739-95",
            origin = "GOST R 50739-95",
            verify = OPTIONAL,
            flashNote = FLASH_LEGACY,
            patterns = listOf(Fixed.of(0x00), Random),
        ),
        WipeAlgorithm.of(
            id = "gutmann-35",
            name = "Peter Gutmann, 35-pass",
            origin = "Gutmann, USENIX Security 1996",
            verify = NONE,
            flashNote = FLASH_LEGACY_LONG,
            patterns = Gutmann.passes,
        ),
    )

    private val byId: Map<String, WipeAlgorithm> = all.associateBy { it.id }

    fun byId(id: String): WipeAlgorithm =
        byId[id] ?: throw IllegalArgumentException("unknown algorithm id: $id")

    fun find(id: String): WipeAlgorithm? = byId[id]

    /** Ids belonging to the four quick presets, in preset order. */
    val presetIds: List<String> = Preset.entries.map { it.algorithmId }
}
