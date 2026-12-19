package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Distances are geodesics on the WGS-84 ellipsoid. */
class GeodesicTest {

    private fun dms(d: Int, m: Int, s: Double) = (kotlin.math.abs(d) + m / 60.0 + s / 3600.0) * if (d < 0) -1 else 1

    @Test
    fun vincentysOwnExample_flindersPeakToBuninyong() {
        // Geoscience Australia's worked example: 54 972.271 m.
        val km = Enricher.geodesicKm(dms(-37, 57, 3.72030), dms(144, 25, 29.52440), dms(-37, 39, 10.15610), dms(143, 55, 35.38390))
        assertEquals(54.972271, km, 0.000005)
    }

    @Test
    fun knownLengthsOnTheEllipsoid() {
        assertEquals(111.3194908, Enricher.geodesicKm(0.0, 0.0, 0.0, 1.0), 1e-6) // one degree along the equator
        assertEquals(10001.965729, Enricher.geodesicKm(0.0, 0.0, 90.0, 0.0), 1e-5) // equator to pole
        assertEquals(0.0, Enricher.geodesicKm(51.47, -0.45, 51.47, -0.45), 0.0)
    }

    @Test
    fun nearlyAntipodalPoints_fallBackToASphere() {
        val km = Enricher.geodesicKm(0.0, 0.0, 0.5, 179.7)
        assertTrue(km.isFinite() && km > 19_900 && km < 20_050)
    }

    @Test
    fun enrich_recomputesTheDistanceFromTheAirports() {
        val jfk = Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.639751, -73.778925)
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.4706, -0.461941)
        val ref = ReferenceData(mapOf("JFK" to jfk, "LHR" to lhr), emptyMap(), emptyMap())
        val stale = Flight(id = "1", flightDate = 0L, departureIata = "JFK", arrivalIata = "LHR", distance = 5555.0)
        val f = Enricher.enrich(stale, ref)
        assertEquals(Enricher.geodesicKm(jfk.lat, jfk.lon, lhr.lat, lhr.lon), f.distance, 0.001)
        assertEquals(5554.5, f.distance, 2.0) // the spherical value was about 5,540 km
        assertEquals(f, Enricher.refreshDerived(f, ref))
        assertNull(Enricher.airportDistanceKm(jfk, lhr.copy(lat = 0.0, lon = 0.0)))
        // An ICAO code typed where the IATA code goes: the ICAO code, and the IATA code found from it.
        val both = ReferenceData(mapOf("JFK" to jfk, "KJFK" to jfk, "LHR" to lhr, "EGLL" to lhr), emptyMap(), emptyMap())
        val typed = Enricher.enrich(Flight(id = "2", flightDate = 0L, departureIata = "egll", arrivalIata = "JFK"), both)
        assertEquals("LHR" to "EGLL", typed.departureIata to typed.departureIcao)
    }

    @Test
    fun acrossTheDateLine_theShortWay_onTheEllipsoid() {
        assertEquals(2 * 111.3194908, Enricher.geodesicKm(0.0, 179.0, 0.0, -179.0), 1e-6)
        assertEquals(2 * 111.3194908, Enricher.geodesicKm(0.0, -179.0, 0.0, 179.0), 1e-6)
        // Honolulu to Tokyo Narita: the same whichever way the longitudes are written.
        assertEquals(Enricher.geodesicKm(21.32, -157.92, 35.76, 140.39 - 360), Enricher.geodesicKm(21.32, -157.92, 35.76, 140.39), 1e-6)
    }
}
