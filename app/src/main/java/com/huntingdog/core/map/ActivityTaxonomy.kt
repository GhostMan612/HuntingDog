// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.map

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Activity taxonomy as a shipped JSON asset (REA pass 2, Gaia pattern 7G,
 * ideas-only). The taxonomy is data, not code: adding an activity is a JSON
 * edit plus a defaults entry.
 *
 * Shape mirrors Gaia's `assets/activities.json`: dotted ids, an `old_ids`
 * migration list, and `category` / `onboarding` / `track` flags. The list
 * itself is HuntingDog-scoped (hunting/outdoors) — Gaia's 63 activities
 * were NOT copied. One HuntingDog addition per activity: `default_layer_mode`
 * names the [MapLayerMode] the activity selects as the map's default stack,
 * so the activity pick is the single onboarding decision. There is no map
 * catalog on main yet, so the default lives inline here; when the catalog
 * lands it should move to the catalog's `defaults_activity` section and
 * this field becomes the fallback.
 *
 * Pure Kotlin, no Android dependency: the JVM unit tests parse the shipped
 * asset directly. A malformed shipped file fails loudly at parse time
 * instead of silently misbehaving.
 */
@Serializable
data class ActivityCategory(
    val id: String,
    val name: String
)

@Serializable
data class ActivityDefinition(
    val id: String,
    val name: String,
    val category: String,
    @SerialName("old_ids") val oldIds: List<String> = emptyList(),
    val onboarding: Boolean = false,
    val track: Boolean = true,
    @SerialName("default_layer_mode") val defaultLayerMode: String
)

@Serializable
data class ActivityTaxonomy(
    val version: Int,
    val categories: List<ActivityCategory>,
    val activities: List<ActivityDefinition>
) {
    /**
     * Resolve an id to its current definition. An exact match wins; an
     * `old_ids` entry migrates to the activity that claims it, so a renamed
     * activity keeps working for stored selections. Unknown ids return null
     * — the caller falls back to the default map mode.
     */
    fun resolve(id: String): ActivityDefinition? =
        activities.firstOrNull { it.id == id }
            ?: activities.firstOrNull { id in it.oldIds }

    /** The onboarding picks, in file order — one representative per category. */
    fun onboardingActivities(): List<ActivityDefinition> = activities.filter { it.onboarding }

    private fun validate() {
        require(version == SUPPORTED_VERSION) {
            "Unsupported activity taxonomy version $version (expected $SUPPORTED_VERSION)"
        }
        require(categories.isNotEmpty()) { "Activity taxonomy has no categories" }
        require(activities.isNotEmpty()) { "Activity taxonomy has no activities" }
        val categoryIds = categories.map { category ->
            require(category.id.matches(CATEGORY_ID)) { "Invalid category id: ${category.id}" }
            require(category.name.isNotBlank()) { "Category ${category.id} has a blank name" }
            category.id
        }
        require(categoryIds.size == categoryIds.toSet().size) { "Duplicate category id in activity taxonomy" }
        val seenIds = mutableSetOf<String>()
        val seenOldIds = mutableSetOf<String>()
        for (activity in activities) {
            require(activity.id.matches(DOTTED_ID)) { "Activity id must be dotted: ${activity.id}" }
            require(seenIds.add(activity.id)) { "Duplicate activity id: ${activity.id}" }
            require(activity.name.isNotBlank()) { "Activity ${activity.id} has a blank name" }
            require(activity.category in categoryIds) {
                "Activity ${activity.id} names unknown category ${activity.category}"
            }
            require(activity.defaultLayerMode.isNotBlank()) {
                "Activity ${activity.id} has no default_layer_mode"
            }
            for (oldId in activity.oldIds) {
                // Old ids are previous ids and need not be dotted — Gaia's
                // own example is the undotted `backpacking` migrating to
                // `hiking.backpack`. They must only be non-blank, not the
                // activity's own id, and claimed by no other activity.
                require(oldId.isNotBlank()) { "Activity ${activity.id} has a blank old id" }
                require(oldId != activity.id) { "Activity ${activity.id} lists itself as an old id" }
                require(seenOldIds.add(oldId)) { "Old id $oldId is claimed by more than one activity" }
            }
        }
        // An old id must never collide with a current id: the exact
        // match in resolve() would shadow the migration.
        val collisions = seenOldIds.intersect(seenIds)
        require(collisions.isEmpty()) {
            "Old ids collide with current activity ids: ${collisions.sorted().joinToString()}"
        }
    }

    companion object {
        const val SUPPORTED_VERSION = 1

        // Dotted ids, at least one dot: hunting.deer-stand, fishing.ice.
        private val DOTTED_ID = Regex("^[a-z0-9]+(\\.[a-z0-9-]+)+$")
        private val CATEGORY_ID = Regex("^[a-z0-9-]+$")

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ActivityTaxonomy =
            json.decodeFromString<ActivityTaxonomy>(text).also { it.validate() }
    }
}
