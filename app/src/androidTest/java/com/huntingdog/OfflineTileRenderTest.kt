// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.core.entitlement.*
import com.huntingdog.core.map.*
import com.huntingdog.ui.map.LocalMapStyle
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import org.maplibre.android.storage.FileSource

@RunWith(AndroidJUnit4::class)
class OfflineTileRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun localMbtilesActuallyRendersRasterPixelsWithoutNetwork() = render("mbtiles")
    @Test fun localPmtilesActuallyRendersRasterPixelsWithoutNetwork() = render("pmtiles")

    private fun render(extension: String) {
        val directory = File(context.noBackupFilesDir, "tile_render_${UUID.randomUUID()}").apply { check(mkdirs()) }
        var snapshotter: MapSnapshotter? = null
        try {
            val png = ByteArrayOutputStream().also { output ->
                Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.GREEN)
                    check(it.compress(Bitmap.CompressFormat.PNG, 100, output))
                    it.recycle()
                }
            }.toByteArray()
            val source = File(directory, "source.$extension")
            if (extension == "mbtiles") SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
                db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
                for ((name, value) in mapOf("format" to "png", "minzoom" to "0", "maxzoom" to "0", "bounds" to "-180,-85,180,85")) {
                    db.execSQL("INSERT INTO metadata VALUES (?, ?)", arrayOf(name, value))
                }
                db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
                db.execSQL("INSERT INTO tiles VALUES (0,0,0,?)", arrayOf(png))
            } else source.writeBytes(pmtiles(png))
            val manager = OfflineMapPackManager(File(directory, "packs"),
                { EntitlementSnapshot(EntitlementTier.LIFETIME_PRO) }, AndroidMapPackInspector::inspect)
            val pack = manager.register("fixture.$extension", source.inputStream())
            val json = LocalMapStyle.json(context, false, pack, manager)
            assertFalse(json.contains("http://")); assertFalse(json.contains("https://"))
            val completed = CountDownLatch(1)
            val failure = AtomicReference<String?>()
            val pixel = AtomicReference<Int?>()
            instrumentation.runOnMainSync {
                assertTrue("CI must provide software GL; a skipped render is not proof", glAvailable())
                MapLibre.getInstance(context)
                FileSource.getInstance(context).setResourceTransform { _, url ->
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        failure.set("Unexpected network resource")
                        "asset://map/blocked-resource"
                    } else url
                }
                snapshotter = MapSnapshotter(context, MapSnapshotter.Options(256, 256)
                    .withStyleBuilder(Style.Builder().fromJson(json)).withLogo(false)
                    .withCameraPosition(CameraPosition.Builder().target(LatLng(0.0, 0.0)).zoom(0.0).build()))
                snapshotter!!.start({ snapshot ->
                    pixel.set(snapshot.bitmap.getPixel(128, 128))
                    completed.countDown()
                }, { error -> failure.set(error); completed.countDown() })
            }
            assertTrue("Offline tile render timed out", completed.await(60, TimeUnit.SECONDS))
            assertNull(failure.get())
            val actual = requireNotNull(pixel.get())
            assertTrue("Tile pixel was not rendered: $actual", Color.green(actual) > 220 && Color.red(actual) < 30 && Color.blue(actual) < 30)
        } finally {
            instrumentation.runOnMainSync { snapshotter?.cancel() }
            directory.deleteRecursively()
        }
    }

    private fun glAvailable() = com.huntingdog.ui.map.MapGlSupport.available(context)

    private fun pmtiles(png: ByteArray): ByteArray {
        fun varint(number: Int): ByteArray {
            val output = ByteArrayOutputStream()
            var n = number
            while (n >= 128) { output.write((n and 127) or 128); n = n ushr 7 }
            output.write(n)
            return output.toByteArray()
        }
        val root = byteArrayOf(1, 0, 1) + varint(png.size) + byteArrayOf(1)
        val metadata = "{}".toByteArray()
        val tileOffset = 127 + root.size + metadata.size
        val header = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        header.put("PMTiles".toByteArray()); header.put(3)
        header.putLong(8, 127); header.putLong(16, root.size.toLong())
        header.putLong(24, (127 + root.size).toLong()); header.putLong(32, metadata.size.toLong())
        header.putLong(40, tileOffset.toLong()); header.putLong(48, 0)
        header.putLong(56, tileOffset.toLong()); header.putLong(64, png.size.toLong())
        header.putLong(72, 1); header.putLong(80, 1); header.putLong(88, 1)
        header.put(96, 1); header.put(97, 1); header.put(98, 1); header.put(99, 2)
        header.putInt(102, -1_800_000_000); header.putInt(106, -850_000_000)
        header.putInt(110, 1_800_000_000); header.putInt(114, 850_000_000)
        return header.array() + root + metadata + png
    }
}
