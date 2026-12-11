// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import com.huntingdog.data.vault.MeshLedgerEntity
import org.junit.Assert.*
import org.junit.Test

/** Plan D, A-P2-9: undecodable rows say so; the count is explicit. */
class MeshLedgerLinesTest {
    private fun entry(
        id: String = "packet-1",
        sender: String = "sender-peer",
        at: Long = 1_700_000_000_000
    ) = MeshLedgerEntity(id, sender, "TEXT_MSG", byteArrayOf(0), "00", at)

    @Test fun decodedLineShowsTheSummary() {
        val line = ledgerEntryLine(entry(), "TEXT_MSG: hello", false)
        assertTrue(line.contains("TEXT_MSG • sender-p"))
        assertTrue(line.contains("TEXT_MSG: hello"))
    }

    @Test fun undecodableLineSaysStoredButUndecodable() {
        val line = ledgerEntryLine(entry(), null, true)
        assertTrue(line.contains("stored but undecodable"))
        assertFalse(line.contains("TEXT_MSG: hello"))
    }

    @Test fun bareLineHasNoSummary() {
        val line = ledgerEntryLine(entry(), null, false)
        assertFalse(line.contains("stored but undecodable"))
        assertTrue(line.startsWith("TEXT_MSG • "))
    }

    @Test fun decodedSummaryWinsOverUndecodable() {
        val line = ledgerEntryLine(entry(), "TEXT_MSG: hello", true)
        assertTrue(line.contains("TEXT_MSG: hello"))
        assertFalse(line.contains("stored but undecodable"))
    }

    @Test fun totalPagesRoundsUp() {
        assertEquals(0, ledgerTotalPages(0))
        assertEquals(1, ledgerTotalPages(1))
        assertEquals(1, ledgerTotalPages(20))
        assertEquals(2, ledgerTotalPages(21))
        assertEquals(3, ledgerTotalPages(45))
    }
}
