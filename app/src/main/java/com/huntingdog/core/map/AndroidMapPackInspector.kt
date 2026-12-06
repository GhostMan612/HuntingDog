// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.*

object AndroidMapPackInspector {
    // A-P3-27: a single crafted metadata value used to be materialised with
    // cursor.getString(1) BEFORE the cumulative 1 MiB cap could fire, so a
    // multi-hundred-MB value OOMed first. Probe lengths in SQL first and
    // reject before any value is read into the JVM heap.
    internal const val METADATA_BYTES_CAP = 1024 * 1024
    internal const val METADATA_LENGTH_PROBE_SQL = "SELECT name, length(value) FROM metadata LIMIT 101"

    // A-P3-36: integrity_check is thorough but slow on very large packs;
    // quick_check is the fast equivalent there.
    internal const val INTEGRITY_CHECK_SIZE_THRESHOLD_BYTES = 256L * 1024 * 1024

    internal fun integrityPragmaSql(fileLengthBytes: Long): String =
        if (fileLengthBytes > INTEGRITY_CHECK_SIZE_THRESHOLD_BYTES) "PRAGMA quick_check" else "PRAGMA integrity_check"

    internal fun integrityRowIsOk(row: String?): Boolean = row == "ok"

    internal fun checkMetadataValueLength(length: Int, runningTotalBytes: Int): Int {
        require(length in 0..METADATA_BYTES_CAP) { "MBTiles metadata value exceeds 1 MiB" }
        val total = runningTotalBytes + length
        require(total <= METADATA_BYTES_CAP) { "MBTiles metadata exceeds 1 MiB" }
        return total
    }

    fun inspect(file: File, format: MapPackFormat): MapPackDetails = when (format) {
        MapPackFormat.MBTILES -> SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(METADATA_LENGTH_PROBE_SQL, null).use { cursor ->
                var metadataBytes = 0
                while (cursor.moveToNext()) {
                    metadataBytes = checkMetadataValueLength(cursor.getInt(1), metadataBytes)
                }
            }
            val metadata = mutableMapOf<String, String>()
            var metadataBytes = 0
            db.rawQuery("SELECT name, value FROM metadata LIMIT 101", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: continue
                    val value = cursor.getString(1).orEmpty()
                    metadataBytes += value.length
                    require(metadataBytes <= 1024 * 1024) { "MBTiles metadata exceeds 1 MiB" }
                    metadata[name] = value
                }
            }
            require(metadata.size <= 100)
            val tileFormat = metadata["format"] ?: "png"
            require(tileFormat in listOf("png", "jpg", "jpeg", "webp", "pbf"))
            db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { cursor ->
                require(cursor.moveToFirst() && !cursor.isNull(0) && cursor.getInt(0) in 0..22 && cursor.getInt(1) in 0..22)
            }
            listOf("minzoom", "maxzoom").forEach { key -> metadata[key]?.let { require(it.toInt() in 0..22) } }
            metadata["scale"]?.let { require(it.toDouble() in 1.0..4.0) }
            val json = metadata["json"]?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
            require("tiles" !in json && "url" !in json) { "Remote tile metadata is not allowed" }
            val bounds = metadata["bounds"]?.split(',')?.map(String::toDouble)
            if (bounds != null) {
                require(bounds.size == 4)
                GeoCoordinate(bounds[1], bounds[0]); GeoCoordinate(bounds[3], bounds[2])
            }
            val tileCount = db.rawQuery("SELECT COUNT(*) FROM tiles", null).use { cursor ->
                require(cursor.moveToFirst()) { "MBTiles tile count unreadable" }
                cursor.getLong(0)
            }
            require(tileCount > 0) { "MBTiles pack contains no tiles" }
            db.rawQuery(integrityPragmaSql(file.length()), null).use { cursor ->
                while (cursor.moveToNext()) {
                    val row = cursor.getString(0)
                    require(integrityRowIsOk(row)) { "MBTiles integrity check failed: ${row?.take(200) ?: "unknown error"}" }
                }
            }
            MapPackDetails(tileFormat == "pbf", layers(json),
                centerLat = bounds?.let { (it[1] + it[3]) / 2 } ?: 46.0,
                centerLon = bounds?.let { (it[0] + it[2]) / 2 } ?: -94.5,
                attribution = metadata["attribution"].orEmpty().take(4096))
        }
        MapPackFormat.PMTILES -> RandomAccessFile(file, "r").use { source ->
            val header = ByteArray(127).also { source.readFully(it) }
            OfflineMapPackManager.validateHeader("pmtiles", header)
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            for (offset in listOf(8, 24, 40, 56)) {
                val start = buffer.getLong(offset)
                val length = buffer.getLong(offset + 8)
                require(start >= 0 && length >= 0 && start <= file.length() && length <= file.length() - start)
            }
            val start = buffer.getLong(24)
            val length = buffer.getLong(32)
            require(length <= 1024 * 1024)
            source.seek(start)
            val bytes = ByteArray(length.toInt()).also { source.readFully(it) }
            val metadata = if (bytes.isEmpty()) JsonObject(emptyMap()) else {
                val text = if (header[97] == 2.toByte()) GZIPInputStream(bytes.inputStream()).use {
                    val expanded = it.readBytesBounded(1024 * 1024)
                    expanded.toString(Charsets.UTF_8)
                } else bytes.toString(Charsets.UTF_8)
                Json.parseToJsonElement(text).jsonObject
            }
            require("tiles" !in metadata && "url" !in metadata) { "Remote tile metadata is not allowed" }
            require(header[100].toInt() in 0..22 && header[101].toInt() in header[100].toInt()..22)
            MapPackDetails(header[99] == 1.toByte(), layers(metadata),
                centerLat = buffer.getInt(123) / 1e7, centerLon = buffer.getInt(119) / 1e7,
                zoom = header[118].toDouble().coerceIn(0.0, 22.0),
                attribution = metadata["attribution"]?.jsonPrimitive?.content.orEmpty().take(4096))
        }
    }

    private fun layers(metadata: JsonObject): List<String> =
        metadata["vector_layers"]?.jsonArray?.map { it.jsonObject.getValue("id").jsonPrimitive.content }.orEmpty()
}

fun java.io.InputStream.readBytesBounded(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(output.size().toLong() + count <= limit) { "File exceeds the import limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
