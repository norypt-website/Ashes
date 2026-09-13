package com.norypt.ashes.engine.journal

import com.norypt.ashes.engine.testing.EngineFixtures
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JournalTest {

    private val fs = EngineFixtures.fs()
    private val path = EngineFixtures.appDir.resolve("journal.bin")
    private val header = JournalHeader(UUID.randomUUID(), "hmg-is5-enh", 3, 2, 1_700_000_000_000L)

    private fun record(i: Int) = JournalRecord(RecordType.FILE_CREATED, a = i, b = 1, value = 4096L * i, atMillis = 1000L + i)

    @Test
    fun headerAndRecordsRoundTrip() {
        val sizeBefore = fs.freeBytes
        Journal.create(fs, path, 4096).use { j ->
            j.writeHeader(header)
            repeat(5) { j.append(record(it)) }
        }
        assertEquals(sizeBefore - 4096, fs.freeBytes, "journal is preallocated to capacity")
        val c = Journal.read(fs, path)
        assertEquals(header, c.header)
        assertEquals(List(5) { record(it) }, c.records)
        assertFalse(c.ended)

        fs.open(path).use { f ->
            Journal.create(fs, EngineFixtures.appDir.resolve("scratch.bin"), 1024).use { }
            // Append a JOB_END the way the engine does, then confirm the reader sees the end.
            val r = JournalRecord(RecordType.JOB_END, a = 0, atMillis = 2000)
            f.pwrite(Journal.HEADER_SIZE + 5L * Journal.RECORD_SIZE, ByteBuffer.wrap(r.encode()))
        }
        assertTrue(Journal.read(fs, path).ended)
        assertEquals(RecordType.JOB_END, Journal.read(fs, path).records.last().type)
    }

    @Test
    fun aCorruptRecordStopsReplayThere() {
        Journal.create(fs, path, 4096).use { j ->
            j.writeHeader(header)
            repeat(5) { j.append(record(it)) }
        }
        fs.open(path).use { f -> f.pwrite(Journal.HEADER_SIZE + 2L * Journal.RECORD_SIZE + 5, ByteBuffer.wrap(byteArrayOf(0x7F))) }
        val c = Journal.read(fs, path)
        assertEquals(2, c.records.size)
        assertEquals(header, c.header)
    }

    @Test
    fun aFullJournalDropsRecordsSilently() {
        Journal.create(fs, path, (Journal.HEADER_SIZE + 2 * Journal.RECORD_SIZE).toLong()).use { j ->
            j.writeHeader(header)
            repeat(5) { j.append(record(it)) }
        }
        assertEquals(2, Journal.read(fs, path).records.size)
    }

    @Test
    fun readingAMissingOrGarbageJournalIsHarmless() {
        val missing = Journal.read(fs, EngineFixtures.appDir.resolve("nope.bin"))
        assertEquals(null, missing.header)
        assertTrue(missing.records.isEmpty())
        assertFalse(missing.ended)
        fs.putFile(path, ByteArray(300) { 0x41 })
        val garbage = Journal.read(fs, path)
        assertEquals(null, garbage.header)
        assertTrue(garbage.records.isEmpty())
    }

    @Test
    fun lastPhaseIsTheMostRecentPhaseRecord() {
        Journal.create(fs, path, 4096).use { j ->
            j.writeHeader(header)
            j.append(JournalRecord(RecordType.PHASE, a = 1, b = 1, atMillis = 1))
            j.append(record(1))
            j.append(JournalRecord(RecordType.PHASE, a = 4, b = 2, atMillis = 2))
        }
        val last = Journal.read(fs, path).lastPhase!!
        assertEquals(4, last.a)
        assertEquals(2, last.b)
    }
}
