// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMapStyleTest {
    @Test fun liveModesUseHttpsTileTemplates() {
        for (mode in listOf(MapLayerMode.STREET, MapLayerMode.TOPO, MapLayerMode.SATELLITE)) {
            val template = LiveMapStyle.tileUrlTemplate(mode)
            assertTrue("$mode template must be HTTPS: $template", LiveMapStyle.isLiveHttpsTemplate(template))
            assertFalse(template.startsWith("http://"))
        }
        assertEquals("", LiveMapStyle.tileUrlTemplate(MapLayerMode.OFFLINE))
    }

    @Test fun liveStylesSerializeRasterSourceAndLayer() {
        for (mode in listOf(MapLayerMode.STREET, MapLayerMode.TOPO, MapLayerMode.SATELLITE)) {
            val day = LiveMapStyle.json(mode, night = false)
            assertTrue(day.contains("\"live-tiles\""))
            assertTrue(day.contains("\"raster\""))
            assertTrue(day.contains(LiveMapStyle.tileUrlTemplate(mode)))
            assertFalse(day.contains("http://"))
            val night = LiveMapStyle.json(mode, night = true)
            assertTrue(night.contains("raster-saturation"))
        }
    }

    @Test fun offlineModeIsRejectedByLiveStyleBuilder() {
        assertThrows(IllegalArgumentException::class.java) {
            LiveMapStyle.json(MapLayerMode.OFFLINE, night = false)
        }
    }

    @Test fun onlyOfficialTileHostsAreAllowed() {
        assertTrue(LiveMapStyle.isAllowedLiveTileUrl("https://tile.openstreetmap.org/12/1024/1536.png"))
        assertTrue(LiveMapStyle.isAllowedLiveTileUrl("https://tile.opentopomap.org/12/1024/1536.png"))
        assertTrue(LiveMapStyle.isAllowedLiveTileUrl("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/12/1536/1024"))
        assertFalse(LiveMapStyle.isAllowedLiveTileUrl("https://example.com/12/1024/1536.png"))
        assertFalse(LiveMapStyle.isAllowedLiveTileUrl("https://tile.openstreetmap.org.evil.example/12/1024/1536.png"))
        assertFalse(LiveMapStyle.isAllowedLiveTileUrl("https://eviltile.openstreetmap.org/12/1024/1536.png"))
        assertFalse(LiveMapStyle.isAllowedLiveTileUrl("https://user:pass@tile.openstreetmap.org/12/1024/1536.png"))
        assertFalse(LiveMapStyle.isAllowedLiveTileUrl("http://tile.openstreetmap.org/12/1024/1536.png"))
    }

    @Test fun attributionIsPresentForLiveModes() {
        assertTrue(LiveMapStyle.attribution(MapLayerMode.STREET).contains("OpenStreetMap"))
        assertTrue(LiveMapStyle.attribution(MapLayerMode.TOPO).contains("OpenTopoMap"))
        assertTrue(LiveMapStyle.attribution(MapLayerMode.SATELLITE).contains("Esri"))
        assertEquals("", LiveMapStyle.attribution(MapLayerMode.OFFLINE))
    }

    // HD-08 (docs/PROVIDER_TERMS_REVIEW.md §3): the credit strings are the
    // providers' required licence text. Pin every required element so a
    // future edit cannot silently drop a data source or licence name.
    @Test fun attributionCarriesRequiredProviderElements() {
        val topo = LiveMapStyle.attribution(MapLayerMode.TOPO)
        assertTrue(topo.contains("OpenStreetMap contributors"))
        assertTrue(topo.contains("SRTM"))
        assertTrue(topo.contains("OpenTopoMap (CC-BY-SA)"))
        val satellite = LiveMapStyle.attribution(MapLayerMode.SATELLITE)
        assertTrue(satellite.contains("Powered by Esri"))
        assertTrue(satellite.contains("Vantor"))
        assertTrue(satellite.contains("Earthstar Geographics"))
        assertTrue(satellite.contains("GIS User Community"))
    }
}
