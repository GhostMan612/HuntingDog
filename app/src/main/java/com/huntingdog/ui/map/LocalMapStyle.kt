// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.content.Context
import com.huntingdog.core.map.OfflineMapPackManager
import com.huntingdog.core.map.OfflineMapPack
import kotlinx.serialization.json.*

object LocalMapStyle {
    fun json(context: Context, night: Boolean, pack: OfflineMapPack?, manager: OfflineMapPackManager): String {
        val asset = if (night) "huntingdog_night_style.json" else "huntingdog_offline_style.json"
        val base = context.assets.open("map/$asset").bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        if (pack == null) return base.toString()
        val file = manager.file(pack)
        val url = if (pack.extension == "pmtiles") "pmtiles://file://${file.absolutePath}" else "mbtiles://${file.absolutePath}"
        val color = if (night) "#FF3B30" else "#8AA88D"
        return JsonObject(base + mapOf(
            "sources" to buildJsonObject {
                put("local-pack", buildJsonObject {
                    put("type", if (pack.details.vector) "vector" else "raster")
                    put("url", url)
                    if (!pack.details.vector) put("tileSize", 256)
                })
            },
            "layers" to buildJsonArray {
                base.getValue("layers").jsonArray.forEach(::add)
                if (!pack.details.vector) add(buildJsonObject {
                    put("id", "local-raster"); put("type", "raster"); put("source", "local-pack")
                    put("paint", buildJsonObject {
                        put("raster-opacity", if (night) 0.15 else 1.0)
                        put("raster-saturation", if (night) -1.0 else 0.0)
                        if (night) put("raster-brightness-max", 0.15)
                    })
                }) else pack.details.layers.forEachIndexed { index, layer ->
                    for ((type, geometry) in listOf("fill" to "Polygon", "line" to "LineString", "circle" to "Point")) {
                        add(buildJsonObject {
                            put("id", "local-$index-$type"); put("type", type); put("source", "local-pack")
                            put("source-layer", layer)
                            put("filter", buildJsonArray { add("=="); add("\$type"); add(geometry) })
                            put("paint", buildJsonObject {
                                put("$type-color", color)
                                if (type == "fill") put("fill-opacity", 0.25)
                                if (type == "line") put("line-width", 1.5)
                                if (type == "circle") put("circle-radius", 3.0)
                            })
                        })
                    }
                }
            }
        )).toString()
    }
}
