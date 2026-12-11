// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.mesh

import com.huntingdog.data.vault.MeshLedgerEntity
import com.huntingdog.ui.MESH_LEDGER_PAGE_SIZE
import java.time.Instant

/** Rendered for a ledger row whose CBOR payload could not be decoded (Plan D, A-P2-9). */
const val UNDECODABLE_LEDGER_LABEL = "stored but undecodable"

/**
 * Pure ledger rendering helpers (Plan D, A-P2-9), unit-tested on the JVM
 * (MeshLedgerLinesTest). The sheet passes the current page plus the decode
 * results for that page; a row is "stored but undecodable" only when its
 * payload was attempted and failed — never silently dropped.
 */
fun ledgerEntryLine(entry: MeshLedgerEntity, decodedSummary: String?, undecodable: Boolean): String {
    val head = "${entry.packetType} • ${entry.senderPeerId.take(8)} • ${entry.packetId.take(8)} • " +
        Instant.ofEpochMilli(entry.receivedAtUtc)
    return when {
        decodedSummary != null -> "$head • ${decodedSummary.take(200)}"
        undecodable -> "$head • $UNDECODABLE_LEDGER_LABEL"
        else -> head
    }
}

/** Number of ledger pages for [total] stored entries at [pageSize] per page. */
fun ledgerTotalPages(total: Int, pageSize: Int = MESH_LEDGER_PAGE_SIZE): Int =
    if (total <= 0) 0 else (total + pageSize - 1) / pageSize
