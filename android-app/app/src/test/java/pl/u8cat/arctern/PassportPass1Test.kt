package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.RestoreProgress
import pl.u8cat.arctern.ui.screens.measured
import pl.u8cat.arctern.ui.screens.seatsLeftOut
import pl.u8cat.arctern.util.ImportCheck
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.Stats
import java.time.LocalDate
import java.time.ZoneOffset

/** Fixes after the first pass of the 0.1.8 emulator test. All flights here are made up. */
class PassportPass1Test {
    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun flight(id: String, seat: String = "", type: String = "", aircraft: String = "", airline: String = "") = Flight(
        id = id, flightDate = day("2025-03-0${id.length}"), departureIata = "WAW", arrivalIata = "FRA",
        seatNumber = seat, seatType = type, aircraftType = aircraft, airlineName = airline,
    )

    @Test
    fun theSeatsPage_countsEveryFlight_aSeatWithoutItsTypeToo() {
        val flights = listOf(
            flight("a", "12A", "Window"), flight("bb", "", "Window"), flight("ccc", "3C", "Aisle"), flight("dddd", "31E", "Middle"),
            flight("eeeee", "12C"), flight("ffffff", " 40K "), flight("ggggggg"), flight("hhhhhhhh", " "),
        )
        val book = Passport.Book.of(flights, emptyList(), null, TaxiTimes())
        assertEquals(2, book.withoutSeat)
        assertEquals(2, book.seatWithoutType)
        // Window, middle and aisle, those without a seat and those with one of no type: every flight once.
        assertEquals(flights.size, book.positions.sumOf { it.count } + book.withoutSeat + book.seatWithoutType)
        assertEquals("2 flights without a seat; 2 with a seat not given as window, middle or aisle", seatsLeftOut(book.withoutSeat, book.seatWithoutType))
        assertEquals("1 flight without a seat", seatsLeftOut(1, 0))
        assertEquals("1 flight with a seat not given as window, middle or aisle", seatsLeftOut(0, 1))
        assertEquals("3 flights without a seat; 1 with a seat not given as window, middle or aisle", seatsLeftOut(3, 1))
        assertNull(seatsLeftOut(0, 0))
    }

    @Test
    fun mostFlown_hasNoAircraftOrAirline_forFlightsWithout() {
        // Stats hides the tiles of what there is none of, as it does the route flown only once.
        val flights = listOf(flight("a"), flight("bb"))
        assertTrue(Stats.topAircraft(flights).isEmpty())
        assertTrue(Stats.topAirlines(flights).isEmpty())
        assertEquals(listOf("A320"), Stats.topAircraft(flights + flight("ccc", aircraft = "A320")).map { it.label })
    }

    @Test
    fun addingABackup_saysWhatBecameOfItsLandTravels() {
        fun report(imported: Int, unchanged: Int = 0, land: Int = 0, landHad: Int = 0, maps: Int = 0, mapsHad: Int = 0, marked: Int = 0) =
            ImportCheck.Report(imported, 0, 0, emptyList(), marked, unchanged = unchanged, landTravels = land, landTravelsHad = landHad, seatMaps = maps, seatMapsHad = mapsHad)
        assertEquals(
            "All 74 flights were already here. No land travels were added; 1 was already here. No seat maps were added; 794 were already here. " +
                "2 flights are marked as possibly wrong in My Flights.",
            ImportCheck.summary(report(74, unchanged = 74, landHad = 1, mapsHad = 794, marked = 2), replace = false, backup = true),
        )
        assertEquals(
            "All 3 flights were already here. Added 2 land travels; 3 were already here.",
            ImportCheck.summary(report(3, unchanged = 3, land = 2, landHad = 3), replace = false, backup = true),
        )
        assertEquals("All 3 flights were already here. Added 1 land travel.", ImportCheck.summary(report(3, unchanged = 3, land = 1), replace = false, backup = true))
        // Replace all restores them all: none was already here.
        assertEquals("Restored 3 flights. Restored 2 land travels.", ImportCheck.summary(report(3, land = 2), replace = true, backup = true))
    }

    @Test
    fun theRestoreBar_runsUntilWhatItCountsIsKnown() {
        // The flights and the settings are each done at once: the bar runs while they are.
        assertFalse(measured(RestoreProgress(74, 0, settings = false)))
        assertFalse(measured(RestoreProgress(74, 3, settings = true, flightsDone = true)))
        // From the tracks on, it shows how far the restore is.
        assertTrue(measured(RestoreProgress(74, 3, settings = true, flightsDone = true, settingsDone = true)))
        assertTrue(measured(RestoreProgress(74, 3, settings = false, flightsDone = true, tracksDone = 1)))
        // A seat map package's maps are counted from the first.
        assertFalse(measured(RestoreProgress(0, 0, settings = false, seatMapPack = true)))
        assertTrue(measured(RestoreProgress(0, 0, settings = false, seatMapPack = true, seatMaps = 40)))
    }
}
