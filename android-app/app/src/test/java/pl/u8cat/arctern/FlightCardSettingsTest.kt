package pl.u8cat.arctern

import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.screens.tripSummary
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Codeshare
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.Units
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** Settings → Flight card: what the cards show at the bottom, and which airline a codeshare flight shows. */
class FlightCardSettingsTest {
    private val day = LocalDate.of(2025, 3, 14).toEpochDay() * 86_400_000L

    /** A made-up codeshare: sold as XQ 400 by Example Air, flown as ZK 9001 by Other Airways. */
    private val codeshare = Flight(
        id = "c", flightDate = day, flightNumber = "XQ400", airlineIata = "XQ", airlineIcao = "XQA", airlineName = "Example Air",
        operatingAirlineCode = "ZK", operatingAirlineName = "Other Airways", operatingFlightNumber = "ZK9001",
        departureIata = "FRA", arrivalIata = "JFK",
        depUtc = Instant.parse("2025-03-14T09:05:00Z").toEpochMilli(), arrUtc = Instant.parse("2025-03-14T17:25:00Z").toEpochMilli(),
        durationMinutes = 500, payments = listOf(Payment(1084.2, "EUR")), bookingReference = "ABC123",
    )

    @After
    fun reset() {
        CardSettings.showPrice = false
        CardSettings.showConfirmation = false
        CardSettings.codeshare = Codeshare.TICKET
        Units.numbers = NumberStyle.COMMA_POINT
    }

    @Test
    fun aCodeshare_showsTheTicketAirline_orTheOneThatFlewIt() {
        assertSame(codeshare, CardSettings.shown(codeshare, Codeshare.TICKET))
        val flown = CardSettings.shown(codeshare, Codeshare.OPERATING)
        assertEquals("Other Airways", flown.airlineName)
        assertEquals("ZK", flown.airlineIata)
        assertEquals("", flown.airlineIcao) // its icon is found by the operating airline's code
        assertEquals("ZK9001", flown.flightNumber)
        // a three-letter code is an ICAO code
        assertEquals("OTH", CardSettings.shown(codeshare.copy(operatingAirlineCode = "OTH"), Codeshare.OPERATING).airlineIcao)
        // a flight its own airline flew stays as it is
        val plain = codeshare.copy(operatingAirlineCode = "", operatingAirlineName = "", operatingFlightNumber = "")
        assertFalse(CardSettings.isCodeshare(plain))
        assertSame(plain, CardSettings.shown(plain, Codeshare.OPERATING))
    }

    @Test
    fun theTotals_countACodeshare_underTheAirlineItShows() {
        // a day earlier: the first flight has no milestones of its own
        val own = codeshare.copy(
            id = "o", flightNumber = "XQ402", operatingAirlineCode = "", operatingAirlineName = "", operatingFlightNumber = "",
            flightDate = day - 86_400_000L, depUtc = codeshare.depUtc!! - 86_400_000L, arrUtc = codeshare.arrUtc!! - 86_400_000L,
        )
        val flights = listOf(codeshare, own)
        assertEquals(listOf("Example Air" to 2), Stats.topAirlines(flights).map { it.label to it.count })
        assertEquals(1, Stats.overall(flights).uniqueAirlines)
        CardSettings.codeshare = Codeshare.OPERATING
        assertEquals(setOf("Example Air" to 1, "Other Airways" to 1), Stats.topAirlines(flights).map { it.label to it.count }.toSet())
        assertEquals(listOf(codeshare), Stats.flightsForAirline(flights, "Other Airways"))
        assertEquals(2, Stats.overall(flights).uniqueAirlines)
        assertTrue(Milestones.of(listOf(own, codeshare), null, Codeshare.OPERATING).any { it.text == "First flight with Other Airways" })
        assertFalse(Milestones.of(listOf(own, codeshare), null, Codeshare.TICKET).any { it.text.startsWith("First flight with") })
    }

    @Test
    fun theCard_showsThePriceAndConfirmation_onlyWhenAsked() {
        val time = tripSummary(listOf(codeshare), price = false, confirmation = false)!!
        assertTrue(time.startsWith("Trip ") && !time.contains("EUR") && !time.contains("ABC123"))
        assertEquals("$time · EUR 1,084.20", tripSummary(listOf(codeshare), price = true, confirmation = false))
        assertEquals("$time · EUR 1,084.20 · ABC123", tripSummary(listOf(codeshare), price = true, confirmation = true))
        assertEquals("$time · ABC123", tripSummary(listOf(codeshare), price = false, confirmation = true))
        // the price stays in the currency it was bought in, whatever currency Settings uses for statistics
        Units.currency = "USD"
        assertEquals("$time · EUR 1,084.20", tripSummary(listOf(codeshare), price = true, confirmation = false))
        Units.currency = ""
    }

    @Test
    fun theSettings_goIntoABackup_andComeBackFromIt() {
        CardSettings.showPrice = true
        CardSettings.codeshare = Codeshare.OPERATING
        val saved = CardSettings.toJson()
        CardSettings.showPrice = false
        CardSettings.codeshare = Codeshare.TICKET
        CardSettings.fromJson(saved)
        assertTrue(CardSettings.showPrice)
        assertFalse(CardSettings.showConfirmation)
        assertEquals(Codeshare.OPERATING, CardSettings.codeshare)
        CardSettings.fromJson(JSONObject().put("codeshare", "BOTH").put("price", "yes")) // unknown values: left as they are
        assertTrue(CardSettings.showPrice)
        assertEquals(Codeshare.OPERATING, CardSettings.codeshare)
    }

    @Test
    fun anAirlineKnownOnlyByItsIcaoCode_stillCounts() {
        val f = Flight(id = "x", flightDate = 0L, airlineIcao = "XQA")
        assertEquals("XQA", CardSettings.airline(f, Codeshare.TICKET))
        assertEquals(1, Stats.overall(listOf(f)).uniqueAirlines)
    }
}
