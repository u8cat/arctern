package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.Passport

/** The passport's calendar after the 0.1.7 emulator review. All flights here are made up. */
class PassportReviewTest {
    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun flight(id: String, date: String) = Flight(id = id, flightDate = day(date), departureCountry = "Poland", arrivalCountry = "Germany")

    private fun book(flights: List<Flight>, year: Int? = null) = Passport.Book.of(flights, emptyList(), null, TaxiTimes(), year)

    @Test
    fun theBusiestMonth_needsTwoFlights_asTheBusiestDay() {
        assertNull(book(listOf(flight("a", "2025-06-12")), 2025).busiestMonth)
        assertNull(book(listOf(flight("a", "2025-03-01"), flight("b", "2025-06-12")), 2025).busiestMonth)
        val two = book(listOf(flight("a", "2025-03-01"), flight("b", "2025-06-12"), flight("c", "2025-06-20")), 2025).busiestMonth
        assertEquals("June" to 2, two?.let { it.label to it.flights })
    }

    @Test
    fun theBusiestBar_isTheBusiestMonth_tiesToTheLatest() {
        assertEquals(3 to 2, Passport.busiest(listOf(1 to 2, 2 to 0, 3 to 2, 4 to 1)))
        assertEquals(2025 to 1, Passport.busiest(listOf(2023 to 1, 2024 to 0, 2025 to 1)))
        assertNull(Passport.busiest(listOf(1 to 0, 2 to 0)))
        assertNull(Passport.busiest(emptyList()))
        // In a year's book, the highlighted month is the one named the busiest.
        val flights = listOf("2025-02-01", "2025-02-14", "2025-07-03", "2025-07-30", "2025-09-09").mapIndexed { i, d -> flight("$i", d) }
        val y = book(flights, 2025)
        assertEquals(7 to 2, Passport.busiest(y.flightsOverTime))
        assertEquals("July", y.busiestMonth?.label)
    }

    @Test
    fun theLongestGap_inCalendarMonths() {
        assertEquals(288, Passport.monthsBetween(day("2000-01-15"), day("2024-01-15")))
        assertEquals(287, Passport.monthsBetween(day("2000-01-15"), day("2024-01-14")))
        // 60 days, but not yet two months.
        assertEquals(1, Passport.monthsBetween(day("2025-07-01"), day("2025-08-30")))
        assertEquals(2, Passport.monthsBetween(day("2025-01-31"), day("2025-03-31")))
    }
}
