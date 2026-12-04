// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huntingdog.data.atlas.AndroidAtlas
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAtlasInstallTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.noBackupFilesDir, "atlas_install_${UUID.randomUUID()}").apply {
        check(mkdirs())
    }
    private val database = File(directory, "atlas_ref.db")
    private val stamp = File(directory, "atlas_ref.db.stamp")
    private val seed get() = context.assets.open("db/atlas_ref_seed.db").use { it.readBytes() }
    private val isolatedContext = object : ContextWrapper(context) {
        override fun getNoBackupFilesDir(): File = directory
    }

    @After fun cleanFixture() { check(directory.deleteRecursively()) }

    @Test fun invalidAndTruncatedHeadersAreRejectedBeforeCommit() {
        val invalid = seed.apply { this[0] = 0 }
        for (bytes in listOf(invalid, "SQLite format 3".toByteArray())) {
            assertThrows(IllegalStateException::class.java) {
                AndroidAtlas.install(directory) { bytes.inputStream() }
            }
            assertFalse(database.exists())
            assertFalse(stamp.exists())
            assertFalse(File(directory, "atlas_ref.db.new").exists())
        }
    }

    @Test fun invalidReplacementPreservesInstalledDatabaseAndStamp() {
        val original = seed
        AndroidAtlas.install(directory) { original.inputStream() }
        val originalStamp = stamp.readBytes()
        val invalid = original.copyOf().apply { this[0] = 0 }
        assertThrows(IllegalStateException::class.java) {
            AndroidAtlas.install(directory) { invalid.inputStream() }
        }
        assertArrayEquals(original, database.readBytes())
        assertArrayEquals(originalStamp, stamp.readBytes())
    }

    @Test fun reopenSkipsExtractionWhenHeaderAndBundledStampMatch() {
        AndroidAtlas.open(isolatedContext).use { assertEquals(7, it.regulations().size) }
        val expectedStamp = MessageDigest.getInstance("SHA-256").digest(seed)
            .joinToString("") { "%02x".format(it) }
        assertEquals(expectedStamp, stamp.readText(Charsets.US_ASCII))
        val original = database.readBytes()
        val sentinelTime = 1_600_000_000_000L
        assertTrue(database.setLastModified(sentinelTime))
        assertTrue(stamp.setLastModified(sentinelTime))
        repeat(3) {
            AndroidAtlas.open(isolatedContext).use { assertEquals(7, it.regulations().size) }
            assertEquals(sentinelTime, database.lastModified())
            assertEquals(sentinelTime, stamp.lastModified())
            assertArrayEquals(original, database.readBytes())
            assertEquals(expectedStamp, stamp.readText(Charsets.US_ASCII))
        }
    }

    @Test fun staleStampOrInvalidInstalledHeaderForcesReinstallation() {
        val original = seed
        AndroidAtlas.install(directory) { original.inputStream() }
        val originalStamp = stamp.readText()
        stamp.writeText("outdated-pack")
        AndroidAtlas.install(directory) { original.inputStream() }
        assertEquals(originalStamp, stamp.readText())
        database.writeBytes(original.copyOf().apply { this[0] = 0 })
        AndroidAtlas.install(directory) { original.inputStream() }
        assertArrayEquals(original, database.readBytes())
        assertEquals(originalStamp, stamp.readText())
    }

    @Test fun concurrentOpensUseOneConsistentInstalledPack() {
        val executor = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        try {
            val opens = (1..4).map {
                executor.submit(Callable {
                    check(start.await(30, TimeUnit.SECONDS))
                    AndroidAtlas.open(isolatedContext).use { it.regulations().size }
                })
            }
            start.countDown()
            opens.forEach { assertEquals(7, it.get(60, TimeUnit.SECONDS)) }
            assertArrayEquals(seed, database.readBytes())
            assertEquals(64, stamp.readText().length)
            assertFalse(File(directory, "atlas_ref.db.new").exists())
            assertFalse(File(directory, "atlas_ref.db.stamp.new").exists())
        } finally {
            executor.shutdownNow()
            check(executor.awaitTermination(30, TimeUnit.SECONDS))
        }
    }
}
