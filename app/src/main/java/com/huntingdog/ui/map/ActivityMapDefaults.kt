// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.content.Context
import com.huntingdog.core.map.ActivityDefinition
import com.huntingdog.core.map.ActivityTaxonomy

/**
 * Activity → default map stack (REA pass 2, Gaia pattern 7G, ideas-only).
 * The activity pick is the single onboarding decision: it selects the
 * [MapLayerMode] the map opens with. The user can still switch layers on
 * the map afterwards; changing the activity re-applies its default.
 *
 * Fail-closed throughout: a missing or malformed `activities.json`, an
 * unknown activity id, or an unknown mode name all resolve to
 * [MapLayerMode.STREET] — today's default — never a crash.
 */
object ActivityMapDefaults {
    private const val ASSET_PATH = "map/activities.json"

    fun loadTaxonomy(context: Context): ActivityTaxonomy? = runCatching {
        context.assets.open(ASSET_PATH).bufferedReader().use { ActivityTaxonomy.parse(it.readText()) }
    }.getOrNull()

    fun defaultLayerMode(context: Context, activityId: String?): MapLayerMode {
        val taxonomy = loadTaxonomy(context) ?: return MapLayerMode.STREET
        return defaultLayerMode(taxonomy, activityId)
    }

    fun defaultLayerMode(taxonomy: ActivityTaxonomy, activityId: String?): MapLayerMode {
        val modeName = activityId?.let { taxonomy.resolve(it)?.defaultLayerMode } ?: return MapLayerMode.STREET
        return runCatching { MapLayerMode.valueOf(modeName) }.getOrDefault(MapLayerMode.STREET)
    }

    fun onboardingActivities(context: Context): List<ActivityDefinition> =
        loadTaxonomy(context)?.onboardingActivities().orEmpty()
}
