// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GgufImportGuardTest {
    @get:Rule val tempFolder = TemporaryFolder()

    private fun ggufBytes(payload: String = "model-bytes"): ByteArray =
        "GGUF".toByteArray(Charsets.US_ASCII) + payload.toByteArray(Charsets.UTF_8)

    @Test fun validGgufCopiesAtomicallyWithContentIntact() {
        val target = File(tempFolder.root, "model.gguf")
        val outcome = GgufImportGuard.copyValidated(
            ByteArrayInputStream(ggufBytes()), target, ggufBytes().size.toLong()
        )
        assertEquals(GgufImportGuard.Outcome.COPIED, outcome)
        assertArrayEquals(ggufBytes(), target.readBytes())
        assertFalse(File(tempFolder.root, "model.gguf.tmp").exists())
    }

    @Test fun invalidMagicIsRejectedWithoutCreatingTarget() {
        val target = File(tempFolder.root, "bad.gguf")
        val outcome = GgufImportGuard.copyValidated(
            ByteArrayInputStream("NOPE-data".toByteArray()), target, null
        )
        assertEquals(GgufImportGuard.Outcome.SKIPPED_INVALID_MAGIC, outcome)
        assertFalse(target.exists())
        assertFalse(File(tempFolder.root, "bad.gguf.tmp").exists())
    }

    @Test fun existingTargetIsNeverOverwritten() {
        val target = File(tempFolder.root, "keep.gguf")
        target.writeBytes(ggufBytes("original"))
        val outcome = GgufImportGuard.copyValidated(
            ByteArrayInputStream(ggufBytes("replacement")), target, null
        )
        assertEquals(GgufImportGuard.Outcome.SKIPPED_EXISTS, outcome)
        assertArrayEquals(ggufBytes("original"), target.readBytes())
    }

    @Test fun midStreamFailureCleansTempAndLeavesNoTarget() {
        val target = File(tempFolder.root, "broken.gguf")
        val failing = object : InputStream() {
            private val data = ggufBytes("partial")
            private var delivered = false

            override fun read(): Int {
                val buffer = ByteArray(1)
                val read = read(buffer, 0, 1)
                return if (read < 0) -1 else buffer[0].toInt() and 0xFF
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (!delivered) {
                    delivered = true
                    val count = minOf(length, data.size)
                    data.copyInto(buffer, offset, 0, count)
                    return count
                }
                throw IOException("stream died mid-copy")
            }
        }
        val outcome = GgufImportGuard.copyValidated(failing, target, null)
        assertEquals(GgufImportGuard.Outcome.FAILED, outcome)
        assertFalse(target.exists())
        assertFalse(File(tempFolder.root, "broken.gguf.tmp").exists())
    }

    @Test fun sizeMismatchIsRejectedAndCleanedUp() {
        val target = File(tempFolder.root, "short.gguf")
        val outcome = GgufImportGuard.copyValidated(
            ByteArrayInputStream(ggufBytes()), target, 9999L
        )
        assertEquals(GgufImportGuard.Outcome.SKIPPED_SIZE_MISMATCH, outcome)
        assertFalse(target.exists())
        assertFalse(File(tempFolder.root, "short.gguf.tmp").exists())
    }

    @Test fun storageGuardAndMagicHelper() {
        assertTrue(GgufImportGuard.hasSufficientStorage(100L, 50L))
        assertFalse(GgufImportGuard.hasSufficientStorage(10L, 50L))
        assertTrue(GgufImportGuard.hasSufficientStorage(0L, null))
        assertTrue(GgufImportGuard.hasGgufMagic(byteArrayOf(0x47, 0x47, 0x55, 0x46, 1)))
        assertFalse(GgufImportGuard.hasGgufMagic(byteArrayOf(0x47, 0x47)))
    }
}
