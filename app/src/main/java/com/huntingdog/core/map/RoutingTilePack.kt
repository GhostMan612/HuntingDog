// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// REA auto-copy, Gaia GPS pattern 7D (ideas-only — see docs/rea/gaia-routing-packs.md):
// on-device routing engine + per-area routing-tile packs. Gaia GPS 2025.5
// (Outside, Inc., proprietary) ships routing as a separate downloadable data
// type per area ("Download Offline Routing Data" / "Offline Routing Tiles
// Downloaded") and degrades honestly when it is missing while offline.
// This is a fresh reimplementation of that observed behaviour: no Gaia code,
// no decompiled source, no Valhalla dependency, no turn-by-turn engine.
// The engine choice is a follow-up evaluation; this file is only the pack
// model, the registry, and the availability check a future engine reads.

package com.huntingdog.core.map

import com.huntingdog.core.HeavyTransferGuard
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Geographic bounds of one routing-tile pack. Degrees; min must not exceed max. */
@Serializable
data class RoutingBounds(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
) {
    init {
        require(minLat in -90.0..90.0 && maxLat in -90.0..90.0) { "Latitude out of range" }
        require(minLon in -180.0..180.0 && maxLon in -180.0..180.0) { "Longitude out of range" }
        require(minLat <= maxLat && minLon <= maxLon) { "Bounds are inverted" }
    }
}

/**
 * One per-area routing-tile pack: the offline routing data for a single area,
 * stored and downloaded separately from the area's map tiles. The pack is an
 * opaque blob — only the routing engine chosen later interprets its bytes —
 * so the model records provenance (area, bounds, tile count, size, format
 * version) and never the engine's internals.
 *
 * [areaId] links the pack to its area. By convention it is the id of the
 * [OfflineMapPack] the routing data covers, so a routing pack is never
 * mistaken for standalone map data; the link is by convention, not a foreign
 * key, because packs live as files, not Room rows.
 */
@Serializable
data class RoutingTilePack(
    val id: String,
    val areaId: String,
    val name: String,
    val bounds: RoutingBounds,
    val tileCount: Long,
    val sizeBytes: Long,
    val formatVersion: Int = RoutingTilePackManager.FORMAT_VERSION,
    val downloadedAtEpochMs: Long,
)

/** User-facing copy for the offline-snapping degradation (pattern 7D). */
object SnappingMessages {
    /**
     * The honest degradation message, adapted from the copy Gaia GPS shows
     * when snapping is requested in an area with no offline routing data:
     * "Snapping is unavailable in this area while offline. Download this
     * area when you have internet access to enable offline routing."
     * Kept in sync with `offline_snapping_unavailable` in strings.xml.
     */
    const val OFFLINE_UNAVAILABLE =
        "Snapping is unavailable in this area while offline. Download this area " +
            "when you have internet access to enable offline routing."

    /** Neutral wording for the online case (our own words, not Gaia copy). */
    const val NO_PACK = "Offline routing data is not downloaded for this area yet."
}

/** Whether snap-to-trail is available for an area right now. */
sealed interface SnappingAvailability {
    /** Routing data for the area is on-device; snapping data is covered. */
    data class Covered(val pack: RoutingTilePack) : SnappingAvailability

    /** Offline, and no routing pack covers the area. Shows [message]. */
    data class UnavailableOffline(val message: String = SnappingMessages.OFFLINE_UNAVAILABLE) :
        SnappingAvailability

    /** Online, but no routing pack covers the area. Shows [message]. */
    data class UnavailableNoPack(val message: String = SnappingMessages.NO_PACK) :
        SnappingAvailability
}

/**
 * Availability check for snap-to-trail. The routing engine itself does not
 * exist yet, so this answers only the data question — is the area's routing
 * data on-device? — and reports the honest degradation when it is not.
 * A [Covered] result means the data is present; it does not mean a route can
 * be computed today.
 */
object RoutingAvailability {
    fun checkSnapping(packs: RoutingTilePackManager, areaId: String, online: Boolean): SnappingAvailability {
        val pack = packs.packForArea(areaId)
        if (pack != null) return SnappingAvailability.Covered(pack)
        return if (online) SnappingAvailability.UnavailableNoPack()
        else SnappingAvailability.UnavailableOffline()
    }
}

/**
 * Registry for per-area routing-tile packs. Mirrors the [OfflineMapPackManager]
 * storage shape — SHA-256 content id, `<id>.routing` data file,
 * `<id>.routing-pack.json` registration, atomic staging write — so the two
 * pack types share the same integrity and crash-safety properties without
 * sharing code that could couple their formats.
 *
 * One pack per area: re-downloading an area's routing data is remove +
 * register (the [PackDownloadQueue.startUpdate] path requeues it). Routing
 * packs carry no entitlement gate yet — whether free/pro limits apply to
 * them is a follow-up decision, not something to guess here.
 */
class RoutingTilePackManager(
    private val directory: File,
) {
    /**
     * Download queue for routing packs. Same [PackDownloadQueue] as map
     * packs (queue, progress reporting, retry, free-space gate); the
     * transport that moves bytes reports through it. Pack ids in the queue
     * are routing-pack ids, so map and routing downloads never collide.
     */
    val downloadQueue: PackDownloadQueue = PackDownloadQueue(directory)

    fun packs(): List<RoutingTilePack> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { it.name.endsWith(".routing-pack.json") }.sortedBy { it.name }
            .mapNotNull {
                runCatching { Json.decodeFromString<RoutingTilePack>(it.readText()) }.getOrNull()
                    ?.takeIf { pack -> isValid(pack) }
            }
    }

    private fun isValid(pack: RoutingTilePack): Boolean {
        if (!pack.id.matches(Regex("[a-f0-9]{64}"))) return false
        if (!pack.areaId.matches(AREA_ID_REGEX)) return false
        if (pack.name.length !in 1..160) return false
        if (pack.tileCount < 0 || pack.sizeBytes < 0) return false
        if (pack.formatVersion != FORMAT_VERSION) return false
        val data = File(directory, "${pack.id}.$DATA_EXTENSION")
        if (!data.isFile || data.length() != pack.sizeBytes) return false
        return true
    }

    /** The routing pack covering [areaId], or null when the area has none. */
    fun packForArea(areaId: String): RoutingTilePack? = packs().firstOrNull { it.areaId == areaId }

    /** Whether routing data for [areaId] is on-device. */
    fun hasPackForArea(areaId: String): Boolean = packForArea(areaId) != null

    fun file(pack: RoutingTilePack): File {
        require(packs().any { it == pack }) { "Pack is not registered" }
        return File(directory, "${pack.id}.$DATA_EXTENSION")
    }

    fun remove(pack: RoutingTilePack) = synchronized(lock) {
        val target = file(pack)
        check(File(directory, "${pack.id}.routing-pack.json").delete()) { "Could not remove pack registration" }
        check(target.delete()) { "Could not remove pack file" }
    }

    fun orphanedPackFiles(): List<File> = synchronized(lock) {
        val registered = packs().map { it.id }.toSet()
        directory.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.endsWith(".$DATA_EXTENSION") &&
                file.name.substringBeforeLast('.') !in registered
        }.sortedBy { it.name }
    }

    fun removeOrphanedPackFile(name: String): Boolean = synchronized(lock) {
        require(name.matches(Regex("[a-f0-9]{64}\\.$DATA_EXTENSION"))) { "Invalid pack file name" }
        val file = File(directory, name)
        name in orphanedPackFiles().map { it.name } && file.delete()
    }

    /**
     * `.routing-pack.json` registrations that fail to parse or fail
     * validation. packs() silently drops them, so they are listed here
     * instead of lingering invisibly — the same J1 lesson as map packs.
     */
    fun corruptPackRegistrations(): List<File> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.endsWith(".routing-pack.json") &&
                runCatching { Json.decodeFromString<RoutingTilePack>(file.readText()) }.getOrNull()
                    ?.let { pack -> isValid(pack) } != true
        }.sortedBy { it.name }
    }

    fun removeCorruptPackRegistration(name: String): Boolean = synchronized(lock) {
        require(name.endsWith(".routing-pack.json") && !name.contains("/") && !name.contains("\\")) {
            "Invalid pack registration name"
        }
        val file = File(directory, name)
        name in corruptPackRegistrations().map { it.name } && file.delete()
    }

    /**
     * Imports routing data for [areaId] from [input]. The data is opaque —
     * the future engine validates the payload; this registry validates only
     * the envelope (area, name, bounds, tile count, size cap) and the
     * content hash. One pack per area; importing a second pack for the same
     * area is an error — remove the old one first. Re-importing identical
     * bytes returns the existing pack (same SHA-256 id), as map packs do.
     */
    fun register(
        areaId: String,
        name: String,
        bounds: RoutingBounds,
        tileCount: Long,
        input: InputStream,
        maxBytes: Long = 1L * 1024 * 1024 * 1024,
    ): RoutingTilePack =
        HeavyTransferGuard.runExclusive("routing pack import") {
            input.use { source -> synchronized(lock) {
                require(areaId.matches(AREA_ID_REGEX)) { "Invalid area id" }
                require(name.length in 1..160)
                require(tileCount >= 0) { "tileCount must not be negative" }
                require(maxBytes > 0)
                check(directory.isDirectory || directory.mkdirs())
                val pending = File.createTempFile("import-", ".pending", directory)
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    var total = 0L
                    pending.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= maxBytes) { "Routing pack exceeds the import limit" }
                            digest.update(buffer, 0, count)
                            out.write(buffer, 0, count)
                        }
                        out.fd.sync()
                    }
                    val id = digest.digest().joinToString("") { "%02x".format(it) }
                    packs().firstOrNull { it.id == id }?.let { return@synchronized it }
                    require(packs().none { it.areaId == areaId }) {
                        "Routing pack already exists for area $areaId"
                    }
                    val pack = RoutingTilePack(
                        id = id,
                        areaId = areaId,
                        name = name,
                        bounds = bounds,
                        tileCount = tileCount,
                        sizeBytes = total,
                        downloadedAtEpochMs = System.currentTimeMillis(),
                    )
                    val target = File(directory, "$id.$DATA_EXTENSION")
                    Files.move(
                        pending.toPath(), target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                    )
                    val metadata = File(directory, "$id.routing-pack.json")
                    val staging = File(directory, "$id.routing-pack.json.pending")
                    try {
                        staging.outputStream().use { out ->
                            out.write(Json.encodeToString(pack).toByteArray(Charsets.UTF_8))
                            out.fd.sync()
                        }
                        Files.move(staging.toPath(), metadata.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    } catch (failure: Exception) {
                        target.delete()
                        throw failure
                    } finally { staging.delete() }
                    pack
                } finally { pending.delete() }
            } }
        }

    companion object {
        private val lock = Any()
        const val FORMAT_VERSION = 1
        const val DATA_EXTENSION = "routing"
        private val AREA_ID_REGEX = Regex("[A-Za-z0-9._-]{1,128}")
    }
}
