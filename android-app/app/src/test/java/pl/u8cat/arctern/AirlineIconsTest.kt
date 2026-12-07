package pl.u8cat.arctern

import androidx.compose.ui.graphics.vector.PathParser
import pl.u8cat.arctern.util.AirlineIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The bundled airline icons (assets/airline-icons.json) as the app reads them. */
class AirlineIconsTest {
    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.exists() }.readText()

    private val icons = AirlineIcons.parse(asset("airline-icons.json"))

    @Test
    fun everyIcon_hasCodes_aSize_andDrawablePaths() {
        assertTrue(icons.size >= 50)
        assertEquals(icons.size, icons.map { it.icao }.toSet().size) // one icon per airline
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
    }

    @Test
    fun luminance_isWcags() {
        assertEquals(1f, AirlineIcons.luminance(0xFFFFFFFF.toInt()), 1e-4f)
        assertEquals(0f, AirlineIcons.luminance(0xFF000000.toInt()), 1e-4f)
        assertEquals(0.2126f, AirlineIcons.luminance(0xFFFF0000.toInt()), 1e-4f) // pure red
    }
}
