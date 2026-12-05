// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class PinType {
    TRAIL_CAM, STAND_BLIND, TRAP, SECRET_FISHING_SPOT, BLOOD_TRAIL, TRAIL_MARKER, CAMP, WATER_SOURCE, HAZARD
}

enum class PinVisibility { PRIVATE_VAULT, TRUSTED_MESH, EXPORTABLE }

@Serializable
@Entity(tableName = "tactical_pins", indices = [Index(value = ["pin_type", "visibility"], name = "idx_pins_type_vis")])
data class VaultPin(
    @PrimaryKey @ColumnInfo(name = "pin_id") val id: String,
    @ColumnInfo(name = "pin_type") val type: PinType,
    val title: String,
    val lat: Double,
    val lon: Double,
    @ColumnInfo(name = "altitude_m") val altitudeM: Double? = null,
    @ColumnInfo(name = "facing_bearing_deg") val facingBearingDeg: Double? = null,
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT,
    @ColumnInfo(name = "trap_check_interval_hours") val trapCheckIntervalHours: Int? = null,
    @ColumnInfo(name = "last_checked_utc") val lastCheckedUtc: Long? = null,
    val notes: String = "",
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "updated_at_utc") val updatedAtUtc: Long
)

@Entity(
    tableName = "field_journal_entries",
    foreignKeys = [ForeignKey(
        entity = VaultPin::class, parentColumns = ["pin_id"], childColumns = ["pin_id"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("pin_id"), Index(value = ["created_at_utc"], name = "idx_journal_created")]
)
data class JournalEntry(
    @PrimaryKey @ColumnInfo(name = "entry_id") val id: String,
    val title: String,
    val body: String,
    @ColumnInfo(name = "created_at_utc") val createdAtUtc: Long,
    @ColumnInfo(name = "pin_id") val pinId: String? = null,
    @ColumnInfo(name = "voice_transcript") val voiceTranscript: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    @ColumnInfo(name = "barometer_hpa") val barometerHpa: Double? = null,
    @ColumnInfo(name = "wind_dir_deg") val windDirDeg: Double? = null,
    @ColumnInfo(name = "wind_speed_mps") val windSpeedMps: Double? = null,
    @ColumnInfo(name = "temp_c") val tempC: Double? = null,
    @ColumnInfo(name = "moon_phase") val moonPhase: String? = null,
    @ColumnInfo(name = "media_rel_path") val mediaRelPath: String? = null,
    @ColumnInfo(name = "exif_stripped") val exifStripped: Boolean = false
)

@Serializable
data class TrackPoint(val lat: Double, val lon: Double, val altitudeM: Double? = null, val atUtc: Long? = null)

@Entity(
    tableName = "mesh_peers",
    indices = [Index(value = ["ed25519_pubkey_hex"], name = "idx_mesh_peers_ed25519", unique = true)]
)
data class MeshPeerEntity(
    @PrimaryKey @ColumnInfo(name = "peer_id") val peerId: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "ed25519_pubkey_hex") val ed25519PubkeyHex: String,
    @ColumnInfo(name = "x25519_pubkey_hex") val x25519PubkeyHex: String,
    @ColumnInfo(name = "last_seen_utc") val lastSeenUtc: Long? = null,
    @ColumnInfo(name = "trust_level") val trustLevel: String = "VERIFIED"
)

@Entity(
    tableName = "mesh_ledger",
    indices = [Index(value = ["received_at_utc"], name = "idx_mesh_received")]
)
data class MeshLedgerEntity(
    @PrimaryKey @ColumnInfo(name = "packet_id") val packetId: String,
    @ColumnInfo(name = "sender_peer_id") val senderPeerId: String,
    @ColumnInfo(name = "packet_type") val packetType: String,
    @ColumnInfo(name = "cbor_payload") val cborPayload: ByteArray,
    @ColumnInfo(name = "signature_hex") val signatureHex: String,
    @ColumnInfo(name = "received_at_utc") val receivedAtUtc: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshLedgerEntity) return false
        return packetId == other.packetId && senderPeerId == other.senderPeerId &&
            packetType == other.packetType && cborPayload.contentEquals(other.cborPayload) &&
            signatureHex == other.signatureHex && receivedAtUtc == other.receivedAtUtc
    }
    override fun hashCode(): Int {
        var result = packetId.hashCode()
        result = 31 * result + senderPeerId.hashCode()
        result = 31 * result + packetType.hashCode()
        result = 31 * result + cborPayload.contentHashCode()
        result = 31 * result + signatureHex.hashCode()
        result = 31 * result + receivedAtUtc.hashCode()
        return result
    }
}

@Serializable
@Entity(tableName = "breadcrumb_tracks")
data class BreadcrumbTrack(
    @PrimaryKey @ColumnInfo(name = "track_id") val id: String,
    val name: String,
    @ColumnInfo(name = "points_json") val points: List<TrackPoint>,
    @ColumnInfo(name = "started_at_utc") val startedAtUtc: Long,
    @ColumnInfo(name = "ended_at_utc") val endedAtUtc: Long? = null,
    val visibility: PinVisibility = PinVisibility.PRIVATE_VAULT
)

class VaultConverters {
    @TypeConverter fun trackPoints(value: String): List<TrackPoint> = Json.decodeFromString(value)
    @TypeConverter fun trackPointsJson(value: List<TrackPoint>): String = Json.encodeToString(value)
    @TypeConverter fun pinType(value: String): PinType = PinType.valueOf(value)
    @TypeConverter fun pinTypeName(value: PinType): String = value.name
    @TypeConverter fun visibility(value: String): PinVisibility = PinVisibility.valueOf(value)
    @TypeConverter fun visibilityName(value: PinVisibility): String = value.name
}

object VaultPolicy {
    fun forStorage(pin: VaultPin): VaultPin {
        require(pin.id.isNotBlank() && pin.title.isNotBlank()) { "Pin ID and title are required" }
        require(pin.lat.isFinite() && pin.lat in -90.0..90.0) { "Invalid latitude" }
        require(pin.lon.isFinite() && pin.lon in -180.0..180.0) { "Invalid longitude" }
        require(pin.altitudeM == null || pin.altitudeM.isFinite())
        require(pin.facingBearingDeg == null || (pin.facingBearingDeg.isFinite() && pin.facingBearingDeg in 0.0..<360.0))
        require(pin.trapCheckIntervalHours == null || pin.trapCheckIntervalHours in 1..720)
        require(pin.createdAtUtc >= 0 && pin.updatedAtUtc >= pin.createdAtUtc)
        require(pin.lastCheckedUtc == null || pin.lastCheckedUtc >= 0)
        return if (pin.type == PinType.SECRET_FISHING_SPOT) {
            pin.copy(visibility = PinVisibility.PRIVATE_VAULT)
        } else pin
    }

    fun meshExport(pins: List<VaultPin>): List<VaultPin> = pins.filter {
        it.type != PinType.SECRET_FISHING_SPOT && it.visibility != PinVisibility.PRIVATE_VAULT
    }
}
