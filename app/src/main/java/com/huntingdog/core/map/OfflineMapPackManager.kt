// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import com.huntingdog.core.HeavyTransferGuard
import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.EntitlementTier
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class MapPackFormat { PMTILES, MBTILES }

@Serializable
data class MapPackDetails(
    val vector: Boolean = false, val layers: List<String> = emptyList(),
    val centerLat: Double = 46.0, val centerLon: Double = -94.5, val zoom: Double = 6.0,
    val attribution: String = ""
)

@Serializable
data class OfflineMapPack(val id: String, val name: String, val extension: String, val details: MapPackDetails)

class OfflineMapPackManager(
    private val directory: File,
    private val entitlement: () -> EntitlementSnapshot,
    private val inspect: (File, MapPackFormat) -> MapPackDetails
) {
    /**
     * Download queue for offline packs (REA auto-copy C1, adapted from Organic
     * Maps MapManager.java, Apache-2.0 — see PackDownloadQueue.kt). Owns the
     * queue, progress reporting, retry, and free-space gate; the transport
     * that moves bytes reports through it. Kept out of the constructor so
     * existing call sites (trailing-lambda `inspect`) keep compiling.
     */
    val downloadQueue: PackDownloadQueue = PackDownloadQueue(directory)

    /**
     * Reference-count registry for offline tilesets (REA auto-copy wave 2,
     * item 10/15 — BaseMap pattern 11B, ideas-only; see
     * TilesetRefcountRegistry.kt). Each tileset tracks which packs/regions
     * reference it; pruning deletes only tilesets with zero live references.
     * Kept out of the constructor so existing call sites keep compiling, the
     * same as [downloadQueue].
     */
    val refcountRegistry: TilesetRefcountRegistry = TilesetRefcountRegistry(directory)

    /**
     * Deletes every registered pack with zero live references in
     * [refcountRegistry] and returns the deleted packs. A pack with at least
     * one live reference is never deleted. Refuses (throws
     * [IllegalStateException]) when the registry file is unreadable — unknown
     * references must block pruning, never license it.
     */
    fun pruneUnreferencedPacks(): List<OfflineMapPack> = synchronized(lock) {
        val prunable = refcountRegistry.prunableTilesets(packs().map { it.id }).toSet()
        packs().filter { it.id in prunable }.onEach { remove(it) }
    }

    fun packs(): List<OfflineMapPack> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { it.name.endsWith(".pack.json") }.sortedBy { it.name }.mapNotNull {
            runCatching { Json.decodeFromString<OfflineMapPack>(it.readText()) }.getOrNull()?.takeIf { pack ->
                pack.id.matches(Regex("[a-f0-9]{64}")) && pack.extension in listOf("pmtiles", "mbtiles") &&
                    File(directory, "${pack.id}.${pack.extension}").isFile
            }
        }
    }

    fun availablePacks(): List<OfflineMapPack> = packs().take(if (unlimited(entitlement())) Int.MAX_VALUE else 1)
    fun file(pack: OfflineMapPack): File {
        require(packs().any { it == pack }) { "Pack is not registered" }
        return File(directory, "${pack.id}.${pack.extension}")
    }

    fun remove(pack: OfflineMapPack) = synchronized(lock) {
        val target = file(pack)
        check(File(directory, "${pack.id}.pack.json").delete()) { "Could not remove pack registration" }
        check(target.delete()) { "Could not remove pack file" }
        // The tileset is gone, so its references would dangle — drop them.
        // A later re-import of the same content starts with zero references.
        refcountRegistry.clear(pack.id)
    }

    fun orphanedPackFiles(): List<File> = synchronized(lock) {
        val registered = packs().map { it.id }.toSet()
        directory.listFiles().orEmpty().filter { file ->
            file.isFile &&
                (file.name.endsWith(".pmtiles") || file.name.endsWith(".mbtiles")) &&
                file.name.substringBeforeLast('.') !in registered
        }.sortedBy { it.name }
    }

    fun removeOrphanedPackFile(name: String): Boolean = synchronized(lock) {
        require(name.matches(Regex("[a-f0-9]{64}\\.(pmtiles|mbtiles)"))) { "Invalid pack file name" }
        val file = File(directory, name)
        name in orphanedPackFiles().map { it.name } && file.delete()
    }

    /**
     * `.pack.json` registrations that fail to parse or fail validation (J1).
     * packs() silently dropped them, so a corrupt registration lingered
     * forever — invisible and unremovable. Listed in Map Tools alongside the
     * orphaned data files.
     */
    fun corruptPackRegistrations(): List<File> = synchronized(lock) {
        directory.listFiles().orEmpty().filter { file ->
            file.isFile && file.name.endsWith(".pack.json") &&
                runCatching { Json.decodeFromString<OfflineMapPack>(file.readText()) }.getOrNull()?.let { pack ->
                    pack.id.matches(Regex("[a-f0-9]{64}")) && pack.extension in listOf("pmtiles", "mbtiles") &&
                        File(directory, "${pack.id}.${pack.extension}").isFile
                } != true
        }.sortedBy { it.name }
    }

    fun removeCorruptPackRegistration(name: String): Boolean = synchronized(lock) {
        require(name.endsWith(".pack.json") && !name.contains("/") && !name.contains("\\")) { "Invalid pack registration name" }
        val file = File(directory, name)
        name in corruptPackRegistrations().map { it.name } && file.delete()
    }

    fun register(name: String, input: InputStream, maxBytes: Long = 4L * 1024 * 1024 * 1024): OfflineMapPack =
        HeavyTransferGuard.runExclusive("map pack import") {
            input.use { source -> synchronized(lock) {
                require(name.length in 1..160 && maxBytes > 0)
                val extension = name.substringAfterLast('.').lowercase()
                require(extension in listOf("pmtiles", "mbtiles")) { "Choose a .pmtiles or .mbtiles file" }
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
                            require(total <= maxBytes) { "Map pack exceeds the import limit" }
                            digest.update(buffer, 0, count)
                            out.write(buffer, 0, count)
                        }
                        out.fd.sync()
                    }
                    val format = validateHeader(extension, pending.inputStream().use { stream ->
                        val buffer = ByteArray(127)
                        var count = 0
                        while (count < buffer.size) {
                            val n = stream.read(buffer, count, buffer.size - count)
                            if (n < 0) break
                            count += n
                        }
                        buffer.copyOf(count)
                    })
                    val id = digest.digest().joinToString("") { "%02x".format(it) }
                    packs().firstOrNull { it.id == id }?.let { return@synchronized it }
                    require(unlimited(entitlement()) || packs().isEmpty()) { "Free edition supports one offline pack" }
                    val details = inspect(pending, format)
                    GeoCoordinate(details.centerLat, details.centerLon)
                    require(details.zoom.isFinite() && details.zoom in 0.0..22.0)
                    require(!details.vector || details.layers.isNotEmpty()) { "Vector pack has no declared source layers" }
                    require(details.layers.size <= 100 && details.layers.all { it.length in 1..128 })
                    val pack = OfflineMapPack(id, name, extension, details)
                    val target = File(directory, "$id.$extension")
                    // J2: REPLACE_EXISTING — a crash between the data move and
                    // the metadata write below left the data file in place
                    // with no registration; re-import of the same content
                    // then failed with FileAlreadyExistsException. The content
                    // is identical (same SHA-256 id), so replacing it is safe.
                    Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    val metadata = File(directory, "$id.pack.json")
                    val staging = File(directory, "$id.pack.json.pending")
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
        fun unlimited(snapshot: EntitlementSnapshot): Boolean = when (snapshot.tier) {
            EntitlementTier.FREE -> false
            EntitlementTier.PRO_TRIAL -> (snapshot.trialExpiresAtEpochMs ?: 0) > System.currentTimeMillis()
            else -> true
        }
        fun pinLimit(snapshot: EntitlementSnapshot): Int = if (unlimited(snapshot)) Int.MAX_VALUE else 25
        fun validateHeader(extension: String, header: ByteArray): MapPackFormat = when (extension.lowercase()) {
            "mbtiles" -> {
                require(header.size >= 100 && header.copyOfRange(0, 16).contentEquals("SQLite format 3\u0000".toByteArray()))
                MapPackFormat.MBTILES
            }
            "pmtiles" -> {
                require(header.size >= 127 && header.copyOfRange(0, 7).contentEquals("PMTiles".toByteArray()) && header[7] == 3.toByte())
                require(header[97].toInt() in 1..2 && header[98].toInt() in 1..2) { "Unsupported PMTiles compression" }
                require(header[99].toInt() in 1..4) { "Unsupported PMTiles tile type" }
                MapPackFormat.PMTILES
            }
            else -> throw IllegalArgumentException("Unsupported map pack")
        }
    }
}
