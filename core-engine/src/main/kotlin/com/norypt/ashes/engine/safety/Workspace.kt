package com.norypt.ashes.engine.safety

import java.nio.file.Path
import java.util.UUID

/**
 * Naming rules for everything the engine creates. Names are deterministic so that recovery can
 * identify our files from the directory alone, without a journal.
 */
object Workspace {
    const val DIR_PREFIX = ".ashes-ws-"
    const val NAMES_DIR = "names"
    const val JOURNAL = "journal.bin"
    const val NOMEDIA = ".nomedia"

    val DIR_NAME: Regex = Regex("""^\.ashes-ws-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$""")
    val FILL_NAME: Regex = Regex("""^fill-\d{6}\.shred$""")
    val CRUMB_NAME: Regex = Regex("""^crumb-\d{6}\.shred$""")
    val SCRUB_NAME: Regex = Regex("""^n-[A-Za-z0-9_-]{120,250}$""")

    fun dir(baseDir: Path, jobId: UUID): Path = baseDir.resolve(DIR_PREFIX + jobId.toString())

    fun fillName(index: Int): String = "fill-%06d.shred".format(index)
    fun crumbName(index: Int): String = "crumb-%06d.shred".format(index)

    fun parseJobId(dirName: String): UUID? =
        DIR_NAME.matchEntire(dirName)?.groupValues?.get(1)?.let { runCatching { UUID.fromString(it) }.getOrNull() }
}
