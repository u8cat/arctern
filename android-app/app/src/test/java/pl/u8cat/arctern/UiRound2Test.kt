package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.screens.averageDelay
import pl.u8cat.arctern.ui.screens.busiestMonth
import pl.u8cat.arctern.ui.screens.codeSides
import pl.u8cat.arctern.ui.screens.delayLines
import pl.u8cat.arctern.ui.screens.mostFlownRoute
import pl.u8cat.arctern.ui.screens.removalBlocked
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.NumberStyle
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.TimeStats
import pl.u8cat.arctern.util.Units
import java.time.LocalDate

/**
 * Round 2 layout and wording: a single year's busiest month, the most flown route, the passport's delay terms, the
 * flight map's code sides, a payment method that can't be removed yet, and money that names its currency.
 */
class UiRound2Test {
    private fun on(date: String, id: String = date) = Flight(id = id, flightDate = LocalDate.parse(date).toEpochDay() * 86_400_000L)

    @Test
    fun oneYear_showsItsBusiestMonth_twoFlightsOrMore_tiesToTheLatest() {
        val flights = listOf(on("2026-01-05"), on("2026-01-20"), on("2026-03-02"), on("2026-03-09"), on("2026-07-01"))
        assertEquals(2 to 2, busiestMonth(flights)) // January and March both have 2: the later one
        assertEquals(0 to 3, busiestMonth(flights + on("2026-01-30")))
        // A month each: none is the busiest.
        assertNull(busiestMonth(listOf(on("2026-01-05"), on("2026-02-05"), on("2026-12-05"))))
        assertNull(busiestMonth(emptyList()))
    }

    @Test
    fun mostFlownRoute_onlyOneFlownMoreThanOnce() {
        assertNull(mostFlownRoute(listOf(Stats.Ranked("BBA → BGH", 1), Stats.Ranked("LHR → AMS", 1))))
        assertNull(mostFlownRoute(emptyList()))
        assertEquals("LHR → AMS", mostFlownRoute(listOf(Stats.Ranked("LHR → AMS", 3), Stats.Ranked("BBA → BGH", 1)))?.label)
    }

    @Test
    fun passportDelays_sayWhatEachCounts_asStatsDoes() {
        val f = Flight(id = "f", flightDate = 0L)
        // 20 and 3 minutes late, 5 early, on the minute: 23 minutes lost, one 15 or more late, 6 minutes on average.
        val d = TimeStats.Delays(listOf(20, 3, -5, 0).map { TimeStats.Delay(f, it, estimated = false) })
        assertEquals(23, d.totalLateMinutes)
        assertEquals(listOf("All delays of 4 flights added up", "1 of 4 arrived 15 minutes or more late"), delayLines(d))
        assertEquals("6${Format.UNIT_SPACE}m", averageDelay(d))
        val early = TimeStats.Delays(listOf(TimeStats.Delay(f, -10, estimated = false)))
        assertEquals(listOf("All delays of 1 flight added up", "0 of 1 arrived 15 minutes or more late"), delayLines(early))
        assertEquals("0${Format.UNIT_SPACE}m", averageDelay(early))
    }

    @Test
    fun flightMap_putsACodeLeft_whereTheLineLeavesItsDotToTheRight() {
        fun sides(lat1: Double, lon1: Double, lat2: Double, lon2: Double) = codeSides(MapData.greatCircle(lat1, lon1, lat2, lon2).flatten())
        // LHR → AMS: the line leaves London to the right, so LHR's code goes left; it reaches Amsterdam from the left.
        assertEquals(true to false, sides(51.4706, -0.4619, 52.3086, 4.7639))
        // LHR → EDI: northward, both codes on the right.
        assertEquals(false to false, sides(51.4706, -0.4619, 55.95, -3.3725))
        // SIN → LHR: leaves Singapore up to the left; reaches London from the right, so LHR's code goes left.
        assertEquals(false to true, sides(1.3644, 103.991, 51.4706, -0.4619))
        // The short way across the date line.
        assertEquals(true to false, codeSides(listOf(doubleArrayOf(179.9, 10.0), doubleArrayOf(-179.5, 10.1))))
        // One place only: as usual.
        assertEquals(false to false, codeSides(listOf(doubleArrayOf(4.76, 52.31))))
    }

    @Test
    fun paymentMethodInUse_withNothingToMergeInto_saysWhatCanBeDone() {
        assertEquals(
            "1 payment uses this payment method, and there's no other payment method to move it to. " +
                "To remove it, add another payment method first, or change that payment in its flight.",
            removalBlocked(1, "payment method", "payment method"),
        )
        assertEquals(
            "3 payments use this payment method, and there's no other points program to move them to. " +
                "To remove it, add another points program first, or change those payments in their flights.",
            removalBlocked(3, "payment method", "points program"),
        )
    }

    @Test
    fun money_namesItsCurrency_unambiguously() {
        val before = Units.numbers
        try {
            Units.numbers = NumberStyle.COMMA_POINT
            assertEquals("NZ$412.00", Format.money(412.0, "NZD", sign = true))
            assertEquals("US$4,045.00", Format.money(4045.0, "USD", sign = true))
            assertEquals("CA$0.37", Format.money(0.37, "CAD", sign = true))
            assertEquals("A$10.00", Format.money(10.0, "AUD", sign = true))
            assertEquals("€344.00", Format.money(344.0, "EUR", sign = true))
            assertEquals("ARS 1,000.00", Format.money(1000.0, "ARS", sign = true)) // only "$": the code
        } finally {
            Units.numbers = before
        }
    }
}
