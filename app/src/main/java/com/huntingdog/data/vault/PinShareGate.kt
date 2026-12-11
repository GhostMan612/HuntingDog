// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import java.util.Locale

/**
 * Share-permission gate for a vault pin (REA pass 2, HuntWise pattern 12H).
 *
 * Behavioral reimplementation, ideas-only: HuntWise pins are server-synced
 * records keyed by `user_pin_id` with typed categories, and the marker sheet
 * offers Share Pin behind a permission check — "Share access for this hunt
 * area pin is not available yet" while the permission is still loading, and
 * "You don't have access to share this hunt area's pin" without permission —
 * plus Copy coordinates and a walking-path info view. This is fresh Kotlin
 * written from that behavioral spec; no HuntWise code, strings aside from
 * the two user-facing messages above, or server protocol was copied.
 * HuntWise is proprietary; this file is understanding-only.
 *
 * HuntingDog has no server sync — the mesh is the sync peer — so the gate
 * is evaluated from the pin's own persisted fields plus its pin-group
 * membership (PinGroupPolicy.effectiveVisibility): a pin may be shared only
 * when it is live, not a secret fishing spot, and its effective visibility
 * is TRUSTED_MESH or EXPORTABLE. The same gate guards the mesh send path
 * (VaultRepository.meshExport) and the marker sheet's Share Pin button, so
 * one rule owns both.
 *
 * Room stays at v6: no new column. The permission is derived from the
 * existing type / visibility / deleted / group fields. Persisting a
 * per-pin share grant would need a Migration(6, 7) plus a regenerated
 * app/schemas/.../7.json — that is follow-up, not this slice. Until a
 * persisted group store exists, a grouped pin whose group cannot be
 * resolved reports [PinSharePermission.Loading] (fail-closed: the share
 * button stays unavailable and mesh sends exclude it).
 */
sealed interface PinSharePermission {
    /** The permission source has not resolved yet (group lookup pending). */
    data object Loading : PinSharePermission

    /** The pin may be shared. */
    data object Allowed : PinSharePermission

    /** The pin may not be shared, for the recorded reason. */
    data class Denied(val reason: PinShareDenial) : PinSharePermission
}

enum class PinShareDenial {
    /** Tombstoned pins never leave the device (Plan D, A-P2-15). */
    DELETED,

    /** Secret fishing spots are PRIVATE_VAULT by construction. */
    SECRET_FISHING_SPOT,

    /** The pin itself is PRIVATE_VAULT. */
    PRIVATE_VAULT,

    /** The pin's group caps it at PRIVATE_VAULT (PinGroupPolicy). */
    PRIVATE_GROUP
}

object PinShareGate {
    /** HuntWise 12H: shown while the share permission is still loading. */
    const val LOADING_MESSAGE = "Share access for this hunt area pin is not available yet"

    /** HuntWise 12H: shown when the pin may not be shared. */
    const val DENIED_MESSAGE = "You don't have access to share this hunt area's pin"

    /** Clipboard label for the copied coordinates (HuntWise 12H). */
    const val CLIPBOARD_LABEL = "Coordinates"

    /**
     * Evaluates the share permission for [pin].
     *
     * [group] is the pin's group when known; [groupKnown] reports whether
     * the group lookup has resolved. When the pin belongs to no group the
     * lookup is vacuous and [groupKnown] is ignored. A dangling groupId
     * (no such group) leaves the pin's own visibility in force, per
     * [PinGroupPolicy.effectiveVisibility].
     */
    fun evaluate(pin: VaultPin, group: PinGroup?, groupKnown: Boolean): PinSharePermission {
        if (pin.deletedFlag) return PinSharePermission.Denied(PinShareDenial.DELETED)
        if (pin.type == PinType.SECRET_FISHING_SPOT) {
            return PinSharePermission.Denied(PinShareDenial.SECRET_FISHING_SPOT)
        }
        if (pin.visibility == PinVisibility.PRIVATE_VAULT) {
            return PinSharePermission.Denied(PinShareDenial.PRIVATE_VAULT)
        }
        if (pin.groupId != null) {
            if (!groupKnown) return PinSharePermission.Loading
            if (PinGroupPolicy.effectiveVisibility(pin, group) == PinVisibility.PRIVATE_VAULT) {
                return PinSharePermission.Denied(PinShareDenial.PRIVATE_GROUP)
            }
        }
        return PinSharePermission.Allowed
    }

    /** True only when [evaluate] reports [PinSharePermission.Allowed]. */
    fun canShare(pin: VaultPin, group: PinGroup?, groupKnown: Boolean): Boolean =
        evaluate(pin, group, groupKnown) == PinSharePermission.Allowed

    /**
     * User-facing message for a permission: empty when sharing is allowed,
     * the HuntWise 12H loading / denied strings otherwise.
     */
    fun userMessage(permission: PinSharePermission): String = when (permission) {
        PinSharePermission.Allowed -> ""
        PinSharePermission.Loading -> LOADING_MESSAGE
        is PinSharePermission.Denied -> DENIED_MESSAGE
    }

    /** "46.000000, -94.500000" — the text Copy coordinates puts on the clipboard. */
    fun coordinatesText(pin: VaultPin): String =
        String.format(Locale.US, "%.6f, %.6f", pin.lat, pin.lon)

    /** Plain-text share body for the Share Pin action (HuntWise shares pins via text). */
    fun shareText(pin: VaultPin): String =
        "${pin.title}\n${pin.type.name}\n${coordinatesText(pin)}"

    /**
     * The mesh pre-send filter: keeps only pins whose share permission is
     * [PinSharePermission.Allowed]. [groupsById] resolves group membership;
     * [groupsResolved] reports whether that map is complete — when false,
     * any grouped pin is Loading and is excluded (fail-closed). Pins with
     * no group resolve from their own fields either way.
     */
    fun shareablePins(
        pins: List<VaultPin>,
        groupsById: Map<String, PinGroup> = emptyMap(),
        groupsResolved: Boolean = false
    ): List<VaultPin> = pins.filter { pin ->
        val group = pin.groupId?.let { groupsById[it] }
        evaluate(pin, group, groupsResolved) == PinSharePermission.Allowed
    }
}
