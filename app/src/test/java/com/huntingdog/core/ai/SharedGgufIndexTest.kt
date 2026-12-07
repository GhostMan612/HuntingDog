// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.*
import org.junit.Test

class SharedGgufIndexTest {
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val hashC = "c".repeat(64)

    private fun entry(file: String, sha256: String, name: String = "Model") =
        SharedModelEntry(
            file = file, name = name, sha256 = sha256, paramsB = 0.8,
            quant = "Q4_K_M", bytes = 596_000_000, addedBy = "com.huntingdog"
        )

    @Test fun parseEncodeRoundTripMatchesSpecSchema() {
        val index = SharedModelsIndex(
            version = 1,
            updatedAt = "2026-12-06T12:00:00Z",
            updatedBy = "com.huntingdog",
            models = listOf(
                SharedModelEntry(
                    file = "qwen3.5-0.8b-q4_k_m.gguf", name = "Qwen3.5-0.8B",
                    sourceUrl = "https://huggingface.co/example",
                    sha256 = hashA, paramsB = 0.8, quant = "Q4_K_M", bytes = 596_000_000,
                    addedBy = "com.huntingdog", addedAt = "2026-12-06T12:00:00Z",
                    verifiedAt = "2026-12-06T12:00:00Z"
                ),
                entry("lfm3-1.7b-q4_k_m.gguf", hashB, "LFM3-1.7B")
            )
        )
        assertEquals(index, SharedGgufIndex.parse(SharedGgufIndex.encode(index)))
    }

    @Test fun unknownFieldsAreIgnored() {
        val text = """
            {"version":1,"updated_at":"2026-12-06T12:00:00Z","updated_by":"com.huntingdog",
             "future_field":{"nested":true},
             "models":[{"file":"qwen3.5-0.8b-q4_k_m.gguf","name":"Qwen3.5-0.8B",
               "sha256":"$hashA","params_b":0.8,"quant":"Q4_K_M","bytes":596000000,
               "added_by":"com.huntingdog","added_at":"","verified_at":"",
               "source_url":"","future_entry_field":42}]}
        """.trimIndent()
        val parsed = SharedGgufIndex.parse(text)
        assertEquals(1, parsed.models.size)
        assertEquals("qwen3.5-0.8b-q4_k_m.gguf", parsed.models[0].file)
        assertEquals(hashA, parsed.models[0].sha256)
    }

    @Test fun malformedJsonYieldsEmptyVersion1Index() {
        for (text in listOf("", "{not json", "[1,2,3]", "\"just a string\"", "{\"version\":1}")) {
            val parsed = SharedGgufIndex.parse(text)
            if (text == "{\"version\":1}") {
                assertEquals(1, parsed.version)
                assertTrue(parsed.models.isEmpty())
            } else {
                assertEquals(SharedModelsIndex(), parsed)
            }
        }
    }

    @Test fun mergeIncomingWinsBySha256AndPreservesBaseOrder() {
        val base = SharedModelsIndex(
            models = listOf(entry("a.gguf", hashA, "A-old"), entry("b.gguf", hashB, "B-old"))
        )
        val incoming = SharedModelsIndex(
            updatedAt = "2026-12-06T13:00:00Z", updatedBy = "com.other",
            models = listOf(
                entry("b-new.gguf", hashB, "B-new"),
                entry("c.gguf", hashC, "C-new"),
                entry("no-hash.gguf", "", "NoHash"),
                entry("bad-hash.gguf", "not-a-hash", "BadHash")
            )
        )
        val merged = SharedGgufIndex.mergeOnRead(base, incoming)
        assertEquals(listOf("A-old", "B-new", "C-new"), merged.models.map { it.name })
        assertEquals("b-new.gguf", merged.models[1].file) // replacement in place, not appended
        assertEquals("2026-12-06T13:00:00Z", merged.updatedAt)
        assertEquals("com.other", merged.updatedBy)
    }

    @Test fun mergeDropsHashLessBaseEntries() {
        val base = SharedModelsIndex(models = listOf(entry("no-hash.gguf", "", "NoHash"), entry("a.gguf", hashA)))
        val merged = SharedGgufIndex.mergeOnRead(base, SharedModelsIndex())
        assertEquals(listOf(hashA), merged.models.map { it.sha256 })
    }

    @Test fun mergeMatchesHashesCaseInsensitively() {
        val base = SharedModelsIndex(models = listOf(entry("a.gguf", hashA.uppercase())))
        val incoming = SharedModelsIndex(models = listOf(entry("a-new.gguf", hashA)))
        assertEquals(listOf("a-new.gguf"), SharedGgufIndex.mergeOnRead(base, incoming).models.map { it.file })
    }

    @Test fun verifiedEntriesDropsHashLessAndTraversalFilenames() {
        val index = SharedModelsIndex(
            models = listOf(
                entry("qwen3.5-0.8b-q4_k_m.gguf", hashA),
                entry("no-hash.gguf", ""),
                entry("bad-hash.gguf", "z".repeat(64)),
                entry("../evil.gguf", hashB),
                entry("sub/model.gguf", hashB),
                entry("..\\evil.gguf", hashB),
                entry(".", hashB),
                entry("..", hashB)
            )
        )
        with(SharedGgufIndex) {
            assertEquals(listOf("qwen3.5-0.8b-q4_k_m.gguf"), index.verifiedEntries().map { it.file })
        }
    }

    @Test fun isBareFilenameRules() {
        assertTrue(SharedGgufIndex.isBareFilename("qwen3.5-0.8b-q4_k_m.gguf"))
        for (bad in listOf("", " ", ".", "..", "a/b.gguf", "a\\b.gguf", "/abs.gguf")) {
            assertFalse("expected not bare: '$bad'", SharedGgufIndex.isBareFilename(bad))
        }
        assertTrue(SharedGgufIndex.isValidSha256(hashA))
        assertTrue(SharedGgufIndex.isValidSha256(hashA.uppercase()))
        assertFalse(SharedGgufIndex.isValidSha256("a".repeat(63)))
        assertFalse(SharedGgufIndex.isValidSha256("g".repeat(64)))
        assertFalse(SharedGgufIndex.isValidSha256(""))
    }
}
