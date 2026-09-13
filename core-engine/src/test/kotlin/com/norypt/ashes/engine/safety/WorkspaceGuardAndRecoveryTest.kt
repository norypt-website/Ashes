package com.norypt.ashes.engine.safety

import com.norypt.ashes.engine.pattern.FileKind
import com.norypt.ashes.engine.testing.EngineFixtures
import com.norypt.ashes.engine.testing.InMemoryFileSystem
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspaceGuardAndRecoveryTest {

    private val fs: InMemoryFileSystem = EngineFixtures.fs()
    private val jobId: UUID = UUID.randomUUID()
    private val ws: Path = Workspace.dir(EngineFixtures.appDir, jobId).also { fs.mkdirs(it) }
    private val guard = WorkspaceGuard(fs, ws, jobId)

    private fun header(id: UUID = jobId, index: Int = 1, kind: FileKind = FileKind.FILL) =
        FillHeader(id, index, kind, 1, 1_700_000_000_000L).encode()

    @Test
    fun acceptsOwnFillFileWithHeader() {
        val p = ws.resolve(Workspace.fillName(1))
        fs.putFile(p, header() + ByteArray(1000))
        guard.deleteOwned(p)
        assertFalse(fs.exists(p))
    }

    @Test
    fun acceptsEmptyStubShorterThanHeader() {
        val p = ws.resolve(Workspace.crumbName(3))
        fs.putFile(p, ByteArray(10))
        guard.deleteOwned(p)
        assertFalse(fs.exists(p))
    }

    @Test
    fun rejectsOurNameWithoutHeader() {
        val p = ws.resolve(Workspace.fillName(2))
        fs.putFile(p, ByteArray(200) { 7 })
        assertFailsWith<GuardViolation> { guard.deleteOwned(p) }
        assertTrue(fs.exists(p))
    }

    @Test
    fun rejectsHeaderOfAnotherJob() {
        val p = ws.resolve(Workspace.fillName(2))
        fs.putFile(p, header(id = UUID.randomUUID()) + ByteArray(100))
        assertFailsWith<GuardViolation> { guard.deleteOwned(p) }
        assertTrue(fs.exists(p))
    }

    @Test
    fun rejectsUnknownName() {
        val p = ws.resolve("photo.jpg")
        fs.putFile(p, header() + ByteArray(100))
        assertFailsWith<GuardViolation> { guard.deleteOwned(p) }
        assertTrue(fs.exists(p))
    }

    @Test
    fun rejectsSymlinkToAUserFileEvenWithOurName() {
        val target = EngineFixtures.userDir.resolve("notes.txt")
        val original = fs.snapshot()["/vol/user/notes.txt"]!!
        val link = ws.resolve(Workspace.fillName(9))
        fs.symlink(link, target)
        assertFailsWith<GuardViolation> { guard.deleteOwned(link) }
        assertTrue(fs.exists(target))
        assertContentEquals(original, fs.snapshot()["/vol/user/notes.txt"])
    }

    @Test
    fun rejectsOurNameOutsideTheWorkspace() {
        val p = EngineFixtures.userDir.resolve(Workspace.fillName(1))
        fs.putFile(p, header() + ByteArray(100))
        assertFailsWith<GuardViolation> { guard.deleteOwned(p) }
        assertTrue(fs.exists(p))
    }

    @Test
    fun rejectsDotDotTraversal() {
        val p = ws.resolve("..").resolve("..").resolve("user").resolve("notes.txt")
        assertFailsWith<GuardViolation> { guard.deleteOwned(p) }
        assertTrue(fs.exists(EngineFixtures.userDir.resolve("notes.txt")))
    }

    @Test
    fun scrubNamesAreAcceptedOnlyInsideTheNamesDirectory() {
        val names = ws.resolve(Workspace.NAMES_DIR)
        fs.mkdirs(names)
        val good = names.resolve("n-" + "x".repeat(150))
        fs.putFile(good, ByteArray(0))
        guard.deleteOwned(good)
        assertFalse(fs.exists(good))

        val inRoot = ws.resolve("n-" + "x".repeat(150))
        fs.putFile(inRoot, ByteArray(0))
        assertFailsWith<GuardViolation> { guard.deleteOwned(inRoot) }

        val other = names.resolve("other.txt")
        fs.putFile(other, ByteArray(0))
        assertFailsWith<GuardViolation> { guard.deleteOwned(other) }

        val short = names.resolve("n-short")
        fs.putFile(short, ByteArray(0))
        assertFailsWith<GuardViolation> { guard.deleteOwned(short) }
    }

    @Test
    fun journalAndNomediaAreAccepted() {
        val j = ws.resolve(Workspace.JOURNAL)
        val n = ws.resolve(Workspace.NOMEDIA)
        fs.putFile(j, ByteArray(500))
        fs.putFile(n, ByteArray(0))
        guard.deleteOwned(j)
        guard.deleteOwned(n)
        assertFalse(fs.exists(j))
        assertFalse(fs.exists(n))
    }

    @Test
    fun recoveryDeletesOursAndLeavesEverythingElseNamedInProblems() {
        fs.putFile(ws.resolve(Workspace.fillName(1)), header(index = 1) + ByteArray(1000))
        fs.putFile(ws.resolve(Workspace.fillName(2)), ByteArray(10)) // stub
        fs.putFile(ws.resolve(Workspace.fillName(3)), ByteArray(200) { 7 }) // no header: foreign
        fs.putFile(ws.resolve(Workspace.crumbName(1)), header(id = UUID.randomUUID(), kind = FileKind.CRUMB)) // other job
        fs.putFile(ws.resolve("photo.jpg"), ByteArray(100) { 1 })
        fs.putFile(ws.resolve(Workspace.NOMEDIA), ByteArray(0))
        val names = ws.resolve(Workspace.NAMES_DIR)
        fs.mkdirs(names)
        fs.putFile(names.resolve("n-" + "a".repeat(130)), ByteArray(0))
        fs.putFile(names.resolve("other.txt"), ByteArray(0))
        val userBefore = fs.snapshot().filterKeys { it.startsWith("/vol/user") }

        val r = WorkspaceRecovery.sweep(fs, EngineFixtures.appDir)

        assertEquals(1, r.workspacesFound)
        assertEquals(4, r.filesDeleted, r.toString())
        assertEquals(1, r.interrupted.size, "no journal means the job never ended")
        assertFalse(fs.exists(ws.resolve(Workspace.fillName(1))))
        assertFalse(fs.exists(ws.resolve(Workspace.fillName(2))))
        assertFalse(fs.exists(ws.resolve(Workspace.NOMEDIA)))
        assertFalse(fs.exists(names.resolve("n-" + "a".repeat(130))))
        assertTrue(fs.exists(ws.resolve(Workspace.fillName(3))))
        assertTrue(fs.exists(ws.resolve(Workspace.crumbName(1))))
        assertTrue(fs.exists(ws.resolve("photo.jpg")))
        assertTrue(fs.exists(names.resolve("other.txt")))
        assertTrue(fs.exists(ws), "a workspace with foreign files stays")
        assertTrue(r.problems.any { it.contains("fill-000003") })
        assertTrue(r.problems.any { it.contains("crumb-000001") })
        assertTrue(r.problems.any { it.contains("photo.jpg") })
        assertTrue(r.problems.any { it.contains("other.txt") })
        assertEquals(userBefore.keys, fs.snapshot().filterKeys { it.startsWith("/vol/user") }.keys)
    }

    @Test
    fun recoveryIgnoresUnrelatedDirectoriesAndFiles() {
        val clean = EngineFixtures.fs()
        val before = clean.snapshot()
        val r = WorkspaceRecovery.sweep(clean, EngineFixtures.appDir)
        assertEquals(0, r.workspacesFound)
        assertEquals(before.keys, clean.snapshot().keys)
        assertTrue(clean.exists(EngineFixtures.appDir.resolve("history.db")))
        assertTrue(clean.exists(EngineFixtures.appDir.resolve("cache").resolve("settings.json")))
    }

    @Test
    fun recoveryOnAMissingBaseDirIsANoOp() {
        val r = WorkspaceRecovery.sweep(fs, EngineFixtures.volume.resolve("nowhere"))
        assertEquals(0, r.workspacesFound)
        assertTrue(r.problems.isEmpty())
    }

    @Test
    fun workspaceNamesParse() {
        val id = UUID.randomUUID()
        assertEquals(id, Workspace.parseJobId(Workspace.dir(EngineFixtures.appDir, id).fileName.toString()))
        assertEquals(null, Workspace.parseJobId(".ashes-ws-not-a-uuid"))
        assertEquals(null, Workspace.parseJobId("cache"))
        assertEquals("fill-000042.shred", Workspace.fillName(42))
        assertTrue(Workspace.FILL_NAME.matches(Workspace.fillName(999_999)))
    }

    @Test
    fun fillHeaderRoundTripsAndRejectsCorruption() {
        val h = FillHeader(jobId, 77, FileKind.CRUMB, 12, 1_700_000_000_000L)
        val bytes = h.encode()
        assertEquals(FillHeader.SIZE, bytes.size)
        assertEquals(h, FillHeader.decode(bytes))
        val bad = bytes.copyOf().also { it[20] = (it[20] + 1).toByte() }
        assertEquals(null, FillHeader.decode(bad))
        assertEquals(null, FillHeader.decode(ByteArray(64)))
        assertEquals(null, FillHeader.decode(ByteArray(10)))
    }
}
