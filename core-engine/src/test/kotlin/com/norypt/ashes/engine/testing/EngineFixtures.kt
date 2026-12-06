package com.norypt.ashes.engine.testing

import com.norypt.ashes.algorithms.AlgorithmRegistry
import com.norypt.ashes.algorithms.PassPattern
import com.norypt.ashes.algorithms.VerifyPolicy
import com.norypt.ashes.algorithms.WipeAlgorithm
import com.norypt.ashes.engine.job.VerifyMode
import com.norypt.ashes.engine.job.WipeJob
import com.norypt.ashes.engine.job.WipeOptions
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

/** Shared shapes for engine tests: a small disk, a few user files, a shrunken engine. */
object EngineFixtures {
    val volume: Path = Paths.get("/vol")
    val appDir: Path = volume.resolve("app")
    val userDir: Path = volume.resolve("user")

    const val MIB = 1024L * 1024L
    const val KIB = 1024L

    fun fs(capacity: Long = 8 * MIB, maxEntriesPerDir: Int = Int.MAX_VALUE, seed: Long = 7, entriesNeedSpace: Boolean = false): InMemoryFileSystem =
        InMemoryFileSystem(capacity, blockSize = 4096, maxEntriesPerDir = maxEntriesPerDir, seed = seed, entriesNeedSpace = entriesNeedSpace).also {
            it.mkdirs(appDir)
            it.mkdirs(appDir.resolve("cache"))
            it.mkdirs(userDir.resolve("DCIM"))
            it.putFile(userDir.resolve("notes.txt"), "keep me".repeat(300).toByteArray())
            it.putFile(userDir.resolve("DCIM").resolve("IMG_0001.jpg"), ByteArray(300 * 1024) { (it * 31).toByte() })
            it.putFile(appDir.resolve("cache").resolve("settings.json"), "{\"theme\":\"dark\"}".toByteArray())
            it.putFile(appDir.resolve("history.db"), ByteArray(20 * 1024) { 0x42 })
        }

    fun options(
        chunk: Long = 256 * KIB,
        maxFillBytes: Long? = null,
        nameScrubFiles: Int = 300,
        crumbs: Boolean = true,
        nameScrub: Boolean = true,
    ): WipeOptions = WipeOptions(
        chunkBytes = chunk,
        bufferBytes = 64 * 1024,
        crumbs = crumbs,
        crumbTiers = listOf(64 * KIB, 4 * KIB, 512, 64),
        crumbsPerTier = 32,
        nameScrub = nameScrub,
        nameScrubFiles = nameScrubFiles,
        nameLength = 120,
        sampleEvery = 4,
        journalCapacity = 64 * KIB,
        maxFillBytes = maxFillBytes,
    )

    fun job(
        algorithm: WipeAlgorithm = AlgorithmRegistry.byId("zero-1"),
        verify: VerifyMode = VerifyMode.FULL,
        options: WipeOptions = options(),
        id: UUID = UUID.randomUUID(),
    ): WipeJob = WipeJob(id, appDir, "Test volume", algorithm, verify, options)

    /** Two fixed passes so the final content is checkable byte for byte. */
    val twoPassZeroThenAA: WipeAlgorithm = WipeAlgorithm.of(
        id = "test-00-aa",
        name = "test",
        origin = "test",
        verify = VerifyPolicy.OPTIONAL,
        flashNote = "test",
        patterns = listOf(PassPattern.Fixed.of(0x00), PassPattern.Fixed.of(0xAA)),
    )
}
