// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.PinVisibility
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class VaultPolicyTest(private val type: PinType, private val visibility: PinVisibility) {
    private fun pin() = VaultPin(
        id = "test-pin", type = type, title = "Field note", lat = 45.0, lon = -93.0,
        visibility = visibility, createdAtUtc = 1, updatedAtUtc = 1
    )

    @Test fun secretVisibilityCannotBeOverriddenAtStorageBoundary() {
        val stored = VaultPolicy.forStorage(pin())
        assertEquals(if (type == PinType.SECRET_FISHING_SPOT) PinVisibility.PRIVATE_VAULT else visibility, stored.visibility)
    }

    @Test fun meshBoundaryRejectsSecretAndPrivatePinsEvenForForgedInput() {
        val result = VaultPolicy.meshExport(listOf(pin()))
        val allowed = type != PinType.SECRET_FISHING_SPOT && visibility != PinVisibility.PRIVATE_VAULT
        assertEquals(if (allowed) 1 else 0, result.size)
    }

    // Plan D, A-P2-15: a tombstoned pin never leaves the device, whatever its
    // type and visibility were before deletion.
    @Test fun meshBoundaryExcludesDeletedPins() {
        val deleted = pin().copy(visibility = PinVisibility.TRUSTED_MESH, deletedFlag = true)
        assertTrue(VaultPolicy.meshExport(listOf(deleted)).isEmpty())
    }

    @Test fun titleLongerThanCapIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultPolicy.forStorage(pin().copy(title = "x".repeat(VaultPolicy.MAX_TITLE_CHARS + 1)))
        }
    }

    @Test fun notesLongerThanCapAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            VaultPolicy.forStorage(pin().copy(notes = "x".repeat(VaultPolicy.MAX_NOTES_CHARS + 1)))
        }
    }

    @Test fun titleAndNotesAtCapAreAccepted() {
        val stored = VaultPolicy.forStorage(pin().copy(
            title = "x".repeat(VaultPolicy.MAX_TITLE_CHARS),
            notes = "x".repeat(VaultPolicy.MAX_NOTES_CHARS)
        ))
        assertEquals(VaultPolicy.MAX_TITLE_CHARS, stored.title.length)
        assertEquals(VaultPolicy.MAX_NOTES_CHARS, stored.notes.length)
    }

    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}/{1}")
        fun combinations(): List<Array<Any>> = PinType.entries.flatMap { type ->
            PinVisibility.entries.map { arrayOf(type, it) }
        }
    }
}
