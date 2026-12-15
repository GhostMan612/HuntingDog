// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.sensors

import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.RecordingSession
import com.huntingdog.data.vault.RecordingSessionEntity
import com.huntingdog.data.vault.RecordingSessionStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the one durable recording session the live recorder writes through
 * ([TrackRecordingService]): start-or-resume, fix appends, pause/resume,
 * read-only snapshots, finish, discard, and crash recovery.
 *
 * The coordinator adds two things on top of [RecordingSession]:
 * - Serialization. Every public suspend function runs under one internal
 *   [Mutex], so a fix append can never interleave with a pause, a snapshot,
 *   or a finish from another coroutine. The service dispatches all writes on
 *   a single background thread, and the mutex keeps that guarantee even when
 *   callers are not on the same dispatcher.
 * - Lifecycle idempotence. [startOrResume] never creates a second session
 *   while one is active, and [finish] finalizes once and then replays the same
 *   [BreadcrumbTrack].
 *
 * Durability is the store's job ([RecordingSessionStore]): the session, its
 * segments, and its fixes are written as they happen, so a process death
 * loses at most the in-flight call. A new coordinator over the same store
 * picks the recording back up through [startOrResume] (or lists the open
 * sessions with [recoverable] so the UI can offer recovery).
 *
 * [sessionId] is the active session's id (the finished track's id), or null
 * before [startOrResume] and after [finish] / [discard].
 */
class RecorderSessionCoordinator(
    private val store: RecordingSessionStore,
    private val nowUtc: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    /** The live session; only replaced under [mutex], read lock-free by [sessionId]. */
    @Volatile
    private var active: RecordingSession? = null

    /** The result of the last [finish], kept so a repeated finish replays it instead of writing again. */
    private var lastFinished: FinishedSession? = null

    private data class FinishedSession(val id: String, val track: BreadcrumbTrack?)

    /** Id of the active durable session, null before [startOrResume] and after [finish] / [discard]. */
    val sessionId: String? get() = active?.id

    /**
     * Opens the coordinator's session and returns its id.
     *
     * If the store already has an open session ([RecordingSession.openSessions],
     * i.e. RECORDING or PAUSED), the newest one is resumed via
     * [RecordingSession.resume] (newest by `startedAtUtc`, ties broken by
     * `updatedAtUtc` and then id). Otherwise a fresh session named [name] is
     * started via [RecordingSession.start]. Idempotent within this coordinator
     * instance: while a session is active, repeated calls return the same id
     * and never create a second session. [name] is ignored when an open session
     * is resumed; it only names a new session.
     */
    suspend fun startOrResume(name: String): String = mutex.withLock {
        active?.let { return@withLock it.id }
        val resumed = newestOpen()?.let { RecordingSession.resume(store, it.id, nowUtc()) }
        val session = resumed ?: RecordingSession.start(store, name, nowUtc())
        // The stored phase is preserved: a PAUSED session stays paused until
        // the caller explicitly resumes it, exactly like the live recorder.
        lastFinished = null
        active = session
        session.id
    }

    private suspend fun newestOpen(): RecordingSessionEntity? =
        RecordingSession.openSessions(store).maxWithOrNull(
            compareBy<RecordingSessionEntity> { it.startedAtUtc }
                .thenBy { it.updatedAtUtc }
                .thenBy { it.id }
        )

    /**
     * Appends one accepted fix to the active session, stamped with [nowUtc].
     * Delegates to [RecordingSession.appendFix]; returns false when there is no
     * session or the session is paused (or already finished / discarded), so a
     * paused recording drops fixes instead of queuing them.
     */
    suspend fun appendFix(
        lat: Double, lon: Double, altitudeM: Double?, accuracyM: Float?,
        headingDeg: Float?, elapsedNanos: Long
    ): Boolean = mutex.withLock {
        val session = active ?: return@withLock false
        session.appendFix(lat, lon, altitudeM, accuracyM, headingDeg, nowUtc(), elapsedNanos)
    }

    /**
     * Pauses the active session: the current segment is closed, so a pause
     * never invents a straight line across the gap. Returns false when there is
     * no session or it is not recording (already paused / finished).
     */
    suspend fun pause(): Boolean = mutex.withLock { active?.pause(nowUtc()) ?: false }

    /**
     * Resumes a paused session by opening a fresh segment. Returns false when
     * there is no session or it is not paused.
     */
    suspend fun resume(): Boolean = mutex.withLock { active?.resume(nowUtc()) ?: false }

    /**
     * Read-only snapshot of the active session's stored fixes as a
     * [BreadcrumbTrack], or null when there is no session or fewer than two
     * points are recorded. Uses [RecordingSession.collectTrack], so it creates
     * no track row and no session, and it never pauses or stops the recording;
     * the returned track keeps the session id and has no end time until
     * [finish].
     */
    suspend fun partialSnapshot(): BreadcrumbTrack? = mutex.withLock { active?.collectTrack() }

    /** Number of stored fixes in the active session (0 when there is none). */
    suspend fun fixCount(): Int = mutex.withLock { active?.fixCount() ?: 0 }

    /**
     * Finalizes the session exactly once and returns its [BreadcrumbTrack]
     * (id = session id), or null when fewer than two points were recorded.
     * Adopts the newest open session when none is active, so a stop after a
     * process restart can still finalize the work left behind. The first call
     * ends the session in the store and clears the active session; a second
     * call returns the same cached result without writing anything, so no rows
     * are duplicated. The cached result is dropped when a new session starts
     * or [discard] runs.
     */
    suspend fun finish(): BreadcrumbTrack? = mutex.withLock {
        lastFinished?.let { return@withLock it.track }
        val session = active ?: newestOpen()?.let { RecordingSession.resume(store, it.id, nowUtc()) }
            ?: return@withLock null
        val track = session.finish(nowUtc())
        lastFinished = FinishedSession(session.id, track)
        active = null
        track
    }

    /**
     * Commits the durable track through [commit] and only then finalizes the
     * session. This is the stop path: the track must reach the vault before
     * the session stops being recoverable. If [commit] throws, the session
     * stays open (a later [startOrResume] picks it up) and nothing is marked
     * finished. Repeated calls replay the cached track without committing or
     * writing again.
     */
    suspend fun finishAndCommit(commit: suspend (BreadcrumbTrack) -> Unit): BreadcrumbTrack? = mutex.withLock {
        lastFinished?.let { return@withLock it.track }
        val session = active ?: newestOpen()?.let { RecordingSession.resume(store, it.id, nowUtc()) }
            ?: return@withLock null
        // Stamp the end time here: collectTrack() leaves it null while the
        // session is open, and the vault copy must be complete.
        val collected = session.collectTrack()?.let { it.copy(endedAtUtc = nowUtc()) }
        if (collected != null) commit(collected)
        val finished = session.finish(nowUtc())
        val canonical = collected ?: finished
        lastFinished = FinishedSession(session.id, canonical)
        active = null
        canonical
    }

    /**
     * Deletes the session this coordinator represents - the active session, or
     * the one just finished - with everything in it (segments, fixes, and
     * waypoints cascade), then clears the active session and the cached
     * finished track. Appends afterwards return false.
     */
    suspend fun discard() {
        mutex.withLock {
            val session = active
            if (session != null) {
                session.discard()
            } else {
                lastFinished?.let { store.deleteSession(it.id) }
            }
            active = null
            lastFinished = null
        }
    }

    /**
     * Open sessions in the store (RECORDING or PAUSED), for the UI to offer
     * recovery after process death. Includes this coordinator's own active
     * session while it is open. Read-only: it changes no state.
     */
    suspend fun recoverable(): List<RecordingSessionEntity> = mutex.withLock { store.openSessions() }
}
