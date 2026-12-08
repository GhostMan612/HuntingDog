// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SovereignGgufDirsTest {
    @Test fun ggufNameFilterAcceptsOnlyPlainGgufNames() {
        assertTrue(SovereignGgufDirs.isGgufFileName("qwen2.5-0.5b.q4_k_m.gguf"))
        assertTrue(SovereignGgufDirs.isGgufFileName("MODEL.GGUF"))
        assertFalse(SovereignGgufDirs.isGgufFileName("model.gguf.partial"))
        assertFalse(SovereignGgufDirs.isGgufFileName("model.txt"))
        assertFalse(SovereignGgufDirs.isGgufFileName(".gguf"))
        assertFalse(SovereignGgufDirs.isGgufFileName("subdir/model.gguf"))
        assertFalse(SovereignGgufDirs.isGgufFileName("model.bin"))
    }

    @Test fun ggufFileNamesFiltersSortsAndDeduplicates() {
        assertEquals(
            listOf("a.gguf", "b.gguf"),
            SovereignGgufDirs.ggufFileNames(listOf("b.gguf", "notes.txt", "a.gguf", "b.gguf", "c.gguf.partial"))
        )
    }
}
