package pl.u8cat.arctern

import androidx.compose.ui.graphics.vector.PathParser
import pl.u8cat.arctern.util.AirlineIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** The bundled airline icons (assets/airline-icons.json) as the app reads them. */
class AirlineIconsTest {
    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val icons = AirlineIcons.parse(asset("airline-icons.json"))

    @Test
    fun everyIcon_hasCodes_aSize_andDrawablePaths() {
        assertTrue(icons.size >= 50)
        // One icon per code at a time: one undated icon per ICAO code, and dated ones for a code never overlap.
        val undated = icons.filter { !it.dated }
        assertEquals(undated.size, undated.map { it.icao }.toSet().size)
        for ((code, dated) in icons.filter { it.dated }.groupBy { it.icao }) {
            val periods = dated.sortedBy { it.from ?: Long.MIN_VALUE }
            periods.zipWithNext().forEach { (a, b) -> assertTrue(code, a.to!! <= (b.from ?: Long.MIN_VALUE)) }
        }
        for (icon in icons) {
            assertTrue(icon.icao, icon.icao.length == 3 && icon.iata.isNotEmpty())
            assertTrue(icon.icao, icon.width > 0 && icon.height > 0 && icon.shapes.isNotEmpty())
            for (shape in icon.shapes) {
                assertTrue(icon.icao, shape.fill != null || shape.stroke != null)
                assertTrue(icon.icao, PathParser().parsePathString(shape.path).toNodes().isNotEmpty())
            }
        }
    }

    @Test
    fun lufthansa_hasItsCrane() {
        val lufthansa = icons.single { it.icao == "DLH" }
        assertEquals("LH", lufthansa.iata)
        assertEquals(1, lufthansa.shapes.size) // the crane in its ring, no wordmark
    }

    @Test
    fun usAirways_hasItsFlagUnderBothItsIcaoCodes() {
        // ICAO USA until 2008, then America West's AWE: icons are found by ICAO code, so one under each.
        val (usa, awe) = listOf("USA", "AWE").map { code -> icons.single { it.icao == code } }
        assertEquals("US", usa.iata)
        assertEquals(usa.shapes.map { it.path }, awe.shapes.map { it.path })
    }

    @Test
    fun anAirlineWhoseCodesChangedHands_showsOnItsOwnFlightsOnly() {
        val index = AirlineIcons.Index(icons)
        fun on(icao: String, iata: String, date: String) =
            index.find(icao, iata, LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())?.name
        assertEquals("Swissair", on("SWR", "SR", "2002-03-31"))
        assertEquals("Swiss International Air Lines", on("SWR", "LX", "2002-04-01"))
        assertEquals("Air Berlin", on("BER", "AB", "2015-06-01"))
        assertNull(on("BER", "2T", "2024-06-01")) // Bermudair has its ICAO code now
        assertNull(on("", "AB", "2024-06-01")) // and Bonza its IATA code
        assertEquals("Trans World Airlines", on("", "TW", "1999-06-01"))
        assertNull(on("", "TW", "2024-06-01")) // T'way's
        assertEquals("Air Italy", on("ISS", "IG", "2019-06-01"))
        assertNull(on("ISS", "IG", "2010-06-01")) // Meridiana's, which has no icon
    }

    @Test
    fun aWordmark_isMarkedAsLettering_andTheDarkModeChoiceIsRead() {
        val icons = AirlineIcons.parse(
            """{"version":1,"icons":[{"icao":"EZY","iata":"U2","name":"EasyJet","w":120,"h":30,"lettering":true,
                "paths":[{"d":"M0 0L120 0L120 30Z","fill":"#FF6600"}]},
              {"icao":"DLH","iata":"LH","name":"Lufthansa","w":100,"h":100,"paths":[{"d":"M0 0L1 1Z","fill":"#05164D"}]},
              {"icao":"THA","iata":"TG","name":"Thai Airways","w":100,"h":100,"dark":"plain","paths":[{"d":"M0 0L1 1Z","fill":"#370E62"}]}]}"""
        )
        assertTrue(icons[0].lettering && icons[0].width == 120f && icons[0].height == 30f)
        assertTrue(!icons[1].lettering && icons[1].onDark == null) // both fields are optional
        assertEquals(AirlineIcons.OnDark.PLAIN, icons[2].onDark) // chosen by eye: drawn as it is on dark cards
    }

    @Test
    fun anIconPacksVectorFile_isOneIconInTheAssetsFormat() {
        val icon = AirlineIcons.parseIcon("""{"w":24,"h":24,"dark":"disc","paths":[{"d":"M0 0L24 0L12 24Z","fill":"#C8102E"}]}""")
        assertEquals(24f, icon.width)
        assertEquals(AirlineIcons.OnDark.DISC, icon.onDark)
        // Not an icon: no paths, or a shape with neither fill nor stroke.
        assertTrue(runCatching { AirlineIcons.parseIcon("""{"w":24,"h":24,"paths":[]}""") }.isFailure)
        assertTrue(runCatching { AirlineIcons.parseIcon("""{"w":24,"h":24,"paths":[{"d":"M0 0L1 1Z"}]}""") }.isFailure)
        // A path that can't be drawn is no icon: it would fail each time a card drew it.
        assertTrue(runCatching { AirlineIcons.parseIcon("""{"w":10,"h":10,"paths":[{"d":"M0 0 X5 5","fill":"#000000"}]}""") }.isFailure)
    }

    @Test
    fun luminance_isWcags() {
        assertEquals(1f, AirlineIcons.luminance(0xFFFFFFFF.toInt()), 1e-4f)
        assertEquals(0f, AirlineIcons.luminance(0xFF000000.toInt()), 1e-4f)
        assertEquals(0.2126f, AirlineIcons.luminance(0xFFFF0000.toInt()), 1e-4f) // pure red
    }
}
