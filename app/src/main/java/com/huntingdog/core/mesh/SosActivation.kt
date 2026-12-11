// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.time.Instant

/**
 * SOS activation (REA pass 2, pattern 8I) — the activation UX only, reimagined
 * as a mesh broadcast.
 *
 * NEGATIVE PATTERN — READ FIRST: onX Hunt SOS is a paid add-on to Overwatch x
 * Rescue, a human-staffed crisis-response center reached by SMS (a pre-loaded
 * SMS with GPS coordinates + account information, answered by a coordinator
 * who contacts response agencies). It is server/human-mediated rescue, NOT a
 * mesh pattern. Do NOT cite onX SOS as a mesh distress pattern, and do NOT
 * build any SMS / call-center / satellite-SMS flow from it.
 *
 * The only stealable idea is the activation UX: one button composing a
 * pre-loaded message carrying GPS coordinates + account identity. In
 * HuntingDog that message is an [SosBeaconPayload] broadcast over the mesh —
 * one signed, encrypted pack per paired peer — to the mesh distress surface
 * (the mesh ledger / SOS beacon), never an SMS to anyone.
 *
 * Provenance: onX Hunt 26.44.0 (build 1125), package onxmaps.hunt,
 * ideas-only (proprietary, no source copied). Spec: pattern 8I in
 * `~/workspace/huntingdog/rea/rea-pass-2-2026-12-07.md` and
 * `~/workspace/huntingdog/rea/pass2-workers/onx-hunt-decomp.md`.
 */

/**
 * One composed SOS activation: the pre-loaded message plus the coordinates it
 * carries. [toPayload] is the wire form — the message text is what a peer
 * reads in the mesh ledger, the lat/lon are the machine-readable fix.
 */
data class SosActivation(
    val message: String,
    val latitude: Double?,
    val longitude: Double?,
    val atUtc: Long
) {
    val hasFix: Boolean get() = latitude != null && longitude != null

    fun toPayload(): SosBeaconPayload = SosBeaconPayload(latitude, longitude, message, atUtc)
}

/**
 * One fan-out unit of an SOS broadcast: the encrypted pack text addressed to a
 * single paired peer. The mesh has no broadcast primitive (the transport is
 * unicast per peer), so a broadcast is one pack per peer, each encrypted for
 * its recipient.
 */
data class SosBroadcastPack(
    val peerId: String,
    val displayName: String,
    val packText: String
)

object SosActivationComposer {
    /** [SosBeaconPayload] message cap enforced by [MantlePacketCodec]. */
    const val MAX_MESSAGE_CHARS = 512

    /**
     * Compose the pre-loaded SOS message from the sender's mesh identity and
     * the current fix.
     *
     * With a fix: `SOS <name> (<peerId first 8>) <lat>,<lon> @<ISO-8601 UTC>`.
     * Without one: `SOS <name> (<peerId first 8>) NO GPS FIX @<ISO-8601 UTC>` —
     * the SOS still goes out, and says so, instead of silently dropping the
     * location. A stale fix is never composed here: callers pass null unless
     * the fix is fresh (same 120 s rule as `FieldViewModel.createMeshSos`).
     *
     * The display name is truncated to fit [MAX_MESSAGE_CHARS]; identity
     * (peer short id), location, and time are never dropped.
     */
    fun compose(
        displayName: String,
        peerId: String,
        latitude: Double?,
        longitude: Double?,
        atUtc: Long
    ): SosActivation {
        require((latitude == null) == (longitude == null)) {
            "SOS coordinates must be both present or both absent"
        }
        require(atUtc >= 0) { "SOS activation time must not be negative" }
        if (latitude != null) {
            require(latitude.isFinite() && latitude in -90.0..90.0) {
                "SOS latitude out of range: $latitude"
            }
            require(longitude!!.isFinite() && longitude in -180.0..180.0) {
                "SOS longitude out of range: $longitude"
            }
        }
        val cleanName = displayName.trim().replace(Regex("\\p{Cntrl}"), " ").ifBlank { "unknown" }
        val peerShort = peerId.take(8)
        val instant = Instant.ofEpochMilli(atUtc).toString()
        val location = if (latitude != null) "$latitude,$longitude" else "NO GPS FIX"
        val suffix = " ($peerShort) $location @$instant"
        val maxNameChars = MAX_MESSAGE_CHARS - "SOS ".length - suffix.length
        val name = if (cleanName.length > maxNameChars) cleanName.take(maxNameChars) else cleanName
        return SosActivation("SOS $name$suffix", latitude, longitude, atUtc)
    }
}
