package pl.u8cat.arctern

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.airlineSuggestions
import pl.u8cat.arctern.ui.screens.rankedSuggestions
import pl.u8cat.arctern.ui.screens.searchKey
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Units
import java.io.File
import java.time.LocalDate

/** Typed names found with or without their accents; time in the air in units that make sense; what a backup holds. */
class GeneralPolishTest {

    @Before
    fun numbers() {
        Units.numbers = NumberStyle.COMMA_POINT
    }

    @After
    fun reset() {
        Units.numbers = NumberStyle.COMMA_POINT
    }

    // --- Accents in the code-and-name fields ---

    @Test
    fun theSearchKey_isInCapitals_withoutAccents_andWithPlainLetters() {
        assertEquals("AH · AIR ALGERIE", searchKey("AH · Air Algérie"))
        assertEquals("LODZ", searchKey("Łódź"))
        assertEquals("STRASSE", searchKey("Straße"))
        assertEquals("ORSTA VOLDA", searchKey("Ørsta Volda"))
        assertEquals("SAO PAULO", searchKey("São Paulo"))
        assertEquals("ICELANDAIR", searchKey("Icelandair")) // nothing to take off
    }

    @Test
    fun aNameIsFound_withOrWithoutItsAccents() {
        val list = listOf("XA · Air Algérie", "XB · Zürich Shuttle", "XC · Kraków Wings", "XD · Algeria Cargo Lines")
        assertEquals(listOf("XA · Air Algérie"), rankedSuggestions(list, "Air Algerie"))
        assertEquals(listOf("XA · Air Algérie", "XD · Algeria Cargo Lines"), rankedSuggestions(list, "algeri").sorted())
        assertTrue("XA · Air Algérie" in rankedSuggestions(list, "Algerie"))
        assertEquals(listOf("XB · Zürich Shuttle"), rankedSuggestions(list, "zurich"))
        assertEquals(listOf("XC · Kraków Wings"), rankedSuggestions(list, "KRAKOW"))
        // Accents typed find a name written without them too.
        assertEquals(listOf("XD · Algeria Cargo Lines"), rankedSuggestions(list, "Algéria"))
    }

    @Test
    fun theRankingRules_holdWithAccentsAside() {
        // An exact code first, then names starting with the query (fewest words first), then the rest.
        val list = listOf("XE · Société Aérienne Express", "XF · Societe Aerienne", "SO · Air Socotra", "XG · Grand Société")
        assertEquals(
            listOf("XF · Societe Aerienne", "XE · Société Aérienne Express", "XG · Grand Société"),
            rankedSuggestions(list, "société"),
        )
        assertEquals("SO · Air Socotra", rankedSuggestions(list, "so").first()) // a code still comes before names
        // A name equal to the query comes before one that goes on.
        assertEquals("XF · Societe Aerienne", rankedSuggestions(list, "Société Aérienne").first())
    }

    @Test
    fun theBundledAirAlgerie_isFoundWithoutItsAccent() {
        val text = listOf("src/main/assets/airlines.json", "app/src/main/assets/airlines.json").map(::File).first { it.exists() }.readText()
        val (airlines, history) = ReferenceData.parseAirlines(text)
        val bundled = ReferenceData(emptyMap(), airlines, emptyMap(), airlineHistory = history)
        val today = Format.parseIso(LocalDate.now().toString())!!
        val list = airlineSuggestions(bundled, today)
        assertEquals("AH · Air Algérie", rankedSuggestions(list, "Air Algerie").first())
        assertTrue("AH · Air Algérie" in rankedSuggestions(list, "Algerie"))
        assertTrue("AH · Air Algérie" in rankedSuggestions(airlineSuggestions(bundled), "algerie"))
    }

    // --- Time in the air on the totals tiles ---

    @Test
    fun timeInTheAir_showsMonthsFromAMonthOn_andYearsFromAYearOn() {
        val h = Format.UNIT_SPACE + "h"
        // 11.3 days: no "0.37 months", no "0.031 years".
        assertEquals(listOf("11.3 days", "272$h\u00A05${Format.UNIT_SPACE}m"), Format.airTimes(272 * 60 + 5L))
        // Just under a month, then just over one.
        assertEquals(2, Format.airTimes(30 * 1440L).size)
        assertEquals(listOf("45.0 days", "1,080$h", "1.5 months"), Format.airTimes(45 * 1440L))
        // From a year on, years too.
        assertEquals(listOf("400.0 days", "9,600$h", "13.1 months", "1.1 years"), Format.airTimes(400 * 1440L))
        assertEquals(listOf("8$h\u00A051${Format.UNIT_SPACE}m"), Format.airTimes(531L)) // under two days
    }

    @Test
    fun timeInTheAir_followsTheNumberStyle() {
        Units.numbers = NumberStyle.POINT_COMMA
        assertEquals(listOf("400,0 days", "9.600${Format.UNIT_SPACE}h", "13,1 months", "1,1 years"), Format.airTimes(400 * 1440L))
    }

    // --- What a backup holds, and what restoring it did ---

    @Test
    fun aBackupsContents_leaveOutWhatItHasNoneOf() {
        assertEquals("71 flights, 794 seat maps and settings", ImportCheck.contents(71, 0, 794, settings = true, iconAirlines = 0))
        assertEquals("71 flights, 3 tracks, 794 seat maps and settings", ImportCheck.contents(71, 3, 794, settings = true, iconAirlines = 0))
        assertEquals("1 flight, 1 track and icons for 1 airline", ImportCheck.contents(1, 1, 0, settings = false, iconAirlines = 1))
        assertEquals("12 flights", ImportCheck.contents(12, 0, 0, settings = false, iconAirlines = 0))
        assertEquals("5 seat maps and settings", ImportCheck.contents(0, 0, 5, settings = true, iconAirlines = 0))
        assertEquals("no flights", ImportCheck.contents(0, 0, 0, settings = false, iconAirlines = 0))
    }

    private fun report(
        imported: Int, merged: Int = 0, conflicts: Int = 0, marked: Int = 0, tracks: Int = 0, icons: Int = 0, seatMaps: Int = 0, seatMapsHad: Int = 0,
    ) = ImportCheck.Report(imported, merged, conflicts, emptyList(), marked, tracks, icons, seatMaps, seatMapsHad)

    @Test
    fun restoringABackup_saysOnlyWhatThereIs() {
        assertEquals("Restored 71 flights.", ImportCheck.summary(report(71), replace = true, backup = true))
        assertEquals(
            "Restored 71 flights; 1 track attached. Icons for 2 airlines. Settings restored.",
            ImportCheck.summary(report(71, tracks = 1, icons = 2), replace = true, backup = true, settings = true),
        )
        assertEquals(
            "Imported 4 flights: 2 new, 1 merged with entries you had, 1 to decide; 3 tracks attached.",
            ImportCheck.summary(report(4, merged = 1, conflicts = 1, tracks = 3), replace = false, backup = true),
        )
        // All merged: no "0 new".
        assertEquals(
            "Imported 5 flights: 5 merged with entries you had. 1 flight is marked as possibly wrong in My Flights.",
            ImportCheck.summary(report(5, merged = 5, marked = 1), replace = false, backup = true),
        )
        assertEquals("Restored the backup, which has no flights.", ImportCheck.summary(report(0), replace = true, backup = true))
        assertEquals("The backup has no flights to add. Icons for 1 airline.", ImportCheck.summary(report(0, icons = 1), replace = false, backup = true))
    }

    @Test
    fun replacingWithABackup_saysHowManySeatMapsItRestored() {
        assertEquals(
            "Restored 71 flights and 47 seat maps. Settings restored. 1 flight is marked as possibly wrong in My Flights.",
            ImportCheck.summary(report(71, marked = 1, seatMaps = 47), replace = true, backup = true, settings = true),
        )
        assertEquals(
            "Restored 2 flights and 1 seat map; 1 track attached. Icons for 1 airline.",
            ImportCheck.summary(report(2, tracks = 1, icons = 1, seatMaps = 1), replace = true, backup = true),
        )
        assertEquals("Restored 5 seat maps; the backup has no flights.", ImportCheck.summary(report(0, seatMaps = 5), replace = true, backup = true))
        // A backup without seat maps (or one from before them): nothing said about them.
        assertEquals("Restored 71 flights. Settings restored.", ImportCheck.summary(report(71), replace = true, backup = true, settings = true))
    }

    @Test
    fun addingABackup_saysWhichSeatMapsWereAdded_andWhichTheUserHad() {
        assertEquals(
            "Imported 4 flights: 3 new, 1 merged with entries you had; 2 tracks attached. Added 5 seat maps; 2 of yours were the same already.",
            ImportCheck.summary(report(4, merged = 1, tracks = 2, seatMaps = 5, seatMapsHad = 2), replace = false, backup = true),
        )
        assertEquals(
            "Imported 1 flight: 1 new. Added 1 seat map. Icons for 1 airline.",
            ImportCheck.summary(report(1, icons = 1, seatMaps = 1), replace = false, backup = true),
        )
        assertEquals(
            "Imported 3 flights: 3 merged with entries you had. No seat maps were added; 1 of yours was the same already.",
            ImportCheck.summary(report(3, merged = 3, seatMapsHad = 1), replace = false, backup = true),
        )
        assertEquals("The backup has no flights to add. Added 2 seat maps.", ImportCheck.summary(report(0, seatMaps = 2), replace = false, backup = true))
        // What the welcome screen says after restoring: what there is none of left out.
        assertEquals("71 flights, 3 tracks and 47 seat maps", ImportCheck.contents(71, 3, 47, settings = false, iconAirlines = 0))
    }

    @Test
    fun importingACsvFile_saysOnlyWhatThereIs() {
        assertEquals("Replaced logbook with 1 flight.", ImportCheck.summary(report(1), replace = true, backup = false))
        assertEquals("Imported 3 flights: 3 new.", ImportCheck.summary(report(3), replace = false, backup = false))
        assertEquals(
            "Imported 3 flights: 1 new, 2 to decide. 2 flights are marked as possibly wrong in My Flights.",
            ImportCheck.summary(report(3, conflicts = 2, marked = 2), replace = false, backup = false),
        )
    }
}
