// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import java.sql.SQLException
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * REFERENCE-SQL suite for the recording-session tables (REA auto-copy
 * wave 2 item 4, OsmAnd 2C): every test here builds its database from
 * schemas/field_vault.sql via JdbcReferenceQuery.vault(), mirroring the
 * Migration(6, 7) SQL in VaultDatabase.kt. These tests prove the SQL
 * shape — tables, the status CHECK, cascading foreign keys, the unique
 * segment index, fix ordering — not the Room mapping, which is covered
 * on-device. Same split as VaultSchemaTest: the reference SQL carries
 * CHECKs the production Room schema does not.
 */
class RecordingSessionSchemaTest {
    private lateinit var query: JdbcReferenceQuery
    @Before fun open() { query = JdbcReferenceQuery.vault() }
    @After fun close() = query.close()

    private fun exec(sql: String) {
        query.connection.createStatement().use { it.executeUpdate(sql) }
    }

    private fun count(table: String, where: String = ""): Int =
        query.rows("SELECT COUNT(*) AS n FROM $table $where").single()["n"]!!.toInt()

    private fun insertSession(id: String = "session-1", status: String = "RECORDING") {
        exec(
            "INSERT INTO recording_sessions(session_id,name,status,started_at_utc,created_at_utc,updated_at_utc) " +
                "VALUES('$id','Morning track','$status',1700000000000,1700000000000,1700000000000)"
        )
    }

    private fun insertSegment(id: String = "segment-1", sessionId: String = "session-1", index: Int = 0) {
        exec(
            "INSERT INTO recording_segments(segment_id,session_id,segment_index,started_at_utc) " +
                "VALUES('$id','$sessionId',$index,1700000000000)"
        )
    }

    private fun insertFix(segmentId: String = "segment-1", sequence: Long = 1, lat: Double = 45.0) {
        exec(
            "INSERT INTO recording_fixes(session_id,segment_id,sequence,lat,lon,at_utc,elapsed_nanos) " +
                "VALUES('session-1','$segmentId',$sequence,$lat,-93.0,1700000000000,1000000000)"
        )
    }

    private fun insertWaypoint(id: String = "waypoint-1") {
        exec(
            "INSERT INTO recording_waypoints(waypoint_id,session_id,segment_id,lat,lon,title,notes,at_utc) " +
                "VALUES('$id','session-1','segment-1',45.0,-93.0,'Stand','',1700000000000)"
        )
    }

    @Test fun recordingTablesExist() {
        val tables = query.rows(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'recording_%'"
        ).map { it["name"] }.toSet()
        assertEquals(
            setOf("recording_sessions", "recording_segments", "recording_fixes", "recording_waypoints"),
            tables
        )
    }

    @Test fun recordingSchemaIsValidSqlite() {
        assertEquals("ok", query.rows("PRAGMA integrity_check").single().values.single())
    }

    @Test fun invalidSessionStatusIsRejected() {
        assertThrows(SQLException::class.java) { insertSession(status = "FLYING") }
        assertEquals(0, count("recording_sessions"))
    }

    @Test fun sessionDeleteCascadesToSegmentsFixesAndWaypoints() {
        insertSession()
        insertSegment()
        insertFix()
        insertWaypoint()
        assertEquals(1, count("recording_segments"))
        assertEquals(1, count("recording_fixes"))
        assertEquals(1, count("recording_waypoints"))
        exec("DELETE FROM recording_sessions WHERE session_id = 'session-1'")
        assertEquals(0, count("recording_segments"))
        assertEquals(0, count("recording_fixes"))
        assertEquals(0, count("recording_waypoints"))
    }

    @Test fun segmentDeleteCascadesToFixesAndWaypointsButKeepsSession() {
        insertSession()
        insertSegment()
        insertFix()
        insertWaypoint()
        exec("DELETE FROM recording_segments WHERE segment_id = 'segment-1'")
        assertEquals(0, count("recording_fixes"))
        assertEquals(0, count("recording_waypoints"))
        assertEquals(1, count("recording_sessions"))
    }

    @Test fun duplicateSegmentIndexIsRejected() {
        insertSession()
        insertSegment("segment-1", index = 0)
        assertThrows(SQLException::class.java) { insertSegment("segment-2", index = 0) }
        assertEquals(1, count("recording_segments"))
    }

    @Test fun fixesOrderBySequence() {
        insertSession()
        insertSegment()
        insertFix(sequence = 3, lat = 45.2)
        insertFix(sequence = 1, lat = 45.0)
        insertFix(sequence = 2, lat = 45.1)
        val lats = query.rows(
            "SELECT lat FROM recording_fixes WHERE segment_id = 'segment-1' ORDER BY sequence"
        ).map { it["lat"]!!.toDouble() }
        assertEquals(listOf(45.0, 45.1, 45.2), lats)
    }

    @Test fun fixIdsAutoincrement() {
        insertSession()
        insertSegment()
        insertFix(sequence = 1)
        insertFix(sequence = 2)
        val ids = query.rows("SELECT fix_id FROM recording_fixes ORDER BY fix_id")
            .map { it["fix_id"]!!.toLong() }
        assertEquals(2, ids.size)
        assertTrue(ids[1] > ids[0])
    }

    @Test fun fixForUnknownSegmentIsRejected() {
        insertSession()
        assertThrows(SQLException::class.java) { insertFix(segmentId = "no-such-segment") }
        assertEquals(0, count("recording_fixes"))
    }
}
