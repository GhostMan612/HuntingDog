// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.data.map.SpatialExchangeCodec
import java.util.UUID

/**
 * SQLite-backed track-recording session: the store behind the live track
 * recorder ([com.huntingdog.core.sensors.TrackRecordingService]).
 *
 * Design observed in OsmAnd's SavingTrackHelper
 * (OsmAnd/src/net/osmand/plus/plugins/monitoring/SavingTrackHelper.java,
 * head e7d8b60, GPLv3), reimplemented here from scratch in Kotlin for
 * HuntingDog (MIT). No OsmAnd code was pasted: only the observed design was
 * carried over — the recording lives in SQLite, not in memory, so it
 * survives process death; fixes append to the open segment; waypoints can
 * be created/edited/deleted mid-recording; segments split the track; and
 * the finished recording is collected out of the database as a track.
 * OsmAnd is GPLv3 and HuntingDog is MIT, so this is ideas-only.
 *
 * HuntingDog adaptations (deliberate divergences from the observed design):
 * - The store is Room tables in the vault database (SQLCipher at rest),
 *   not a standalone SQLiteOpenHelper: sessions, segments, fixes, and
 *   waypoints are four tables with cascading foreign keys, installed by
 *   Migration(5, 6). The recording is private vault data by default — a
 *   finished session collects into a [BreadcrumbTrack] with
 *   [PinVisibility.PRIVATE_VAULT], the same visibility the in-memory
 *   [com.huntingdog.core.sensors.TrackRecordingStateMachine] assigns.
 * - Pause/resume is a segment boundary: pausing closes the current
 *   segment, resuming opens a new one, so a pause never invents a straight
 *   line across the gap. OsmAnd splits segments on demand
 *   (`startNewSegment`); the pause split is the same mechanism, driven by
 *   the lifecycle instead of the user. An explicit [RecordingSession.startNewSegment]
 *   keeps the on-demand split.
 * - Fixes are validated at append ([RecordingSessionPolicy]) with the same
 *   coordinate gate [SpatialExchangeCodec] uses; the accuracy / speed /
 *   movement gate stays in the state machine, which offers fixes to the
 *   session only after [com.huntingdog.core.sensors.acceptFix] passes
 *   them. The store never re-judges a fix the recorder already accepted.
 * - OsmAnd's route-lifecycle hooks (`newRouteIsCalculated`,
 *   `routeWasCancelled`, `routeWasFinished`) have no HuntingDog
 *   counterpart — there is no navigation route to stay consistent with —
 *   and are omitted, not stubbed.
 * - The fix log carries the fix's `elapsed_nanos` (monotonic clock) next
 *   to its wall-clock `at_utc`, so a resumed session can rebuild the
 *   state machine's duration/speed statistics without trusting wall time
 *   across a process death.
 *
 * Crash-safe resume: [RecordingSession.resume] reloads the session row,
 * its segments, and its fix log from the store and continues appending to
 * the open segment (or opens a fresh one when the crash landed between a
 * pause write and the status write). The service never holds the only
 * copy of the recording.
 *
 * Single writer: the foreground service is the only writer; the store
 * keeps no in-memory sequence cache beyond the live [RecordingSession]
 * object, which rebuilds its next sequence from the stored rows on
 * resume. Do not share one session object across threads.
 *
 * Out of scope, by design: wiring into [com.huntingdog.core.sensors.TrackRecordingService]
 * (the service still records in memory; the service-side switch to this
 * store, plus the PAUSED phase in the state machine, is the follow-up),
 * GPX export of a finished session (collect the [BreadcrumbTrack] and
 * hand it to [SpatialExchangeCodec.exportGpx] or [com.huntingdog.core.track.GpxLogger]),
 * and the Room schema JSON export for version 6
 * (`app/schemas/com.huntingdog.data.vault.VaultDatabase/6.json` — needs
 * the Android toolchain; laptop follow-up, as with the missing 5.json).
 */

enum class RecordingSessionStatus { RECORDING, PAUSED, FINISHED, DISCARDED }

/**
 * One recording session. The row is the session's identity: its id becomes
 * the finished [BreadcrumbTrack]'s id, so finishing twice yields the same
 * track instead of a duplicate.
 */
@Entity(tableName = "recording_sessions")
data class RecordingSessionEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val id: String,
    val name: String,
    val status: RecordingSessionStatus,
    @ColumnInfo(name = "started_at_utc") val startedAtUtc: Long,
    @ColumnInfo(name = "ended_at_utc") val endedAtUtc: Long? = null,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc") val updatedAtUtc: Long
)

/** One contiguous stretch of recording inside a session. Pause/resume and [RecordingSession.startNewSegment] close one segment and open the next. */
@Entity(
    tableName = "recording_segments",
    foreignKeys = [ForeignKey(
        entity = RecordingSessionEntity::class, parentColumns = ["session_id"], childColumns = ["session_id"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["session_id", "segment_index"], name = "idx_recording_segments_session", unique = true)]
)
data class RecordingSegmentEntity(
    @PrimaryKey @ColumnInfo(name = "segment_id") val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "segment_index") val segmentIndex: Int,
    @ColumnInfo(name = "started_at_utc") val startedAtUtc: Long,
    @ColumnInfo(name = "ended_at_utc") val endedAtUtc: Long? = null
)

/** One accepted fix in a segment. `sequence` is the 1-based order within its segment; `elapsed_nanos` is the monotonic clock the statistics are rebuilt from. */
@Entity(
    tableName = "recording_fixes",
    foreignKeys = [
        ForeignKey(
            entity = RecordingSessionEntity::class, parentColumns = ["session_id"], childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = RecordingSegmentEntity::class, parentColumns = ["segment_id"], childColumns = ["segment_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id"], name = "idx_recording_fixes_session"),
        Index(value = ["segment_id", "sequence"], name = "idx_recording_fixes_segment")
    ]
)
data class RecordingFixEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "fix_id") val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "segment_id") val segmentId: String,
    val sequence: Long,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double? = null,
    @ColumnInfo(name = "accuracy_m") val accuracyM: Float? = null,
    @ColumnInfo(name = "heading_deg") val headingDeg: Float? = null,
    @ColumnInfo(name = "at_utc") val atUtc: Long,
    @ColumnInfo(name = "elapsed_nanos") val elapsedNanos: Long
)

/** A waypoint taken during a recording, attached to the segment live when it was taken. */
@Entity(
    tableName = "recording_waypoints",
    foreignKeys = [
        ForeignKey(
            entity = RecordingSessionEntity::class, parentColumns = ["session_id"], childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = RecordingSegmentEntity::class, parentColumns = ["segment_id"], childColumns = ["segment_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["session_id"], name = "idx_recording_waypoints_session"),
        Index(value = ["segment_id"], name = "idx_recording_waypoints_segment")
    ]
)
data class RecordingWaypointEntity(
    @PrimaryKey @ColumnInfo(name = "waypoint_id") val id: String,
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "segment_id") val segmentId: String? = null,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double? = null,
    val title: String,
    val notes: String = "",
    @ColumnInfo(name = "at_utc") val atUtc: Long
)

@Dao
interface RecordingSessionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSession(session: RecordingSessionEntity)

    @Update
    suspend fun updateSession(session: RecordingSessionEntity): Int

    @Query("SELECT * FROM recording_sessions WHERE session_id = :id")
    suspend fun sessionById(id: String): RecordingSessionEntity?

    @Query("SELECT * FROM recording_sessions WHERE status IN ('RECORDING', 'PAUSED') ORDER BY started_at_utc")
    suspend fun openSessions(): List<RecordingSessionEntity>

    @Query("SELECT * FROM recording_sessions ORDER BY started_at_utc DESC")
    suspend fun allSessions(): List<RecordingSessionEntity>

    @Query("DELETE FROM recording_sessions WHERE session_id = :id")
    suspend fun deleteSession(id: String)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSegment(segment: RecordingSegmentEntity)

    @Update
    suspend fun updateSegment(segment: RecordingSegmentEntity): Int

    @Query("SELECT * FROM recording_segments WHERE session_id = :sessionId ORDER BY segment_index")
    suspend fun segmentsForSession(sessionId: String): List<RecordingSegmentEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFix(fix: RecordingFixEntity): Long

    @Query("SELECT * FROM recording_fixes WHERE segment_id = :segmentId ORDER BY sequence")
    suspend fun fixesForSegment(segmentId: String): List<RecordingFixEntity>

    @Query("SELECT COUNT(*) FROM recording_fixes WHERE session_id = :sessionId")
    suspend fun fixCountForSession(sessionId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertWaypoint(waypoint: RecordingWaypointEntity)

    @Update
    suspend fun updateWaypoint(waypoint: RecordingWaypointEntity): Int

    @Query("DELETE FROM recording_waypoints WHERE waypoint_id = :id")
    suspend fun deleteWaypoint(id: String)

    @Query("SELECT * FROM recording_waypoints WHERE session_id = :sessionId ORDER BY at_utc")
    suspend fun waypointsForSession(sessionId: String): List<RecordingWaypointEntity>
}

/** The storage boundary a [RecordingSession] writes through: the Room DAO in production, an in-memory fake in tests. */
interface RecordingSessionStore {
    suspend fun saveSession(session: RecordingSessionEntity)
    suspend fun updateSession(session: RecordingSessionEntity)
    suspend fun sessionById(id: String): RecordingSessionEntity?
    suspend fun openSessions(): List<RecordingSessionEntity>
    suspend fun deleteSession(id: String)
    suspend fun saveSegment(segment: RecordingSegmentEntity)
    suspend fun updateSegment(segment: RecordingSegmentEntity)
    suspend fun segmentsForSession(sessionId: String): List<RecordingSegmentEntity>
    suspend fun appendFix(fix: RecordingFixEntity): Long
    suspend fun fixesForSegment(segmentId: String): List<RecordingFixEntity>
    suspend fun fixCountForSession(sessionId: String): Int
    suspend fun saveWaypoint(waypoint: RecordingWaypointEntity)
    suspend fun updateWaypoint(waypoint: RecordingWaypointEntity): Int
    suspend fun deleteWaypoint(id: String)
    suspend fun waypointsForSession(sessionId: String): List<RecordingWaypointEntity>
}

/** [RecordingSessionStore] over the vault DAO. */
class RoomRecordingSessionStore(private val dao: RecordingSessionDao) : RecordingSessionStore {
    override suspend fun saveSession(session: RecordingSessionEntity) = dao.insertSession(session)
    override suspend fun updateSession(session: RecordingSessionEntity) {
        check(dao.updateSession(session) == 1) { "Recording session no longer exists: ${session.id}" }
    }
    override suspend fun sessionById(id: String): RecordingSessionEntity? = dao.sessionById(id)
    override suspend fun openSessions(): List<RecordingSessionEntity> = dao.openSessions()
    override suspend fun deleteSession(id: String) = dao.deleteSession(id)
    override suspend fun saveSegment(segment: RecordingSegmentEntity) = dao.insertSegment(segment)
    override suspend fun updateSegment(segment: RecordingSegmentEntity) {
        check(dao.updateSegment(segment) == 1) { "Recording segment no longer exists: ${segment.id}" }
    }
    override suspend fun segmentsForSession(sessionId: String): List<RecordingSegmentEntity> =
        dao.segmentsForSession(sessionId)
    override suspend fun appendFix(fix: RecordingFixEntity): Long = dao.insertFix(fix)
    override suspend fun fixesForSegment(segmentId: String): List<RecordingFixEntity> =
        dao.fixesForSegment(segmentId)
    override suspend fun fixCountForSession(sessionId: String): Int = dao.fixCountForSession(sessionId)
    override suspend fun saveWaypoint(waypoint: RecordingWaypointEntity) = dao.insertWaypoint(waypoint)
    override suspend fun updateWaypoint(waypoint: RecordingWaypointEntity): Int = dao.updateWaypoint(waypoint)
    override suspend fun deleteWaypoint(id: String) = dao.deleteWaypoint(id)
    override suspend fun waypointsForSession(sessionId: String): List<RecordingWaypointEntity> =
        dao.waypointsForSession(sessionId)
}

object RecordingSessionPolicy {
    const val MAX_NAME_CHARS = 256
    const val MAX_TITLE_CHARS = 256
    const val MAX_NOTES_CHARS = 4096

    fun validateSession(name: String, startedAtUtc: Long, endedAtUtc: Long?) {
        require(name.isNotBlank()) { "Recording session name is required" }
        require(name.length <= MAX_NAME_CHARS) { "Recording session name exceeds $MAX_NAME_CHARS characters" }
        require(startedAtUtc >= 0)
        require(endedAtUtc == null || endedAtUtc >= startedAtUtc) { "Recording session ends before it starts" }
    }

    fun validateFix(
        lat: Double, lon: Double, altitudeM: Double?, accuracyM: Float?,
        headingDeg: Float?, atUtc: Long, elapsedNanos: Long
    ) {
        GeoCoordinate(lat, lon)
        require(altitudeM == null || altitudeM.isFinite()) { "Invalid fix altitude" }
        require(accuracyM == null || (accuracyM.isFinite() && accuracyM >= 0f)) { "Invalid fix accuracy" }
        require(headingDeg == null || (headingDeg.isFinite() && headingDeg in 0f..<360f)) {
            "Invalid fix heading"
        }
        require(atUtc >= 0) { "Invalid fix timestamp" }
        require(elapsedNanos >= 0) { "Invalid fix elapsed time" }
    }

    fun validateWaypoint(
        lat: Double, lon: Double, altitudeM: Double?,
        title: String, notes: String, atUtc: Long
    ) {
        GeoCoordinate(lat, lon)
        require(altitudeM == null || altitudeM.isFinite()) { "Invalid waypoint altitude" }
        require(title.isNotBlank()) { "Recording waypoint title is required" }
        require(title.length <= MAX_TITLE_CHARS) { "Recording waypoint title exceeds $MAX_TITLE_CHARS characters" }
        require(notes.length <= MAX_NOTES_CHARS) { "Recording waypoint notes exceed $MAX_NOTES_CHARS characters" }
        require(atUtc >= 0) { "Invalid waypoint timestamp" }
    }
}

/**
 * A live recording session backed by [RecordingSessionStore]. Every fix and
 * waypoint is written to the store as it arrives, so the session object
 * itself holds no irreplaceable state: a process death loses at most the
 * in-flight call, and [resume] picks the recording back up from the rows.
 *
 * Obtain one via [start] (a fresh session) or [resume] (a stored session:
 * a crash interrupted it, or the user paused it and came back). The
 * session id is the finished track's id.
 */
class RecordingSession private constructor(
    private val store: RecordingSessionStore,
    val id: String,
    val name: String,
    val startedAtUtc: Long,
    status: RecordingSessionStatus,
    private var currentSegment: RecordingSegmentEntity?,
    private var lastSegmentIndex: Int,
    private var nextSequence: Long
) {
    private var status: RecordingSessionStatus = status

    /** The live status. FINISHED after [finish], DISCARDED after [discard]. */
    val currentStatus: RecordingSessionStatus get() = status

    val isRecording: Boolean get() = status == RecordingSessionStatus.RECORDING
    val isPaused: Boolean get() = status == RecordingSessionStatus.PAUSED

    /** Fixes stored for this session, across all segments. */
    suspend fun fixCount(): Int = store.fixCountForSession(id)

    /** Segments in recording order. */
    suspend fun segments(): List<RecordingSegmentEntity> = store.segmentsForSession(id)

    /** Waypoints taken during this session, in capture order. */
    suspend fun waypoints(): List<RecordingWaypointEntity> = store.waypointsForSession(id)

    /**
     * Appends an accepted fix to the open segment. Returns false when the
     * session is paused, finished, or discarded — the fix is dropped, never
     * queued. The caller gates fixes through
     * [com.huntingdog.core.sensors.acceptFix] before offering them here;
     * this method validates coordinates and ranges only.
     */
    suspend fun appendFix(
        lat: Double, lon: Double, altitudeM: Double?, accuracyM: Float?,
        headingDeg: Float?, atUtc: Long, elapsedNanos: Long
    ): Boolean {
        if (!isRecording) return false
        RecordingSessionPolicy.validateFix(lat, lon, altitudeM, accuracyM, headingDeg, atUtc, elapsedNanos)
        val segment = currentSegment ?: openSegment(atUtc)
        store.appendFix(
            RecordingFixEntity(
                sessionId = id, segmentId = segment.id, sequence = nextSequence,
                lat = lat, lon = lon, altitudeM = altitudeM, accuracyM = accuracyM,
                headingDeg = headingDeg, atUtc = atUtc, elapsedNanos = elapsedNanos
            )
        )
        nextSequence++
        return true
    }

    /**
     * Pauses the recording: closes the current segment so no line is drawn
     * across the gap. Returns false when not recording.
     */
    suspend fun pause(nowUtc: Long): Boolean {
        if (!isRecording) return false
        closeSegment(nowUtc)
        updateStatus(RecordingSessionStatus.PAUSED, nowUtc)
        return true
    }

    /**
     * Resumes a paused recording: opens a fresh segment. Returns false when
     * not paused.
     */
    suspend fun resume(nowUtc: Long): Boolean {
        if (!isPaused) return false
        openSegment(nowUtc)
        updateStatus(RecordingSessionStatus.RECORDING, nowUtc)
        return true
    }

    /**
     * Splits the track at this point while staying in recording: the
     * current segment closes and a new one opens. Returns false when not
     * recording.
     */
    suspend fun startNewSegment(nowUtc: Long): Boolean {
        if (!isRecording) return false
        closeSegment(nowUtc)
        openSegment(nowUtc)
        return true
    }

    /**
     * Takes a waypoint during the recording, attached to the live segment
     * (or the last closed one while paused — a waypoint taken while paused
     * still belongs to the stretch just recorded).
     */
    suspend fun insertWaypoint(
        lat: Double, lon: Double, altitudeM: Double?,
        title: String, notes: String = "", atUtc: Long
    ): RecordingWaypointEntity {
        check(status == RecordingSessionStatus.RECORDING || status == RecordingSessionStatus.PAUSED) {
            "Cannot add a waypoint to a $status recording session"
        }
        RecordingSessionPolicy.validateWaypoint(lat, lon, altitudeM, title, notes, atUtc)
        val waypoint = RecordingWaypointEntity(
            id = UUID.randomUUID().toString(), sessionId = id,
            segmentId = currentSegment?.id ?: store.segmentsForSession(id).lastOrNull()?.id,
            lat = lat, lon = lon, altitudeM = altitudeM,
            title = title, notes = notes, atUtc = atUtc
        )
        store.saveWaypoint(waypoint)
        return waypoint
    }

    /** Edits a waypoint taken during this recording. Returns false when the waypoint is unknown. */
    suspend fun updateWaypoint(waypoint: RecordingWaypointEntity): Boolean {
        require(waypoint.sessionId == id) { "Waypoint belongs to another session" }
        RecordingSessionPolicy.validateWaypoint(
            waypoint.lat, waypoint.lon, waypoint.altitudeM,
            waypoint.title, waypoint.notes, waypoint.atUtc
        )
        return store.updateWaypoint(waypoint) == 1
    }

    /** Deletes a waypoint taken during this recording. Unknown ids are a no-op. */
    suspend fun deleteWaypoint(waypointId: String) = store.deleteWaypoint(waypointId)

    /**
     * Collects the recorded fixes as a [BreadcrumbTrack] without ending
     * the session — the read side of OsmAnd's `collectRecordedData`. Null
     * when fewer than two points are recorded (a track needs a segment).
     * The track id is the session id; the name is the session name.
     */
    suspend fun collectTrack(): BreadcrumbTrack? {
        val points = storedPoints()
        if (points.size < 2) return null
        val session = store.sessionById(id) ?: return null
        val track = BreadcrumbTrack(
            id = id, name = name, points = points,
            startedAtUtc = startedAtUtc, endedAtUtc = session.endedAtUtc,
            visibility = PinVisibility.PRIVATE_VAULT
        )
        SpatialExchangeCodec.validateTrack(track)
        return track
    }

    /**
     * Ends the session and returns the finished track, or null when fewer
     * than two points were recorded. The session row stays FINISHED (the
     * fix log is kept, so the recording is still auditable); the caller
     * persists the returned track with the vault DAO when it wants it as a
     * [BreadcrumbTrack]. Finishing twice returns the same track.
     */
    suspend fun finish(nowUtc: Long): BreadcrumbTrack? {
        if (status == RecordingSessionStatus.FINISHED) return collectTrack()
        check(status == RecordingSessionStatus.RECORDING || status == RecordingSessionStatus.PAUSED) {
            "Cannot finish a $status recording session"
        }
        if (isRecording) closeSegment(nowUtc)
        updateStatus(RecordingSessionStatus.FINISHED, nowUtc, endedAtUtc = nowUtc)
        return collectTrack()
    }

    /** Deletes the session and everything in it (segments, fixes, waypoints cascade). */
    suspend fun discard() {
        store.deleteSession(id)
        status = RecordingSessionStatus.DISCARDED
        currentSegment = null
    }

    private suspend fun storedPoints(): List<TrackPoint> {
        val segments = store.segmentsForSession(id)
        val points = mutableListOf<TrackPoint>()
        for (segment in segments) {
            store.fixesForSegment(segment.id).forEach { fix ->
                points += TrackPoint(fix.lat, fix.lon, fix.altitudeM, fix.atUtc)
            }
        }
        return points
    }

    private suspend fun closeSegment(nowUtc: Long) {
        val segment = currentSegment ?: return
        store.updateSegment(segment.copy(endedAtUtc = nowUtc))
        currentSegment = null
    }

    private suspend fun openSegment(nowUtc: Long): RecordingSegmentEntity {
        val segment = RecordingSegmentEntity(
            id = UUID.randomUUID().toString(), sessionId = id,
            segmentIndex = lastSegmentIndex + 1, startedAtUtc = nowUtc
        )
        store.saveSegment(segment)
        currentSegment = segment
        lastSegmentIndex = segment.segmentIndex
        nextSequence = 1
        return segment
    }

    private suspend fun updateStatus(
        newStatus: RecordingSessionStatus, nowUtc: Long, endedAtUtc: Long? = null
    ) {
        val stored = store.sessionById(id) ?: return
        val updated = if (endedAtUtc != null) {
            stored.copy(status = newStatus, endedAtUtc = endedAtUtc, updatedAtUtc = nowUtc)
        } else {
            stored.copy(status = newStatus, updatedAtUtc = nowUtc)
        }
        store.updateSession(updated)
        status = newStatus
    }

    companion object {
        /** Sessions that can be resumed: still RECORDING (interrupted) or PAUSED. */
        suspend fun openSessions(store: RecordingSessionStore): List<RecordingSessionEntity> =
            store.openSessions()

        /** Starts a fresh session with its first segment open. */
        suspend fun start(store: RecordingSessionStore, name: String, nowUtc: Long): RecordingSession {
            RecordingSessionPolicy.validateSession(name, nowUtc, null)
            val id = UUID.randomUUID().toString()
            val session = RecordingSessionEntity(
                id = id, name = name, status = RecordingSessionStatus.RECORDING,
                startedAtUtc = nowUtc, createdAtUtc = nowUtc, updatedAtUtc = nowUtc
            )
            store.saveSession(session)
            val segment = RecordingSegmentEntity(
                id = UUID.randomUUID().toString(), sessionId = id,
                segmentIndex = 0, startedAtUtc = nowUtc
            )
            store.saveSegment(segment)
            return RecordingSession(store, id, name, nowUtc, RecordingSessionStatus.RECORDING, segment, 0, 1)
        }

        /**
         * Rebuilds a live session from its stored rows. Returns null when
         * the session is unknown, finished, or discarded. A RECORDING
         * session continues in its open segment; a crash that landed
         * between a pause write and the status write leaves a RECORDING
         * session with no open segment, which gets a fresh segment here.
         * A PAUSED session stays paused until [RecordingSession.resume]
         * opens its next segment.
         */
        suspend fun resume(store: RecordingSessionStore, sessionId: String, nowUtc: Long): RecordingSession? {
            val stored = store.sessionById(sessionId) ?: return null
            if (stored.status != RecordingSessionStatus.RECORDING &&
                stored.status != RecordingSessionStatus.PAUSED
            ) return null
            val segments = store.segmentsForSession(sessionId)
            val lastIndex = segments.maxOfOrNull { it.segmentIndex } ?: -1
            if (stored.status == RecordingSessionStatus.PAUSED) {
                return RecordingSession(
                    store, stored.id, stored.name, stored.startedAtUtc,
                    RecordingSessionStatus.PAUSED, null, lastIndex, 1
                )
            }
            val open = segments.lastOrNull { it.endedAtUtc == null }
            if (open != null) {
                val fixes = store.fixesForSegment(open.id)
                val next = (fixes.maxOfOrNull { it.sequence } ?: 0) + 1
                return RecordingSession(
                    store, stored.id, stored.name, stored.startedAtUtc,
                    RecordingSessionStatus.RECORDING, open, lastIndex, next
                )
            }
            val resumed = RecordingSession(
                store, stored.id, stored.name, stored.startedAtUtc,
                RecordingSessionStatus.RECORDING, null, lastIndex, 1
            )
            resumed.openSegment(nowUtc)
            return resumed
        }
    }
}
