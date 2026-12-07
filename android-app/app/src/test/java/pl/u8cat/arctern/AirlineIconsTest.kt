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
}
