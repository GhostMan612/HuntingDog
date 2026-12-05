// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioRecipientBindingTest {
    private val recipient = "a".repeat(32)

    @Test fun bleRequiresAdvertisedKeyMatch() {
        val matching = BleAdvertisedKey.hexForPeer(recipient)
        assertTrue(RadioRecipientBinding.bleTargetMatches(matching, recipient))
        assertFalse(RadioRecipientBinding.bleTargetMatches("00:11:22:33:44:55", recipient))
        assertFalse(RadioRecipientBinding.bleTargetMatches(matching, ""))
        assertTrue(RadioRecipientBinding.canSendViaRadio(MeshBearer.BLE, matching, recipient, recipientConfirmed = false))
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.BLE, "other-key", recipient, recipientConfirmed = true))
    }

    @Test fun wifiRequiresExplicitConfirmation() {
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.WIFI_DIRECT, "AA:BB:CC:DD:EE:FF", recipient, recipientConfirmed = false))
        assertTrue(RadioRecipientBinding.canSendViaRadio(MeshBearer.WIFI_DIRECT, "AA:BB:CC:DD:EE:FF", recipient, recipientConfirmed = true))
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.WIFI_DIRECT, "", recipient, recipientConfirmed = true))
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.WIFI_DIRECT, "AA:BB:CC:DD:EE:FF", "", recipientConfirmed = true))
    }

    @Test fun nonRadioBearersNeverBind() {
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.QR_OFFLINE, "key", recipient, recipientConfirmed = true))
        assertFalse(RadioRecipientBinding.canSendViaRadio(MeshBearer.MESHTASTIC_LORA, "key", recipient, recipientConfirmed = true))
    }
}
