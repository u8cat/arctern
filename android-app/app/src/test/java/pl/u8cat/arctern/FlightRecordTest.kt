package pl.u8cat.arctern

import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LocalTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.util.Connections
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.FlightMerge
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Actual times, gates, terminals, runways, belt, booking, status, codeshare, and GPX/KML tracks. */
class FlightRecordTest {

    private fun day(iso: String) = Format.parseIso(iso)!!
    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private val cdg = Airport("CDG", "LFPG", "Charles de Gaulle", "Paris", "France", 49.0097, 2.5479, "Europe/Paris")
    private val jfk = Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.6398, -73.7789, "America/New_York")
    private val los = Airport("LOS", "DNMM", "Murtala Muhammed", "Lagos", "Nigeria", 6.58, 3.32) // no time zone yet
    private val ref = ReferenceData(listOf(cdg, jfk, los).associateBy { it.iata }, emptyMap(), emptyMap())

    private fun wall(iso: String, hour: Int, minute: Int) = FlightTimes.wall(day(iso), hour * 60 + minute)

    /** [f] with [local] times as a file or the form gives them, converted with its airports' zones as it comes in. */
    private fun local(f: Flight, local: LocalTimes, r: ReferenceData = ref): Flight = Incoming.admit(f, local, false, r).flight!!

    /** A CSV file's flights as an import takes them in ([Incoming.admitAll]), enriched. */
    private fun imported(csv: String): List<Flight> = Csv.read(csv).let { Incoming.admitAll(it.flights, it.local, ref).first }.map { Enricher.enrich(it, ref) }

    /** CDG 22:30 → JFK 00:55 local, scheduled; departs 50 min late, after midnight. Local dates and times as typed. */
    private fun lateNight() = local(
        Flight(id = "1", flightDate = day("2026-07-01"), departureIata = "CDG", arrivalIata = "JFK"),
        LocalTimes(
            depHour = 22, depMinute = 30, arrHour = 0, arrMinute = 55,
            actualDep = wall("2026-07-01", 23, 20), takeoff = wall("2026-07-01", 23, 41),
            landing = wall("2026-07-02", 1, 32), actualArr = wall("2026-07-02", 1, 44),
        ),
    )

    @Test
    fun localDatesAndTimes_convertWithTheAirportsZones_andDriveDuration() {
        val f = Enricher.enrich(lateNight(), ref)
        assertEquals(utc("2026-07-01T20:30:00Z"), f.depUtc)
        assertEquals(utc("2026-07-02T04:55:00Z"), f.arrUtc)
        assertEquals(utc("2026-07-01T21:20:00Z"), f.actualDepUtc)
        assertEquals(utc("2026-07-01T21:41:00Z"), f.takeoffUtc)
        assertEquals(utc("2026-07-02T05:32:00Z"), f.landingUtc)
        assertEquals(utc("2026-07-02T05:44:00Z"), f.actualArrUtc)
        assertEquals(day("2026-07-01"), f.flightDate) // the scheduled departure date
        assertEquals(50, FlightTimes.delayMinutes(f, departure = true))
        assertEquals(49, FlightTimes.delayMinutes(f, departure = false))
        assertEquals(504, FlightTimes.minutesBetween(f)) // actual gate to gate: 21:20 → 05:44 UTC
        assertEquals(0, f.durationMinutes) // measured: not kept
        assertEquals(21, FlightTimes.span(f.actualDepUtc, f.takeoffUtc))
        assertEquals(12, FlightTimes.span(f.landingUtc, f.actualArrUtc))
        assertEquals("23:20 · UTC+02:00", Format.timeDetail(f, FlightTimes.Kind.ACTUAL_DEPARTURE))
        assertEquals("01:44+1 · UTC−04:00", Format.timeDetail(f, FlightTimes.Kind.ACTUAL_ARRIVAL))
        assertEquals("23:20", Format.departureShort(f)) // lists show the actual departure
        assertEquals("50\u2006\u2060m late", Format.delay(50))
    }

    private val paris = java.time.ZoneId.of("Europe/Paris")
    private val newYork = java.time.ZoneId.of("America/New_York")

    /** Form clocks in FlightTimes.Kind order: scheduled dep, actual dep, takeoff, landing, scheduled arr, actual arr. */
    private fun clocks(vararg hhmm: String?) = hhmm.map { it?.let { t -> t.substringBefore(':').toInt() * 60 + t.substringAfter(':').toInt() } }

    @Test
    fun formDates_followTheFlightDateAndTheTimes() {
        val none = List<Long?>(6) { null }
        val dates = FlightTimes.formDates(day("2026-07-01"), clocks("22:30", "23:20", "23:41", "01:32", "00:55", "01:44"), none,
            inUtc = false, depZone = paris, arrZone = newYork)
        assertEquals(listOf("2026-07-01", "2026-07-01", "2026-07-01", "2026-07-02", "2026-07-02", "2026-07-02").map(::day), dates)
        // A departure just after midnight is the next day, not the day before.
        val late = FlightTimes.formDates(day("2026-07-01"), clocks("22:30", "00:15", "00:30", null, null, null), none, false, paris, newYork)
        assertEquals(listOf(day("2026-07-01"), day("2026-07-02"), day("2026-07-02"), null, null, null), late)
        // A picked date is kept, and the times after it follow it.
        val picked = FlightTimes.formDates(day("2026-07-01"), clocks("22:30", null, null, null, "00:55", "01:10"),
            listOf(null, null, null, null, day("2026-07-03"), null), false, paris, newYork)
        assertEquals(day("2026-07-03"), picked[4])
        assertEquals(day("2026-07-03"), picked[5])
    }

    @Test
    fun formDates_inUtc_putTheDepartureOnTheUtcDateOfTheLocalFlightDate() {
        // NRT 00:30 local on 2 March is 15:30 UTC on 1 March.
        val tokyo = java.time.ZoneId.of("Asia/Tokyo")
        val dates = FlightTimes.formDates(day("2026-03-02"), clocks("15:30", null, null, null, "23:00", null), List(6) { null },
            inUtc = true, depZone = tokyo, arrZone = java.time.ZoneId.of("Pacific/Honolulu"))
        assertEquals(day("2026-03-01"), dates[0])
        assertEquals(day("2026-03-01"), dates[4])
    }

    @Test
    fun utcEntry_placesAllTimesTheSameWay() {
        val placed = FlightTimes.placeUtc(day("2026-07-01"), FlightTimes.Clocks(
            schedDep = 20 * 60 + 30, schedArr = 4 * 60 + 55, actualDep = 21 * 60 + 20, actualArr = 5 * 60 + 44,
            takeoff = 21 * 60 + 41, landing = 5 * 60 + 32,
        ))
        assertEquals(utc("2026-07-02T04:55:00Z"), placed.schedArr)
        assertEquals(utc("2026-07-02T05:44:00Z"), placed.actualArr)
        assertEquals(utc("2026-07-02T05:32:00Z"), placed.landing)
    }

    @Test
    fun localTimes_atAnAirportWithoutItsZone_cantComeIn() {
        val f = Flight(id = "1", flightDate = day("2026-05-01"), departureIata = "LOS", arrivalIata = "CDG")
        val times = LocalTimes(depHour = 10, depMinute = 0, arrHour = 16, arrMinute = 30, actualDep = wall("2026-05-01", 10, 20))
        // No zone to convert them with: the flight stays out (no airport unknown, a time that can't be converted).
        val out = Incoming.admit(f, times, false, ref)
        assertNull(out.flight)
        assertEquals(emptyList<String>(), out.unknown)
        val lagos = ReferenceData(mapOf("LOS" to los.copy(tz = "Africa/Lagos"), "CDG" to cdg), emptyMap(), emptyMap())
        val converted = local(f, times, lagos)
        assertEquals(utc("2026-05-01T09:20:00Z"), converted.actualDepUtc)
        assertEquals("10:20 · UTC+01:00", Format.timeDetail(converted, FlightTimes.Kind.ACTUAL_DEPARTURE))
    }

    @Test
    fun csv_roundTripsEveryNewField() {
        val f = Enricher.enrich(lateNight().copy(
            depTerminal = "2E", depGate = "K41", depRunway = "26R", arrTerminal = "1", arrGate = "B22", arrRunway = "22L",
            baggageBelt = "5", bookingReference = "ABC123", divertedTo = "EWR", operatingAirlineCode = "DL",
            operatingFlightNumber = "DL8513", payments = listOf(Payment(4321.05, "CNY", date = day("2026-05-20"))),
        ), ref)
        val back = Enricher.enrich(Csv.parseFlights(Csv.serialize(listOf(f))).single(), ref)
        for (kind in FlightTimes.Kind.entries) assertEquals(kind.name, FlightTimes.utc(f, kind), FlightTimes.utc(back, kind))
        assertEquals(
            listOf("2E", "K41", "26R", "1", "B22", "22L", "5", "ABC123", "EWR", "DL", "DL8513"),
            listOf(back.depTerminal, back.depGate, back.depRunway, back.arrTerminal, back.arrGate, back.arrRunway,
                back.baggageBelt, back.bookingReference, back.divertedTo, back.operatingAirlineCode, back.operatingFlightNumber),
        )
        assertEquals(listOf(Payment(4321.05, "CNY", date = day("2026-05-20"))), back.payments)
        // The data source, kept apart from the notes; multi-line text survives the quoting.
        val sourced = f.copy(notes = "Window seat", dataSource = "Airline e-mail\nFlightera: \"takeoff 01:12\", landing 05:40")
        val sourcedBack = Csv.parseFlights(Csv.serialize(listOf(sourced))).single()
        assertEquals("Window seat", sourcedBack.notes)
        assertEquals(sourced.dataSource, sourcedBack.dataSource)
        val cancelled = Csv.parseFlights(Csv.serialize(listOf(f.copy(cancelled = true)))).single()
        assertTrue(cancelled.cancelled)
    }

    @Test
    fun import_readsPrices_withTheCurrencyInItsOwnColumnOrInTheAmount() {
        val csv = "Date,From,To,Fare,Currency\n2026-07-01,CDG,JFK,\"1,234.50\",usd\n2026-07-02,JFK,CDG,1234 EUR,\n" +
            "2026-07-03,CDG,JFK,,\n"
        val (a, b, none) = Csv.parseFlights(csv)
        assertEquals(listOf(Payment(1234.5, "USD")), a.payments)
        assertEquals(listOf(Payment(1234.0, "EUR")), b.payments)
        assertTrue(none.payments.isEmpty())
    }

    @Test
    fun prices_mergeAsAmountAndCurrencyTogether() {
        val f = lateNight()
        val priced = f.copy(payments = listOf(Payment(899.0, "CNY")))
        val price = FlightFields.all.single { it.key == FlightFields.Key.PRICE }
        assertTrue(price in FlightFields.conflicting(priced, f.copy(payments = listOf(Payment(899.0, "USD")))))
        assertTrue(price !in FlightFields.conflicting(priced, f))
        val filled = FlightFields.fillGaps(f, priced)
        assertEquals(listOf(Payment(899.0, "CNY")), filled.payments)
    }

    @Test
    fun import_readsFlightyStyleColumns() {
        val csv = "Date,From,To,Gate Departure (Scheduled),Gate Departure (Actual),Take off (Actual),Landing (Actual),Gate Arrival (Actual),Dep Terminal,Dep Gate,Arr Gate,PNR,Canceled\n" +
                "2026-07-01,CDG,JFK,22:30,23:20,23:41,01:32,01:44,2E,K41,B22,abc123,false\n"
        val f = imported(csv).single()
        assertEquals(utc("2026-07-01T21:20:00Z"), f.actualDepUtc)
        assertEquals(utc("2026-07-02T05:44:00Z"), f.actualArrUtc)
        assertEquals("K41", f.depGate)
        assertEquals("abc123", f.bookingReference)
        assertTrue(!f.cancelled)
    }

    @Test
    fun cancelledFlights_areNotChecked_andActualTimesAreUsed() {
        val a = Flight(id = "a", flightDate = 0L, departureIata = "CDG", arrivalIata = "JFK",
            depUtc = utc("2026-07-01T10:00:00Z"), arrUtc = utc("2026-07-01T18:00:00Z"))
        val rebooked = a.copy(id = "b", depUtc = utc("2026-07-01T12:00:00Z"), arrUtc = utc("2026-07-01T20:00:00Z"))
        assertEquals(Connections.Kind.OVERLAP, Connections.check(listOf(a, rebooked), ref)["a"]!!.single().kind)
        assertTrue(Connections.check(listOf(a.copy(cancelled = true), rebooked), ref).isEmpty())
        // Scheduled times are fine, but the delayed first flight overlaps the next one.
        val next = a.copy(id = "c", departureIata = "JFK", arrivalIata = "CDG", depUtc = utc("2026-07-01T20:00:00Z"), arrUtc = utc("2026-07-02T03:00:00Z"))
        val delayed = a.copy(actualDepUtc = utc("2026-07-01T13:00:00Z"), actualArrUtc = utc("2026-07-01T21:00:00Z"))
        assertTrue(Connections.check(listOf(a, next), ref).values.flatten().none { it.kind == Connections.Kind.OVERLAP })
        assertEquals(Connections.Kind.OVERLAP, Connections.check(listOf(delayed, next), ref)["c"]!!.single().kind)
    }

    @Test
    fun newFields_takePartInMergeConflicts() {
        val old = Flight(id = "a", flightDate = day("2026-07-01"), departureIata = "CDG", arrivalIata = "JFK",
            depUtc = utc("2026-07-01T20:30:00Z"), depGate = "K41", trackDistance = 5900.0)
        val new = old.copy(id = "x", depGate = "K43", baggageBelt = "5")
        val conflict = FlightMerge.plan(listOf(old), listOf(new)).conflicts.single()
        assertEquals(listOf(FlightFields.Key.DEPARTURE_INFO), conflict.fields.map { it.key })
        assertEquals("5", FlightMerge.keepExisting(old, new).baggageBelt)
        assertEquals(5900.0, FlightMerge.override(old, new).trackDistance!!, 0.0) // the track stays with the entry
    }

    @Test
    fun gpxAndKmlTracks_areRead_andTheirLengthBecomesTheDistance() {
        val gpx = """<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg>
            <trkpt lat="49.0097" lon="2.5479"><ele>119</ele></trkpt><trkpt lat="51.0" lon="-20.0"/><trkpt lat="40.6398" lon="-73.7789"/>
            </trkseg></trk></gpx>"""
        val points = Tracks.parse(gpx)
        assertEquals(3, points.size)
        val km = Tracks.lengthKm(points)
        val direct = Enricher.geodesicKm(cdg.lat, cdg.lon, jfk.lat, jfk.lon)
        assertTrue(km > direct)

        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Document><Placemark><Point><coordinates>2.5,49.0,0</coordinates></Point></Placemark>
            <Placemark><LineString><coordinates>2.5479,49.0097,0 -20.0,51.0,10000
            -73.7789,40.6398,0</coordinates></LineString></Placemark></Document></kml>"""
        assertEquals(points.map { it.lat to it.lon }, Tracks.parse(kml).map { it.lat to it.lon }) // the LineString wins over the lone Point
        val gx = """<kml xmlns:gx="http://www.google.com/kml/ext/2.2"><gx:Track><gx:coord>2.5479 49.0097 0</gx:coord><gx:coord>-73.7789 40.6398 0</gx:coord></gx:Track></kml>"""
        assertEquals(2, Tracks.parse(gx).size)
        val placemarks = """<kml><Placemark><Point><coordinates>2.5,49.0</coordinates></Point></Placemark><Placemark><Point><coordinates>-73.7,40.6</coordinates></Point></Placemark></kml>"""
        assertEquals(2, Tracks.parse(placemarks).size)
        assertTrue(Tracks.parse("not a track").isEmpty())
        assertTrue(Tracks.parse("""<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><trk><trkpt lat="1" lon="&x;"/></trk></gpx>""").isEmpty())
        assertEquals(points.map { it.lat to it.lon }, Tracks.decode(Tracks.encode(points)).map { it.lat to it.lon })

        val tracked = Enricher.enrich(Flight(id = "1", flightDate = 0L, departureIata = "CDG", arrivalIata = "JFK", trackDistance = km), ref)
        assertEquals(km, tracked.distance, 1e-9)
        val untracked = Enricher.enrich(tracked.copy(trackDistance = null), ref)
        assertEquals(direct, untracked.distance, 0.001)
    }

    @Test
    fun parseClock_acceptsCommonForms() {
        val parse = pl.u8cat.arctern.ui.screens.parseClock("10:55")
        assertEquals(655, parse)
        assertEquals(655, pl.u8cat.arctern.ui.screens.parseClock("1055"))
        assertEquals(595, pl.u8cat.arctern.ui.screens.parseClock("955"))
        assertNull(pl.u8cat.arctern.ui.screens.parseClock("25:00"))
        assertNull(pl.u8cat.arctern.ui.screens.parseClock(""))
    }

    @Test
    fun estimatedSchedule_isMarked_andHasNoDelay() {
        val f = Enricher.enrich(lateNight().copy(scheduledEstimated = true, actualDepUtc = null, takeoffUtc = null,
            landingUtc = null, actualArrUtc = null), ref)
        assertEquals("~22:30", Format.departureShort(f))
        assertEquals("22:30 · UTC+02:00 · estimated", Format.timeDetail(f, FlightTimes.Kind.SCHEDULED_DEPARTURE))
        assertTrue(Format.flightDuration(f).startsWith("~"))
        val actual = Enricher.enrich(lateNight().copy(scheduledEstimated = true), ref)
        assertNull(FlightTimes.delayMinutes(actual, departure = true)) // no delay against a guessed schedule
        assertEquals("23:20", Format.departureShort(actual))           // the actual time isn't an estimate
        // Overlapping by estimated times is still an error: no estimate can have the traveller on two flights.
        val next = Flight(id = "n", flightDate = day("2026-07-02"), departureIata = "JFK", arrivalIata = "CDG",
            depUtc = utc("2026-07-02T04:00:00Z"), arrUtc = utc("2026-07-02T11:00:00Z"))
        val issue = Connections.check(listOf(f, next), ref)["n"]!!.single()
        assertEquals(Connections.Kind.OVERLAP, issue.kind)
        assertEquals(Connections.Level.ERROR, issue.level)
        assertTrue(Csv.parseFlights(Csv.serialize(listOf(f))).single().scheduledEstimated)
    }

    @Test
    fun anExplicitArrivalDate_allowsFlightsLongerThanADay() {
        val plain = Flight(id = "1", flightDate = day("2026-07-01"), departureIata = "CDG", arrivalIata = "JFK")
        val auto = Enricher.enrich(local(plain, LocalTimes(depHour = 10, depMinute = 0, arrHour = 18, arrMinute = 0)), ref)
        assertEquals(utc("2026-07-01T22:00:00Z"), auto.arrUtc)
        val long = Enricher.enrich(local(plain, LocalTimes(depHour = 10, depMinute = 0, arrHour = 18, arrMinute = 0, arrDate = day("2026-07-02"))), ref)
        assertEquals(utc("2026-07-02T22:00:00Z"), long.arrUtc)
        assertEquals(38 * 60, FlightTimes.minutesBetween(long))
        assertEquals("18:00+1 · UTC\u221204:00", Format.timeDetail(long, FlightTimes.Kind.SCHEDULED_ARRIVAL))
        // UTC entry and CSV files with an arrival date column work the same way.
        val utcPlaced = FlightTimes.placeUtc(day("2026-07-01"), FlightTimes.Clocks(schedDep = 8 * 60, schedArr = 22 * 60, schedArrDays = 1))
        assertEquals(utc("2026-07-02T22:00:00Z"), utcPlaced.schedArr)
        val csv = "date,origin,destination,departure_time,arrival_time,arrival_date\n2026-07-01,CDG,JFK,10:00,18:00,2026-07-02\n"
        assertEquals(utc("2026-07-02T22:00:00Z"), imported(csv).single().arrUtc)
    }

    @Test
    fun aChosenArrivalDate_isKept_asTheTimesComeIn() {
        val lagos = ReferenceData(mapOf("LOS" to los.copy(tz = "Africa/Lagos"), "CDG" to cdg), emptyMap(), emptyMap())
        val f = Enricher.enrich(local(Flight(id = "1", flightDate = day("2026-05-01"), departureIata = "CDG", arrivalIata = "LOS"),
            LocalTimes(depHour = 22, depMinute = 0, arrHour = 6, arrMinute = 0, arrDate = day("2026-05-03")), lagos), lagos)
        assertEquals(utc("2026-05-03T05:00:00Z"), f.arrUtc)
        assertEquals("06:00+2 · UTC+01:00", Format.timeDetail(f, FlightTimes.Kind.SCHEDULED_ARRIVAL))
    }

    @Test
    fun theFlightDate_isTheSameInBothTimeModes_andDayMarkersCountFromIt() {
        // CDG 00:30 local on 2 July is 22:30 UTC on 1 July: the flight date stays 2 July.
        val f = Enricher.enrich(local(Flight(id = "1", flightDate = day("2026-07-02"), departureIata = "CDG", arrivalIata = "JFK"),
            LocalTimes(depHour = 0, depMinute = 30, arrHour = 2, arrMinute = 55)), ref)
        assertEquals(day("2026-07-02"), f.flightDate)
        assertEquals("00:30 · UTC+02:00", Format.timeDetail(f, FlightTimes.Kind.SCHEDULED_DEPARTURE))
        val inUtc = FlightTimes.clock(f, FlightTimes.Kind.SCHEDULED_DEPARTURE, inUtc = true)!!
        assertEquals(22 to 30, inUtc.hour to inUtc.minute)
        assertEquals(-1, inUtc.dayShift) // the day before the flight date
        assertEquals("22:30\u22121", Format.clock(inUtc))
    }

    @Test
    fun localCells_convertAsTheyComeIn_andFlightsWithUnknownAirportsAreSkipped() {
        // Cells marked "local" keep their dates and are converted with the airports' zones; every time is exported in UTC.
        val csv = "Date,From,To,Scheduled Dep Time (UTC),Actual Dep Time (UTC)\n" +
            "2026-05-01,CDG,JFK,2026-05-01 23:50 local,2026-05-02 00:40 local\n2026-05-01,ZZZ,JFK,2026-05-01 10:00,\n"
        val file = Csv.read(csv, timesAreUtc = true)
        val (inFile, skipped) = Incoming.admitAll(file.flights, file.local, ref)
        val f = Enricher.enrich(inFile.single(), ref)
        assertEquals(utc("2026-05-01T21:50:00Z"), f.depUtc)
        assertEquals(utc("2026-05-01T22:40:00Z"), f.actualDepUtc)
        assertEquals(day("2026-05-01"), f.flightDate)
        assertTrue(Csv.serialize(listOf(f)).contains("2026-05-01 22:40,"))
        assertEquals(Incoming.Skipped(1, listOf("ZZZ")), skipped)
    }

    @Test
    fun localDateTimeCells_keepTheirDate_onImport() {
        // The date column is the flight date, an anchor; local cells with a date keep theirs, the departure's too.
        val csv = "Date,From,To,Gate Departure (Scheduled),Gate Arrival (Scheduled),Gate Arrival (Actual)\n" +
            "2026-07-01,CDG,JFK,2026-07-02T00:30,2026-07-02T02:55,2026-07-03T01:10\n"
        val f = imported(csv).single()
        assertEquals(day("2026-07-01"), f.flightDate)
        assertEquals(utc("2026-07-01T22:30:00Z"), f.depUtc) // 00:30 on 2 July in Paris
        assertEquals(utc("2026-07-02T06:55:00Z"), f.arrUtc)
        assertEquals(utc("2026-07-03T05:10:00Z"), f.actualArrUtc) // a day late, as dated
    }

    @Test
    fun terminals_areComparedByName_howeverWritten() {
        val a = Flight(id = "a", flightDate = 0L, departureIata = "JFK", arrivalIata = "ORD",
            depTerminal = "Terminal 4", arrTerminal = "Evans Terminal")
        val sameNames = a.copy(id = "b", depTerminal = "T4", arrTerminal = "evans terminal")
        assertEquals(emptyList<FlightFields.Key>(), FlightFields.differing(a, sameNames).map { it.key })
        // Another name for the same terminal is still another value: the app can't know they're one place.
        val renamed = a.copy(id = "c", depTerminal = "4", arrTerminal = "North Terminal")
        assertEquals(listOf(FlightFields.Key.ARRIVAL_INFO), FlightFields.differing(a, renamed).map { it.key })
    }
}
