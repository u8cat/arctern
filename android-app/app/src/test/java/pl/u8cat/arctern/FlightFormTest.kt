package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.screens.currencySuggestions
import pl.u8cat.arctern.ui.screens.flightDigitsOf
import pl.u8cat.arctern.util.ExchangeRates

class FlightFormTest {

    @Test
    fun currencies_theLogbooksFirst_thenTheMajorOnes_thenTheRest() {
        val list = currencySuggestions(listOf("CNY", "XYZ")) // "XYZ" is no currency: left out
        val codes = list.map { it.substringBefore(" · ") }
        assertEquals("CNY", codes.first())
        assertTrue(list.first().startsWith("CNY · ") && list.first().length > "CNY · ".length) // with its name
        assertEquals(ExchangeRates.CURRENCIES.first { it != "CNY" }, codes[1])
        assertEquals(codes.size, codes.toSet().size)
        assertTrue("XYZ" !in codes)
        assertTrue(list.contains("EUR · Euro"))
        // Every major currency comes before the rest.
        val lastMajor = ExchangeRates.CURRENCIES.maxOf { codes.indexOf(it) }
        assertEquals(ExchangeRates.CURRENCIES.toSet() + "CNY", codes.take(lastMajor + 1).toSet())
    }

    @Test
    fun theFlightNumbersDigits_withoutTheAirlineCode() {
        assertEquals("400", flightDigitsOf("LH400"))
        assertEquals("8888", flightDigitsOf("3U8888")) // a code with a digit in it
        assertEquals("1234", flightDigitsOf("CSN1234"))
        assertEquals("12", flightDigitsOf("ba 12"))
        assertEquals("1234", flightDigitsOf("1234"))
        assertEquals("", flightDigitsOf(""))
    }
}
