// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import java.net.URI
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class MapLayerMode(val label: String) {
    STREET("Street"),
    TOPO("Topo"),
    SATELLITE("Satellite"),
    OFFLINE("Offline")
}

object LiveMapStyle {
    const val STREET_TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
    const val TOPO_TILES = "https://tile.opentopomap.org/{z}/{x}/{y}.png"
    const val SATELLITE_TILES =
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"

    fun tileUrlTemplate(mode: MapLayerMode): String = when (mode) {
        MapLayerMode.STREET -> STREET_TILES
        MapLayerMode.TOPO -> TOPO_TILES
        MapLayerMode.SATELLITE -> SATELLITE_TILES
        MapLayerMode.OFFLINE -> ""
    }

    // HD-08 provider terms (docs/PROVIDER_TERMS_REVIEW.md): each string is
    // the provider's required credit, not a shorthand. Topo follows
    // OpenTopoMap's prescribed licence text (data: OSM contributors + SRTM,
    // rendering: OpenTopoMap CC-BY-SA). Satellite carries Esri's required
    // "Powered by Esri" plus the World Imagery service's current
    // copyrightText (Maxar is now Vantor; re-check before each release).
    fun attribution(mode: MapLayerMode): String = when (mode) {
        MapLayerMode.STREET -> "© OpenStreetMap contributors"
        MapLayerMode.TOPO ->
            "Map data: © OpenStreetMap contributors, SRTM | Map style: © OpenTopoMap (CC-BY-SA)"
        MapLayerMode.SATELLITE ->
            "Powered by Esri | Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community"
        MapLayerMode.OFFLINE -> ""
    }

    fun isLiveHttpsTemplate(url: String): Boolean =
        url.startsWith("https://") && !url.startsWith("http://") && url.contains("{z}")

    private val LIVE_TILE_HOSTS = setOf(
        "tile.openstreetmap.org",
        "tile.opentopomap.org",
        "server.arcgisonline.com"
    )

    fun isAllowedLiveTileUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        return host in LIVE_TILE_HOSTS
    }

    fun json(mode: MapLayerMode, night: Boolean): String {
        require(mode != MapLayerMode.OFFLINE) { "Live styles require a live layer mode" }
        val template = tileUrlTemplate(mode)
        return buildJsonObject {
            put("version", 8)
            put("name", "Hunting Dog ${mode.label}${if (night) " Night" else ""}")
            put("sources", buildJsonObject {
                put("live-tiles", buildJsonObject {
                    put("type", "raster")
                    put("tiles", buildJsonArray { add(template) })
                    put("tileSize", 256)
                    put("attribution", attribution(mode))
                })
            })
            put("layers", buildJsonArray {
                add(buildJsonObject {
                    put("id", "background")
                    put("type", "background")
                    put("paint", buildJsonObject {
                        put("background-color", if (night) "#1A0505" else "#DCE8DC")
                    })
                })
                add(buildJsonObject {
                    put("id", "live-raster")
                    put("type", "raster")
                    put("source", "live-tiles")
                    put("paint", buildJsonObject {
                        put("raster-opacity", if (night && mode == MapLayerMode.SATELLITE) 0.35 else 1.0)
                        if (night) {
                            put("raster-saturation", -1.0)
                            put("raster-brightness-max", 0.35)
                            put("raster-contrast", 0.2)
                        }
                    })
                })
            })
        }.toString()
    }
}
