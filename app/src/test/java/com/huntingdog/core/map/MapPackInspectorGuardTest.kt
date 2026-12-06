// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import org.junit.Assert.*
import org.junit.Test

class MapPackInspectorGuardTest {
    @Test fun metadataProbeMeasuresLengthBeforeReadingValues() {
        assertEquals("SELECT name, length(value) FROM metadata LIMIT 101", AndroidMapPackInspector.METADATA_LENGTH_PROBE_SQL)
        assertTrue(AndroidMapPackInspector.METADATA_LENGTH_PROBE_SQL.contains("length(value)"))
    }

    @Test fun singleMetadataValueCapIsEnforcedBeforeTheRead() {
        assertEquals(AndroidMapPackInspector.METADATA_BYTES_CAP,
            AndroidMapPackInspector.checkMetadataValueLength(AndroidMapPackInspector.METADATA_BYTES_CAP, 0))
        assertThrows(IllegalArgumentException::class.java) {
            AndroidMapPackInspector.checkMetadataValueLength(AndroidMapPackInspector.METADATA_BYTES_CAP + 1, 0)
        }
    }

    @Test fun cumulativeMetadataCapIsEnforced() {
        assertEquals(600_000, AndroidMapPackInspector.checkMetadataValueLength(600_000, 0))
        assertThrows(IllegalArgumentException::class.java) {
            AndroidMapPackInspector.checkMetadataValueLength(600_000, 500_000)
        }
    }

    @Test fun largePackUsesQuickCheckAndSmallPackUsesIntegrityCheck() {
        assertEquals("PRAGMA quick_check",
            AndroidMapPackInspector.integrityPragmaSql(AndroidMapPackInspector.INTEGRITY_CHECK_SIZE_THRESHOLD_BYTES + 1))
        assertEquals("PRAGMA integrity_check",
            AndroidMapPackInspector.integrityPragmaSql(AndroidMapPackInspector.INTEGRITY_CHECK_SIZE_THRESHOLD_BYTES))
        assertEquals("PRAGMA integrity_check", AndroidMapPackInspector.integrityPragmaSql(1024))
    }

    @Test fun onlyOkPassesTheIntegrityRowCheck() {
        assertTrue(AndroidMapPackInspector.integrityRowIsOk("ok"))
        assertFalse(AndroidMapPackInspector.integrityRowIsOk("*** in database main ***"))
        assertFalse(AndroidMapPackInspector.integrityRowIsOk(null))
        assertFalse(AndroidMapPackInspector.integrityRowIsOk(""))
    }
}
