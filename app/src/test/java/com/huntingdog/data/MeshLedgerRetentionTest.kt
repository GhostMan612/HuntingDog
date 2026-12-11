// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.LEDGER_COUNT_SQL
import com.huntingdog.data.vault.LEDGER_PAGE_SQL
import com.huntingdog.data.vault.MESH_LEDGER_MAX_ENTRIES
import com.huntingdog.data.vault.MESH_LEDGER_MAX_PER_SENDER
import com.huntingdog.data.vault.PRUNE_LEDGER_SQL
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Plan D, A-P2-1/A-P2-9: the ledger retention prune and the paginated reads,
 * run against the reference SQL (JdbcReferenceQuery) on the JVM. The SQL
 * under test is the production constant from VaultDatabase, not a copy:
 * Room named parameters are replaced by JDBC `?` and bound positionally
 * (cutoffUtc, senderPeerId, senderPeerId, in order of appearance).
 */
class MeshLedgerRetentionTest {
    private lateinit var query: JdbcReferenceQuery
    @Before fun open() { query = JdbcReferenceQuery.vault() }
    @After fun close() = query.close()

    private fun insertLedger(packetId: String, sender: String, receivedAtUtc: Long) {
        query.connection.prepareStatement(
            "INSERT INTO mesh_ledger(packet_id,sender_peer_id,packet_type,cbor_payload,signature_hex,received_at_utc) " +
                "VALUES(?,?,'TEXT_MSG',x'00','00',?)"
        ).use {
            it.setString(1, packetId)
            it.setString(2, sender)
            it.setLong(3, receivedAtUtc)
            it.executeUpdate()
        }
    }

    private fun prune(sender: String, cutoffUtc: Long): Int {
        val sql = PRUNE_LEDGER_SQL.replace(":cutoffUtc", "?").replace(":senderPeerId", "?")
        return query.connection.prepareStatement(sql).use {
            it.setLong(1, cutoffUtc)
            it.setString(2, sender)
            it.setString(3, sender)
            it.executeUpdate()
        }
    }

    private fun ledgerCount(): Int =
        query.rows(LEDGER_COUNT_SQL).single().values.single()?.toInt() ?: 0

    private fun page(limit: Int, offset: Int): List<Map<String, String?>> =
        query.rows(
            LEDGER_PAGE_SQL.replace(":limit", limit.toString()).replace(":offset", offset.toString())
        )

    @Test fun pruneKeepsNewestMaxEntriesAcrossSenders() {
        // Six senders at exactly their per-sender cap: 600 rows total.
        // The global cap (newest 500) must drop the 100 oldest rows.
        repeat(6) { sender ->
            repeat(100) { row ->
                insertLedger("pkt-$sender-$row", "peer-$sender", sender * 1000L + row)
            }
        }
        assertEquals(600, ledgerCount())
        assertEquals(100, prune("peer-0", 0))
        assertEquals(MESH_LEDGER_MAX_ENTRIES, ledgerCount())
        assertEquals(0, query.rows("SELECT * FROM mesh_ledger WHERE sender_peer_id='peer-0'").size)
        assertEquals(100, query.rows("SELECT * FROM mesh_ledger WHERE sender_peer_id='peer-5'").size)
        assertEquals("1000", query.rows("SELECT MIN(received_at_utc) AS m FROM mesh_ledger").single()["m"])
    }

    @Test fun pruneCapsOneFloodingSenderWithoutTouchingOthers() {
        repeat(150) { row -> insertLedger("flood-$row", "flood", row + 1L) }
        repeat(10) { row -> insertLedger("quiet-$row", "quiet", row + 1L) }
        assertEquals(50, prune("flood", 0))
        assertEquals(110, ledgerCount())
        assertEquals(MESH_LEDGER_MAX_PER_SENDER,
            query.rows("SELECT * FROM mesh_ledger WHERE sender_peer_id='flood'").size)
        assertEquals(10, query.rows("SELECT * FROM mesh_ledger WHERE sender_peer_id='quiet'").size)
        assertEquals("51", query.rows("SELECT MIN(received_at_utc) AS m FROM mesh_ledger WHERE sender_peer_id='flood'").single()["m"])
    }

    @Test fun pruneDropsEntriesOlderThanTheRetentionWindow() {
        insertLedger("old", "peer-a", 1)
        insertLedger("recent-1", "peer-a", 1_600_000)
        insertLedger("recent-2", "peer-b", 2_000_000)
        assertEquals(1, prune("peer-a", 1_500_000))
        assertEquals(2, ledgerCount())
        assertTrue(query.rows("SELECT * FROM mesh_ledger WHERE packet_id='old'").isEmpty())
    }

    @Test fun pruneIsANoOpUnderTheCaps() {
        insertLedger("only", "peer-a", 100)
        assertEquals(0, prune("peer-a", 0))
        assertEquals(1, ledgerCount())
    }

    @Test fun ledgerPagesAreNewestFirstAndBounded() {
        repeat(45) { row -> insertLedger("pkt-$row", "peer-a", row + 1L) }
        assertEquals(45, ledgerCount())
        val first = page(20, 0)
        assertEquals(20, first.size)
        assertEquals("45", first.first()["received_at_utc"])
        assertEquals("26", first.last()["received_at_utc"])
        val second = page(20, 20)
        assertEquals(20, second.size)
        assertEquals("25", second.first()["received_at_utc"])
        assertEquals("6", second.last()["received_at_utc"])
        val third = page(20, 40)
        assertEquals(5, third.size)
        assertEquals("5", third.first()["received_at_utc"])
        assertEquals("1", third.last()["received_at_utc"])
        assertTrue(page(20, 45).isEmpty())
    }
}
