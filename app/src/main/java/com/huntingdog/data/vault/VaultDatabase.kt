// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import com.huntingdog.core.vault.TransferJournal
import com.huntingdog.core.vault.TransferPin
import com.huntingdog.core.vault.TransferPoint
import com.huntingdog.core.vault.TransferTrack
import com.huntingdog.core.vault.VaultTransferPayload
import com.huntingdog.core.map.OfflineMapPackManager
import com.huntingdog.data.map.SpatialExchangeCodec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import com.huntingdog.core.recon.ReconMissionPlan
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper

const val MESH_CANDIDATES_SQL = "SELECT * FROM tactical_pins WHERE pin_type != 'SECRET_FISHING_SPOT' AND visibility IN ('TRUSTED_MESH', 'EXPORTABLE') ORDER BY pin_id"

private val SECRET_GUARD_SQL = listOf(
    """CREATE TRIGGER IF NOT EXISTS secret_spot_insert_guard
        BEFORE INSERT ON tactical_pins
        WHEN NEW.pin_type = 'SECRET_FISHING_SPOT' AND NEW.visibility != 'PRIVATE_VAULT'
        BEGIN SELECT RAISE(ABORT, 'Secret fishing spots must remain private'); END""",
    """CREATE TRIGGER IF NOT EXISTS secret_spot_update_guard
        BEFORE UPDATE ON tactical_pins
        WHEN NEW.pin_type = 'SECRET_FISHING_SPOT' AND NEW.visibility != 'PRIVATE_VAULT'
        BEGIN SELECT RAISE(ABORT, 'Secret fishing spots must remain private'); END""",
    """CREATE TRIGGER IF NOT EXISTS secret_spot_retype_guard
        BEFORE UPDATE OF pin_type ON tactical_pins
        WHEN OLD.pin_type = 'SECRET_FISHING_SPOT' AND NEW.pin_type != 'SECRET_FISHING_SPOT'
        BEGIN SELECT RAISE(ABORT, 'Secret fishing spots cannot be reclassified'); END"""
)

@Dao
interface VaultDao {
    @Query("SELECT * FROM tactical_pins ORDER BY updated_at_utc DESC, pin_id")
    fun observePins(): Flow<List<VaultPin>>

    @Query("SELECT * FROM tactical_pins ORDER BY pin_id")
    suspend fun pins(): List<VaultPin>

    @Query(MESH_CANDIDATES_SQL)
    suspend fun meshCandidates(): List<VaultPin>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPin(pin: VaultPin)

    @Update
    suspend fun updatePin(pin: VaultPin): Int

    @Query("SELECT COUNT(*) FROM tactical_pins")
    suspend fun pinCount(): Int

    @Transaction
    suspend fun savePin(pin: VaultPin, limit: Int, editing: Boolean) {
        if (editing) {
            check(updatePin(pin) == 1) { "Pin no longer exists" }
        } else {
            require(pinCount() < limit) { "Pin limit reached" }
            insertPin(pin)
        }
    }

    @Query("SELECT * FROM breadcrumb_tracks ORDER BY track_id")
    fun observeTracks(): Flow<List<BreadcrumbTrack>>

    @Query("SELECT * FROM breadcrumb_tracks WHERE track_id = :id")
    suspend fun trackById(id: String): BreadcrumbTrack?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrack(track: BreadcrumbTrack)

    @Update
    suspend fun updateTrack(track: BreadcrumbTrack): Int

    @Query("DELETE FROM breadcrumb_tracks WHERE track_id = :id")
    suspend fun deleteTrack(id: String)

    @Transaction
    suspend fun importSpatial(pins: List<VaultPin>, tracks: List<BreadcrumbTrack>, limit: Int) {
        require(pinCount().toLong() + pins.size <= limit) { "Pin limit reached" }
        pins.forEach { insertPin(it) }
        tracks.forEach { insertTrack(it) }
    }

    @Query("DELETE FROM tactical_pins WHERE pin_id = :id")
    suspend fun deletePin(id: String)

    @Query("SELECT * FROM field_journal_entries ORDER BY created_at_utc DESC, entry_id")
    fun observeJournal(): Flow<List<JournalEntry>>

    @Query("SELECT * FROM field_journal_entries ORDER BY entry_id")
    suspend fun journal(): List<JournalEntry>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertJournal(entry: JournalEntry)

    @Query("DELETE FROM field_journal_entries WHERE entry_id = :id")
    suspend fun deleteJournal(id: String)

    @Query("SELECT * FROM mesh_peers ORDER BY display_name, peer_id")
    fun observePeers(): Flow<List<MeshPeerEntity>>

    @Query("SELECT * FROM mesh_peers ORDER BY display_name, peer_id")
    suspend fun peers(): List<MeshPeerEntity>

    @Query("SELECT * FROM mesh_peers WHERE peer_id = :peerId")
    suspend fun peerById(peerId: String): MeshPeerEntity?

    @Query("SELECT * FROM mesh_peers WHERE ed25519_pubkey_hex = :publicKeyHex")
    suspend fun peerByEd25519PublicKey(publicKeyHex: String): MeshPeerEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPeer(peer: MeshPeerEntity)

    @Query("UPDATE mesh_peers SET last_seen_utc = :seenAtUtc WHERE peer_id = :peerId")
    suspend fun updatePeerLastSeen(peerId: String, seenAtUtc: Long): Int

    @Query("SELECT * FROM mesh_ledger ORDER BY received_at_utc DESC, packet_id")
    fun observeLedger(): Flow<List<MeshLedgerEntity>>

    @Query("SELECT * FROM mesh_ledger ORDER BY received_at_utc DESC, packet_id")
    suspend fun ledger(): List<MeshLedgerEntity>

    @Query("SELECT COUNT(*) FROM mesh_ledger WHERE packet_id = :packetId")
    suspend fun ledgerCount(packetId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLedger(entry: MeshLedgerEntity)

    @Query("SELECT * FROM drone_missions ORDER BY created_at_utc DESC, mission_id")
    fun observeDroneMissions(): Flow<List<DroneMissionEntity>>

    @Query("SELECT * FROM drone_missions ORDER BY created_at_utc DESC, mission_id")
    suspend fun droneMissions(): List<DroneMissionEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDroneMission(mission: DroneMissionEntity)

    @Query("DELETE FROM drone_missions WHERE mission_id = :id")
    suspend fun deleteDroneMission(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPin(pin: VaultPin)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: BreadcrumbTrack)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJournal(entry: JournalEntry)

    @Transaction
    suspend fun importVaultTransfer(
        pins: List<VaultPin>,
        tracks: List<BreadcrumbTrack>,
        journal: List<JournalEntry>
    ) {
        pins.forEach { upsertPin(VaultPolicy.forStorage(it)) }
        tracks.forEach { upsertTrack(it) }
        journal.forEach { upsertJournal(it) }
    }

    @Transaction
    suspend fun saveReceivedPacket(entry: MeshLedgerEntity, pins: List<VaultPin>, limit: Int): Boolean {
        if (ledgerCount(entry.packetId) > 0) return false
        require(pinCount().toLong() + pins.size <= limit) { "Pin limit reached" }
        insertLedger(entry)
        val existingIds = pins().mapTo(mutableSetOf()) { it.id }
        pins.forEach { pin ->
            val stored = if (pin.id in existingIds) pin.copy(id = java.util.UUID.randomUUID().toString()) else pin
            existingIds += stored.id
            insertPin(VaultPolicy.forStorage(stored))
        }
        return true
    }
}

@Database(
    entities = [VaultPin::class, JournalEntry::class, BreadcrumbTrack::class, MeshPeerEntity::class, MeshLedgerEntity::class, DroneMissionEntity::class, DeltaJournalEntity::class, RecordingSessionEntity::class, RecordingSegmentEntity::class, RecordingFixEntity::class, RecordingWaypointEntity::class],
    version = 6,
    exportSchema = true
)
@TypeConverters(VaultConverters::class)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun dao(): VaultDao
    abstract fun deltaJournalDao(): DeltaJournalDao
    abstract fun recordingSessionDao(): RecordingSessionDao

    companion object {
        const val NAME = "field_vault.db"

        fun open(context: Context, name: String = NAME, key: ByteArray? = null): VaultDatabase {
            System.loadLibrary("sqlcipher")
            val password = key ?: VaultKeyStore(context, name).loadOrCreate()
            return try {
                Room.databaseBuilder(context, VaultDatabase::class.java, name)
                    .openHelperFactory(PreservingCipherFactory(password))
                    .setJournalMode(JournalMode.TRUNCATE)
                    .addMigrations(object : Migration(1, 2) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE IF NOT EXISTS breadcrumb_tracks (
                                track_id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, points_json TEXT NOT NULL,
                                started_at_utc INTEGER NOT NULL, ended_at_utc INTEGER, visibility TEXT NOT NULL)""")
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    }, object : Migration(2, 3) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE IF NOT EXISTS mesh_peers (
                                peer_id TEXT NOT NULL PRIMARY KEY, display_name TEXT NOT NULL,
                                ed25519_pubkey_hex TEXT NOT NULL, x25519_pubkey_hex TEXT NOT NULL,
                                last_seen_utc INTEGER, trust_level TEXT NOT NULL)""")
                            db.execSQL("""CREATE UNIQUE INDEX IF NOT EXISTS idx_mesh_peers_ed25519
                                ON mesh_peers(ed25519_pubkey_hex)""")
                            db.execSQL("""CREATE TABLE IF NOT EXISTS mesh_ledger (
                                packet_id TEXT NOT NULL PRIMARY KEY, sender_peer_id TEXT NOT NULL,
                                packet_type TEXT NOT NULL CHECK(packet_type IN ('PIN_SHARE', 'TEXT_MSG', 'SOS_BEACON', 'STAND_STATUS')),
                                cbor_payload BLOB NOT NULL, signature_hex TEXT NOT NULL, received_at_utc INTEGER NOT NULL)""")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_mesh_received ON mesh_ledger(received_at_utc)")
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    }, object : Migration(3, 4) {
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE IF NOT EXISTS drone_missions (
                                mission_id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, adapter_type TEXT NOT NULL,
                                home_lat REAL NOT NULL, home_lon REAL NOT NULL, waypoints_json TEXT NOT NULL,
                                rth_altitude_m REAL NOT NULL, vlos_confirmed INTEGER NOT NULL,
                                dnr_compliance_ack INTEGER NOT NULL, status TEXT NOT NULL,
                                captured_media_json TEXT NOT NULL DEFAULT '[]', created_at_utc INTEGER NOT NULL)""")
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    }, object : Migration(4, 5) {
                        // REA auto-copy C9 (QField delta journal, ideas-only): the
                        // journal lives in the DB as delta_journal rows, one per
                        // delta, with the full entry JSON as the source of truth.
                        // The method CHECK mirrors the packet_type CHECK precedent
                        // in Migration(2, 3): it lives in migration SQL only, not
                        // in the Room entity or the exported schema JSON.
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE IF NOT EXISTS delta_journal (
                                delta_uuid TEXT NOT NULL PRIMARY KEY, journal_id TEXT NOT NULL,
                                project_id TEXT NOT NULL, method TEXT NOT NULL CHECK(method IN ('create', 'patch', 'delete')),
                                local_layer_id TEXT NOT NULL, source_layer_id TEXT NOT NULL,
                                local_pk TEXT NOT NULL, source_pk TEXT NOT NULL,
                                delta_json TEXT NOT NULL, sequence INTEGER NOT NULL, created_at_utc INTEGER NOT NULL)""")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_delta_journal_id ON delta_journal(journal_id, sequence)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_delta_journal_feature ON delta_journal(local_layer_id, local_pk)")
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    }, object : Migration(5, 6) {
                        // REA auto-copy wave 2 item 4 (OsmAnd 2C, SQLite
                        // recording session, ideas-only): the
                        // session/segment/fix/waypoint tables behind the
                        // live track recorder. The status CHECK lives in
                        // migration SQL only, not in the Room entity or
                        // the exported schema JSON — the same split as
                        // the delta_journal method CHECK in
                        // Migration(4, 5) and the mesh_ledger packet_type
                        // CHECK in Migration(2, 3).
                        override fun migrate(db: SupportSQLiteDatabase) {
                            db.execSQL("""CREATE TABLE IF NOT EXISTS recording_sessions (
                                session_id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL,
                                status TEXT NOT NULL CHECK(status IN ('RECORDING', 'PAUSED', 'FINISHED', 'DISCARDED')),
                                started_at_utc INTEGER NOT NULL, ended_at_utc INTEGER,
                                created_at_utc INTEGER NOT NULL, updated_at_utc INTEGER NOT NULL)""")
                            db.execSQL("""CREATE TABLE IF NOT EXISTS recording_segments (
                                segment_id TEXT NOT NULL PRIMARY KEY, session_id TEXT NOT NULL,
                                segment_index INTEGER NOT NULL, started_at_utc INTEGER NOT NULL, ended_at_utc INTEGER,
                                FOREIGN KEY(session_id) REFERENCES recording_sessions(session_id) ON DELETE CASCADE)""")
                            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_recording_segments_session ON recording_segments(session_id, segment_index)")
                            db.execSQL("""CREATE TABLE IF NOT EXISTS recording_fixes (
                                fix_id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, segment_id TEXT NOT NULL,
                                sequence INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
                                altitude_m REAL, accuracy_m REAL, heading_deg REAL, at_utc INTEGER NOT NULL, elapsed_nanos INTEGER NOT NULL,
                                FOREIGN KEY(session_id) REFERENCES recording_sessions(session_id) ON DELETE CASCADE,
                                FOREIGN KEY(segment_id) REFERENCES recording_segments(segment_id) ON DELETE CASCADE)""")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_recording_fixes_session ON recording_fixes(session_id)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_recording_fixes_segment ON recording_fixes(segment_id, sequence)")
                            db.execSQL("""CREATE TABLE IF NOT EXISTS recording_waypoints (
                                waypoint_id TEXT NOT NULL PRIMARY KEY, session_id TEXT NOT NULL, segment_id TEXT,
                                lat REAL NOT NULL, lon REAL NOT NULL, altitude_m REAL,
                                title TEXT NOT NULL, notes TEXT NOT NULL, at_utc INTEGER NOT NULL,
                                FOREIGN KEY(session_id) REFERENCES recording_sessions(session_id) ON DELETE CASCADE,
                                FOREIGN KEY(segment_id) REFERENCES recording_segments(segment_id) ON DELETE CASCADE)""")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_recording_waypoints_session ON recording_waypoints(session_id)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS idx_recording_waypoints_segment ON recording_waypoints(segment_id)")
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    })
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }

                        override fun onOpen(db: SupportSQLiteDatabase) {
                            SECRET_GUARD_SQL.forEach { sql -> db.execSQL(sql) }
                        }
                    })
                    // No destructive migrations or automatic recovery/reset on key failure.
                    .build()
            } catch (failure: Exception) {
                password.fill(0)
                throw failure
            }
        }
    }
}

private class PreservingCipherFactory(private val password: ByteArray) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val original = configuration.callback
        // SQLCipher's convenience SupportOpenHelperFactory does not forward onCorruption.
        // Install the non-deleting handler at the native SQLiteOpenHelper boundary itself.
        val corruptionHandler = DatabaseErrorHandler { _, _ ->
            throw IllegalStateException("Vault authentication/integrity failure; original data retained")
        }
        return object : SQLiteOpenHelper(
            configuration.context, configuration.name, password, null, original.version,
            0, corruptionHandler, null, false
        ) {
            override fun onConfigure(db: SQLiteDatabase) = original.onConfigure(db)
            override fun onCreate(db: SQLiteDatabase) = original.onCreate(db)
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
                original.onUpgrade(db, oldVersion, newVersion)
            override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
                original.onDowngrade(db, oldVersion, newVersion)
            override fun onOpen(db: SQLiteDatabase) = original.onOpen(db)
            override fun close() {
                try {
                    super.close()
                } finally {
                    password.fill(0)
                }
            }
        }
    }
}

class VaultRepository(
    private val dao: VaultDao,
    private val entitlement: () -> EntitlementSnapshot = { EntitlementSnapshot(EntitlementTier.FREE) }
) {
    val pins = dao.observePins()
    val journal = dao.observeJournal()
    val tracks = dao.observeTracks()
    suspend fun addPin(pin: VaultPin) = dao.savePin(VaultPolicy.forStorage(pin), OfflineMapPackManager.pinLimit(entitlement()), false)
    suspend fun editPin(pin: VaultPin) {
        // A-P3-17: repository-level reclassification guard. The UI disables the
        // type chips and the secret_spot_retype_guard trigger aborts the write,
        // but neither is a named validation error at this layer: load the stored
        // pin and reject a secret-spot retype here, before the DAO call, so the
        // caller gets "Secret fishing spots cannot be reclassified" instead of
        // a raw SQLite trigger abort.
        val stored = dao.pins().firstOrNull { it.id == pin.id }
        require(stored == null || stored.type != PinType.SECRET_FISHING_SPOT || stored.type == pin.type) {
            "Secret fishing spots cannot be reclassified"
        }
        dao.savePin(VaultPolicy.forStorage(pin), OfflineMapPackManager.pinLimit(entitlement()), true)
    }
    suspend fun importSpatial(pins: List<VaultPin>, tracks: List<BreadcrumbTrack>) {
        tracks.forEach { SpatialExchangeCodec.validateTrack(it) }
        // A-P3-4: imports are new private records. The invariant used to live
        // only at the single production caller (FieldViewModel.importSpatial);
        // forStorage coerces SECRET_FISHING_SPOT to private but leaves an
        // imported TRUSTED_MESH/EXPORTABLE visibility intact, so any future
        // caller bypassed it. Force private here, at the repository.
        dao.importSpatial(
            pins.map { VaultPolicy.forStorage(it).copy(visibility = PinVisibility.PRIVATE_VAULT) },
            tracks, OfflineMapPackManager.pinLimit(entitlement())
        )
    }
    suspend fun meshExport(): List<VaultPin> = VaultPolicy.meshExport(dao.meshCandidates())
    val meshPeers = dao.observePeers()
    val meshLedger = dao.observeLedger()
    suspend fun meshLedgerContains(packetId: String): Boolean = dao.ledgerCount(packetId) > 0
    suspend fun ledgerEntries(): List<MeshLedgerEntity> = dao.ledger()
    val droneMissions = dao.observeDroneMissions().map { missions -> missions.map { it.toMissionPlan() } }
    suspend fun saveDroneMission(plan: ReconMissionPlan) {
        plan.validate()
        dao.insertDroneMission(plan.toDroneMissionEntity())
    }
    suspend fun deleteDroneMission(id: String) = dao.deleteDroneMission(id)
    suspend fun pairMeshPeer(peer: MeshPeerEntity) {
        require(peer.peerId.isNotBlank() && peer.displayName.isNotBlank())
        require(peer.ed25519PubkeyHex.matches(Regex("[0-9a-f]{64}")))
        require(peer.x25519PubkeyHex.matches(Regex("[0-9a-f]{64}")))
        require(peer.trustLevel.isNotBlank() && peer.trustLevel.length <= 32)
        val byId = dao.peerById(peer.peerId)
        val byKey = dao.peerByEd25519PublicKey(peer.ed25519PubkeyHex)
        require(byId == null || byId == peer.copy(lastSeenUtc = byId.lastSeenUtc)) { "Peer ID is already bound to different keys" }
        require(byKey == null || byKey.peerId == peer.peerId) { "Signing key is already bound to a different peer" }
        if (byId == null) dao.insertPeer(peer)
    }
    suspend fun recordReceivedMeshPacket(entry: MeshLedgerEntity, pins: List<VaultPin>): Boolean {
        pins.forEach { pin ->
            require(pin.type != PinType.SECRET_FISHING_SPOT) { "Secret fishing spots must never enter mesh packets" }
            require(pin.visibility != PinVisibility.PRIVATE_VAULT) { "Private pins must never enter mesh packets" }
            VaultPolicy.forStorage(pin)
        }
        val recorded = dao.saveReceivedPacket(entry, pins, OfflineMapPackManager.pinLimit(entitlement()))
        if (recorded) dao.updatePeerLastSeen(entry.senderPeerId, entry.receivedAtUtc)
        return recorded
    }
    /** G5: record contact with a peer. Receives already update lastSeenUtc in
     * recordReceivedMeshPacket; sends did not, so a peer that only ever
     * received from us looked permanently stale. */
    suspend fun notePeerContact(peerId: String, atUtc: Long) {
        dao.updatePeerLastSeen(peerId, atUtc)
    }
    suspend fun deletePin(id: String) = dao.deletePin(id)
    suspend fun addJournal(entry: JournalEntry) {
        require(entry.id.isNotBlank() && entry.title.isNotBlank() && entry.body.isNotBlank())
        // Media import/EXIF processing is not implemented; reject any sanitization claim.
        require(entry.mediaRelPath == null && !entry.exifStripped) {
            "Media import/EXIF processing is not implemented"
        }
        dao.insertJournal(entry)
    }
    suspend fun deleteJournal(id: String) = dao.deleteJournal(id)

    suspend fun importVaultTransfer(payload: VaultTransferPayload): VaultImportCounts {
        val existingPins = dao.pins().associateBy { it.id }
        var skippedRetypes = 0
        val pins = payload.pins.map { it.toVaultPin() }.filter { pin ->
            val stored = existingPins[pin.id]
            val allowed = stored == null ||
                stored.type != PinType.SECRET_FISHING_SPOT ||
                pin.type == PinType.SECRET_FISHING_SPOT
            if (!allowed) skippedRetypes++
            allowed
        }
        val tracks = payload.tracks.map { it.toBreadcrumbTrack() }
        val journal = payload.journal.map { it.toJournalEntry() }
        journal.forEach { entry ->
            require(entry.mediaRelPath == null && !entry.exifStripped) {
                "Transfer journal entry carries unsupported media references"
            }
        }
        dao.importVaultTransfer(pins, tracks, journal)
        return VaultImportCounts(
            pins = pins.size,
            tracks = tracks.size,
            journal = journal.size,
            skippedRetypes = skippedRetypes
        )
    }
}

data class VaultImportCounts(
    val pins: Int,
    val tracks: Int,
    val journal: Int,
    val skippedRetypes: Int
)

private fun TransferPin.toVaultPin(): VaultPin = VaultPin(
    id = id,
    type = PinType.valueOf(type),
    title = title,
    lat = lat,
    lon = lon,
    altitudeM = altitudeM,
    facingBearingDeg = facingBearingDeg,
    visibility = PinVisibility.valueOf(visibility),
    trapCheckIntervalHours = trapCheckIntervalHours,
    lastCheckedUtc = lastCheckedUtc,
    notes = notes,
    createdAtUtc = createdAtUtc,
    updatedAtUtc = updatedAtUtc
)

private fun TransferTrack.toBreadcrumbTrack(): BreadcrumbTrack = BreadcrumbTrack(
    id = id,
    name = name,
    points = points.map { it.toTrackPoint() },
    startedAtUtc = startedAtUtc,
    endedAtUtc = endedAtUtc,
    visibility = PinVisibility.valueOf(visibility)
)

private fun TransferPoint.toTrackPoint(): TrackPoint = TrackPoint(
    lat = lat,
    lon = lon,
    altitudeM = altitudeM,
    atUtc = atUtc
)

private fun TransferJournal.toJournalEntry(): JournalEntry = JournalEntry(
    id = id,
    title = title,
    body = body,
    createdAtUtc = createdAtUtc,
    pinId = pinId,
    voiceTranscript = voiceTranscript,
    lat = lat,
    lon = lon,
    barometerHpa = barometerHpa,
    windDirDeg = windDirDeg,
    windSpeedMps = windSpeedMps,
    tempC = tempC,
    moonPhase = moonPhase,
    mediaRelPath = mediaRelPath,
    exifStripped = exifStripped
)
