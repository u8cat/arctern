package pl.u8cat.arctern

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FlightMergeTest {

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun xq123(id: String, date: String, dep: String, arr: String) = Flight(
        id = id, flightDate = day(date), flightNumber = "XQ123", departureIata = "LHR", departureIcao = "EGLL",
        arrivalIata = "SIN", arrivalIcao = "WSSS", depUtc = utc(dep), arrUtc = utc(arr),
    )

    private val old = xq123("a", "2024-03-10", "2024-03-10T20:30:00Z", "2024-03-11T09:40:00Z")

    @Test
    fun reimportingTheSameFlights_mergesSilently_andKeepsIds() {
        val other = Flight(id = "b", flightDate = day("2024-03-20"), departureIata = "SIN", arrivalIata = "SYD")
        val plan = FlightMerge.plan(listOf(old, other), listOf(old.copy(id = "x"), other.copy(id = "y")))
        assertEquals(listOf("a", "b"), plan.merged.map { it.id })
        assertTrue(plan.conflicts.isEmpty())
        assertTrue(plan.added.isEmpty())
        assertEquals(mapOf("x" to "a", "y" to "b"), plan.matched) // so a backup's tracks can follow their flights
    }

    @Test
    fun valuesOnlyTheImportHas_areAddedWithoutAsking() {
        val plan = FlightMerge.plan(listOf(old), listOf(old.copy(id = "x", registration = "G-XQAA", seatNumber = "41K")))
        assertTrue(plan.conflicts.isEmpty())
        assertEquals("G-XQAA", plan.merged.single().registration)
        assertEquals("41K", plan.merged.single().seatNumber)
    }

    @Test
    fun differingValues_areAConflict_settledByTheUsersChoice() {
        val existing = old.copy(registration = "G-XQAA", notes = "Spring trip", confirmed = true)
        val imported = old.copy(id = "x", arrUtc = utc("2024-03-11T10:40:00Z"), registration = "G-XQAB", seatNumber = "41K")
        val conflict = FlightMerge.plan(listOf(existing), listOf(imported)).conflicts.single()
        assertEquals(listOf(FlightFields.Key.ARRIVAL, FlightFields.Key.REGISTRATION), conflict.fields.map { it.key })

        val kept = FlightMerge.keepExisting(existing, imported)
        assertEquals(existing.arrUtc, kept.arrUtc)
        assertEquals("G-XQAA", kept.registration)
        assertEquals("41K", kept.seatNumber) // only the import had it

        val overridden = FlightMerge.override(existing, imported)
        assertEquals("a", overridden.id)
        assertEquals(imported.arrUtc, overridden.arrUtc)
        assertEquals("G-XQAB", overridden.registration)
        assertEquals("Spring trip", overridden.notes) // only the existing entry had it
        assertTrue(overridden.confirmed)
        assertTrue(FlightMerge.override(existing.copy(grouped = true), imported.copy(grouped = false)).grouped) // the trip stays
        // A time with seconds (from a track) and the same time to the minute (an export) are no conflict.
        val withSeconds = existing.copy(arrUtc = utc("2024-03-11T10:40:00Z") + 23_000)
        assertTrue(FlightMerge.plan(listOf(withSeconds), listOf(withSeconds.copy(id = "y", arrUtc = utc("2024-03-11T10:40:00Z")))).conflicts.isEmpty())

        val chosen = FlightMerge.choose(existing, imported, setOf(FlightFields.Key.ARRIVAL))
        assertEquals(imported.arrUtc, chosen.arrUtc)
        assertEquals("G-XQAA", chosen.registration)
        assertEquals("", chosen.seatNumber) // not chosen
    }

    @Test
    fun noInferredCorrections_aDifferentDateIsAnotherFlight() {
        val dayBefore = xq123("x", "2024-03-09", "2024-03-09T20:30:00Z", "2024-03-10T09:40:00Z")
        val plan = FlightMerge.plan(listOf(old), listOf(dayBefore))
        assertEquals(listOf("x"), plan.added.map { it.id })
    }

    @Test
    fun sameRouteAndDay_butNoOverlap_isAnotherFlight() {
        val shuttle = { id: String, dep: String, arr: String ->
            Flight(id = id, flightDate = day("2024-05-01"), departureIata = "LGA", arrivalIata = "BOS", depUtc = utc(dep), arrUtc = utc(arr))
        }
        val morning = shuttle("m", "2024-05-01T11:00:00Z", "2024-05-01T12:15:00Z")
        val evening = shuttle("e", "2024-05-01T22:00:00Z", "2024-05-01T23:15:00Z")
        assertEquals(listOf("e"), FlightMerge.plan(listOf(morning), listOf(evening)).added.map { it.id })
    }

    @Test
    fun withoutTimes_sameRouteAndDateMayBeTheSameFlight() {
        val noTimes = Flight(id = "a", flightDate = day("2024-05-01"), departureIata = "LGA", arrivalIata = "BOS", flightNumber = "B6 1")
        val plan = FlightMerge.plan(listOf(noTimes), listOf(noTimes.copy(id = "x", flightNumber = "DL 2")))
        assertEquals(listOf(FlightFields.Key.FLIGHT_NUMBER), plan.conflicts.single().fields.map { it.key })
    }

    @Test
    fun differentRoutes_neverMatch() {
        assertTrue(!FlightMerge.matches(old, old.copy(id = "b", arrivalIata = "PEK", arrivalIcao = "ZBAA")))
    }
}
