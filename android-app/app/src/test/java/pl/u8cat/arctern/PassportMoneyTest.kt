package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.screens.moneyNote
import pl.u8cat.arctern.ui.screens.passportPageTitles
import pl.u8cat.arctern.ui.screens.tripRoute
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.Codeshare
import pl.u8cat.arctern.util.Passport

/** The passport's money page (what the flights cost, before Emissions), and the Airlines page's icons of codeshares. */
class PassportMoneyTest {
    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun flight(id: String, date: String, from: String, to: String, km: Double, cabin: String, vararg paid: Payment) =
        Flight(id = id, flightDate = day(date), departureIata = from, arrivalIata = to, distance = km, cabinClass = cabin, payments = paid.toList())

    private val avios = PaymentMethod(4, "Avios", PaymentMethod.Type.POINTS, unit = "Avios")
    private val payments = PaymentBook(methods = listOf(avios))

    private val flights = listOf(
        flight("a", "2022-03-01", "WAW", "CDG", 1400.0, "Economy", Payment(200.0, "EUR")),
        // A trip of two flights, paid on the first: it counts in the cabin of its longest.
        flight("b", "2024-05-10", "WAW", "FRA", 900.0, "Economy", Payment(900.0, "EUR")),
        flight("c", "2024-05-10", "FRA", "JFK", 6200.0, "Business").copy(grouped = true),
        // No rates: left out of the total, and named.
        flight("d", "2024-08-01", "WAW", "LHR", 1450.0, "Economy", Payment(100.0, "USD")),
        flight("e", "2024-09-01", "WAW", "OSL", 1050.0, "Economy"),
        // Points without a value: left out too.
        flight("f", "2025-02-01", "WAW", "MAD", 2300.0, "Economy", Payment(20_000.0, "", 4)),
    )

    private fun book(year: Int?, currency: String = "EUR", of: List<Flight> = flights) =
        Passport.Book.of(of, emptyList(), null, TaxiTimes(), year, currency, null, payments)

    @Test
    fun theMoneyPage_comesRightBeforeEmissions_ofTwelve() {
        assertEquals(12, passportPageTitles.size)
        assertEquals("Data page", passportPageTitles.first())
        assertEquals(passportPageTitles.indexOf("Emissions") - 1, passportPageTitles.indexOf("Money spent"))
        assertEquals("Milestones", passportPageTitles.last())
    }

    @Test
    fun allTime_addsUpTheTripsThatConvert_asStatsDoes() {
        val m = book(null).spending!!
        assertEquals(4, m.spend.trips) // every trip with a price
        assertEquals(1100.0, m.spend.total!!, 1e-9)
        assertEquals(2, m.trips) // those in the total
        assertEquals(3, m.flights)
        assertEquals(550.0, m.spend.perTrip!!, 1e-9)
        assertEquals(1100.0 / (1400 + 900 + 6200), m.spend.perKm!!, 1e-12)
        // Every year from the first trip in the total to the last, none left out between.
        assertEquals(listOf(2022 to 200.0, 2023 to 0.0, 2024 to 900.0), m.overTime)
        assertEquals(listOf("Business" to 900.0, "Economy" to 200.0), m.byCabin)
        assertEquals(listOf("b", "c"), m.most!!.first.map { it.id })
        assertEquals(900.0, m.most!!.second, 1e-9)
        assertEquals(mapOf("Avios" to 20_000.0), m.spend.byPoints)
        assertEquals(
            "Each payment counts with its fee or cashback. 2 trips with a price are left out of the total. Avios has no value: " +
                "set one in Settings → Payments. No exchange rate for USD. Turn on Exchange rates in Settings → Online services.",
            moneyNote(m.spend, m.trips, ratesOn = false),
        )
        assertEquals("WAW → FRA → JFK", tripRoute(m.most!!.first))
    }

    @Test
    fun aYearsBook_countsOnlyItsFlights_byMonth() {
        val m = book(2024).spending!!
        assertEquals(2, m.spend.trips) // b–c and d; e has no price
        assertEquals(900.0, m.spend.total!!, 1e-9)
        assertEquals(1, m.trips)
        assertEquals(2, m.flights)
        assertEquals((1..12).toList(), m.overTime.map { it.first })
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, 900.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), m.overTime.map { it.second })
        // Nothing adds up: no total, no bars, and the note says why.
        val y = book(2025).spending!!
        assertNull(y.spend.total)
        assertEquals(0, y.trips)
        assertEquals(emptyList<Pair<Int, Double>>(), y.overTime)
        assertEquals(
            "Each payment counts with its fee or cashback. No trip with a price can be added up in EUR. Avios has no value: set one in Settings → Payments.",
            moneyNote(y.spend, y.trips, ratesOn = true),
        )
    }

    @Test
    fun withoutPayments_thePageHasNoFigures_andWithoutACurrency_noTotal() {
        assertNull(book(null, of = flights.filter { it.payments.isEmpty() }).spending)
        assertNull(book(2023).spending) // no flights that year
        val none = book(null, currency = "").spending!!
        assertNull(none.spend.total)
        assertEquals(0, none.trips)
        assertEquals(
            "Each payment counts with its fee or cashback. Choose a currency in Settings → Format & Units to see a total in it.",
            moneyNote(none.spend, none.trips, ratesOn = true),
        )
    }

    @Test
    fun aCodeshare_showsTheIconOfTheAirlineItsRowIsNamedFor() {
        val f = Flight(
            id = "x", flightDate = day("2024-04-01"), airlineName = "Air France", airlineIata = "AF",
            operatingAirlineName = "KLM", operatingAirlineCode = "KL",
        )
        val was = CardSettings.codeshare
        try {
            for ((mode, name, code) in listOf(Triple(Codeshare.TICKET, "Air France", "AF"), Triple(Codeshare.OPERATING, "KLM", "KL"))) {
                CardSettings.codeshare = mode
                val row = Passport.Book.of(listOf(f), emptyList(), null, TaxiTimes()).airlines.single()
                assertEquals(name, row.name)
                assertEquals(code, row.sample.airlineIata)
                assertEquals(row.name, CardSettings.airline(row.sample))
            }
        } finally {
            CardSettings.codeshare = was
        }
    }
}
