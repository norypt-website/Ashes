package com.norypt.ashes.engine

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.extension
import kotlin.io.path.readLines
import kotlin.streams.toList
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Architecture boundary: the engine and the algorithm tables must stay pure JVM. Everything that
 * talks to Android lives in :platform-android behind FileSystemPort. This scans the sources on
 * disk (the build declares them as task inputs so the check re-runs when they change).
 */
class NoAndroidImportsTest {

    private val forbidden = Regex("""^\s*import\s+(android|androidx|com\.android|dalvik)\.""")

    private val roots: List<Path> = listOf(
        Paths.get("src/main/kotlin"),
        Paths.get("../algorithms/src/main/kotlin"),
    )

    @Test
    fun pureModulesNeverImportAndroid() {
        val violations = ArrayList<String>()
        var scanned = 0
        for (root in roots) {
            assertTrue(Files.isDirectory(root), "source root missing: ${root.toAbsolutePath()}")
            val files = Files.walk(root).use { s -> s.filter { Files.isRegularFile(it) && it.extension == "kt" }.toList() }
            for (f in files) {
                scanned++
                f.readLines().forEachIndexed { i, line ->
                    if (forbidden.containsMatchIn(line)) violations += "$f:${i + 1}: $line"
                }
            }
        }
        assertTrue(scanned >= 10, "expected to scan the engine and algorithm sources, scanned $scanned files")
        assertTrue(violations.isEmpty(), "Android imports in pure modules:\n" + violations.joinToString("\n"))
    }
}
