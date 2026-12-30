package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.airlineSuggestions
import pl.u8cat.arctern.ui.screens.rankedSuggestions
import pl.u8cat.arctern.util.Format
import java.io.File

/** The airlines the flight form offers for a flight's date, and the order typing a name lists them in. */
class AirlineSuggestionsTest {

    private fun day(iso: String) = Format.parseIso(iso)!!

    // Made-up airlines. XQ renamed in 2020. ZZM an ICAO code alone, of an airline that ended in 2025 and, before it, of
    // one with an IATA code. K5 flying all along, with a brand of its own under its codes for a while. N4 started in
    // 2015 under a code no one had before. H3 passed from one airline to another, unused between 2012 and 2021.
    private val fixture by lazy {
        val (airlines, history) = ReferenceData.parseAirlines(
            """[
                {"name": "New Name Air", "iata": "XQ", "icao": "XQA", "validFrom": "2020-03-01"},
                {"name": "Old Name Air", "iata": "XQ", "icao": "XQA", "validTo": "2020-03-01"},
                {"name": "Steppe Regional", "iata": "", "icao": "ZZM", "validFrom": "2013-08-23", "validTo": "2025-10-15"},
                {"name": "Island Hopper", "iata": "Q7", "icao": "ZZM", "validFrom": "1998-01-01", "validTo": "2001-01-01"},
                {"name": "Fjord Valley Airways", "iata": "K5", "icao": "KFV"},
                {"name": "Fjord Valley Express", "iata": "K5", "icao": "KFV", "validFrom": "2010-01-01", "validTo": "2014-01-01"},
                {"name": "Northern Lights Air", "iata": "N4", "icao": "NLA", "validFrom": "2015-05-01"},
                {"name": "Harbor Air", "iata": "H3", "icao": "HBA", "validFrom": "1990-01-01", "validTo": "2012-01-01"},
                {"name": "Hilltop Airways", "iata": "H3", "icao": "HTW", "validFrom": "2021-01-01"}
            ]""",
        )
        ReferenceData(emptyMap(), airlines, emptyMap(), airlineHistory = history)
    }

    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val bundled by lazy {
        val (airlines, history) = ReferenceData.parseAirlines(asset("airlines.json"))
        ReferenceData(emptyMap(), airlines, emptyMap(), airlineHistory = history)
    }

    @Test
    fun anAirlineThatHasEndedIsOfferedForDatesItFlew() {
        val list = airlineSuggestions(fixture, day("2024-12-15"))
        assertTrue("ZZM · Steppe Regional" in list)
        assertEquals(listOf("ZZM · Steppe Regional"), rankedSuggestions(list, "Steppe"))
        assertFalse("ZZM · Steppe Regional" in airlineSuggestions(fixture, day("2025-12-01"))) // after it ended
        assertFalse("ZZM · Steppe Regional" in airlineSuggestions(fixture, day("2012-06-01"))) // before it began
        // In 1999 ZZM was Island Hopper's, offered under its IATA code.
        val earlier = airlineSuggestions(fixture, day("1999-06-01"))
        assertTrue("Q7 · Island Hopper" in earlier)
        assertTrue(earlier.none { it.startsWith("ZZM · ") })
        assertFalse("Q7 · Island Hopper" in list)
    }

    @Test
    fun aRenamedAirlineIsOfferedUnderItsNameOnTheDate() {
        val before = airlineSuggestions(fixture, day("2019-06-01"))
        assertTrue("XQ · Old Name Air" in before)
        assertFalse("XQ · New Name Air" in before)
        val after = airlineSuggestions(fixture, day("2020-03-01"))
        assertTrue("XQ · New Name Air" in after)
        assertFalse("XQ · Old Name Air" in after)
    }

    @Test
    fun everyAirlineThatFlewOnTheDateIsOffered() {
        val list = airlineSuggestions(fixture, day("2012-06-01"))
        assertTrue("K5 · Fjord Valley Airways" in list)
        assertTrue("K5 · Fjord Valley Express" in list) // its brand, under the same codes then
        assertFalse("K5 · Fjord Valley Express" in airlineSuggestions(fixture, day("2015-06-01")))
        assertTrue("K5 · Fjord Valley Airways" in airlineSuggestions(fixture, day("1990-01-01")))
        for (date in listOf("1999-06-01", "2012-06-01", "2024-12-15")) {
            val labels = airlineSuggestions(fixture, day(date))
            assertEquals(labels.size, labels.toSet().size)
        }
    }

    @Test
    fun todaysAirlineOfACodeNoRecordGivesForTheDate() {
        // N4 had no airline before Northern Lights Air: it is offered for earlier dates too.
        assertTrue("N4 · Northern Lights Air" in airlineSuggestions(fixture, day("2010-06-01")))
        // H3 was Harbor Air's until 2012: Hilltop Airways only from when no record gives H3 to another airline.
        val harbor = airlineSuggestions(fixture, day("2010-06-01"))
        assertTrue("H3 · Harbor Air" in harbor)
        assertFalse("H3 · Hilltop Airways" in harbor)
        val unused = airlineSuggestions(fixture, day("2015-06-01"))
        assertTrue("H3 · Hilltop Airways" in unused)
        assertFalse("H3 · Harbor Air" in unused)
    }

    @Test
    fun withoutADateTodaysAirlinesOnly() {
        assertEquals(
            listOf("H3 · Hilltop Airways", "K5 · Fjord Valley Airways", "N4 · Northern Lights Air", "XQ · New Name Air"),
            airlineSuggestions(fixture).sorted(),
        )
    }

    @Test
    fun theBundledDataOffersAirChinaInnerMongoliaOnItsDates() {
        val list = airlineSuggestions(bundled, day("2024-12-15"))
        assertEquals(listOf("CNM · Air China Inner Mongolia"), rankedSuggestions(list, "Inner Mongolia"))
        assertTrue(rankedSuggestions(airlineSuggestions(bundled, day("2025-12-01")), "Inner Mongolia").isEmpty())
    }

    @Test
    fun aNameEqualToTheQueryComesFirst_thenNamesWithFewerWordsAfterIt() {
        val list = listOf("DS · easyJet Switzerland", "EC · easyJet Europe", "XY · Speakeasy Air", "U2 · easyJet")
        assertEquals(
            listOf("U2 · easyJet", "EC · easyJet Europe", "DS · easyJet Switzerland", "XY · Speakeasy Air"),
            rankedSuggestions(list, "easy"),
        )
        assertEquals(listOf("WS · WestJet", "WR · WestJet Encore"), rankedSuggestions(listOf("WR · WestJet Encore", "WS · WestJet"), "westjet"))
        // A code still comes before names.
        assertEquals("EC · easyJet Europe", rankedSuggestions(list, "ec").first())
    }

    @Test
    fun theBundledAirlinesComeInThatOrder() {
        val list = airlineSuggestions(bundled, day("2024-12-15"))
        assertEquals(listOf("U2 · easyJet", "EC · easyJet Europe", "DS · easyJet Switzerland"), rankedSuggestions(list, "easy").take(3))
        assertEquals(listOf("WS · WestJet", "WR · WestJet Encore"), rankedSuggestions(list, "westjet").take(2))
        assertEquals("CA · Air China", rankedSuggestions(list, "air china").first())
    }
}
