package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.ui.screens.deletePhrase
import pl.u8cat.arctern.ui.screens.estimateDays
import pl.u8cat.arctern.ui.screens.localDay
import pl.u8cat.arctern.ui.screens.onDay
import pl.u8cat.arctern.ui.screens.parseTypedClock
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Format.UNIT_SPACE
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.SeatMaps

/** 0.1.7: seats kept when a seat map is chosen, the countdown's steps, the phrase that deletes all flights. */
class Release017Test {
    private val s = UNIT_SPACE

    @Test
    fun countdown_hoursAndMinutesWithinADay_thenDays() {
        assertEquals("In 3${s}h 47${s}m", Format.countdown(3L * 60 + 47))
        assertEquals("In 25${s}m", Format.countdown(25))
        assertEquals("In 1${s}m", Format.countdown(0)) // leaving any moment
        assertEquals("In 6${s}h", Format.countdown(6L * 60))
        assertEquals("In 19${s}h 40${s}m", Format.countdown(19L * 60 + 40))
        assertEquals("In 23${s}h 59${s}m", Format.countdown(23L * 60 + 59))
        assertEquals("In 1 day", Format.countdown(24L * 60))
        assertEquals("In 1 day", Format.countdown(24L * 60 + 1)) // rounded down
        assertEquals("In 1 day", Format.countdown(47L * 60 + 59))
        assertEquals("In 2 days", Format.countdown(48L * 60))
        assertEquals("In 12 days", Format.countdown(12L * 24 * 60 + 5))
    }

    @Test
    fun aChosenSeatMap_fillsOnlyEmptySeats() {
        val map = SeatMaps.empty(Aircraft(registration = "N123AB", typeCode = "A320"))
        assertEquals(map.seatsText, SeatMaps.seatsWith("", map))
        assertEquals(map.seatsText, SeatMaps.seatsWith("  ", map))
        assertEquals("C12 Y150", SeatMaps.seatsWith("C12 Y150", map)) // a wrong map doesn't overwrite the user's
    }

    @Test
    fun theSeatMapPreview_saysWhatHappensToTheSeats() {
        val map = SeatMaps.empty(Aircraft(registration = "N123AB", typeCode = "A320"))
        assertEquals("Its seats become ${map.seatsText}.", SeatMaps.seatsNote("", map))
        assertNull(SeatMaps.seatsNote(map.seatsText.lowercase(), map)) // the same seats, as typed
        assertEquals("Its seats stay C12 Y150; the map has ${map.seatsText}.", SeatMaps.seatsNote("y150 c12", map))
    }

    @Test
    fun deletingAllFlights_isConfirmedByTypingTheirCount() {
        assertEquals("Delete 1 flight!", deletePhrase(1))
        assertEquals("Delete 2 flights!", deletePhrase(2))
        assertEquals("Delete 128 flights!", deletePhrase(128))
    }

    @Test
    fun thePassportsMachineReadableLines_are44Characters_withTheNameOnlyWhenGiven() {
        val (named, totals) = Passport.mrz("O'Neil", "Ana María", 65, 221_374.6, 272, 16, 21, 15)
        assertEquals("P<ARCO<NEIL<<ANA<MARIA<<<<<<<<<<<<<<<<<<<<<<", named)
        assertEquals("0065FLT<0221375KM<0272H<16CTY<21APT<15AL<<<<", totals) // the distance rounded, as on the page
        assertEquals(44, named.length)
        assertEquals("P<ARC" + "<".repeat(39), Passport.mrz("", " ", 0, 0.0, 0, 0, 0, 0).first)
    }

    @Test
    fun anAircraftsBuildDate_isReadAsItsFirstDay() {
        assertEquals(LocalDate.of(2007, 1, 1), Passport.builtOn("2007"))
        assertEquals(LocalDate.of(2007, 11, 1), Passport.builtOn("2007-11"))
        assertEquals(LocalDate.of(2007, 11, 15), Passport.builtOn("2007-11-15"))
        assertNull(Passport.builtOn(""))
        assertNull(Passport.builtOn("2007-13"))
    }

    @Test
    fun aTimeTypedOnTheDashboard_readsBothClocks() {
        assertEquals(17 * 60 + 22, parseTypedClock("17:22"))
        assertEquals(17 * 60 + 22, parseTypedClock("1722"))
        assertEquals(9 * 60 + 5, parseTypedClock("905"))
        assertEquals(17 * 60 + 22, parseTypedClock("5:22 PM"))
        assertEquals(17 * 60 + 22, parseTypedClock("5:22\u00A0PM")) // as the app writes it
        assertEquals(17 * 60, parseTypedClock("5 p.m."))
        assertEquals(22, parseTypedClock("12:22 am"))
        assertEquals(12 * 60, parseTypedClock("12pm"))
        assertNull(parseTypedClock("17:22 pm"))
        assertNull(parseTypedClock("172"))
        assertNull(parseTypedClock(""))
    }

    @Test
    fun anEstimate_canFallDaysAfterThePlannedTime() {
        val hour = 3_600_000L
        val planned = java.time.Instant.parse("2026-12-31T13:50:00Z").toEpochMilli()
        val day = localDay(planned, 0)
        // The day before the planned one to six days after it.
        assertEquals((day - 1..day + 6).toList(), estimateDays(planned, planned, 0))
        // Further out, the estimate's own day is offered too.
        assertEquals((day - 1..day + 9).toList(), estimateDays(planned, planned + 9 * 24 * hour, 0))
        // Another day keeps the time of day on the airport's clock: 22:50 in Tokyo (UTC+9) is 13:50 UTC.
        assertEquals(planned + 2 * 24 * hour, onDay(planned, 540, localDay(planned, 540) + 2))
        assertEquals(localDay(planned, 0) + 1, localDay(planned + 11 * hour, 0)) // 00:50 the next day, UTC
    }
}
