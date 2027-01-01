package pl.u8cat.arctern

import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.Records
import pl.u8cat.arctern.util.Tracks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Import, CSV, track and record fixes from the 0.1.7 code review. */
class ImportReviewTest {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/import-review-test").apply { mkdirs() }

    private val noData = ReferenceData(emptyMap(), emptyMap(), emptyMap())

    private fun day(iso: String) = Format.parseIso(iso)!!

    @Test
    fun numbersThatArentFinite_areNotRead() {
        // A distance cell: "NaN", "Infinity" and "1e999" (too large for a double) are no distance.
        fun distance(cell: String) = Csv.parseFlights("Date,From,To,Distance\n2025-01-01,LHR,SIN,$cell\n").single().distance
        for (cell in listOf("NaN", "Infinity", "-Infinity", "1e999")) assertEquals(cell, 0.0, distance(cell), 0.0)
        assertEquals(1234.5, distance("1234.5"), 0.0)
        // A price of hundreds of digits is no price.
        assertTrue(Csv.read("Date,From,To,Price,Currency\n2025-01-01,LHR,SIN,1${"0".repeat(400)},EUR\n").flights.single().payments.isEmpty())
        // Percentages and breakdown amounts.
        for (text in listOf("NaN", "Infinity", "1e999", "-Infinity%")) assertNull(text, Payments.parsePercent(text))
        assertEquals(0.03, Payments.parsePercent("+3%")!!, 1e-12)
        val book = Payments.FileBook()
        assertTrue(Payments.parseBreakdown("Ticket NaN EUR; Ticket 1e999 EUR; Ticket Infinity EUR", book).isEmpty())
        val paid = Payments.parseBreakdown("Ticket 100 EUR (NaN%)", book).single()
        assertEquals(100.0 to 0.0, paid.amount to paid.adjustment)
        // The enricher never keeps a distance that isn't a finite number, nor such a track length.
        val broken = Flight(id = "n", flightDate = day("2025-01-01"), departureIata = "AAA", arrivalIata = "BBB", distance = Double.NaN)
        for (f in listOf(broken, broken.copy(distance = Double.POSITIVE_INFINITY), broken.copy(distance = 500.0, trackDistance = Double.NaN))) {
            val enriched = Enricher.enrich(f, noData)
            val refreshed = Enricher.refreshDerived(f, noData)
            for (e in listOf(enriched, refreshed)) {
                assertTrue(e.distance.isFinite())
                assertNull(e.trackDistance)
            }
        }
        assertEquals(500.0, Enricher.enrich(broken.copy(distance = 500.0, trackDistance = Double.NaN), noData).distance, 0.0)
        assertEquals(0.0, Enricher.enrich(broken, noData).distance, 0.0)
    }

    @Test
    fun durationCells_tooLargeOrNegative_areNoDuration() {
        assertEquals(150, Csv.parseDurationMinutes("2:30"))
        assertEquals(150, Csv.parseDurationMinutes("2h 30m"))
        assertEquals(90, Csv.parseDurationMinutes("90"))
        for (cell in listOf("99999999999999999999:00", "99999999999h", "5000000000m", "1e999", "NaN", "-5", "200:00")) {
            assertEquals(cell, 0, Csv.parseDurationMinutes(cell))
        }
        // A file with such a cell is read, not a crash.
        val f = Csv.parseFlights("Date,From,To,Duration\n2025-01-01,LHR,SIN,99999999999999999999:00\n").single()
        assertEquals(0, f.durationMinutes)
    }

    @Test
    fun aQuoteInsideAField_isText() {
        val rows = Csv.parse("Date,From,To,Notes\n2025-01-01,LHR,SIN,17\" screen\n2025-01-02,SIN,LHR,\"window, left\"\n")
        assertEquals(3, rows.size)
        assertEquals("17\" screen", rows[1][3])
        assertEquals("window, left", rows[2][3])
        // Quoted fields still work as before: doubled quotes inside, and spaces before the opening quote.
        assertEquals(listOf("say \"hi\"", "x"), Csv.parse("\"say \"\"hi\"\"\",x\n").single())
        assertEquals(listOf(" a, b", "c"), Csv.parse(" \"a, b\",c\n").single())
        // Every flight is read, the note as written.
        val flights = Csv.parseFlights("Date,From,To,Notes\n2025-01-01,LHR,SIN,17\" screen\n2025-01-02,SIN,LHR,aisle\n")
        assertEquals(listOf("17\" screen", "aisle"), flights.map { it.notes })
    }

    @Test
    fun recordTies_keepTheLatestFlight_whateverTheOrder() {
        fun flight(id: String, date: String) = Flight(
            id = id, flightDate = day(date), departureIata = "LHR", arrivalIata = "FRA", distance = 650.0, durationMinutes = 90,
            depUtcOffset = 0, arrUtcOffset = 60,
        )
        val older = flight("old", "2024-03-01")
        val newer = flight("new", "2025-03-01")
        for (flights in listOf(listOf(older, newer), listOf(newer, older))) {
            val r = Records.of(flights, null)
            assertEquals("new", r.longestDistance!!.flight.id)
            assertEquals("new", r.shortestDistance!!.flight.id)
            assertEquals("new", r.longestTime!!.flight.id)
            assertEquals("new", r.shortestTime!!.flight.id)
            assertEquals("new", r.mostTimeZones!!.flight.id)
        }
        // A real difference still wins over the date.
        val r = Records.of(listOf(older.copy(distance = 700.0), newer), null)
        assertEquals("old" to "new", r.longestDistance!!.flight.id to r.shortestDistance!!.flight.id)
    }

    @Test
    fun tracksWithADoctype_areRefused() {
        val gpx = """<gpx><trk><trkseg><trkpt lat="1" lon="1"/><trkpt lat="2" lon="2"/></trkseg></trk></gpx>"""
        assertEquals(2, Tracks.parse(gpx).size)
        assertTrue(Tracks.parse("""<?xml version="1.0"?><!DOCTYPE gpx>$gpx""").isEmpty())
        assertTrue(Tracks.parse("""<?xml version="1.0"?><!doctype gpx>$gpx""").isEmpty())
        // Entities that would expand into a huge text ("billion laughs").
        val laughs = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;">""" +
            """<!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">]><gpx><trk><name>&c;</name><trkseg><trkpt lat="1" lon="1"/><trkpt lat="2" lon="2"/></trkseg></trk></gpx>"""
        assertTrue(Tracks.parse(laughs).isEmpty())
    }

    @Test
    fun aBackupTrack_largerThanCanBeAttached_isNotRead() {
        runBlocking {
            val file = File.createTempFile("tracks", ".zip", scratch)
            try {
                val flights = listOf(Flight(id = "f-1", flightDate = day("2025-01-01"), departureIata = "LHR", arrivalIata = "SIN"),
                    Flight(id = "f-2", flightDate = day("2025-01-02"), departureIata = "SIN", arrivalIata = "LHR"))
                file.outputStream().use {
                    Backup.write(it, flights, listOf(
                        Backup.Track("f-1", "big.gpx") { "x".repeat((Tracks.MAX_FILE_BYTES + 1).toInt()) },
                        Backup.Track("f-2", "small.gpx") { "y".repeat(1000) },
                    ), "test")
                }
                Backup.open(file).use { archive ->
                    val (big, small) = archive.tracks
                    assertTrue(runCatching { big.text() }.exceptionOrNull() is Backup.Invalid)
                    assertEquals(1000, small.text().length)
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun shortAirlineNames_surviveTheCsv() {
        // 2 or 3 characters are a code; 4 or more a name, as the flight form reads them.
        assertEquals("", Csv.airlineCodeOf("Azul"))
        assertEquals("", Csv.airlineCodeOf("Jet2"))
        assertEquals("W6", Csv.airlineCodeOf("W6"))
        assertEquals("DLH", Csv.airlineCodeOf("dlh"))
        assertEquals("LS", Csv.airlineCodeOf("Jet2 (LS)"))
        assertEquals("AU", Csv.airlineCodeOf("AU · Aigle Azur (1946)"))
        val f = Flight(id = "a", flightDate = day("2025-01-01"), departureIata = "GRU", arrivalIata = "VCP",
            airlineName = "Azul", operatingAirlineName = "Jet2")
        val back = Csv.parseFlights(Csv.serialize(listOf(f))).single()
        assertEquals("Azul" to "", back.airlineName to back.airlineIata)
        assertEquals("Jet2" to "", back.operatingAirlineName to back.operatingAirlineCode)
        // Codes and Flightradar24's airline cells read as before.
        val coded = Csv.parseFlights("Date,From,To,Airline,Operating Airline\n2025-01-01,LHR,SIN,W6,DLH\n2025-01-02,SIN,LHR,Wizz Air (W6/WZZ),Lufthansa (LH/DLH)\n")
        assertEquals(listOf("W6", "W6"), coded.map { it.airlineIata })
        assertEquals(listOf("", "Wizz Air"), coded.map { it.airlineName })
        assertEquals(listOf("DLH", "LH"), coded.map { it.operatingAirlineCode })
    }
}
