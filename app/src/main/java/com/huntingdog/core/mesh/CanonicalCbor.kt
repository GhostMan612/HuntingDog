// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal sealed interface CborValue
internal data class CborUnsigned(val value: ULong) : CborValue
internal data class CborNegative(val magnitude: ULong) : CborValue
internal data class CborBytes(val value: ByteArray) : CborValue {
    override fun equals(other: Any?): Boolean =
        other is CborBytes && value.contentEquals(other.value)
    override fun hashCode(): Int = value.contentHashCode()
}
internal data class CborText(val value: String) : CborValue
internal data class CborArray(val values: List<CborValue>) : CborValue
internal data class CborMap(val pairs: List<Pair<String, CborValue>>) : CborValue
internal data object CborNull : CborValue

internal object CanonicalCbor {
    const val MAX_PACKET_BYTES = 65_536
    private const val MAX_DEPTH = 16
    private const val MAX_ITEMS = 10_000

    fun unsigned(value: Long): CborValue {
        require(value >= 0)
        return CborUnsigned(value.toULong())
    }

    fun signed(value: Long): CborValue =
        if (value >= 0) CborUnsigned(value.toULong())
        else CborNegative((-1L - value).toULong())

    fun encode(value: CborValue): ByteArray {
        val out = ByteArrayOutputStream()
        write(value, out, 0)
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): CborValue {
        require(bytes.isNotEmpty() && bytes.size <= MAX_PACKET_BYTES) { "CBOR packet is empty or oversized" }
        val reader = Reader(bytes)
        val value = reader.readValue(0)
        require(reader.remaining() == 0) { "Trailing CBOR bytes" }
        return value
    }

    fun asLong(value: CborValue): Long = when (value) {
        is CborUnsigned -> {
            require(value.value <= Long.MAX_VALUE.toULong()) { "CBOR integer out of range" }
            value.value.toLong()
        }
        is CborNegative -> {
            require(value.magnitude <= Long.MAX_VALUE.toULong()) { "CBOR integer out of range" }
            -1L - value.magnitude.toLong()
        }
        else -> throw IllegalArgumentException("Expected CBOR integer")
    }

    fun asText(value: CborValue): String =
        (value as? CborText)?.value ?: throw IllegalArgumentException("Expected CBOR text")

    fun asBytes(value: CborValue): ByteArray =
        (value as? CborBytes)?.value?.copyOf() ?: throw IllegalArgumentException("Expected CBOR bytes")

    fun asArray(value: CborValue): List<CborValue> =
        (value as? CborArray)?.values ?: throw IllegalArgumentException("Expected CBOR array")

    fun asMap(value: CborValue): Map<String, CborValue> {
        val map = value as? CborMap ?: throw IllegalArgumentException("Expected CBOR map")
        val result = LinkedHashMap<String, CborValue>(map.pairs.size)
        for ((name, item) in map.pairs) {
            require(result.put(name, item) == null) { "Duplicate CBOR map key" }
        }
        return result
    }

    private fun write(value: CborValue, out: ByteArrayOutputStream, depth: Int) {
        require(depth <= MAX_DEPTH) { "CBOR nesting too deep" }
        when (value) {
            is CborUnsigned -> writeHeader(0, value.value, out)
            is CborNegative -> writeHeader(1, value.magnitude, out)
            is CborBytes -> {
                require(value.value.size <= MAX_PACKET_BYTES)
                writeHeader(2, value.value.size.toULong(), out)
                out.write(value.value)
            }
            is CborText -> {
                val bytes = value.value.toByteArray(Charsets.UTF_8)
                require(bytes.size <= MAX_PACKET_BYTES)
                writeHeader(3, bytes.size.toULong(), out)
                out.write(bytes)
            }
            is CborArray -> {
                require(value.values.size <= MAX_ITEMS)
                writeHeader(4, value.values.size.toULong(), out)
                value.values.forEach { write(it, out, depth + 1) }
            }
            is CborMap -> {
                require(value.pairs.size <= MAX_ITEMS)
                val encodedPairs = value.pairs.map { (key, item) ->
                    encodeNested(CborText(key), depth + 1) to encodeNested(item, depth + 1)
                }
                require(encodedPairs.map { it.first.toList() }.distinct().size == encodedPairs.size) {
                    "Duplicate CBOR map key"
                }
                val sorted = encodedPairs.sortedWith { left, right -> compareEncoded(left.first, right.first) }
                writeHeader(5, sorted.size.toULong(), out)
                sorted.forEach { (key, item) ->
                    out.write(key)
                    out.write(item)
                }
            }
            CborNull -> out.write(0xF6)
        }
    }

    private fun encodeNested(value: CborValue, depth: Int): ByteArray {
        val out = ByteArrayOutputStream()
        write(value, out, depth)
        return out.toByteArray()
    }

    private fun compareEncoded(left: ByteArray, right: ByteArray): Int {
        if (left.size != right.size) return left.size.compareTo(right.size)
        for (index in left.indices) {
            val compared = (left[index].toInt() and 0xFF).compareTo(right[index].toInt() and 0xFF)
            if (compared != 0) return compared
        }
        return 0
    }

    private fun writeHeader(major: Int, argument: ULong, out: ByteArrayOutputStream) {
        val prefix = major shl 5
        when {
            argument < 24uL -> out.write(prefix or argument.toInt())
            argument <= 0xFFuL -> {
                out.write(prefix or 24)
                out.write(argument.toInt())
            }
            argument <= 0xFFFFuL -> {
                out.write(prefix or 25)
                out.write((argument shr 8).toInt())
                out.write(argument.toInt() and 0xFF)
            }
            argument <= 0xFFFF_FFFFuL -> {
                out.write(prefix or 26)
                for (shift in listOf(24, 16, 8, 0)) out.write(((argument shr shift) and 0xFFuL).toInt())
            }
            else -> {
                out.write(prefix or 27)
                for (shift in listOf(56, 48, 40, 32, 24, 16, 8, 0)) {
                    out.write(((argument shr shift) and 0xFFuL).toInt())
                }
            }
        }
    }

    private class Reader(private val bytes: ByteArray) {
        private var position = 0

        fun remaining(): Int = bytes.size - position

        fun readValue(depth: Int): CborValue {
            require(depth <= MAX_DEPTH) { "CBOR nesting too deep" }
            val initial = readByte()
            val major = initial shr 5
            val info = initial and 0x1F
            return when (major) {
                0 -> CborUnsigned(readArgument(info))
                1 -> CborNegative(readArgument(info))
                2 -> CborBytes(readBytes(readLength(info)))
                3 -> CborText(readText(readLength(info)))
                4 -> {
                    val count = readLength(info)
                    // A-P3-2: arrays were capped only by the remaining bytes, so a
                    // crafted envelope could claim ~65,536 elements (bounded by
                    // the 64 KiB packet cap) where a map of the same size is
                    // rejected at MAX_ITEMS. Cap arrays the same way; the
                    // remaining-bytes check below still rejects truncation.
                    require(count <= MAX_ITEMS) { "CBOR array exceeds item cap" }
                    require(count <= remaining() + 1 || count == 0)
                    CborArray(List(count) { readValue(depth + 1) })
                }
                5 -> {
                    val count = readLength(info)
                    require(count <= MAX_ITEMS)
                    val seen = mutableSetOf<List<Byte>>()
                    val pairs = mutableListOf<Pair<String, CborValue>>()
                    repeat(count) {
                        val start = position
                        val key = readValue(depth + 1) as? CborText
                            ?: throw IllegalArgumentException("CBOR map keys must be text")
                        val encodedKey = bytes.copyOfRange(start, position).toList()
                        require(seen.add(encodedKey)) { "Duplicate CBOR map key" }
                        pairs += key.value to readValue(depth + 1)
                    }
                    CborMap(pairs)
                }
                7 -> {
                    require(info == 22) { "Unsupported CBOR simple value" }
                    CborNull
                }
                else -> throw IllegalArgumentException("Unsupported CBOR major type")
            }
        }

        private fun readLength(info: Int): Int {
            val value = readArgument(info)
            require(value <= MAX_PACKET_BYTES.toULong()) { "CBOR length is oversized" }
            return value.toInt()
        }

        private fun readArgument(info: Int): ULong = when {
            info < 24 -> info.toULong()
            info == 24 -> {
                val value = readByte().toULong()
                require(value >= 24uL) { "Non-canonical CBOR integer" }
                value
            }
            info == 25 -> {
                val value = readUnsigned(2)
                require(value >= 256uL) { "Non-canonical CBOR integer" }
                value
            }
            info == 26 -> {
                val value = readUnsigned(4)
                require(value >= 65_536uL) { "Non-canonical CBOR integer" }
                value
            }
            info == 27 -> {
                val value = readUnsigned(8)
                require(value >= 4_294_967_296uL) { "Non-canonical CBOR integer" }
                value
            }
            else -> throw IllegalArgumentException("Indefinite or reserved CBOR lengths are rejected")
        }

        private fun readUnsigned(count: Int): ULong {
            require(remaining() >= count) { "Truncated CBOR" }
            var value = 0uL
            repeat(count) {
                value = (value shl 8) or readByte().toULong()
            }
            return value
        }

        private fun readBytes(count: Int): ByteArray {
            require(count <= remaining()) { "Truncated CBOR" }
            val result = bytes.copyOfRange(position, position + count)
            position += count
            return result
        }

        private fun readText(count: Int): String {
            val raw = readBytes(count)
            return try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw)).toString()
            } catch (_: CharacterCodingException) {
                throw IllegalArgumentException("Invalid UTF-8 in CBOR text")
            }
        }

        private fun readByte(): Int {
            require(position < bytes.size) { "Truncated CBOR" }
            return bytes[position++].toInt() and 0xFF
        }
    }
}
