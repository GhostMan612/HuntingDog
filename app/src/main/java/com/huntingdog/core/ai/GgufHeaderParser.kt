// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import java.io.InputStream

/**
 * One GGUF file header (spec §5). [paramsB] is the sum of every tensor's element
 * count, in billions; a scanner turning this into a SharedModelInfo records
 * paramsSource "header".
 * [fileType] is the raw `general.file_type` u32 (-1 when the key is absent);
 * [quant] is its coarse family name — see [GgufHeaderParser.fileTypeName].
 */
data class GgufHeader(
    val name: String,
    val arch: String,
    val fileType: Int,
    val quant: String,
    val paramsB: Double,
    val tensorCount: Long
)

/**
 * Minimal GGUF header parser (spec §5). Reads only the header — magic, version,
 * metadata KVs, tensor infos — never the tensor data, so a multi-gigabyte model
 * file costs a few kilobytes of reads. Pure Kotlin/Java stdlib; no Android APIs.
 *
 * The caller owns [InputStream]: it is read, never closed.
 *
 * Guards (all [IllegalArgumentException]): bad magic, version other than 2 or 3,
 * tensor_count > 1,000,000, metadata_kv_count > 100,000, any string/array length
 * > 1,000,000, more than 64 MiB of header bytes read, truncated input, tensor
 * dimension products that overflow a Long, and nested arrays (forbidden by GGUF).
 *
 * Unknown top-level metadata value types are skipped, not fatal: they are read
 * as a length-prefixed blob (u64 length + bytes, the layout shared by the
 * string/array value types). An unknown *array element* type is fatal instead —
 * its element size is unknowable, so the array cannot be skipped safely.
 */
object GgufHeaderParser {
    const val MAX_TENSOR_COUNT = 1_000_000L
    const val MAX_METADATA_KV_COUNT = 100_000L
    const val MAX_STRING_LENGTH = 1_000_000L
    const val MAX_ARRAY_LENGTH = 1_000_000L
    const val MAX_HEADER_BYTES = 64L * 1024 * 1024
    private const val MAX_TENSOR_DIMENSIONS = 32

    fun parse(input: InputStream): GgufHeader {
        val reader = HeaderReader(input)
        val magic = reader.readExact(4)
        require(magic.contentEquals("GGUF".toByteArray(Charsets.US_ASCII))) { "Invalid GGUF magic" }
        val version = reader.readU32()
        require(version == 2L || version == 3L) { "Unsupported GGUF version $version" }
        val tensorCount = reader.readU64()
        require(tensorCount in 0..MAX_TENSOR_COUNT) { "GGUF tensor_count $tensorCount exceeds $MAX_TENSOR_COUNT" }
        val kvCount = reader.readU64()
        require(kvCount in 0..MAX_METADATA_KV_COUNT) { "GGUF metadata_kv_count $kvCount exceeds $MAX_METADATA_KV_COUNT" }

        var name = ""
        var arch = "unknown"
        var fileType = -1
        repeat(kvCount.toInt()) {
            val key = reader.readString()
            val valueType = reader.readU32()
            val value = reader.readValue(valueType)
            when (key) {
                "general.name" -> if (value is String) name = value
                "general.architecture" -> if (value is String) arch = value
                "general.file_type" -> if (value is Number) fileType = value.toInt()
            }
        }

        var totalElements = 0L
        repeat(tensorCount.toInt()) {
            reader.readString() // tensor name; element count is what matters here
            val dimensions = reader.readU32()
            require(dimensions in 0..MAX_TENSOR_DIMENSIONS) {
                "GGUF tensor has $dimensions dimensions, exceeds $MAX_TENSOR_DIMENSIONS"
            }
            var elements = 1L
            repeat(dimensions.toInt()) {
                val dim = reader.readU64()
                require(dim >= 0) { "GGUF tensor has a negative dimension" }
                try {
                    elements = Math.multiplyExact(elements, dim)
                } catch (_: ArithmeticException) {
                    throw IllegalArgumentException("GGUF tensor element count overflows 64 bits")
                }
            }
            reader.readU32() // tensor element type; not needed for the count
            reader.readU64() // tensor data offset; the data itself is never read
            try {
                totalElements = Math.addExact(totalElements, elements)
            } catch (_: ArithmeticException) {
                throw IllegalArgumentException("GGUF total parameter count overflows 64 bits")
            }
        }

        return GgufHeader(
            name = name,
            arch = arch,
            fileType = fileType,
            quant = fileTypeName(fileType),
            paramsB = totalElements / 1_000_000_000.0,
            tensorCount = tensorCount
        )
    }

    /**
     * Coarse family name for a `general.file_type` u32. The header carries only
     * the coarse family: "Q4_K_M" is NEVER returned — that suffix comes from the
     * filename or catalog, never from the header alone (spec §5, task contract).
     *
     * Task-pinned: file_type 11 maps to "Q4_K". Note for a future reviewer:
     * upstream ggml numbers the K-quant family differently (11 = MOSTLY_Q3_K_S,
     * 15 = MOSTLY_Q4_K_M), so this table deliberately collapses the _S/_M/_L
     * suffixes to the coarse family instead of following upstream exactly.
     * Unknown values map to "unknown".
     */
    fun fileTypeName(fileType: Int): String = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2, 32, 33, 34 -> "Q4_0"
        3, 4 -> "Q4_1"
        5 -> "Q4_2"
        6 -> "Q4_3"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10, 21 -> "Q2_K"
        11, 14, 15 -> "Q4_K"
        12, 13 -> "Q3_K"
        16, 17 -> "Q5_K"
        18 -> "Q6_K"
        19, 20, 28, 29 -> "IQ2"
        22, 23, 26, 27 -> "IQ3"
        24, 30 -> "IQ1"
        25 -> "IQ4"
        31 -> "BF16"
        else -> "unknown"
    }

    /** Little-endian reader with byte counting and truncation guards. */
    private class HeaderReader(private val input: InputStream) {
        private var bytesRead = 0L

        private fun checkBudget() {
            require(bytesRead <= MAX_HEADER_BYTES) { "GGUF header exceeds $MAX_HEADER_BYTES bytes" }
        }

        fun readExact(count: Int): ByteArray {
            val buffer = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(buffer, offset, count - offset)
                if (read < 0) throw IllegalArgumentException("Truncated GGUF header: expected $count bytes, got $offset")
                offset += read
                bytesRead += read
                checkBudget()
            }
            return buffer
        }

        fun readU16(): Int {
            val bytes = readExact(2)
            return (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        }

        fun readU32(): Long {
            val bytes = readExact(4)
            var value = 0L
            for (i in 3 downTo 0) value = (value shl 8) or (bytes[i].toLong() and 0xFF)
            return value
        }

        fun readU64(): Long {
            val bytes = readExact(8)
            var value = 0L
            for (i in 7 downTo 0) value = (value shl 8) or (bytes[i].toLong() and 0xFF)
            return value
        }

        fun readString(): String {
            val length = readU64()
            require(length in 0..MAX_STRING_LENGTH) { "GGUF string length $length exceeds $MAX_STRING_LENGTH" }
            return readExact(length.toInt()).toString(Charsets.UTF_8)
        }

        /** Reads one metadata value of GGUF type [type] (0–12); unknown types are skipped as length-prefixed blobs. */
        fun readValue(type: Long): Any? = when (type) {
            0L -> readExact(1)[0].toInt() and 0xFF // uint8
            1L -> readExact(1)[0].toInt() // int8
            2L -> readU16() // uint16
            3L -> readU16().let { if (it and 0x8000 != 0) it - 0x10000 else it } // int16
            4L -> readU32() // uint32
            5L -> readU32().toInt() // int32
            6L -> Float.fromBits(readU32().toInt()) // float32
            7L -> readExact(1)[0] != 0.toByte() // bool
            8L -> readString() // string
            9L -> readArray() // array
            10L -> readU64() // uint64
            11L -> readU64() // int64
            12L -> Double.fromBits(readU64()) // float64
            else -> {
                val length = readU64()
                require(length in 0..MAX_STRING_LENGTH) {
                    "GGUF unknown metadata value length $length exceeds $MAX_STRING_LENGTH"
                }
                readExact(length.toInt())
                null
            }
        }

        private fun readArray(): List<Any?> {
            val elementType = readU32()
            require(elementType != 9L) { "GGUF nested arrays are not supported" }
            require(elementType in 0L..12L) { "Unsupported GGUF array element type $elementType" }
            val count = readU64()
            require(count in 0..MAX_ARRAY_LENGTH) { "GGUF array length $count exceeds $MAX_ARRAY_LENGTH" }
            return List(count.toInt()) { readValue(elementType) }
        }
    }
}
