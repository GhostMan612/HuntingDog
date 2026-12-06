// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class GgufHeaderParserTest {
    @Test fun minimalV3ParsesNameArchQuantAndParams() {
        val header = GgufHeaderParser.parse(minimalGguf().inputStream())
        assertEquals("Qwen3.5-0.8B", header.name)
        assertEquals("qwen3", header.arch)
        assertEquals(11, header.fileType)
        assertEquals("Q4_K", header.quant)
        assertEquals(0.8, header.paramsB, 1e-9)
        assertEquals(1L, header.tensorCount)
    }

    @Test fun version2ParsesLikeVersion3() {
        assertEquals("Q4_K", GgufHeaderParser.parse(minimalGguf(version = 2).inputStream()).quant)
    }

    @Test fun headerNeverClaimsQ4KM() {
        // file_type 15 is the _M variant upstream, but the task contract says the
        // header carries only the coarse family: it must read back as "Q4_K".
        assertEquals("Q4_K", GgufHeaderParser.parse(minimalGguf(fileType = 15).inputStream()).quant)
        assertEquals("Q4_K", GgufHeaderParser.fileTypeName(11))
        assertEquals("unknown", GgufHeaderParser.fileTypeName(999))
        assertEquals("unknown", GgufHeaderParser.fileTypeName(-1))
    }

    @Test fun missingFileTypeIsUnknownQuant() {
        val header = GgufHeaderParser.parse(minimalGguf(includeFileType = false).inputStream())
        assertEquals(-1, header.fileType)
        assertEquals("unknown", header.quant)
        assertEquals("Qwen3.5-0.8B", header.name)
    }

    @Test fun badMagicIsRejected() {
        val data = minimalGguf().copyOf().apply { this[0] = 'X'.code.toByte() }
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(data.inputStream()) }
    }

    @Test fun truncatedInputIsRejected() {
        for (data in listOf(ByteArray(0), minimalGguf().copyOf(3), minimalGguf().copyOf(20), minimalGguf().copyOf(minimalGguf().size - 1))) {
            assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(data.inputStream()) }
        }
    }

    @Test fun version1IsRejected() {
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(minimalGguf(version = 1).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(minimalGguf(version = 4).inputStream()) }
    }

    @Test fun hugeTensorAndKvCountsAreRejected() {
        val hugeTensors = GgufBuilder().apply {
            bytes("GGUF".toByteArray(Charsets.US_ASCII)); u32(3); u64(1_000_001); u64(0)
        }.build()
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(hugeTensors.inputStream()) }
        val hugeKvs = GgufBuilder().apply {
            bytes("GGUF".toByteArray(Charsets.US_ASCII)); u32(3); u64(0); u64(100_001)
        }.build()
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(hugeKvs.inputStream()) }
    }

    @Test fun hugeStringLengthIsRejected() {
        val data = GgufBuilder().apply {
            bytes("GGUF".toByteArray(Charsets.US_ASCII)); u32(3); u64(0); u64(1)
            u64(1_000_001) // a key length no real header carries
        }.build()
        assertThrows(IllegalArgumentException::class.java) { GgufHeaderParser.parse(data.inputStream()) }
    }

    @Test fun unknownMetadataValueTypeIsSkippedNotFatal() {
        // An unknown-typed KV sits before the known keys; parsing must continue past it.
        val header = GgufHeaderParser.parse(minimalGguf(includeUnknownKv = true).inputStream())
        assertEquals("Qwen3.5-0.8B", header.name)
        assertEquals("qwen3", header.arch)
        assertEquals("Q4_K", header.quant)
        assertEquals(0.8, header.paramsB, 1e-9)
    }

    @Test fun allMetadataValueTypesAreReadable() {
        // Exercises every GGUF value type 0-12 so a later type never breaks the walk.
        val builder = GgufBuilder().apply {
            bytes("GGUF".toByteArray(Charsets.US_ASCII)); u32(3); u64(0); u64(14)
            kv("t.uint8", 0L) { u8(7) }
            kv("t.int8", 1L) { u8(-3) }
            kv("t.uint16", 2L) { u16(513) }
            kv("t.int16", 3L) { u16(-513) }
            kv("t.uint32", 4L) { u32(70000) }
            kv("t.int32", 5L) { u32(-70000) }
            kv("t.float32", 6L) { u32(java.lang.Float.floatToIntBits(1.5f).toLong() and 0xFFFFFFFFL) }
            kv("t.bool", 7L) { u8(1) }
            kv("t.string", 8L) { string("x") }
            kv("t.array", 9L) { u32(4); u64(2); u32(1); u32(2) }
            kv("t.uint64", 10L) { u64(9_000_000_000L) }
            kv("t.int64", 11L) { u64(-9_000_000_000L) }
            kv("t.float64", 12L) { u64(java.lang.Double.doubleToLongBits(2.5)) }
            kv("general.name", 8L) { string("typed") }
        }
        val header = GgufHeaderParser.parse(builder.build().inputStream())
        assertEquals("typed", header.name)
        assertEquals(0.0, header.paramsB, 0.0)
    }

    private fun minimalGguf(
        version: Long = 3,
        fileType: Long = 11,
        includeUnknownKv: Boolean = false,
        includeFileType: Boolean = true
    ): ByteArray = GgufBuilder().apply {
        bytes("GGUF".toByteArray(Charsets.US_ASCII))
        u32(version)
        u64(1) // one tensor
        u64((if (includeUnknownKv) 1L else 0L) + 2L + (if (includeFileType) 1L else 0L))
        if (includeUnknownKv) {
            string("custom.unknown"); u32(99); u64(3); bytes("xyz".toByteArray(Charsets.US_ASCII))
        }
        string("general.name"); u32(8); string("Qwen3.5-0.8B")
        string("general.architecture"); u32(8); string("qwen3")
        if (includeFileType) {
            string("general.file_type"); u32(4); u32(fileType)
        }
        // token_embd.weight: 1000 x 800_000 = 800,000,000 params = 0.8B
        string("token_embd.weight"); u32(2); u64(1000); u64(800_000); u32(0); u64(0)
    }.build()

    private class GgufBuilder {
        private val out = ByteArrayOutputStream()
        fun bytes(b: ByteArray) = out.write(b)
        fun u8(v: Int) { out.write(v and 0xFF) }
        fun u16(v: Int) { repeat(2) { out.write((v shr (8 * it)) and 0xFF) } }
        fun u32(v: Long) { repeat(4) { out.write(((v shr (8 * it)) and 0xFF).toInt()) } }
        fun u64(v: Long) { repeat(8) { out.write(((v shr (8 * it)) and 0xFF).toInt()) } }
        fun string(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            u64(bytes.size.toLong())
            out.write(bytes)
        }

        fun kv(key: String, type: Long, writeValue: GgufBuilder.() -> Unit) {
            string(key)
            u32(type)
            writeValue()
        }

        fun build(): ByteArray = out.toByteArray()
    }
}
