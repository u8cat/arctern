package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.ui.map.SkyProjection
import pl.u8cat.arctern.ui.map.SkyView
import pl.u8cat.arctern.ui.map.StarCatalogue
import pl.u8cat.arctern.ui.map.siderealAngle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

class StarsTest {
    private val width = 1080f
    private val height = 2000f

    /** An equatorial direction at right ascension [ra] and declination [dec], radians. */
    private fun dir(ra: Double, dec: Double) = floatArrayOf((cos(dec) * cos(ra)).toFloat(), (cos(dec) * sin(ra)).toFloat(), sin(dec).toFloat())

    @Test
    fun siderealTime_atJ2000_is280Degrees() {
        // 2000-01-01 12:00 UTC.
        assertEquals(280.46061837, Math.toDegrees(siderealAngle(946_728_000_000L)), 1e-6)
    }

    @Test
    fun theStarStraightBeyondTheGlobe_isInTheMiddle_andNorthIsUp() {
        val sidereal = 1.0
        // Over latitude 0, longitude 0 the camera looks towards longitude 180°: right ascension = sidereal + 180°.
        val beyond = sidereal + Math.PI
        val p = SkyProjection(SkyView(0.0, 0.0, 0.0), sidereal, width, height)
        val middle = p.at(dir(beyond, 0.0), 0)!!
        assertEquals(width / 2, middle.x, 0.01f)
        assertEquals(height / 2, middle.y, 0.01f)
        assertTrue(p.at(dir(beyond, Math.toRadians(5.0)), 0)!!.y < height / 2) // north is up
        assertNull(p.at(dir(sidereal, 0.0), 0)) // behind the camera
        assertNull(p.at(dir(beyond, Math.toRadians(40.0)), 0)) // beyond the lens
        // Turned to bearing 90°, north is to the left.
        val turned = SkyProjection(SkyView(0.0, 0.0, 90.0), sidereal, width, height)
        assertTrue(turned.at(dir(beyond, Math.toRadians(5.0)), 0)!!.x < width / 2)
    }

    @Test
    fun theCatalogue_readsAsWritten() {
        val b = ByteBuffer.allocate(4 + 14).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putFloat(0.6f).putFloat(0.8f).putFloat(0f).putShort((-146).toShort())
        val c = StarCatalogue.read(b.array())
        assertEquals(1, c.size)
        assertEquals(-1.46f, c.magnitude[0], 1e-6f)
        assertEquals(0.8f, c.xyz[1], 1e-6f)
    }

    @Test
    fun theBuiltStarFile_startsWithSirius() {
        val built = File("build/generated/assets/fetchStars/map/stars.bin")
        if (!built.isFile) return // downloaded by the build's fetchStars
        val c = StarCatalogue.read(built.readBytes())
        assertTrue(c.size in 8000..10000)
        assertEquals(-1.44f, c.magnitude[0], 0.05f)
        // Sirius: right ascension 6 h 45 m, declination −16.7°.
        val sirius = dir(Math.toRadians(101.29), Math.toRadians(-16.72))
        for (k in 0..2) assertEquals(sirius[k], c.xyz[k], 0.01f)
        assertNotNull(c.magnitude.last())
    }
}
