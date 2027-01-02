package pl.u8cat.arctern

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.u8cat.arctern.data.DashboardNotes
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightNote
import pl.u8cat.arctern.ui.screens.bookingTyped
import pl.u8cat.arctern.ui.screens.flightLine
import pl.u8cat.arctern.ui.screens.registrationTyped
import pl.u8cat.arctern.ui.screens.withNoteBack
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Codeshare

/**
 * The Dashboard's fixes for 0.1.8: codeshares as the cards show them, the progress once landed, booking references and
 * registrations, a deleted flight's note back with its Undo.
 */
class Dashboard018Test {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val now = 1_830_000_000_000L // a made-up moment, on a whole minute
    private val day0 = Math.floorDiv(now, day) * day

    /** A made-up codeshare: sold as XQ 400 by Example Air, flown as ZK 9001 by Other Airways. */
    private val codeshare = Flight(
        id = "c", flightDate = day0, flightNumber = "XQ400", airlineIata = "XQ", airlineName = "Example Air",
        operatingAirlineCode = "ZK", operatingAirlineName = "Other Airways", operatingFlightNumber = "ZK9001",
        departureIata = "FRA", arrivalIata = "JFK",
    )

    @After
    fun reset() {
        CardSettings.codeshare = Codeshare.TICKET
    }

    @Test
    fun aCodeshare_showsTheAirlineTheFlightCardSettingPicks() {
        assertEquals("XQ400 · Example Air", flightLine(codeshare))
        CardSettings.codeshare = Codeshare.OPERATING
        assertEquals("ZK9001 · Other Airways", flightLine(codeshare))
        // A flight its own airline flew stays as it is.
        val plain = codeshare.copy(operatingAirlineCode = "", operatingAirlineName = "", operatingFlightNumber = "")
        assertEquals("XQ400 · Example Air", flightLine(plain))
    }

    @Test
    fun theProgress_goesByTime_untilTheFlightHasLanded() {
        // Off the gate at 10:00, planned at the gate at 14:00.
        val flying = Flight(
            id = "f", flightDate = day0, depUtc = day0 + 10 * hour, arrUtc = day0 + 14 * hour, actualDepUtc = day0 + 10 * hour,
        )
        assertEquals(0.5f, DashboardNotes.progress(flying, null, day0 + 12 * hour), 0.001f)
        assertEquals(0f, DashboardNotes.progress(flying, null, day0 + 9 * hour), 0f)
        // Landed early, at 12:00: flown all the way, not half by the clock.
        val landed = flying.copy(landingUtc = day0 + 12 * hour)
        assertEquals(1f, DashboardNotes.progress(landed, null, day0 + 12 * hour), 0f)
        assertEquals(1f, DashboardNotes.progress(flying.copy(actualArrUtc = day0 + 12 * hour), null, day0 + 12 * hour), 0f)
        // An arrival expected later stretches the bar; a landing still ends it.
        val late = FlightNote(arrives = day0 + 18 * hour)
        assertEquals(0.25f, DashboardNotes.progress(flying, late, day0 + 12 * hour), 0.001f)
        assertEquals(1f, DashboardNotes.progress(landed, late, day0 + 12 * hour), 0f)
        // Nothing tells when it arrives: no progress is made up.
        val noArrival = Flight(id = "n", flightDate = day0, actualDepUtc = day0 + 10 * hour)
        assertEquals(0f, DashboardNotes.progress(noArrival, null, day0 + 12 * hour), 0f)
    }

    @Test
    fun aBookingReference_takesOnlyLettersDigitsAndDashes_inCapitals() {
        assertEquals("ABC123", bookingTyped("abc123"))
        assertEquals("AB-C12", bookingTyped(" ab-c 1.2!"))
        // Letters of any alphabet: a booking code of Russia's Sirena system can be Cyrillic.
        assertEquals("ЖК5ФЛ2", bookingTyped("жк5фл2"))
        assertEquals("XŸÉ12Y", bookingTyped("xÿé12/Y"))
        assertEquals("", bookingTyped("#*_ "))
    }

    @Test
    fun aRegistration_takesOnlyLettersAToZDigitsAndDashes_inCapitals() {
        assertEquals("ZZ-9Q", registrationTyped("zz-9q"))
        assertEquals("X12Y", registrationTyped("xÿé12/Y"))
        assertEquals("ZZ", registrationTyped("ЖzzК"))
    }

    @Test
    fun undoingADeletionFromTheDashboard_putsItsNoteBack_onceTheFlightIsBack() = runBlocking {
        val flight = Flight(id = "d", flightDate = day0, depUtc = now + hour)
        val note = FlightNote(departs = now + 2 * hour, arrives = now + 5 * hour, dismissed = true)
        val flights = MutableStateFlow(emptyList<Flight>())
        var restored: FlightNote? = null
        // The list shows the flight a moment after the undo restored it, as the database's does.
        withNoteBack({ launch { delay(50); flights.value = listOf(flight) } }, "d", note, flights) { restored = it }()
        assertEquals(note, restored)
        // An Undo that came too late (another change since) restores nothing: no note for a flight not back.
        restored = null
        withNoteBack({}, "e", note, flights, wait = 100) { restored = it }()
        assertNull(restored)
    }
}
