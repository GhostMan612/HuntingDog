// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * Rasterizes a glyph (one Unicode code point) into a square bitmap the
 * MapLibre style can hold as an image. This is the half of the
 * glyph-per-layer pattern that makes arbitrary mesh-supplied icons
 * renderable at all: the basemap's font has no emoji coverage, so asking
 * for a glyph as text renders nothing — drawing it to a bitmap first is
 * what puts it on the map. Fresh HuntingDog code (the technique, not the
 * Meshtastic implementation, which rasterizes through a Compose
 * TextMeasurer; this one uses plain android.graphics).
 *
 * Android-only (android.graphics) — not JVM-unit-testable; covered by the
 * device/CI gate, not by [MapGlyphRegistryTest]. The registry validates the
 * glyph before it reaches here, so this file never has to decide what a
 * glyph is.
 */
object GlyphRasterizer {

    const val MIN_SIZE_PX = 8
    const val MAX_SIZE_PX = 512

    /**
     * Raster size in pixels. 96 px matches the bundled pin drawables at the
     * canvas's iconSize, so a rasterized glyph renders at the same size as
     * a drawable-backed pin; tune on-device if the drawables measure
     * differently.
     */
    const val DEFAULT_SIZE_PX = 96

    /**
     * Draws [glyph] centered on a transparent [sizePx]×[sizePx] bitmap.
     * Invalid glyphs fall back to [MapGlyphRegistry.FALLBACK_GLYPH] via
     * the registry, never to a blank image.
     */
    fun rasterize(glyph: String, sizePx: Int = DEFAULT_SIZE_PX): Bitmap {
        require(sizePx in MIN_SIZE_PX..MAX_SIZE_PX) {
            "Glyph raster size must be in [$MIN_SIZE_PX, $MAX_SIZE_PX], got $sizePx"
        }
        val valid = MapGlyphRegistry.validateGlyph(glyph)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // Glyph fills ~80% of the tile; the remaining margin is the
            // visual padding MapLibre's icon-allow-overlap rendering needs
            // so adjacent pins do not collide edge-to-edge.
            textSize = sizePx * 0.8f
            textAlign = Paint.Align.CENTER
        }
        val metrics = paint.fontMetrics
        val centerY = sizePx / 2f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(valid, sizePx / 2f, centerY, paint)
        return bitmap
    }
}

/**
 * Small LRU cache over [GlyphRasterizer]: one bitmap per (glyph, size)
 * pair, so a re-render of the same pins does not re-rasterize every glyph.
 * Callers own the lifecycle — [clear] recycles the bitmaps. Not thread-safe
 * beyond the synchronized accessors below; the canvas calls it from the
 * main thread only.
 */
class GlyphBitmapCache(private val maxEntries: Int = 64) {

    private val cache = object : LinkedHashMap<String, Bitmap>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun getOrRasterize(glyph: String, sizePx: Int = GlyphRasterizer.DEFAULT_SIZE_PX): Bitmap {
        val key = "${MapGlyphRegistry.validateGlyph(glyph)}@$sizePx"
        return cache.getOrPut(key) { GlyphRasterizer.rasterize(glyph, sizePx) }
    }

    @Synchronized fun size(): Int = cache.size

    @Synchronized
    fun clear() {
        cache.values.forEach { if (!it.isRecycled) it.recycle() }
        cache.clear()
    }
}
