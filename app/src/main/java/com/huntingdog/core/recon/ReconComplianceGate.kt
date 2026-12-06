// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.recon

import com.huntingdog.data.atlas.ReferenceRegulation
import java.time.LocalDate

data class ReconGateResult(
    val allowed: Boolean,
    val reasons: List<String>,
    val dnrWarning: String?
)

object ReconComplianceGate {
    const val DNR_WARNING_TEXT =
        "Minnesota DNR / State Wildlife Law Warning: User confirmation is not legal clearance; " +
            "MN law prohibits using drones to locate, scout, or aid in taking wild animals."

    fun evaluate(
        plan: ReconMissionPlan,
        activeHuntingSeasons: List<String>,
        batteryPercent: Int?
    ): ReconGateResult {
        val reasons = mutableListOf<String>()
        if (!plan.vlosConfirmed) {
            reasons += "VLOS confirmation is required before planning or exporting a recon mission"
        }
        if (!plan.lawfulNonHuntingConfirmed) {
            reasons += "Lawful non-hunting confirmation is required before planning or exporting a recon mission"
        }
        if (batteryPercent != null && batteryPercent < 30) {
            reasons += "Aircraft battery below 30% ($batteryPercent%); charge before flying"
        }
        val warning = if (activeHuntingSeasons.isEmpty()) {
            null
        } else {
            DNR_WARNING_TEXT + " Active seasons: " + activeHuntingSeasons.joinToString("; ")
        }
        return ReconGateResult(allowed = reasons.isEmpty(), reasons = reasons, dnrWarning = warning)
    }

    fun activeSeasonTitles(regulations: List<ReferenceRegulation>, today: LocalDate = LocalDate.now()): List<String> =
        regulations.mapNotNull { regulation ->
            val from = runCatching { LocalDate.parse(regulation.effectiveFrom) }.getOrNull()
            val to = runCatching { LocalDate.parse(regulation.effectiveTo) }.getOrNull()
            if (from == null || to == null || (!today.isBefore(from) && !today.isAfter(to))) {
                regulation.title
            } else {
                null
            }
        }
}
