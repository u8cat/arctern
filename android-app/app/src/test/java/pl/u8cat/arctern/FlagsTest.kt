package pl.u8cat.arctern

import pl.u8cat.arctern.util.Flags
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** The bundled country flags (assets/flags) and the table that finds them (assets/country-codes.json). */
class FlagsTest {
    private val assets = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.exists() }
    private val codes = Flags.parse(File(assets, "country-codes.json").readText())

    @Test
    fun everyAirportAndRegistrationCountry_hasAFlag() {
        val airports = JSONArray(File(assets, "airports.json").readText())
        val used = HashSet<String>()
        for (i in 0 until airports.length()) {
            val a = airports.getJSONObject(i)
            val country = a.optString("country")
            if (country.isEmpty() || a.isNull("country")) continue
            val iata = if (a.isNull("iata")) "" else a.optString("iata")
            val code = codes.of(country, iata)
            assertTrue("$iata in $country", code != null && File(assets, "flags/${code.lowercase(Locale.ROOT)}.svg").exists())
            used += code!!.lowercase(Locale.ROOT)
        }
        // Only flags that some airport or aircraft registration shows are bundled.
        val marks = JSONObject(File(assets, "registration-prefixes.json").readText()).getJSONObject("prefixes")
        for (mark in marks.keys()) {
            val code = codes.of(marks.getString(mark))
            assertTrue(mark, code != null && File(assets, "flags/${code.lowercase(Locale.ROOT)}.svg").exists())
            used += code!!.lowercase(Locale.ROOT)
        }
        val files = File(assets, "flags").list()!!.filter { it.endsWith(".svg") }.map { it.removeSuffix(".svg") }.toSet()
        assertEquals(files, used)
    }

    @Test
    fun airportsOfADissolvedCountry_getTheFlagOfWhereTheyAreNow() {
        assertEquals("CW", codes.of("Netherlands Antilles", "CUR"))
        assertEquals("SX", codes.of("Netherlands Antilles", "sxm"))
        assertNull(codes.of("Netherlands Antilles"))
        assertEquals("DE", codes.of("Germany", "FRA"))
        assertEquals("CD", codes.of("Congo (Kinshasa)"))
        // A country typed by hand, as an aircraft's is.
        assertEquals("DE", codes.of(" germany "))
        assertNull(codes.of("Germ"))
    }
}
