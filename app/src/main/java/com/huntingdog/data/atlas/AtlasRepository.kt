// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.atlas

import java.io.Closeable

interface ReferenceQuery : Closeable {
    fun rows(sql: String, args: List<String> = emptyList()): List<Map<String, String?>>
}

data class ReferenceRegulation(
    val id: String,
    val title: String,
    val scope: String,
    val limits: String,
    val notes: String,
    val sourceUrl: String,
    val effectiveFrom: String,
    val effectiveTo: String,
    val verificationStatus: String
) {
    // This seed cannot establish lawful harvest, even when a date range matches.
    val statusLabel: String get() = "Verify with MN DNR"
}

data class SurvivalGuide(
    val id: String,
    val title: String,
    val category: String,
    val steps: String,
    val warnings: String,
    val priorityLevel: Int = 3
)

object SurvivalCategories {
    const val ALL = "All categories"

    fun options(guides: List<SurvivalGuide>): List<String> =
        listOf(ALL) + guides.map { it.category }.distinct().sorted()

    fun filter(guides: List<SurvivalGuide>, selected: String): List<SurvivalGuide> =
        if (selected == ALL) guides else guides.filter { it.category == selected }
}

data class PublicLand(
    val id: String, val name: String, val agency: String, val notes: String,
    val centerLat: Double, val centerLon: Double
)

class AtlasRepository(private val query: ReferenceQuery) : Closeable {
    fun regulations(): List<ReferenceRegulation> {
        val hunting = query.rows(
            """SELECT season_id AS id, species || ' / ' || weapon_type AS title,
                zone_code AS scope, bag_limit AS limits,
                shooting_hours_rule || '. ' || drone_restriction_note AS notes,
                source_url, effective_from, effective_to, verification_status
                FROM dnr_hunting_seasons ORDER BY season_id"""
        )
        val fishing = query.rows(
            """SELECT reg_id AS id, species || ' / ' || waterbody_name AS title,
                waterbody_name AS scope, possession_limit || '; ' || slot_limit AS limits,
                special_notes AS notes, source_url, effective_from, effective_to, verification_status
                FROM dnr_fishing_regs ORDER BY reg_id"""
        )
        return (hunting + fishing).map {
            ReferenceRegulation(
                it.required("id"), it.required("title"), it.required("scope"),
                it.required("limits"), it.required("notes"), it.required("source_url"),
                it.required("effective_from"), it.required("effective_to"),
                it.required("verification_status")
            )
        }
    }

    fun publicLands(): List<PublicLand> = query.rows(
        "SELECT land_id, name, agency, access_notes, center_lat, center_lon FROM public_lands ORDER BY name"
    ).map {
        PublicLand(it.required("land_id"), it.required("name"), it.required("agency"), it.required("access_notes"),
            it.required("center_lat").toDouble(), it.required("center_lon").toDouble())
    }

    fun survivalGuides(search: String = ""): List<SurvivalGuide> {
        val rows = if (search.isBlank()) {
            query.rows("SELECT guide_id, title, category, steps_markdown, warnings, priority_level FROM survival_guides ORDER BY priority_level, title")
        } else {
            val expression = ftsExpression(search) ?: return emptyList()
            query.rows(
                """SELECT guide_id, title, category, steps_markdown, warnings,
                    (SELECT priority_level FROM survival_guides
                     WHERE survival_guides.rowid = survival_guides_fts.rowid) AS priority_level
                    FROM survival_guides_fts WHERE survival_guides_fts MATCH ?
                    ORDER BY rank LIMIT 50""", listOf(expression)
            )
        }
        return rows.map {
            SurvivalGuide(it.required("guide_id"), it.required("title"), it.required("category"),
                it.required("steps_markdown"), it.required("warnings"), it.required("priority_level").toInt())
        }
    }

    override fun close() = query.close()

    companion object {
        const val LAKEFINDER_URL = "https://www.dnr.state.mn.us/lakefind/index.html"

        fun ftsExpression(input: String): String? {
            val expression = StringBuilder()
            for (match in Regex("[\\p{L}\\p{N}]+").findAll(input.take(512)).take(8)) {
                val piece = "\"${match.value.take(64)}\"*"
                val separator = if (expression.isEmpty()) "" else " AND "
                if (expression.length + separator.length + piece.length > 512) break
                expression.append(separator).append(piece)
            }
            return expression.toString().ifEmpty { null }
        }
    }
}

private fun Map<String, String?>.required(key: String): String =
    requireNotNull(get(key)) { "Reference pack is missing required metadata: $key" }
