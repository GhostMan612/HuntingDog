// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.atlas.CatalogIncrement
import com.huntingdog.data.atlas.CatalogLayer
import com.huntingdog.data.atlas.CatalogWriter
import com.huntingdog.data.atlas.LayerCatalogRepository
import com.huntingdog.data.atlas.LayerCatalogSync
import com.huntingdog.data.atlas.LayerKind
import com.huntingdog.data.atlas.LayerType
import com.huntingdog.data.atlas.SourceKind
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class LayerCatalogTest {
    private lateinit var query: JdbcReferenceQuery
    private lateinit var catalog: LayerCatalogRepository

    @Before fun open() { query = JdbcReferenceQuery.layerCatalog(); catalog = LayerCatalogRepository(query) }
    @After fun close() = catalog.close()

    @Test fun stylesheetIsHuntingdogVersionOne() {
        val sheet = catalog.stylesheet()
        assertEquals("huntingdog", sheet.name)
        assertEquals(1, sheet.version)
    }

    @Test fun threeBasemapsLoad() {
        assertEquals(listOf("aerial", "hybrid", "topo"), catalog.basemaps().map { it.id })
    }

    @Test fun hybridHasTwoLayersInOrder() {
        val hybrid = catalog.basemaps().single { it.id == "hybrid" }
        assertEquals(listOf("basemap-aerial", "hybrid-roads"), hybrid.layerIds)
        assertEquals(listOf("basemap-aerial", "hybrid-roads"), catalog.layersForBasemap("hybrid").map { it.id })
    }

    @Test fun topoBasemapIsSingleLayer() {
        assertEquals(listOf("basemap-topo"), catalog.layersForBasemap("topo").map { it.id })
    }

    @Test fun tenSourcesLoad() { assertEquals(10, catalog.sources().size) }

    @Test fun elevationIsSeparateDemSources() {
        val dem = catalog.sources().filter { it.kind == SourceKind.RASTER_DEM }
        assertEquals(listOf("elevation-dem", "elevation-hill"), dem.map { it.id })
        assertTrue(dem.all { it.urlTemplate == null })
    }

    @Test fun geojsonSourceHasNoTiles() {
        val geojson = catalog.sources().single { it.kind == SourceKind.GEOJSON }
        assertEquals("query-markers", geojson.id)
        assertNull(geojson.tileSize)
    }

    @Test fun twelveLayersLoad() { assertEquals(12, catalog.layers().size) }

    @Test fun drawOrderIsUniqueAndSorted() {
        val orders = catalog.layers().map { it.drawOrder }
        assertEquals(orders.sorted(), orders)
        assertEquals(orders.size, orders.toSet().size)
    }

    @Test fun basemapVsDataSplit() {
        assertEquals(3, catalog.basemapLayers().size)
        assertEquals(9, catalog.dataLayers().size)
        assertTrue(catalog.basemapLayers().all { it.kind == LayerKind.BASEMAP })
        assertTrue(catalog.dataLayers().all { it.kind == LayerKind.DATA })
    }

    @Test fun identifiersAreLowercase() {
        catalog.layers().forEach { assertEquals(it.id.lowercase(), it.id) }
        catalog.sources().forEach { assertEquals(it.id.lowercase(), it.id) }
        catalog.basemaps().forEach { assertEquals(it.id.lowercase(), it.id) }
    }

    @Test fun everyLayerReferencesKnownSource() {
        val sources = catalog.sources().map { it.id }.toSet()
        catalog.layers().forEach { assertTrue(it.sourceId in sources) }
    }

    @Test fun everyLayerHasValidLayoutAndPaintJson() {
        catalog.layers().forEach {
            assertTrue(it.layout().isNotEmpty())
            assertTrue(it.paint().isNotEmpty())
        }
    }

    @Test fun zoomBandHidesContoursAtZoom8() {
        val visible = catalog.visibleLayers(8).map { it.id }
        assertFalse(visible.contains("contours"))
        assertFalse(visible.contains("private-parcels"))
        assertFalse(visible.contains("slope-angle"))
        assertTrue(visible.contains("hillshade"))
        assertTrue(visible.contains("hunt-units"))
    }

    @Test fun zoomBandShowsContoursAtZoom14() {
        val visible = catalog.visibleLayers(14).map { it.id }
        assertTrue(visible.contains("contours"))
        assertTrue(visible.contains("private-parcels"))
        assertTrue(visible.contains("slope-angle"))
        assertTrue(visible.contains("hillshade"))
    }

    @Test fun zoomBandRuleIsInclusiveAtBothEnds() {
        val layer = catalog.layers().single { it.id == "contours" }
        assertFalse(layer.isVisibleAtZoom(11))
        assertTrue(layer.isVisibleAtZoom(12))
        assertTrue(layer.isVisibleAtZoom(19))
        assertFalse(layer.isVisibleAtZoom(20))
    }

    @Test fun visibleLayersAreInDrawOrder() {
        val orders = catalog.visibleLayers(14).map { it.drawOrder }
        assertEquals(orders.sorted(), orders)
    }

    @Test fun tagsLoadSorted() {
        val units = catalog.layers().single { it.id == "hunt-units" }
        assertEquals(listOf("hunting", "units"), units.tags)
        val slope = catalog.layers().single { it.id == "slope-angle" }
        assertEquals(listOf("safety", "terrain"), slope.tags)
    }

    @Test fun tierIsDataOnly() {
        // Tier is metadata on the row, never an access gate: the only
        // values the seed carries are free/pro, and nothing in this repo
        // reads tier to allow or deny a layer.
        assertTrue(catalog.layers().all { it.tier in setOf("free", "pro") })
        assertEquals("pro", catalog.layers().single { it.id == "private-parcels" }.tier)
    }

    @Test fun hillshadeReadsDemSource() {
        val hillshade = catalog.layers().single { it.id == "hillshade" }
        assertEquals(LayerType.HILLSHADE, hillshade.type)
        assertEquals("elevation-dem", hillshade.sourceId)
    }

    @Test fun invalidZoomThrows() {
        try {
            catalog.visibleLayers(23)
            fail("zoom 23 must throw")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    // --- Sync: increments apply transactionally and strictly in order. ---

    @Test fun incrementUpsertsDeletesAndBumpsVersion() {
        val connection = inMemoryCatalog()
        val writer = JdbcCatalogWriter(connection)
        val updated = CatalogLayer(
            id = "public-land", sourceId = "land", kind = LayerKind.DATA, type = LayerType.FILL,
            name = "Public land", drawOrder = 10, minZoom = 6, maxZoom = 15,
            layoutJson = "{}", paintJson = """{"fill-opacity":0.4}""",
            defaultVisible = true, tier = "free", tags = listOf("land", "public")
        )
        val applied = LayerCatalogSync.applyIncrement(
            writer, 1,
            CatalogIncrement(version = 2, upserts = listOf(updated), deletes = listOf("trails"),
                appliedAtUtc = "2026-12-08T16:00:00Z")
        )
        assertEquals(2, applied)
        // Journal first: the repository below owns (and closes) the shared
        // connection when its `use` block ends.
        connection.createStatement().use {
            val journal = it.executeQuery("SELECT version, change_count FROM catalog_increment")
            assertTrue(journal.next())
            assertEquals(2, journal.getInt(1))
            assertEquals(2, journal.getInt(2))
        }
        LayerCatalogRepository(JdbcReferenceQuery(connection)).use { repo ->
            assertEquals(2, repo.stylesheet().version)
            assertEquals(0.4, repo.layers().single { it.id == "public-land" }.paint()["fill-opacity"].toString().toDouble(), 0.0)
            assertTrue(repo.layers().none { it.id == "trails" })
            assertTrue(repo.layersForBasemap("topo").none { it.id == "trails" })
        }
    }

    @Test fun incrementReplayIsRejected() {
        val connection = inMemoryCatalog()
        val writer = JdbcCatalogWriter(connection)
        val increment = CatalogIncrement(version = 2, deletes = listOf("trails"), appliedAtUtc = "2026-12-08T16:00:00Z")
        LayerCatalogSync.applyIncrement(writer, 1, increment)
        try {
            LayerCatalogSync.applyIncrement(writer, 2, increment)
            fail("replaying version 2 must throw")
        } catch (_: IllegalArgumentException) {
            // Expected: a replay is not the next version.
        }
        connection.close()
    }

    @Test fun incrementGapIsRejected() {
        val connection = inMemoryCatalog()
        val writer = JdbcCatalogWriter(connection)
        try {
            LayerCatalogSync.applyIncrement(
                writer, 1,
                CatalogIncrement(version = 3, deletes = listOf("trails"), appliedAtUtc = "2026-12-08T16:00:00Z")
            )
            fail("a version gap must throw")
        } catch (_: IllegalArgumentException) {
            // Expected: increments are strictly sequential.
        }
        connection.close()
    }

    private fun inMemoryCatalog(): Connection {
        val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
        val buffer = StringBuilder()
        File(repoRoot, "schemas/layer_catalog.sql").readLines().forEach { line ->
            val text = line.substringBefore("--").trim()
            if (text.isNotEmpty()) {
                buffer.append(text).append('\n')
                if (text.endsWith(";")) {
                    connection.createStatement().use { it.executeUpdate(buffer.toString()) }
                    buffer.clear()
                }
            }
        }
        check(buffer.isBlank())
        connection.createStatement().use {
            it.executeUpdate("INSERT INTO catalog_meta VALUES ('huntingdog', 1, '2026-12-08T15:30:00Z')")
            it.executeUpdate("INSERT INTO catalog_source VALUES ('land', 'vector', NULL, NULL, 6, 15, '')")
            it.executeUpdate(
                "INSERT INTO catalog_layer VALUES ('public-land', 'land', 'data', 'fill', 'Public land', " +
                    "10, 6, 15, '{}', '{}', 1, 'free')"
            )
            it.executeUpdate(
                "INSERT INTO catalog_layer VALUES ('trails', 'land', 'data', 'line', 'Trails', " +
                    "20, 10, 15, '{}', '{}', 1, 'free')"
            )
            it.executeUpdate("INSERT INTO catalog_tag VALUES ('public-land', 'land')")
            it.executeUpdate("INSERT INTO catalog_basemap VALUES ('topo', 'Topo', '')")
            it.executeUpdate("INSERT INTO basemap_layer VALUES ('topo', 'public-land', 0)")
            it.executeUpdate("INSERT INTO basemap_layer VALUES ('topo', 'trails', 1)")
        }
        return connection
    }

    private class JdbcCatalogWriter(private val connection: Connection) : CatalogWriter {
        override fun exec(sql: String, args: List<String>) {
            connection.prepareStatement(sql).use { statement ->
                args.forEachIndexed { index, value -> statement.setString(index + 1, value) }
                statement.executeUpdate()
            }
        }

        override fun transaction(block: () -> Unit) {
            val autoCommit = connection.autoCommit
            connection.autoCommit = false
            try {
                block()
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            } finally {
                connection.autoCommit = autoCommit
            }
        }
    }
}
