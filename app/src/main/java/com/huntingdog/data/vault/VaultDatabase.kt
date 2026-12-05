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
import com.huntingdog.core.map.OfflineMapPackManager
import com.huntingdog.data.map.SpatialExchangeCodec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import kotlinx.coroutines.flow.Flow
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper

const val MESH_CANDIDATES_SQL = "SELECT * FROM tactical_pins WHERE pin_type != 'SECRET_FISHING_SPOT' AND visibility IN ('TRUSTED_MESH', 'EXPORTABLE') ORDER BY pin_id"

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

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrack(track: BreadcrumbTrack)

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

    @Query("SELECT * FROM mesh_ledger WHERE packet_id = :packetId")
    suspend fun ledgerById(packetId: String): MeshLedgerEntity?

    @Query("SELECT COUNT(*) FROM mesh_ledger WHERE packet_id = :packetId")
    suspend fun ledgerCount(packetId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLedger(entry: MeshLedgerEntity)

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
    entities = [VaultPin::class, JournalEntry::class, BreadcrumbTrack::class, MeshPeerEntity::class, MeshLedgerEntity::class],
    version = 3,
    exportSchema = true
)
@TypeConverters(VaultConverters::class)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun dao(): VaultDao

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
                        }
                    })
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            for (operation in listOf("INSERT", "UPDATE")) {
                                db.execSQL(
                                    """CREATE TRIGGER secret_spot_${operation.lowercase()}_guard
                                        BEFORE $operation ON tactical_pins
                                        WHEN NEW.pin_type = 'SECRET_FISHING_SPOT' AND NEW.visibility != 'PRIVATE_VAULT'
                                        BEGIN SELECT RAISE(ABORT, 'Secret fishing spots must remain private'); END"""
                                )
                            }
                            // A combined type+visibility UPDATE must not launder a secret into a shareable pin.
                            db.execSQL(
                                """CREATE TRIGGER secret_spot_retype_guard
                                    BEFORE UPDATE OF pin_type ON tactical_pins
                                    WHEN OLD.pin_type = 'SECRET_FISHING_SPOT' AND NEW.pin_type != 'SECRET_FISHING_SPOT'
                                    BEGIN SELECT RAISE(ABORT, 'Secret fishing spots cannot be reclassified'); END"""
                            )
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
    suspend fun editPin(pin: VaultPin) = dao.savePin(VaultPolicy.forStorage(pin), OfflineMapPackManager.pinLimit(entitlement()), true)
    suspend fun importSpatial(pins: List<VaultPin>, tracks: List<BreadcrumbTrack>) {
        tracks.forEach { SpatialExchangeCodec.validateTrack(it) }
        dao.importSpatial(pins.map(VaultPolicy::forStorage), tracks, OfflineMapPackManager.pinLimit(entitlement()))
    }
    suspend fun meshExport(): List<VaultPin> = VaultPolicy.meshExport(dao.meshCandidates())
    val meshPeers = dao.observePeers()
    val meshLedger = dao.observeLedger()
    suspend fun meshPeerById(peerId: String): MeshPeerEntity? = dao.peerById(peerId)
    suspend fun meshLedgerContains(packetId: String): Boolean = dao.ledgerCount(packetId) > 0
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
}
