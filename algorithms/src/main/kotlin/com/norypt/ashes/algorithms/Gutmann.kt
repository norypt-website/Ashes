package com.norypt.ashes.algorithms

import com.norypt.ashes.algorithms.PassPattern.Fixed
import com.norypt.ashes.algorithms.PassPattern.Random

/**
 * Peter Gutmann, "Secure Deletion of Data from Magnetic and Solid-State Memory" (USENIX 1996).
 *
 * Passes 1–4 and 32–35 are random. Passes 5–31 are the fixed encodings that targeted MFM and
 * RLL drive electronics of the era; three-byte patterns repeat across the block. Gutmann himself
 * later noted the full sequence is unnecessary on modern drives; on flash it has no effect beyond
 * the first complete overwrite. Offered because customers and compliance regimes ask for it by name.
 */
object Gutmann {
    val passes: List<PassPattern> = buildList {
        repeat(4) { add(Random) }                       // 1–4
        add(Fixed.of(0x55))                             // 5
        add(Fixed.of(0xAA))                             // 6
        add(Fixed.of(0x92, 0x49, 0x24))                 // 7
        add(Fixed.of(0x49, 0x24, 0x92))                 // 8
        add(Fixed.of(0x24, 0x92, 0x49))                 // 9
        for (b in 0x00..0xFF step 0x11) add(Fixed.of(b)) // 10–25: 00 11 22 … FF
        add(Fixed.of(0x92, 0x49, 0x24))                 // 26
        add(Fixed.of(0x49, 0x24, 0x92))                 // 27
        add(Fixed.of(0x24, 0x92, 0x49))                 // 28
        add(Fixed.of(0x6D, 0xB6, 0xDB))                 // 29
        add(Fixed.of(0xB6, 0xDB, 0x6D))                 // 30
        add(Fixed.of(0xDB, 0x6D, 0xB6))                 // 31
        repeat(4) { add(Random) }                       // 32–35
    }
}
