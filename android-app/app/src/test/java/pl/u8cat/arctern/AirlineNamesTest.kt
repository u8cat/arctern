package pl.u8cat.arctern

import pl.u8cat.arctern.util.AirlineNames
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The short airline names for flight cards (assets/airline-short-names.json). */
class AirlineNamesTest {
    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val short = AirlineNames.parse(asset("airline-short-names.json"))

    @Test
    fun shortNames_dropAirlinesOrAirways_whereTheRestStillNamesTheAirline() {
        assertEquals("Hong Kong Express", short["Hong Kong Express Airways"])
        assertEquals("China Southern", short["China Southern Airlines"])
        assertEquals("Delta", short["Delta Air Lines"])
        assertEquals("American", short["American Airlines"])
        // A city or country alone isn't the airline's name.
        assertNull(short["Shenzhen Airlines"])
        assertNull(short["Qatar Airways"])
    }

    @Test
    fun everyShortName_isItsFullNameLessTheLastWord_andEveryFullNameIsAnAirline() {
        val airlines = JSONArray(asset("airlines.json"))
        val names = (0 until airlines.length()).map { airlines.getJSONObject(it).optString("name") }.toSet()
        for ((full, name) in short) {
            assertTrue(full, full in names)
            assertTrue(full, Regex("""^\Q$name\E\s+(Airlines|Airways|Air Lines)$""", RegexOption.IGNORE_CASE).matches(full))
        }
    }
}
