// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data.vault

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream

// Attribution: the preset-as-data design below adapts the schema of
// @comapeo/schema `schema/preset/v1.json` (MIT License, Copyright 2022
// Digital Democracy; comapeo-schema main, read 7 Dec 2026 in REA pass 2,
// pattern 4D): a preset is a data document carrying its icon, colour,
// geometry types, match tags, add/remove tags, field references and search
// terms — not code. This is a fresh Kotlin reimplementation for HuntingDog;
// no JavaScript/TypeScript from CoMapeo was pasted or ported line-by-line,
// and the GPL-3.0 mobile shell (`comapeo-mobile` hooks/screens) was not
// used at all. The schema-vs-data direction is also the QField Q3 shape
// (ideas-only, GPL-2.0-or-later): the field schema is authored once and
// versioned, the field data (pins) is edited within it.
//
// What this replaces, eventually: the hardcoded `PinType` enum in
// VaultModels.kt. A pin type becomes a versioned document carrying its own
// icon, geometry and form fields, so a project coordinator can define the
// taxonomy once and every device renders the same form. This PR does NOT
// touch `VaultPin` or `PinType`: the bundled presets mirror the nine
// existing types one-to-one (see `PresetRegistry.presetIdForPinType`), and
// `MapScreen` / `PinIconCatalog` adopt them incrementally. Follow-ups, not
// this PR: a per-pin preset override column (Room migration), field
// answers stored per pin, and presets synced over the mesh like any other
// record (CoMapeo syncs presets as docs; HuntingDog has no preset sync
// transport yet).

/** Geometry types a preset applies to (CoMapeo preset schema `geometry`). */
@Serializable
enum class PresetGeometry {
    @SerialName("point") POINT,
    @SerialName("vertex") VERTEX,
    @SerialName("line") LINE,
    @SerialName("area") AREA,
    @SerialName("relation") RELATION
}

/** Reference to another preset document (a field definition, an icon). */
@Serializable
data class PresetDocRef(
    /** Hex-encoded id of the referenced document. */
    val docId: String,
    /**
     * Core discovery id (hex-encoded 32-byte buffer) and core index number,
     * separated by `/`. Empty means "the latest version bundled in this
     * file" — the sync layer fills it in once presets sync as docs.
     */
    val versionId: String = ""
)

/** Kinds of form field a preset can show (CoMapeo `PresetTypes.ts`). */
@Serializable
enum class PresetFieldType {
    @SerialName("text") TEXT,
    @SerialName("selectOne") SELECT_ONE,
    @SerialName("selectMultiple") SELECT_MULTIPLE
}

/** One option of a select field: `{label, value}` (CoMapeo `PresetTypes.ts`). */
@Serializable
data class PresetFieldOption(
    val label: String,
    /** string | boolean | number | null, matching the CoMapeo schema. */
    val value: JsonElement
)

/**
 * A form field definition. In CoMapeo, fields are separate synced docs and
 * a preset references them by [PresetDocRef]; here the bundled set carries
 * its field definitions in [PresetSet.fields], keyed by id, and a preset's
 * [PinPreset.fieldRefs] point at those ids. A field doc id IS its key in
 * that map, so a ref resolves by `fields[ref.docId]`.
 */
@Serializable
data class PresetField(
    val id: String,
    val label: String,
    val type: PresetFieldType,
    /** Text fields only: `singleline` | `multiline` (CoMapeo `appearance`). */
    val appearance: String = "singleline",
    /** Select fields only; empty for text fields. */
    val options: List<PresetFieldOption> = emptyList(),
    val required: Boolean = false
)

/**
 * A pin preset: the taxonomy entry for one kind of map entity, as data.
 * Mirrors the CoMapeo preset schema v1 (`schema/preset/v1.json`):
 * `name`, `geometry`, `tags`, `addTags`, `removeTags`, `fieldRefs`,
 * `iconRef`, `terms`, `color`, `schemaName` — plus a stable HuntingDog
 * [id] and a doc [version] for the future sync transport.
 *
 * Tag values are JSON scalars (boolean / number / string / null) or arrays
 * of scalars, exactly as the CoMapeo schema allows.
 */
@Serializable
data class PinPreset(
    /** Stable id, e.g. `huntingdog.trail-cam`. Unique within a [PresetSet]. */
    val id: String,
    /** Name for the feature in the default language. */
    val name: String,
    /** Preset-schema version this document follows. Currently always 1. */
    val schemaVersion: Int = 1,
    /** Document version, incremented when the preset is edited (sync). */
    val version: Long = 1,
    /** Geometry types this preset applies to; must be non-empty. */
    val geometry: Set<PresetGeometry> = setOf(PresetGeometry.POINT),
    /** Tags used to match the preset to an observation. */
    val tags: Map<String, JsonElement> = emptyMap(),
    /** Tags added when changing to this preset (defaults to [tags] in CoMapeo). */
    val addTags: Map<String, JsonElement> = emptyMap(),
    /** Tags removed when changing away from this preset. */
    val removeTags: Map<String, JsonElement> = emptyMap(),
    /** Field definitions shown when creating/editing this entity. */
    val fieldRefs: List<PresetDocRef> = emptyList(),
    /**
     * Map icon for this preset, as a [PinIconCatalog] symbol id
     * (e.g. `pin-trail_cam`). The bundled presets reuse the existing
     * per-type drawables so the map needs no new art.
     */
    val icon: String,
    /** CoMapeo-style reference to an icon document; unused until icon docs exist. */
    val iconRef: PresetDocRef? = null,
    /** Synonyms / related terms, used for search. */
    val terms: List<String> = emptyList(),
    /** 24-bit colour as `#rrggbb`. */
    val color: String
)

/**
 * A preset data file: the field definitions plus the presets that reference
 * them. This is the unit a coordinator authors and distributes; the app
 * bundles one in `assets/presets/default_pin_presets.json`.
 */
@Serializable
data class PresetSet(
    val schemaVersion: Int = 1,
    val fields: Map<String, PresetField> = emptyMap(),
    val presets: List<PinPreset> = emptyList()
)

object PresetRegistry {
    private val json = Json { ignoreUnknownKeys = true }

    const val CURRENT_SCHEMA_VERSION = 1

    /** Parse a preset data file from its JSON text. Unknown keys are ignored. */
    fun load(jsonText: String): PresetSet = json.decodeFromString(jsonText)

    /** Parse a preset data file from a stream (e.g. `assets.open(...)`). */
    fun loadFromStream(stream: InputStream): PresetSet =
        stream.bufferedReader(Charsets.UTF_8).use { load(it.readText()) }

    /**
     * Match score of [preset] against an observation's [tags] and [geometry]:
     * -1 when the preset does not apply (geometry not listed, or any preset
     * tag absent / unequal in the observation), otherwise the number of
     * preset tags matched. An empty-tags preset matches any observation of
     * the right geometry with score 0 — the fallback-preset shape.
     */
    fun scorePreset(
        preset: PinPreset,
        tags: Map<String, JsonElement>,
        geometry: PresetGeometry
    ): Int {
        if (geometry !in preset.geometry) return -1
        for ((key, value) in preset.tags) {
            if (tags[key] != value) return -1
        }
        return preset.tags.size
    }

    /**
     * Best-matching preset for an observation: most matching tags wins
     * (CoMapeo: "If multiple presets match, the one that matches the most
     * tags is used"). Ties break by list order — first preset wins — so the
     * result is deterministic for a given set. Null when nothing matches.
     */
    fun matchPreset(
        tags: Map<String, JsonElement>,
        geometry: PresetGeometry,
        presets: List<PinPreset>
    ): PinPreset? {
        var best: PinPreset? = null
        var bestScore = -1
        for (preset in presets) {
            val score = scorePreset(preset, tags, geometry)
            if (score > bestScore) {
                best = preset
                bestScore = score
            }
        }
        return best
    }

    fun matchPreset(
        tags: Map<String, JsonElement>,
        geometry: PresetGeometry,
        set: PresetSet
    ): PinPreset? = matchPreset(tags, geometry, set.presets)

    /**
     * Tags to apply when changing to [preset]: [PinPreset.removeTags] keys
     * are removed first, then [PinPreset.addTags] are set (add wins on a
     * key present in both). With no explicit [PinPreset.addTags], CoMapeo
     * defaults add to the match tags; the bundled presets always spell
     * `addTags` out, so no defaulting is done here.
     */
    fun applyPreset(
        preset: PinPreset,
        tags: Map<String, JsonElement>
    ): Map<String, JsonElement> {
        val result = tags.toMutableMap()
        for (key in preset.removeTags.keys) result.remove(key)
        result.putAll(preset.addTags)
        return result
    }

    /** Field definitions for [preset], in ref order; unresolvable refs are skipped. */
    fun resolveFields(preset: PinPreset, fields: Map<String, PresetField>): List<PresetField> =
        preset.fieldRefs.mapNotNull { fields[it.docId] }

    fun resolveFields(preset: PinPreset, set: PresetSet): List<PresetField> =
        resolveFields(preset, set.fields)

    /** Ids of field refs in [preset] that have no definition in [fields]. */
    fun missingFieldRefs(preset: PinPreset, fields: Map<String, PresetField>): List<String> =
        preset.fieldRefs.map { it.docId }.filter { it !in fields }.distinct()

    /**
     * Bundled preset id for a hardcoded [PinType]: the bridge from the enum
     * taxonomy to the data taxonomy. Every [PinType] maps to exactly one
     * bundled preset; a preset id that resolves to nothing in the loaded
     * set is a data bug, not a fallback — callers must not silently invent
     * a replacement preset.
     */
    fun presetIdForPinType(type: PinType): String = when (type) {
        PinType.TRAIL_CAM -> "huntingdog.trail-cam"
        PinType.STAND_BLIND -> "huntingdog.stand-blind"
        PinType.TRAP -> "huntingdog.trap"
        PinType.SECRET_FISHING_SPOT -> "huntingdog.secret-fishing-spot"
        PinType.BLOOD_TRAIL -> "huntingdog.blood-trail"
        PinType.TRAIL_MARKER -> "huntingdog.trail-marker"
        PinType.CAMP -> "huntingdog.camp"
        PinType.WATER_SOURCE -> "huntingdog.water-source"
        PinType.HAZARD -> "huntingdog.hazard"
    }

    /** The bundled preset for a hardcoded [PinType], or null if the set lacks it. */
    fun bundledPresetFor(type: PinType, set: PresetSet): PinPreset? =
        set.presets.firstOrNull { it.id == presetIdForPinType(type) }
}

object PresetPolicy {
    const val MAX_NAME_CHARS = 256
    const val MAX_TERMS = 32
    const val MAX_TERM_CHARS = 64
    const val MAX_TAGS = 64
    const val MAX_FIELDS_PER_PRESET = 32

    private val COLOR_PATTERN = Regex("^#[0-9a-fA-F]{6}$")

    /** A tag value must be a scalar or an array of scalars (CoMapeo schema). */
    fun isTagValue(value: JsonElement): Boolean = when (value) {
        is JsonPrimitive -> true
        is JsonArray -> value.all { it is JsonPrimitive }
        is JsonObject -> false
    }

    fun forStorage(preset: PinPreset, fields: Map<String, PresetField>? = null): PinPreset {
        require(preset.id.isNotBlank() && preset.name.isNotBlank()) {
            "Preset ID and name are required"
        }
        require(preset.name.length <= MAX_NAME_CHARS) {
            "Preset name exceeds $MAX_NAME_CHARS characters"
        }
        require(preset.schemaVersion == PresetRegistry.CURRENT_SCHEMA_VERSION) {
            "Unsupported preset schema version ${preset.schemaVersion}"
        }
        require(preset.version >= 1) { "Preset version must be >= 1" }
        require(preset.geometry.isNotEmpty()) { "Preset geometry must not be empty" }
        require(preset.icon.isNotBlank()) { "Preset icon is required" }
        require(COLOR_PATTERN.matches(preset.color)) {
            "Preset color must be #rrggbb, got ${preset.color}"
        }
        require(preset.tags.size <= MAX_TAGS && preset.addTags.size <= MAX_TAGS &&
            preset.removeTags.size <= MAX_TAGS) {
            "Preset exceeds $MAX_TAGS tags"
        }
        for ((key, value) in preset.tags + preset.addTags + preset.removeTags) {
            require(key.isNotBlank()) { "Preset tag keys must be non-blank" }
            require(isTagValue(value)) { "Preset tag '$key' must be a scalar or an array of scalars" }
        }
        require(preset.fieldRefs.size <= MAX_FIELDS_PER_PRESET) {
            "Preset exceeds $MAX_FIELDS_PER_PRESET fields"
        }
        require(preset.fieldRefs.all { it.docId.isNotBlank() }) {
            "Preset field refs must have non-blank doc ids"
        }
        require(preset.terms.size <= MAX_TERMS) { "Preset exceeds $MAX_TERMS terms" }
        require(preset.terms.all { it.isNotBlank() && it.length <= MAX_TERM_CHARS }) {
            "Preset terms must be non-blank and at most $MAX_TERM_CHARS characters"
        }
        if (fields != null) {
            val missing = PresetRegistry.missingFieldRefs(preset, fields)
            require(missing.isEmpty()) { "Preset references unknown fields: $missing" }
        }
        return preset
    }

    /** Validate a whole set: preset ids unique, every preset valid, refs resolve. */
    fun forStorage(set: PresetSet): PresetSet {
        require(set.schemaVersion == PresetRegistry.CURRENT_SCHEMA_VERSION) {
            "Unsupported preset set schema version ${set.schemaVersion}"
        }
        val ids = set.presets.map { it.id }
        require(ids.size == ids.toSet().size) { "Duplicate preset ids: ${ids.groupingBy { it }.eachCount().filter { it.value > 1 }.keys}" }
        set.presets.forEach { forStorage(it, set.fields) }
        return set
    }
}
