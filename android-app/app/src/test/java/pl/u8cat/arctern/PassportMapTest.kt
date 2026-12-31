package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import pl.u8cat.arctern.util.PassportMap
import java.io.File

/** The passport's map: the land read from the bundled world map, routes as great circles split at 180°. */
class PassportMapTest {
    @Test
    fun theLand_isReadFromTheWorldMapsFirstTile() {
        val file = File("../../data/world-map/world.pmtiles") // the arctern-data submodule, as the build bundles it
        assumeTrue("the arctern-data submodule is checked out", file.exists())
        val rings = file.inputStream().buffered().use { PassportMap.readLand(it) }
        assertTrue(rings.size > 100)
        val all = rings.flatMap { it.asList() }
        assertTrue(all.size > 2_000)
        assertTrue(all.all { it in -0.1f..1.1f }) // fractions of the world, a tile's buffer aside
    }

    @Test
    fun aRouteAcross180_isSplitThere_andOthersAreOneLine() {
        // New York JFK to Tokyo Haneda, over Alaska: two lines, one at each edge of the map.
        val pacific = PassportMap.greatCircle(40.64, -73.78, 35.55, 139.78)
        assertEquals(2, pacific.size)
        assertTrue(pacific[0][pacific[0].size - 2] < 0.01f) // the first ends at the left edge
        assertTrue(pacific[1][0] > 0.99f) // the second starts at the right edge
        // New York to Los Angeles: one line, from x 0.295 to 0.172.
        val us = PassportMap.greatCircle(40.64, -73.78, 33.94, -118.41)
        assertEquals(1, us.size)
        assertEquals(PassportMap.x(-73.78), us[0][0], 1e-5f)
        assertEquals(PassportMap.x(-118.41), us[0][us[0].size - 2], 1e-5f)
        // Mercator: the equator halfway down, the north further up the further north.
        assertEquals(0.5f, PassportMap.y(0.0), 1e-6f)
        assertTrue(PassportMap.top < PassportMap.y(60.0) && PassportMap.bottom > PassportMap.y(-50.0))
    }
}
