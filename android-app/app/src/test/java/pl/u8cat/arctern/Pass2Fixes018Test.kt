package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.airportFieldCode
import pl.u8cat.arctern.ui.screens.arrivalDateAfter
import pl.u8cat.arctern.ui.screens.flightDuration
import pl.u8cat.arctern.ui.screens.iconPackQuestion
import pl.u8cat.arctern.ui.screens.importQuestion
import pl.u8cat.arctern.ui.screens.seatMapPackQuestion
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.SeatMaps
import java.io.File

/** 0.1.8, the second test pass's findings: made-up flights, the bundled reference data. */
class Pass2Fixes018Test {

    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val ref by lazy {
        val (airports, airportHistory) = ReferenceData.parseAirportsWithHistory(asset("airports.json"))
        val (airlines, airlineHistory) = ReferenceData.parseAirlines(asset("airlines.json"))
        ReferenceData(airports, airlines, ReferenceData.parsePlanes(asset("planes.json")), airportHistory, airlineHistory)
    }

    private fun day(iso: String) = Format.parseIso(iso)!!

    /** [Format]'s spaces as plain ones. */
    private fun String.plain() = replace(Format.UNIT_SPACE, " ").replace('\u00A0', ' ')

    private val aircraft = FlightFields.all.single { it.key == FlightFields.Key.AIRCRAFT }

    /** A flight with [type] picked from the form's list: the code, its name filled by enriching. */
    private fun picked(type: String, name: String = "") = Enricher.enrich(
        Flight(id = "f-$type", flightDate = day("2025-05-05"), flightNumber = "XX905", departureIata = "LHR", arrivalIata = "AMS",
            aircraftType = type, aircraftName = name),
        ref,
    )

    /** [f] exported to CSV ([exportRef] knowing the types' names, or not) and read back as an Add import reads it. */
    private fun roundTrip(f: Flight, exportRef: ReferenceData? = ref): Flight {
        val text = Csv.serialize(listOf(f), ref = exportRef)
        return Enricher.enrich(Csv.read(text, timesAreUtc = true, ref = ref).flights.single(), ref)
    }

    private fun assertSameAircraft(stored: Flight, back: Flight) {
        val what = "${stored.aircraftType} ${stored.aircraftName} → ${back.aircraftType} ${back.aircraftName}"
        assertTrue(what, aircraft.parts.all { it.read(stored) == it.read(back) })
        assertTrue(what, FlightFields.conflicting(stored, back).none { it.key == FlightFields.Key.AIRCRAFT })
    }

    @Test
    fun everyBundledTypePicked_comesBackFromTheCsv() {
        // Every type the flight form's list offers, one per code (ICAO, else IATA), as a flight stores it once picked.
        val codes = ref.planes.values.map { it.icao.ifEmpty { it.iata } }.filter { it.isNotEmpty() }.distinct()
        assertTrue(codes.size > 300)
        for (code in codes) {
            val stored = picked(code)
            assertSameAircraft(stored, roundTrip(stored))
            // Exported before the reference data was read: the code goes with the name when it may be needed.
            assertSameAircraft(stored, roundTrip(stored, exportRef = null))
        }
    }

    @Test
    fun everyBundledTypesName_comesBackFromTheCsv() {
        // Every name in planes.json with its type, as a file or the user may give it (variants' names too).
        val all = org.json.JSONArray(asset("planes.json"))
        var n = 0
        for (i in 0 until all.length()) {
            val o = all.getJSONObject(i)
            val code = o.optString("icao").ifEmpty { o.optString("iata") }.takeIf { it.isNotEmpty() } ?: continue
            val stored = picked(code, o.getString("name")) // C Series names become the A220's, as on any import
            assertSameAircraft(stored, roundTrip(stored))
            assertSameAircraft(stored, roundTrip(stored, exportRef = null))
            n++
        }
        assertTrue(n > 400)
    }

    @Test
    fun aTypeNameWithACodeLikePartInBrackets_staysThatType() {
        val bbj = picked("B73J")
        assertEquals("B73J", bbj.aircraftType)
        assertEquals("Boeing BBJ (737)", bbj.aircraftName)
        // The name alone is written, as before, and read as the whole name, not as the type "737".
        assertTrue(Csv.serialize(listOf(bbj), ref = ref).lines()[1].contains(",Boeing BBJ (737),"))
        assertEquals("B73J" to "Boeing BBJ (737)", Csv.aircraftOf("Boeing BBJ (737)", ref))
        assertEquals("B73J" to "boeing bbj (737)", Csv.aircraftOf(" boeing bbj (737) ", ref))
        assertEquals("BA11" to "BAe (BAC) One-Eleven", Csv.aircraftOf("BAe (BAC) One-Eleven", ref))
        // Other files read as before: a Flightradar24 cell, a bare code, a name without a code.
        assertEquals("B738" to "Boeing 737-800", Csv.aircraftOf("Boeing 737-800 (B738)", ref))
        assertEquals("A320" to "", Csv.aircraftOf("A320", ref))
        assertEquals("" to "Some Plane", Csv.aircraftOf("Some Plane", ref))
        // Without the reference data, the code in the last brackets.
        assertEquals("737" to "Boeing BBJ", Csv.aircraftOf("Boeing BBJ (737)", null))
        assertEquals("B73J" to "Boeing BBJ (737)", Csv.aircraftOf("Boeing BBJ (737) (B73J)", null))
        // A longer code in the last brackets only when it is a known type's.
        assertEquals("P2012" to "Tecnam P2012 Traveller", Csv.aircraftOf("Tecnam P2012 Traveller (P2012)", ref))
        assertEquals("" to "Cessna (Texas)", Csv.aircraftOf("Cessna (Texas)", ref))
    }

    @Test
    fun aNameTheTypeDoesNotGoBy_isWrittenWithTheCode() {
        // A variant's name the list doesn't give, a name two types share, the user's own: written as "Name (CODE)".
        val variant = picked("DH8D", "Viking Air Dash 8-400 (Q400)")
        assertTrue(Csv.serialize(listOf(variant), ref = ref).lines()[1].contains(",Viking Air Dash 8-400 (Q400) (DH8D),"))
        assertSameAircraft(variant, roundTrip(variant))
        val custom = picked("B738", "Boeing 737-800 (Sharklets)")
        assertTrue(Csv.serialize(listOf(custom), ref = ref).lines()[1].contains(",Boeing 737-800 (Sharklets) (B738),"))
        assertSameAircraft(custom, roundTrip(custom))
        // One the list gives for the type: the name alone.
        val given = picked("B763", "Boeing 767-300ER")
        assertTrue(Csv.serialize(listOf(given), ref = ref).lines()[1].contains(",Boeing 767-300ER,"))
        assertSameAircraft(given, roundTrip(given))
        val iata = picked("738")
        assertEquals("738", iata.aircraftType)
        assertSameAircraft(iata, roundTrip(iata))
        // A name without a type stays a name.
        val named = Flight(id = "n", flightDate = day("2025-05-05"), departureIata = "LHR", arrivalIata = "AMS", aircraftName = "Some Plane")
        assertEquals("" to "Some Plane", Csv.read(Csv.serialize(listOf(named), ref = ref), true, ref).flights.single().let { it.aircraftType to it.aircraftName })
    }

    @Test
    fun aCityTypedInAnAirportField_isAName() {
        assertEquals("", airportFieldCode("Lima", ref))
        assertEquals("", airportFieldCode("lima", ref))
        assertEquals("", airportFieldCode(" Lima ", ref))
        // All capitals: a code, as typed. Picked from the list: its code.
        assertEquals("LIMA", airportFieldCode("LIMA", ref))
        assertEquals("LIM", airportFieldCode("LIM · Lima (Peru)", ref))
        // Three letters, or four that are no airport's city or name: codes, whatever the case.
        assertEquals("LHR", airportFieldCode("lhr", ref))
        assertEquals("EGLL", airportFieldCode("egll", ref))
        assertEquals("EGLL", airportFieldCode("Egll", ref))
        // Without the reference data, as before.
        assertEquals("LIMA", airportFieldCode("Lima", null))
        assertTrue(ref.isPlaceName("lima"))
        assertTrue(ref.isPlaceName("Nice"))
        assertTrue(!ref.isPlaceName("Egll"))
    }

    @Test
    fun aLandTravelsArrivalDate_movesWithItsDeparture() {
        val dep = day("1999-03-12")
        // A stored one arriving two days later keeps its two days when the departure moves by months.
        assertEquals(day("1999-12-12"), arrivalDateAfter(dep, day("1999-03-14"), day("1999-12-10")))
        assertEquals(day("1998-12-31"), arrivalDateAfter(dep, dep, day("1998-12-31")))
        // A new one takes the departure's date.
        assertEquals(day("2025-01-05"), arrivalDateAfter(null, null, day("2025-01-05")))
    }

    @Test
    fun aDurationWithoutTimes_showsInTheDetails() {
        val given = Flight(id = "d", flightDate = day("2025-05-05"), departureIata = "LHR", arrivalIata = "AMS", durationMinutes = 105)
        assertEquals(105, flightDuration(given)?.minutes)
        val timed = given.copy(depUtc = day("2025-05-05") + 10 * 3_600_000L, arrUtc = day("2025-05-05") + 11 * 3_600_000L)
        assertEquals(60, flightDuration(timed)?.minutes)
        assertNull(flightDuration(given.copy(durationMinutes = 0)))
        assertEquals("1 h 45 m", Format.flightDuration(given).plain())
        // None given: the estimate from the distance (800 km: an hour in the air, 15 minutes out and 7 in by default).
        assertEquals("~1 h 22 m", Format.flightDuration(given.copy(durationMinutes = 0, distance = 800.0)).plain())
    }

    @Test
    fun seatMapsGoUnderTheirAirlinesCode() {
        val names = listOf("Hong Kong Express Airways", "HK Express", " hk express ", "Emirates", "Foo Air", "", "foo air", "Zed Air")
        val groups = SeatMaps.airlineGroups(names, ref) { it }
        assertEquals(listOf("Emirates", "Foo Air", "HK Express", "Zed Air", ""), groups.map { it.title })
        assertEquals(listOf("Hong Kong Express Airways", "HK Express", " hk express "), groups.single { it.title == "HK Express" }.items)
        assertEquals(listOf("Foo Air", "foo air"), groups.single { it.title == "Foo Air" }.items)
        // Alone, an earlier name is headed as the app's list names the airline today.
        assertEquals(listOf("HK Express"), SeatMaps.airlineGroups(listOf("Hong Kong Express Airways"), ref) { it }.map { it.title })
        // Without the reference data: by name, case aside.
        assertEquals(listOf("HK Express", "Hong Kong Express Airways"), SeatMaps.airlineGroups(names.take(3), null) { it }.map { it.title })
    }

    @Test
    fun anEndedAirlinesCodePassedToAnother_isNoGroupOfTheirs() {
        val old = Airline("XQ", "", "Old Air", validTo = day("2000-01-01"))
        val renamed = Airline("XR", "", "Before Air", validTo = day("2010-06-01"))
        val now = Airline("XQ", "", "New Air", validFrom = day("2005-01-01"))
        val after = Airline("XR", "", "After Air", validFrom = day("2010-06-01"))
        val r = ReferenceData(emptyMap(), mapOf("XQ" to now, "XR" to after), emptyMap(), emptyMap(), mapOf("XQ" to listOf(old), "XR" to listOf(renamed)))
        assertNull(r.airlineCodeByName("Old Air"))
        assertEquals("XQ", r.airlineCodeByName("new air"))
        assertEquals("XR", r.airlineCodeByName("Before Air"))
        val groups = SeatMaps.airlineGroups(listOf("Old Air", "New Air", "Before Air", "After Air"), r) { it }
        assertEquals(listOf("After Air", "New Air", "Old Air"), groups.map { it.title })
        assertEquals(listOf("Before Air", "After Air"), groups.first().items)
    }

    @Test
    fun oneFlightOrMap_isIt() {
        assertTrue(importQuestion(1).startsWith("Add it to the current logbook"))
        assertTrue(importQuestion(2).startsWith("Add them to the current logbook"))
        assertTrue(seatMapPackQuestion(1).startsWith("It holds 1 seat map. Add it if"))
        assertTrue(seatMapPackQuestion(3).startsWith("It holds 3 seat maps. Add those"))
        assertTrue(iconPackQuestion(1).startsWith("It holds an icon for 1 airline. Add it"))
        assertTrue(iconPackQuestion(2).startsWith("It holds icons for 2 airlines. Add them"))
    }
}
