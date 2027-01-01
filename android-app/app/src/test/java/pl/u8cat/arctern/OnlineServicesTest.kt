package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.ui.screens.jetPhotosUrl
import pl.u8cat.arctern.util.AircraftLookup
import pl.u8cat.arctern.util.Flightera
import pl.u8cat.arctern.util.FlightFields
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Planespotters
import java.time.Instant

/** The online lookups' answers as Arctern reads them. All aircraft, flights and people here are made up. */
class OnlineServicesTest {

    private fun utc(s: String) = Instant.parse(s).toEpochMilli()

    @Test
    fun `aircraft lookups are adsbdb or Flightera, never both`() {
        assertEquals(setOf(Online.Service.FLIGHTERA), Online.rivals(Online.Service.ADSBDB))
        assertEquals(setOf(Online.Service.ADSBDB), Online.rivals(Online.Service.FLIGHTERA))
        assertTrue(Online.rivals(Online.Service.AIRCRAFT_PHOTOS).isEmpty())
        assertTrue(Online.Service.FLIGHTERA.needsKey)
    }

    @Test
    fun `a model is named in full from its maker and type`() {
        assertEquals("Airbus A320-214", AircraftLookup.modelName("Airbus", "A320 214"))
        assertEquals("Boeing 777-3F6ER", AircraftLookup.modelName("Boeing", "777 3F6ER"))
        assertEquals("Airbus A320-214", AircraftLookup.modelName("Airbus", "A320-214"))
        assertEquals("Embraer ERJ 190-100 STD", AircraftLookup.modelName("Embraer", "ERJ 190-100 STD"))
        assertEquals("Airbus A320", AircraftLookup.modelName("Airbus", "Airbus A320"))
        assertEquals("", AircraftLookup.modelName("Airbus", ""))
    }

    @Test
    fun `adsbdb gives the model, type, Mode S, owner and its country`() {
        val json = """{"response":{"aircraft":{"type":"A320 214","icao_type":"a320","manufacturer":"Airbus","mode_s":"a1b2c3",
            "registration":"N123AB","registered_owner_country_iso_name":"US","registered_owner_country_name":"United States",
            "registered_owner_operator_flag_code":"EXA","registered_owner":"Example Air","url_photo":null,"url_photo_thumbnail":null}}}"""
        val found = AircraftLookup.parseAdsbdb(json)!!
        assertEquals(
            AircraftLookup.Found(model = "Airbus A320-214", typeCode = "A320", modeS = "A1B2C3", airline = "Example Air",
                airlineCode = "EXA", country = "United States"),
            found,
        )
        assertNull(AircraftLookup.parseAdsbdb("""{"response":"unknown aircraft"}"""))
    }

    @Test
    fun `Flightera gives the serial number and the first flight as the build date`() {
        val json = """{"reg":"N123AB","hex":"a1b2c3","model":"A320","model_spec":"A320-214","manufacturer":"Airbus",
            "model_family":"A320","first_flight":"2007-11-15T00:00:00Z","msn":"1234","airline":"EX","seat_config":{"Y":180},
            "is_cargo":false}"""
        assertEquals(
            AircraftLookup.Found(model = "Airbus A320-214", typeCode = "A320", serialNumber = "1234", built = "2007-11-15",
                modeS = "A1B2C3", airlineCode = "EX", seats = "Y180"),
            AircraftLookup.parseFlightera(json),
        )
    }

    @Test
    fun `seats are kept by cabin, front to back`() {
        assertEquals("F8 C78 W52 Y371", Aircraft.parseSeats("y371, c 78 / W52 F8"))
        assertEquals("C30 Y150", Aircraft.parseSeats("J30 Y150 W0"))
        assertEquals("", Aircraft.parseSeats("  "))
        assertNull(Aircraft.parseSeats("C30 C20"))
        assertNull(Aircraft.parseSeats("X12"))
        assertNull(Aircraft.parseSeats("30 business"))
        assertEquals(mapOf('C' to 30, 'Y' to 150), Aircraft.seatCounts("C30 Y150"))
        val json = """{"reg":"N123AB","model":"A320","seat_config":{"Y":150,"C":30,"W":0}}"""
        assertEquals("C30 Y150", AircraftLookup.parseFlightera(json)!!.seats)
    }

    @Test
    fun `Planespotters' first photo, at the larger size, with its page and photographer`() {
        val json = """{"photos":[{"id":"1","thumbnail":{"src":"https://t.example/1_t.jpg","size":{"width":200,"height":113}},
            "thumbnail_large":{"src":"https://t.example/1_280.jpg","size":{"width":498,"height":280}},
            "link":"https://www.planespotters.net/photo/1/n123ab?utm_source=api","photographer":"A. Spotter"}]}"""
        assertEquals(
            Planespotters.Photo("https://t.example/1_280.jpg", 498, 280, "https://www.planespotters.net/photo/1/n123ab?utm_source=api", "A. Spotter"),
            Planespotters.parse(json),
        )
        assertNull(Planespotters.parse("""{"photos":[]}"""))
    }

    @Test
    fun `JetPhotos is searched by the registration`() {
        assertEquals("https://www.jetphotos.com/registration/N123AB", jetPhotosUrl(" n123ab "))
    }

    private val stored = Flight(
        id = "f", flightDate = utc("2026-03-02T00:00:00Z"), flightNumber = "EX 123", departureIata = "AAA", arrivalIata = "BBB",
        depTerminal = "2", takeoffUtc = utc("2026-03-02T08:20:00Z"),
    )

    private val leg = Flightera.Leg(
        flightNumber = "EX123", departureIata = "AAA", departureIcao = "XAAA", arrivalIata = "BBB", arrivalIcao = "XBBB",
        departureTerminal = "Main(T2)", departureGate = "59", arrivalTerminal = "T1", arrivalGate = "T1", baggageBelt = "12",
        registration = "N123AB", model = "A320", airlineIata = "EX", airlineIcao = "EXA", airlineName = "Example Air",
        status = "landed", takeoff = utc("2026-03-02T08:21:46Z"), landing = utc("2026-03-02T09:47:30Z"),
        gateOut = utc("2026-03-02T07:59:47Z"), gateOutQuality = "rough",
        gateIn = utc("2026-03-02T10:01:00Z"), gateInQuality = "measured",
    )

    @Test
    fun `a Flightera leg reads its times and places`() {
        val json = """[{"flnr":"EX123","date":"2026-03-02T00:00:00Z","departure_iata":"AAA","departure_icao":"XAAA",
            "arrival_iata":"BBB","arrival_icao":"XBBB","departure_terminal":"Main(T2)","departure_gate":"59","arrival_terminal":"T1",
            "arrival_gate":"T1","arrival_baggage":"12","reg":"n123ab","model":"A320","airline_iata":"EX","airline_icao":"EXA",
            "airline_name":"Example Air","status":"landed","takeoff_utc":"2026-03-02T08:21:46Z","landing_utc":"2026-03-02T09:47:30Z",
            "gate_departure_utc":"2026-03-02T07:59:47Z","gate_departure_quality":"rough","gate_arrival_utc":"2026-03-02T10:01:00Z",
            "gate_arrival_quality":"measured","codeshares":["EY456"]}]"""
        assertEquals(listOf(leg), Flightera.parseLegs(json))
        assertEquals("2026-03-02", Flightera.date(stored.flightDate))
        assertEquals(leg, Flightera.pick(listOf(leg.copy(departureIata = "CCC", departureIcao = "XCCC"), leg), stored))
        assertNull(Flightera.pick(listOf(leg.copy(arrivalIata = "CCC", arrivalIcao = "XCCC")), stored))
    }

    @Test
    fun `of one number flown twice, the leg nearest the planned departure`() {
        val planned = stored.copy(depUtc = utc("2026-03-02T08:00:00Z"))
        val early = leg.copy(gateOut = utc("2026-03-02T00:40:00Z"), takeoff = utc("2026-03-02T01:00:00Z"), landing = utc("2026-03-02T02:20:00Z"))
        assertEquals(leg, Flightera.pick(listOf(early, leg), planned))
        assertEquals(early, Flightera.pick(listOf(leg, early), planned.copy(depUtc = utc("2026-03-02T01:00:00Z"))))
        assertEquals(early, Flightera.pick(listOf(early, leg), stored)) // no planned time: Flightera's first
    }

    @Test
    fun `a flight with a stop under one number, logged as one, takes both legs`() {
        val through = stored.copy(arrivalIata = "CCC")
        val second = leg.copy(
            departureIata = "BBB", departureIcao = "XBBB", arrivalIata = "CCC", arrivalIcao = "XCCC", departureTerminal = "T1",
            departureGate = "4", arrivalTerminal = "T5", arrivalGate = "B7", baggageBelt = "3",
            gateOut = utc("2026-03-02T11:10:00Z"), takeoff = utc("2026-03-02T11:30:00Z"), landing = utc("2026-03-02T15:00:00Z"),
            gateIn = utc("2026-03-02T15:12:00Z"),
        )
        val other = leg.copy(departureIata = "BBB", departureIcao = "XBBB", arrivalIata = "DDD", arrivalIcao = "XDDD")
        val one = Flightera.pick(listOf(other, second, leg), through)!!
        assertEquals(listOf("AAA", "CCC"), listOf(one.departureIata, one.arrivalIata))
        assertEquals(leg.takeoff, one.takeoff) // the first leg's departure
        assertEquals("Main(T2)", one.departureTerminal)
        assertEquals(second.landing, one.landing) // the last leg's arrival
        assertEquals(listOf("T5", "B7", "3"), listOf(one.arrivalTerminal, one.arrivalGate, one.baggageBelt))
        assertEquals("N123AB", one.registration) // the same aircraft on both legs
        assertEquals("", Flightera.pick(listOf(leg, second.copy(registration = "N999ZZ")), through)!!.registration)
        // Each leg on its own still matches its own flight.
        assertEquals(second, Flightera.pick(listOf(leg, second), stored.copy(departureIata = "BBB", arrivalIata = "CCC")))
        // A second leg that leaves before the first arrives doesn't follow it.
        assertNull(Flightera.pick(listOf(leg, second.copy(gateOut = utc("2026-03-02T09:00:00Z"))), through))
    }

    @Test
    fun `Flightera's values fill the gaps, and differing ones are proposed`() {
        // Flight numbers as Flightera has them: no zeros before the number.
        assertEquals("LH400", Flightera.code("LH 0400"))
        assertEquals("BAW5A", Flightera.code("baw005a"))
        assertEquals("LH0", Flightera.code("LH000"))
        val found = Flightera.found(stored, leg)
        // The rough gate-out is left out and said so; a gate that is really a terminal is dropped.
        assertNull(found.flight.actualDepUtc)
        assertEquals(listOf("Flightera's gate-out time is a rough estimate, so it wasn't used."), found.notes)
        assertEquals("T2", found.flight.depTerminal)
        assertEquals("59", found.flight.depGate)
        assertEquals("", found.flight.arrGate)
        assertEquals("A320", found.flight.aircraftType)
        // Under the user's own number: no codeshare.
        assertEquals("", found.flight.operatingFlightNumber)

        val merge = Flightera.merge(stored, found.flight)
        // Terminal 2 is "T2"; the takeoff is within 3 minutes of the user's: both stay.
        assertEquals("2", merge.saved.depTerminal)
        assertEquals(stored.takeoffUtc, merge.saved.takeoffUtc)
        assertEquals(utc("2026-03-02T09:47:30Z"), merge.saved.landingUtc)
        assertEquals(utc("2026-03-02T10:01:00Z"), merge.saved.actualArrUtc)
        assertEquals("59", merge.saved.depGate)
        assertEquals("N123AB", merge.saved.registration)
        assertEquals("12", merge.saved.baggageBelt)
        assertEquals(merge.saved, merge.proposed)
        // What was filled in, value by value: the departure's gate, not its terminal, gate and runway.
        assertEquals(
            listOf("Landing", "Actual arrival", "Aircraft", "Registration", "Departure gate", "Arrival terminal", "Baggage belt"),
            Flightera.filled(stored, merge.saved),
        )
        assertTrue(Flightera.filled(merge.saved, merge.saved).isEmpty())

        // Values the user has that differ are only proposed.
        val mine = stored.copy(registration = "N123AC", takeoffUtc = utc("2026-03-02T08:40:00Z"))
        val other = Flightera.merge(mine, Flightera.found(mine, leg).flight)
        assertEquals("N123AC", other.saved.registration)
        assertEquals(mine.takeoffUtc, other.saved.takeoffUtc)
        assertEquals(
            setOf(FlightFields.Key.REGISTRATION, FlightFields.Key.TAKEOFF),
            FlightFields.conflicting(other.saved, other.proposed).map { it.key }.toSet(),
        )
    }

    @Test
    fun `only the rough gate times left out are named`() {
        val roughIn = leg.copy(gateOutQuality = "measured", gateInQuality = "rough")
        assertEquals(listOf("Flightera's gate-in time is a rough estimate, so it wasn't used."), Flightera.found(stored, roughIn).notes)
        assertEquals(
            listOf("Flightera's gate times for this flight are rough estimates, so they weren't used."),
            Flightera.found(stored, leg.copy(gateInQuality = "rough")).notes,
        )
        // None rough, or the rough one not given at all: nothing to say.
        assertTrue(Flightera.found(stored, leg.copy(gateOutQuality = "measured")).notes.isEmpty())
        assertTrue(Flightera.found(stored, leg.copy(gateOut = null)).notes.isEmpty())
    }

    @Test
    fun `a codeshare gets its operating flight, and status is only noted`() {
        val marketed = stored.copy(flightNumber = "EY456")
        val found = Flightera.found(marketed, leg.copy(status = "canc", deviation = "diverted", divertedTo = "CCC"))
        assertEquals("EX123", found.flight.operatingFlightNumber)
        assertEquals("EX", found.flight.operatingAirlineCode)
        assertEquals("Example Air", found.flight.operatingAirlineName)
        assertEquals(false, found.flight.cancelled)
        assertEquals("", found.flight.divertedTo)
        assertTrue(found.notes.contains("Flightera lists this flight as cancelled."))
        assertTrue(found.notes.contains("Flightera says it diverted to CCC."))
    }

    @Test
    fun `a time waiting for its zone and a known aircraft type are left alone`() {
        val waiting = stored.copy(takeoffUtc = null, takeoffLocal = 1_000L, aircraftType = "A20N")
        val found = Flightera.found(waiting, leg)
        assertNull(found.flight.takeoffUtc)
        assertEquals("A20N", found.flight.aircraftType)
    }

    @Test
    fun `Flightera's errors in words`() {
        val none = "Flightera has no flight EX123 on 2 Mar 2026."
        assertEquals(
            "Your Flightera plan doesn't cover this date. A free key covers the last 7 days.",
            Flightera.problem(400, """{"code":"date_out_of_range","status":400}""", none),
        )
        assertEquals("Your Flightera credits for this month are used up.", Flightera.problem(402, "", none))
        assertEquals(none, Flightera.problem(404, "", none))
        assertTrue(Flightera.problem(403, """{"code":"invalid_key"}""", none).contains("API key"))
    }

    @Test
    fun `Flightera's terminals and gates are cleaned up`() {
        assertEquals("T2", Flightera.terminal("Hongqiao(T2)"))
        assertEquals("1", Flightera.terminal(" 1 "))
        assertEquals("", Flightera.gate("T3", ""))
        assertEquals("", Flightera.gate("Terminal 2", ""))
        assertEquals("", Flightera.gate("B", "B"))
        assertEquals("C12", Flightera.gate("C12", "T2"))
    }
}
