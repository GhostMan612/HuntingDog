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

    /**
     * HD-39: category choices stay stable even when the current search
     * results no longer contain the retained category. Passing [retained]
     * keeps it selectable (and clearable) instead of letting it vanish.
     */
    fun options(guides: List<SurvivalGuide>, retained: String? = null): List<String> =
        menu(guides.map { it.category }, retained)

    /**
     * HD-39: the menu from an accumulated category set. [retained] is kept
     * even when it is no longer present, so a filter can never disappear
     * without a way to clear it.
     */
    fun menu(categories: Collection<String>, retained: String? = null): List<String> {
        val sorted = categories.filter { it.isNotBlank() }.distinct().sorted()
        val options = listOf(ALL) + sorted
        return if (retained.isNullOrBlank() || retained == ALL || retained in sorted) {
            options
        } else {
            options + retained
        }
    }

    fun filter(guides: List<SurvivalGuide>, selected: String): List<SurvivalGuide> =
        if (selected == ALL) guides else guides.filter { it.category == selected }
}

/**
 * HD-38: offline reference search. Every whitespace-separated term must match
 * somewhere in the supplied fields, so "mille walleye" narrows instead of
 * widening. Empty queries match everything.
 */
object ReferenceSearch {
    private val separators = Regex("\\s+")

    fun matches(query: String, vararg fields: String?): Boolean {
        val terms = query.trim().lowercase().split(separators).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return true
        val haystack = fields.joinToString(" ") { it.orEmpty() }.lowercase()
        return terms.all { haystack.contains(it) }
    }

    fun regulations(items: List<ReferenceRegulation>, query: String): List<ReferenceRegulation> =
        items.filter {
            matches(query, it.title, it.scope, it.limits, it.notes, it.verificationStatus)
        }

    fun lands(items: List<PublicLand>, query: String): List<PublicLand> =
        items.filter { matches(query, it.name, it.agency, it.notes) }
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
