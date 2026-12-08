// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import com.huntingdog.core.entitlement.EntitlementSnapshot
import com.huntingdog.core.entitlement.ProFeature
import com.huntingdog.core.map.GeoCoordinate
import com.huntingdog.core.map.WindConeGeometry
import com.huntingdog.data.atlas.AtlasRepository
import com.huntingdog.data.vault.JournalEntry
import com.huntingdog.data.vault.PinType
import com.huntingdog.data.vault.VaultPin
import com.huntingdog.data.vault.VaultPolicy
import com.huntingdog.data.vault.VaultRepository
import java.util.Locale
import java.util.UUID

data class HoundToolContext(val location: GeoCoordinate? = null, val manualWindFromDeg: Double? = null)
data class HoundToolResult(val tool: String, val text: String)

class HoundToolRouter(
    private val atlas: () -> AtlasRepository,
    private val vault: () -> VaultRepository,
    private val entitlement: () -> EntitlementSnapshot,
    private val context: () -> HoundToolContext,
    private val remember: suspend (String) -> String,
    private val now: () -> Long = System::currentTimeMillis
) {
    fun requireAccess() {
        check(entitlement().hasAccess(ProFeature.HOUND_AI_AND_VOICE_ORB)) { CAPABILITY_SUMMARY }
    }

    suspend fun execute(call: HoundToolCall): HoundToolResult {
        requireAccess()
        return when (call) {
            is HoundToolCall.DropPin -> {
                val position = requireNotNull(context().location) { "A fresh GPS fix is required; no default location will be invented." }
                require(call.label.isNotBlank() && call.label.length <= 256)
                val time = now()
                val pin = VaultPolicy.forStorage(VaultPin(
                    id = UUID.randomUUID().toString(), type = PinType.valueOf(call.pinType.uppercase(Locale.ROOT)),
                    title = call.label.trim(), lat = position.lat, lon = position.lon,
                    facingBearingDeg = call.bearingDeg, createdAtUtc = time, updatedAtUtc = time
                ))
                vault().addPin(pin)
                HoundToolResult("drop_pin", "Saved ${pin.type} • ${pin.title} in the encrypted PRIVATE_VAULT. Never mesh-exported while private.")
            }
            is HoundToolCall.CheckDnr -> {
                if (call.lat != null && call.lon != null) GeoCoordinate(call.lat, call.lon)
                else require(call.lat == null && call.lon == null) { "Both coordinates are required together" }
                HoundToolResult("check_dnr", dnr(call.species, call.lat, call.lon))
            }
            is HoundToolCall.SurvivalLookup -> {
                require(call.query.isNotBlank() && call.query.length <= 512)
                val guides = atlas().survivalGuides(call.query)
                HoundToolResult("survival_lookup", if (guides.isEmpty()) "No matching offline survival guide. Seek emergency help when available."
                    else guides.joinToString("\n\n") { "${it.title}\n${it.steps}\nWarning: ${it.warnings}" })
            }
            is HoundToolCall.WindCheck -> {
                val position = requireNotNull(context().location) { "A fresh GPS fix is required for the scent-cone estimate." }
                val wind = requireNotNull(call.windFromDeg ?: context().manualWindFromDeg) { "Enter a manual wind-from bearing; no live weather is supplied." }
                require(wind.isFinite() && wind in 0.0..<360.0)
                val ring = WindConeGeometry.ring(position.lat, position.lon, wind)
                HoundToolResult("wind_check", "Manual wind from $wind°; downwind ${(wind + 180) % 360}°. " +
                    "Calculated ${ring.size}-point scent cone, 250 m range / 45° spread. Estimate only, not a forecast or hunting clearance.")
            }
            is HoundToolCall.LogJournal -> {
                require(call.mediaRelPath == null && !call.exifStripped) { "Media import and EXIF sanitization are unavailable." }
                require(call.text.isNotBlank() && call.text.length <= 16_384)
                // G1: the Hound path also created bare entries. Fill the
                // columns the tool context can know (location, manual wind
                // direction); barometer and moon phase are not in the context
                // and stay null.
                val ctx = context()
                vault().addJournal(
                    JournalEntry(
                        UUID.randomUUID().toString(), "Hound field note", call.text.trim(), now(),
                        lat = ctx.location?.lat, lon = ctx.location?.lon, windDirDeg = ctx.manualWindFromDeg
                    )
                )
                HoundToolResult("log_journal", "Saved text to the encrypted journal. No media was imported or sanitized.")
            }
            is HoundToolCall.RememberPreference -> {
                require(call.text.isNotBlank() && call.text.length <= 2048)
                HoundToolResult("remember_preference", remember(call.text.trim()))
            }
        }
    }

    fun dnr(species: String, lat: Double? = null, lon: Double? = null): String {
        requireAccess()
        require(species.length <= 128)
        if (lat != null || lon != null) {
            require(lat != null && lon != null) { "Both coordinates are required together" }
            GeoCoordinate(lat, lon)
        }
        val matches = atlas().regulations().filter { species.isBlank() || it.title.contains(species.trim(), true) }
        val coordinates = if (lat != null && lon != null) {
            "\nQuery coordinates: $lat, $lon — these do NOT establish lake-specific rules; verify them at the link below."
        } else {
            ""
        }
        return "Verify with MN DNR. Geographic scope, current rules and lawful harvest are NOT established by this seed or a GPS coordinate.$coordinates\n" +
            matches.joinToString("\n\n") {
                "${it.title} • ${it.statusLabel}\nScope: ${it.scope}\nEffective range (unverified): ${it.effectiveFrom} – ${it.effectiveTo}\n" +
                    "${it.limits}\n${it.notes}\nReview status: ${it.verificationStatus}\nSource: ${it.sourceUrl}"
            }.ifBlank { "No matching rule in this pack." } + "\nLake-specific verification: ${AtlasRepository.LAKEFINDER_URL}"
    }

    fun parse(prompt: String): HoundToolCall? {
        val text = prompt.trim()
        require(text.length <= 16_384) { "Request too long" }
        if (text.startsWith("Remember ", true)) return HoundToolCall.RememberPreference(text.substring(9).trim())
        val command = text.substringBefore(' ').lowercase(Locale.ROOT)
        val body = text.substringAfter(' ', "").trim()
        return when (command) {
            "remember_preference" -> HoundToolCall.RememberPreference(body)
            "log_journal" -> HoundToolCall.LogJournal(body)
            "survival_lookup" -> HoundToolCall.SurvivalLookup(body)
            "wind_check" -> HoundToolCall.WindCheck(body.takeIf { it.isNotEmpty() }?.toDouble())
            "drop_pin" -> {
                val parts = body.split('|').map(String::trim)
                require(parts.size in 2..3) { "Use drop_pin TYPE | label | optional bearing" }
                HoundToolCall.DropPin(parts[0], parts[1], parts.getOrNull(2)?.takeIf(String::isNotBlank)?.toDouble())
            }
            "check_dnr" -> {
                val position = context().location
                HoundToolCall.CheckDnr(body, position?.lat, position?.lon)
            }
            else -> null
        }
    }

    companion object {
        const val CAPABILITY_SUMMARY = "Hound Mind & Soul: local model management, private persona, deterministic field tools and offline voice. Pro or an active eligible trial is required. Free is read-only; trial activation is unavailable."
        const val HELP = "Offline commands:\ndrop_pin TYPE | label | optional bearing\ncheck_dnr species\nwind_check optional-manual-degrees\nsurvival_lookup query\nlog_journal text\nRemember preference\nNative GGUF inference requires a separately integrated runtime and compatible verified weights."
    }
}
