package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.ImportCheck
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportCheckTest {

    private val ref = ReferenceData(
        airports = listOf(
            Airport("ORD", "KORD", "O'Hare", "Chicago", "United States", 41.98, -87.90, "America/Chicago"),
            Airport("EWR", "KEWR", "Newark Liberty", "Newark", "United States", 40.69, -74.17, "America/New_York"),
        ).associateBy { it.iata },
        airlines = emptyMap(),
        planes = emptyMap(),
    )

    @Test
    fun durationColumn_thatDisagreesWithTheTimes_isReported() {
        // Times in UTC: 13:05 -> 15:22 is 2:17, but the file says 1:17 (as if they were Chicago/New York local times).
        val csv = "Date,Flight number,From,To,Dep time,Arr time,Duration\n" +
                "2025-05-14,XQ610,ORD,EWR,13:05:00,15:22:00,01:17:00\n" +
                "2025-05-16,XQ611,EWR,ORD,12:00:00,14:30:00,02:30:00\n"
        val parsed = Csv.parseFlights(csv, timesAreUtc = true)
        val enriched = parsed.map { Enricher.enrich(it, ref) }
        val m = ImportCheck.durationMismatches(parsed, enriched).single()
        assertEquals("XQ610", m.flight.flightNumber)
        assertEquals(77, m.fileMinutes)
        assertEquals(137, m.timesMinutes)
        assertEquals(137, FlightTimes.duration(m.flight)!!.minutes) // the times win
        assertEquals(0, m.flight.durationMinutes) // and the file's isn't kept
    }

    @Test
    fun durationColumn_isStillComparedAfterTheFlightsComeIn() {
        // As an import takes them in (airports known, local times converted): the file's duration is kept until enriched.
        val csv = "Date,Flight number,From,To,Dep time,Arr time,Duration\n2025-05-14,XQ610,ORD,EWR,08:05:00,11:22:00,01:17:00\n"
        val file = Csv.read(csv)
        val (admitted, skipped) = Incoming.admitAll(file.flights, file.local, ref)
        assertEquals(0, skipped.flights)
        assertEquals(77, admitted.single().durationMinutes)
        // 08:05 in Chicago (UTC−5) to 11:22 in Newark (UTC−4): 2 h 17 m.
        val m = ImportCheck.durationMismatches(admitted, admitted.map { Enricher.enrich(it, ref) }).single()
        assertEquals(77 to 137, m.fileMinutes to m.timesMinutes)
    }
}
