package pl.u8cat.arctern

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.Tracks
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class BackupTest {

    /** Scratch files go in the build folder (the system temp folder may not be writable). */
    private val scratch = File("build/tmp/backup-test").apply { mkdirs() }

    /** Every field set to something other than its default. */
    private val full = Flight(
        id = "f-1", flightDate = 1_709_424_000_000L, flightNumber = "LH400", airlineIata = "LH", airlineIcao = "DLH",
        airlineName = "Lufthansa", departureIata = "FRA", departureIcao = "EDDF", departureName = "Frankfurt",
        departureCity = "Frankfurt", departureCountry = "Germany", arrivalIata = "JFK", arrivalIcao = "KJFK",
        arrivalName = "John F. Kennedy", arrivalCity = "New York", arrivalCountry = "United States", aircraftType = "A359",
        aircraftName = "Airbus A350-900", registration = "D-AIXA", seatNumber = "32K", cabinClass = "Economy",
        seatType = "Window", flightReason = "Other", notes = "line one\nline \"two\", with a comma; 航站楼",
        depHour = 10, depMinute = 5, arrHour = 15, arrMinute = 20,
        depUtc = 1_709_478_300_000L, arrUtc = 1_709_536_800_000L, depUtcOffset = 60, arrUtcOffset = -300,
        durationMinutes = 975, distance = 11462.5, confirmed = true,
        actualDepUtc = 1_709_478_060_000L, actualArrUtc = 1_709_534_280_000L, takeoffUtc = 1_709_479_020_000L,
        landingUtc = 1_709_533_260_000L, actualDepLocal = 601, actualArrLocal = 878, takeoffLocal = 617, landingLocal = 861,
        depTerminal = "Terminal 1", depGate = "Z25", depRunway = "25C", arrTerminal = "T1", arrGate = "7",
        arrRunway = "04L", baggageBelt = "12", bookingReference = "ABC123",
        cancelled = true, divertedTo = "BOS",
        operatingAirlineCode = "UA", operatingAirlineName = "United Airlines", operatingFlightNumber = "UA9001",
        trackDistance = 11500.123, scheduledEstimated = true, arrLocalDate = 1_709_510_400_000L, grouped = true,
        dataSource = "Airline e-mail; boarding pass", depLocalDate = 1_709_337_600_000L, aircraftId = 7,
        payments = listOf(
            Payment(1234.5, "CNY", method = 3, adjustment = -0.01, payee = Payee.TICKET_AIRLINE, date = 1_708_300_800_000L),
            Payment(-20.0, "CNY", item = Payment.Item.SEAT),
        ),
    )

    private val gpx = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>""" +
        """<trkpt lat="50.03" lon="8.56"><time>2024-03-03T09:52:00Z</time></trkpt>""" +
        """<trkpt lat="50.04" lon="8.55"><time>2024-03-03T09:53:00Z</time></trkpt></trkseg></trk></gpx>"""

    @Test
    fun everyFlightField_isInTheBackup() {
        // A field added to Flight later must be added to the backup too, or this fails.
        val fields = Flight::class.java.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(fields, Backup.flightToJson(full).keys().asSequence().toSet())
    }

    @Test
    fun aBackup_restoresFlightsAndTrackFiles_exactly() {
        runBlocking {
            val minimal = Flight(id = "f-2", flightDate = 0L)
            val file = File.createTempFile("backup", ".zip", scratch)
            try {
                file.outputStream().use { out ->
                    Backup.write(out, listOf(full, minimal), listOf(
                        Backup.Track("f-1", "LH400 track.gpx") { gpx },
                        Backup.Track("deleted-flight", "x.gpx") { error("not written: its flight isn't in the backup") },
                    ), "test")
                }
                Backup.open(file).use { archive ->
                    assertEquals(listOf(full, minimal), archive.flights)
                    val track = archive.tracks.single()
                    assertEquals("f-1", track.flightId)
                    assertEquals("LH400 track.gpx", track.name)
                    assertEquals(gpx, track.text())
                }
                ZipFile(file).use { zip -> assertNotNull(zip.getEntry(Backup.CSV)) }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun aBackup_keepsTheSettings_andOneWithoutThemHasNone() {
        runBlocking {
            val settings = JSONObject().put("units", JSONObject().put("distance", "MI").put("currency", "EUR"))
                .put("map", JSONObject().put("lineColor", "#60A5FA"))
            val file = File.createTempFile("backup", ".zip", scratch)
            try {
                file.outputStream().use { Backup.write(it, listOf(full), emptyList(), "test", settings = settings) }
                Backup.open(file).use { assertEquals(settings.toString(), it.settings.toString()) }
                file.outputStream().use { Backup.write(it, listOf(full), emptyList(), "test") }
                Backup.open(file).use { assertNull(it.settings) }
                // A backup with no payment methods or aircraft is still one that has them: it replaces the user's.
                Backup.open(file).use { assertTrue(it.hasBook) }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun aTrackWithoutItsFile_isWrittenAsAGpxOfItsPoints() {
        val points = listOf(Tracks.Point(50.033345, 8.570456), Tracks.Point(50.04, 8.55, 200.0, 1_709_479_020_000L))
        assertEquals(points, Tracks.parse(Backup.gpx("FRA & JFK <track>", points)))
    }

    @Test
    fun zips_areToldFromTextFiles() {
        assertTrue(Backup.isZip("PK\u0003\u0004rest".toByteArray()))
        assertFalse(Backup.isZip("Date,Flight".toByteArray()))
        assertFalse(Backup.isZip(ByteArray(2)))
    }

    @Test
    fun otherZips_andBackupsFromANewerVersion_areRefused() {
        fun zipWith(vararg entries: Pair<String, String>): File = File.createTempFile("other", ".zip", scratch).also { f ->
            ZipOutputStream(f.outputStream()).use { zip ->
                for ((name, text) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }
        val cases = listOf(
            zipWith("readme.txt" to "hello") to "isn't an Arctern backup",
            zipWith(Backup.MANIFEST to """{"format":"something-else"}""") to "isn't an Arctern backup",
            zipWith(Backup.MANIFEST to """{"format":"arctern-backup","version":99,"flights":[]}""") to "newer version",
            zipWith(Backup.MANIFEST to "not json") to "damaged",
        )
        for ((file, expected) in cases) {
            try {
                val e = assertThrows(Backup.Invalid::class.java) { Backup.open(file).close() }
                assertTrue(e.message!!, e.message!!.contains(expected))
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun anOversizedTrack_isNotRead() {
        runBlocking {
            val file = File.createTempFile("big", ".zip", scratch)
            try {
                file.outputStream().use { Backup.write(it, listOf(full), listOf(Backup.Track("f-1", "big.gpx") { "x".repeat(10_000) }), "test") }
                Backup.open(file, maxEntryBytes = 5_000).use { archive ->
                    assertTrue(runCatching { archive.tracks.single().text() }.exceptionOrNull() is Backup.Invalid)
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun theUsersAirlineIcons_areInTheBackup() {
        runBlocking {
            val file = File.createTempFile("icons", ".zip", scratch)
            try {
                val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
                file.outputStream().use {
                    val vector = """{"w":1,"h":1,"paths":[{"d":"M0 0L1 1Z","fill":"#000000"}]}""".toByteArray()
                    Backup.write(it, listOf(full), emptyList(), "test",
                        icons = listOf(Backup.Icon("DLH") { png }, Backup.Icon("CSN", "CSN.json") { vector }))
                }
                Backup.open(file).use { archive ->
                    val (icon, vectorIcon) = archive.icons
                    assertEquals("DLH", icon.key)
                    assertTrue(png.contentEquals(icon.png()))
                    assertEquals("airline-icons/CSN.json", vectorIcon.file) // a vector icon stays JSON
                }
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun anIconPack_holdsOnlyIcons_andCountsEachAirlineOnce() {
        val file = File.createTempFile("icons", ".zip", scratch)
        try {
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                fun entry(name: String, bytes: ByteArray) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(bytes); zip.closeEntry()
                }
                entry(Backup.MANIFEST, """{"format":"arctern-airline-icons","version":1,"airlineIcons":[
                    {"airline":"CSN","file":"airline-icons/CSN.png"},{"airline":"CZ","file":"airline-icons/CSN.png"},
                    {"airline":"DLH","file":"airline-icons/DLH.png"}],"flights":[{"id":"x"}]}""".toByteArray())
                entry("airline-icons/CSN.png", byteArrayOf(1, 2, 3))
                entry("airline-icons/DLH.png", byteArrayOf(4, 5, 6))
            }
            Backup.open(file).use { pack ->
                assertTrue(pack.iconsOnly)
                assertTrue(pack.flights.isEmpty()) // a pack never brings flights, whatever its manifest says
                assertEquals(listOf("CSN", "CZ", "DLH"), pack.icons.map { it.key })
                assertEquals(2, pack.iconAirlines)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun aSeatMapPackage_holdsOnlySeatMaps_readFromTheirFiles() {
        val map = SeatMap(
            main = SeatMap.Deck(370, 400, seats = listOf(SeatMap.Seat(1, 'A', 'Y', 10, 10, 50, 80), SeatMap.Seat(1, 'B', 'Y', 60, 10, 50, 80))),
            airline = "Example Air", name = "320A", typeCode = "A320",
        )
        val file = File.createTempFile("seatmaps", ".zip", scratch)
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun entry(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
                }
                entry(Backup.MANIFEST, """{"format":"arctern-seat-maps","version":1,"seatMaps":[
                    {"file":"seat-maps/xa-320a.json"},{"file":"seat-maps/xa-320a.json"},{"file":"seat-maps/gone.json"},
                    {"file":"seat-maps/damaged.json"},{"file":"seat-maps/big.json"}],
                    "flights":[{"id":"x","flightDate":1}],"airlineIcons":[{"airline":"XA","file":"seat-maps/xa-320a.json"}]}""")
                entry("seat-maps/xa-320a.json", SeatMaps.fileText(map, null))
                entry("seat-maps/damaged.json", """{"format":"arctern-seat-map","version":2}""")
                entry("seat-maps/big.json", " ".repeat(SeatMaps.MAX_FILE_BYTES.toInt() + 1))
            }
            Backup.open(file).use { pack ->
                assertTrue(pack.seatMapsOnly)
                assertTrue(pack.flights.isEmpty() && pack.icons.isEmpty() && pack.settings == null)
                assertEquals(3, pack.seatMapFiles) // each listed file once; one it lacks left out
                val read = pack.packMaps()
                assertEquals(listOf("Example Air 320A"), read.maps.map { it.label })
                assertEquals(listOf("1A", "1B"), read.maps.single().seats.map { it.label })
                assertEquals(2, read.unreadable)
            }
        } finally {
            file.delete()
        }
        for ((manifest, expected) in listOf(
            """{"format":"arctern-seat-maps","version":1,"seatMaps":[{"file":"seat-maps/gone.json"}]}""" to "has no seat maps",
            """{"format":"arctern-seat-maps","version":2,"seatMaps":[]}""" to "newer version",
        )) {
            val bad = File.createTempFile("seatmaps", ".zip", scratch)
            try {
                ZipOutputStream(bad.outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry(Backup.MANIFEST)); zip.write(manifest.toByteArray()); zip.closeEntry()
                }
                val e = assertThrows(Backup.Invalid::class.java) { Backup.open(bad).close() }
                assertTrue(e.message!!, e.message!!.contains(expected))
            } finally {
                bad.delete()
            }
        }
    }
}
