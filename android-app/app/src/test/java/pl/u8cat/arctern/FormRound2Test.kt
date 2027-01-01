package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Test
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.ui.screens.mapChoices
import pl.u8cat.arctern.ui.screens.numberDesignator
import pl.u8cat.arctern.ui.screens.numberPart
import pl.u8cat.arctern.ui.screens.numberWithCode
import pl.u8cat.arctern.ui.screens.pickerStart

/** The flight form's and aircraft editor's fixes from the second round of the app test. */
class FormRound2Test {

    @Test
    fun aChangedAirline_givesTheNumberItsOwnCode_neverTheOldOnes() {
        assertEquals("AU", numberDesignator("Austral", unchanged = true, kept = "AU")) // left as it was
        assertEquals("", numberDesignator("Jet2", unchanged = false, kept = "AU")) // a name without a code: none
        assertEquals("LS", numberDesignator("LS · Jet2.com", unchanged = false, kept = "AU"))
        assertEquals("DLH", numberDesignator("dlh", unchanged = false, kept = ""))
        assertEquals("", numberDesignator("", unchanged = false, kept = "AU")) // cleared
    }

    @Test
    fun withNoAirline_aCodeTypedBeforeTheDigits_becomesTheAirlines() {
        assertEquals("XX" to "901", numberWithCode("XX901"))
        assertEquals("XX" to "9", numberWithCode("xx9", before = "XX"))
        assertEquals("3U" to "8888", numberWithCode("3U8888"))
        assertEquals("3U" to "8", numberWithCode("3U8", before = "3U"))
        assertEquals("CSN" to "1234", numberWithCode("CSN1234"))
        assertEquals("U2" to "123", numberWithCode("U2 123"))
        assertEquals("AB" to "1234", numberWithCode("AB12345"))
        assertEquals("ABC" to "1", numberWithCode("ABCD1")) // a code has at most 3 letters
        // A code still being typed stays in the field, letter by letter.
        assertEquals(null to "X", numberWithCode("X"))
        assertEquals(null to "XX", numberWithCode("xx", before = "X"))
        assertEquals(null to "ABC", numberWithCode("ABCD"))
        // Digits are the number, with a letter after them.
        assertEquals(null to "901", numberWithCode("901"))
        assertEquals(null to "12A", numberWithCode("12A"))
        assertEquals(null to "9W", numberWithCode("9W")) // "9W" until a digit comes
        assertEquals("9W" to "1", numberWithCode("9W1", before = "9W"))
        // A letter typed before the digits there makes no code with the first of them ("X9"); its second letter does.
        assertEquals(null to "X901", numberWithCode("X901", before = "901"))
        assertEquals("XX" to "901", numberWithCode("XX901", before = "X901"))
        // A code without digits isn't saved as a number.
        assertEquals("", numberPart("XX"))
    }

    @Test
    fun anEmptyTimesPicker_opensNearTheTimesThereAre() {
        val none = List<Int?>(FlightTimes.Kind.entries.size) { null }
        fun clocks(vararg times: Pair<FlightTimes.Kind, Int>) = none.toMutableList().also { list -> times.forEach { (k, m) -> list[k.ordinal] = m } }
        for (kind in FlightTimes.Kind.entries) assertEquals(12 * 60, pickerStart(kind, none))
        val planned = clocks(FlightTimes.Kind.SCHEDULED_DEPARTURE to 600, FlightTimes.Kind.SCHEDULED_ARRIVAL to 900)
        assertEquals(600, pickerStart(FlightTimes.Kind.ACTUAL_DEPARTURE, planned))
        assertEquals(600, pickerStart(FlightTimes.Kind.TAKEOFF, planned))
        assertEquals(900, pickerStart(FlightTimes.Kind.LANDING, planned))
        assertEquals(900, pickerStart(FlightTimes.Kind.ACTUAL_ARRIVAL, planned))
        // Its own time first; else another of its side; else the other side's, the planned first.
        assertEquals(615, pickerStart(FlightTimes.Kind.TAKEOFF, clocks(FlightTimes.Kind.SCHEDULED_DEPARTURE to 600, FlightTimes.Kind.TAKEOFF to 615)))
        assertEquals(605, pickerStart(FlightTimes.Kind.TAKEOFF, clocks(FlightTimes.Kind.ACTUAL_DEPARTURE to 605, FlightTimes.Kind.SCHEDULED_ARRIVAL to 900)))
        assertEquals(600, pickerStart(FlightTimes.Kind.LANDING, clocks(FlightTimes.Kind.SCHEDULED_DEPARTURE to 600)))
        assertEquals(900, pickerStart(FlightTimes.Kind.TAKEOFF, clocks(FlightTimes.Kind.LANDING to 1000, FlightTimes.Kind.SCHEDULED_ARRIVAL to 900)))
    }

    @Test
    fun theMapChoice_searches_andKeepsTheCurrentMapFirst() {
        val a = SeatMap(id = 1, name = "A")
        val b = SeatMap(id = 2, name = "B")
        val c = SeatMap(id = 3, name = "C")
        val sorted = listOf(a, b, c)
        assertEquals(listOf(a, b, c), mapChoices(sorted, null, "") { 0.0 })
        assertEquals(listOf(c, a, b), mapChoices(sorted, 3L, "") { 0.0 })
        val score = mapOf(1L to 0.5, 2L to 0.0, 3L to 0.9)
        // Found the best first; the one chosen stays, found or not.
        assertEquals(listOf(b, c, a), mapChoices(sorted, 2L, "x") { score.getValue(it.id) })
        assertEquals(listOf(c, a), mapChoices(sorted, 99L, "x") { score.getValue(it.id) })
        assertEquals(listOf(b), mapChoices(sorted, 2L, "x") { 0.0 })
    }
}
