// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.data

import com.huntingdog.data.atlas.AtlasRepository
import java.sql.SQLException
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AtlasRepositoryTest {
    private lateinit var query: JdbcReferenceQuery
    private lateinit var atlas: AtlasRepository

    @Before fun open() { query = JdbcReferenceQuery.seed(); atlas = AtlasRepository(query) }
    @After fun close() = atlas.close()

    @Test fun sevenRegulationsLoad() { assertEquals(7, atlas.regulations().size) }
    @Test fun huntingCountIsFour() { assertEquals(4, atlas.regulations().count { it.id.contains("deer") || it.id.contains("pheasant") }) }
    @Test fun fishingCountIsThree() { assertEquals(3, atlas.regulations().count { it.id.contains("walleye") || it.id.contains("pike") }) }
    @Test fun identifiersAreLowercase() { atlas.regulations().forEach { assertEquals(it.id.lowercase(), it.id) } }
    @Test fun officialSourcesArePreserved() { atlas.regulations().forEach { assertTrue(it.sourceUrl.startsWith("https://www.dnr.state.mn.us/")) } }
    @Test fun everyRegulationHasAScope() { atlas.regulations().forEach { assertTrue(it.scope.isNotBlank()) } }
    @Test fun effectiveDatesAreOrdered() {
        atlas.regulations().forEach { assertFalse(LocalDate.parse(it.effectiveFrom).isAfter(LocalDate.parse(it.effectiveTo))) }
    }
    @Test fun noSeedRuleClaimsVerification() { atlas.regulations().forEach { assertEquals("UNVERIFIED", it.verificationStatus) } }
    @Test fun noDateRangeGrantsHarvestClearance() { atlas.regulations().forEach { assertEquals("Verify with MN DNR", it.statusLabel) } }
    @Test fun variableMilleLacsRuleStaysFailClosed() {
        val rule = atlas.regulations().single { it.id.contains("mille-lacs") }
        assertTrue(rule.notes.contains("change"))
        assertEquals("Verify with MN DNR", rule.statusLabel)
    }
    @Test fun publicLandsLoadFromPack() { assertEquals(2, atlas.publicLands().size) }
    @Test fun publicLandsIncludeAgencyAndAccessNotes() { atlas.publicLands().forEach { assertTrue(it.agency.isNotBlank() && it.notes.isNotBlank()) } }
    @Test fun allFourteenSurvivalGuidesLoad() { assertEquals(14, atlas.survivalGuides().size) }

    @Test fun expandedCategoriesArePresent() {
        val categories = atlas.survivalGuides().map { it.category }.toSet()
        assertTrue(categories.containsAll(listOf("SHELTER_COLD", "FIRECRAFT", "WATER_ICE", "FIRST_AID", "NAVIGATION", "CAMPCRAFT")))
    }
    @Test fun tourniquetFindsHemorrhageGuide() { assertEquals("surv-bleeding", atlas.survivalGuides("tourniquet").single().id) }
    @Test fun hypothermiaFindsColdWaterGuide() { assertTrue(atlas.survivalGuides("hypothermia").map { it.id }.contains("surv-hypothermia")) }
    @Test fun purificationFindsWaterGuide() { assertEquals("surv-water-purify", atlas.survivalGuides("purification").single().id) }
    @Test fun prefixSearchWorks() { assertEquals("surv-bleeding", atlas.survivalGuides("tourni").single().id) }
    @Test fun multipleTermsAreConjoined() { assertEquals("surv-bleeding", atlas.survivalGuides("tourniquet pressure").single().id) }
    @Test fun unknownSearchIsEmpty() { assertTrue(atlas.survivalGuides("nosuchguide").isEmpty()) }
    @Test fun punctuationDoesNotThrowFtsSyntaxError() { assertTrue(atlas.survivalGuides("\"()***").isEmpty()) }
    @Test fun quotedInputIsTreatedAsWords() { assertEquals(1, atlas.survivalGuides("\"tourniquet\"").size) }
    @Test fun ftsOperatorsDoNotBypassSearch() { assertTrue(atlas.survivalGuides("nosuchguide OR tourniquet").isEmpty()) }
    @Test fun sqlInjectionDoesNotReadAllRows() {
        // FTS tokenization reduces the payload to harmless quoted prefixes, so some
        // rows may legitimately match. The security property is no full-table bypass.
        val all = atlas.survivalGuides()
        val injected = atlas.survivalGuides("' OR 1=1; --")
        assertTrue(injected.size < all.size)
        assertEquals(all.size, atlas.survivalGuides().size)
    }
    @Test fun searchInputIsBounded() {
        val adversarial = (1..8).joinToString(" ") { "a".repeat(64) }
        val expression = AtlasRepository.ftsExpression(adversarial)
        assertNotNull(expression)
        assertTrue(expression!!.length <= 512)
        assertTrue(AtlasRepository.ftsExpression("x ".repeat(1000))!!.length < 512)
    }
    @Test fun warningsAreAvailableOffline() { atlas.survivalGuides().forEach { assertTrue(it.warnings.isNotBlank()) } }
    @Test fun fixedPackMetadataIsNotAReviewDate() {
        val row = query.rows("SELECT built_at_utc, version FROM meta_pack").single()
        assertEquals("2026-12-03T00:00:00Z", row["built_at_utc"])
        assertEquals("0.3.0-seed", row["version"])
    }
    @Test fun readOnlyAtlasRejectsWrites() {
        assertThrows(SQLException::class.java) {
            query.connection.createStatement().use { it.executeUpdate("DELETE FROM dnr_hunting_seasons") }
        }
        assertEquals(7, atlas.regulations().size)
    }
    @Test fun atlasHasNoUserDataTables() {
        val names = query.rows("SELECT name FROM sqlite_master WHERE type='table'").map { it["name"] }
        assertFalse(names.contains("tactical_pins"))
        assertFalse(names.contains("field_journal_entries"))
    }
}
