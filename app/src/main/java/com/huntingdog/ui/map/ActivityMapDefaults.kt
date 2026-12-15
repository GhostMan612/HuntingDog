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

/**
 * HD-06: the explicit map layer choice must survive MapScreen leaving
 * composition (tab switches), rotation, process death AND activity changes:
 * once the user picks a layer, that choice is maintained until they pick a
 * live layer again. The per-activity key keeps a configured default, and the
 * last explicit choice is the fallback for an activity that has none yet, so
 * switching activity cannot silently re-enable live tiles.
 *
 * Only the non-private layer mode and the offline pack id are stored here -
 * never coordinates or vault content. The read/write lambdas keep the logic
 * JVM-testable; [forContext] backs it with SharedPreferences.
 */
class MapLayerPreferences(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit
) {
    fun layerMode(activityId: String?): MapLayerMode? =
        parseLayerMode(read(layerModeKey(activityId))) ?: parseLayerMode(read(KEY_LAST_MODE))

    fun saveLayerMode(activityId: String?, mode: MapLayerMode) {
        write(layerModeKey(activityId), mode.name)
        write(KEY_LAST_MODE, mode.name)
    }

    fun packId(): String? = read(KEY_PACK_ID)?.takeIf { it.isNotBlank() }

    fun savePackId(id: String?) = write(KEY_PACK_ID, id)

    companion object {
        private const val PREFS_FILE = "map_layer_preferences"
        private const val KEY_PACK_ID = "offline_pack_id"
        private const val KEY_LAST_MODE = "layer_mode:last"
        private const val LAYER_MODE_PREFIX = "layer_mode"

        internal fun layerModeKey(activityId: String?): String = "$LAYER_MODE_PREFIX:${activityId ?: "default"}"

        internal fun parseLayerMode(raw: String?): MapLayerMode? =
            raw?.let { name -> MapLayerMode.entries.firstOrNull { it.name == name } }

        fun forContext(context: Context): MapLayerPreferences {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
            return MapLayerPreferences(
                read = { key -> prefs.getString(key, null) },
                write = { key, value ->
                    val editor = prefs.edit()
                    if (value == null) editor.remove(key) else editor.putString(key, value)
                    editor.apply()
                }
            )
        }
    }
}
