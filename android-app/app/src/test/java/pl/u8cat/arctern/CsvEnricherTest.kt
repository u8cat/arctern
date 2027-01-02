package pl.u8cat.arctern

import pl.u8cat.arctern.data.Airline
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.Incoming
import pl.u8cat.arctern.data.LocalTimes
import pl.u8cat.arctern.data.Plane
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.screens.rankedSuggestions
import pl.u8cat.arctern.util.Csv
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Stats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvEnricherTest {

    private fun ref(): ReferenceData {
        val airports = mapOf(
            "LYS" to Airport("LYS", "LFLL", "Lyon Saint-Exupery Airport", "Lyon", "France", 45.7256, 5.0811, "Europe/Paris"),
            "TIA" to Airport("TIA", "LATI", "Tirana Intl", "Tirana", "Albania", 41.4147, 19.7206, "Europe/Tirane"),
            "LFLL" to Airport("LYS", "LFLL", "Lyon Saint-Exupery Airport", "Lyon", "France", 45.7256, 5.0811, "Europe/Paris"),
            "LATI" to Airport("TIA", "LATI", "Tirana Intl", "Tirana", "Albania", 41.4147, 19.7206, "Europe/Tirane"),
            "YUL" to Airport("YUL", "CYUL", "Montreal Trudeau", "Montreal", "Canada", 45.47, -73.74, "America/Toronto"),
        )
        val airlines = mapOf(
            "W6" to Airline("W6", "WZZ", "Wizz Air"),
            "WZZ" to Airline("W6", "WZZ", "Wizz Air"),
        )
        val planes = mapOf(
            "A21N" to Plane("321", "A21N", "Airbus A321neo"),
            "321" to Plane("321", "A21N", "Airbus A321neo"),
        )
        return ReferenceData(airports, airlines, planes)
    }

    @Test
    fun extractCode_handlesCombinedAirportStrings() {
        assertEquals("LYS", Csv.extractCode("LYON / LYON SAINT-EXUPERY (LYS/LFLL)"))
        assertEquals("TIA", Csv.extractCode("TIRANA / RINAS (TIA/LATI)"))
        assertEquals("YUL", Csv.extractCode("Montreal (YUL)"))
        assertEquals("LYS", Csv.extractCode("LYS · Lyon (France)"))
        assertEquals("GKA", Csv.extractCode("GKA/AYGA"))
        assertEquals("A21N", Csv.extractCode("A21N"))
        assertEquals("", Csv.extractCode(""))
    }

    @Test
    fun extractCode_handlesTwoLetterAirlineCodes() {
        assertEquals("AC", Csv.extractCode("AC", 2))
        assertEquals("W6", Csv.extractCode("W6", 2))
        assertEquals("LH", Csv.extractCode("LH", 2))
        assertEquals("", Csv.extractCode("Air Canada", 2))
        assertEquals("", Csv.extractCode("", 2))
    }

    @Test
    fun extractCode_formDropdownLabel_withTwoLetterAirline() {
        assertEquals("LH", Csv.extractCode("LH · Lufthansa", 2))
        assertEquals("W6", Csv.extractCode("W6 · Wizz Air", 2))
    }

    @Test
    fun rankedSuggestions_surfacesExactCodeBeforeSubstringMatches() {
        val suggestions = listOf(
            "LYS · Lyon (France)",
            "MRS · Marseille (France)",
            "NCE · Nice (France)",
            "TLS · Toulouse (France)",
            "FRA · Frankfurt (Germany)",
        )
        val result = rankedSuggestions(suggestions, "FRA")
        assertEquals("FRA · Frankfurt (Germany)", result.first())
    }

    @Test
    fun rankedSuggestions_codePrefixBeatsCountrySubstring() {
        val suggestions = listOf(
            "CDG · Paris (France)",
            "LYS · Lyon (France)",
            "FRA · Frankfurt (Germany)",
            "FRU · Bishkek (Kyrgyzstan)",
        )
        val result = rankedSuggestions(suggestions, "FR")
        assertEquals(listOf("FRA · Frankfurt (Germany)", "FRU · Bishkek (Kyrgyzstan)"), result.take(2))
        assertTrue("France airports should still be listed below the code matches", result.size > 2)
    }

    @Test
    fun parseFlights_twoLetterAirlineCode() {
        val csv = "Flight Date,Flight Number,Airline,From,To,Aircraft,Seat,Class,Notes,Distance\n" +
                "2024-05-27,AC801,AC,YUL,CDG,B789,14A,Business,,5900\n"
        val flights = Csv.parseFlights(csv)
        assertEquals(1, flights.size)
        assertEquals("AC", flights[0].airlineIata)
        assertEquals("YUL", flights[0].departureIata)
        assertEquals("CDG", flights[0].arrivalIata)
        assertEquals("B789", flights[0].aircraftType)
    }

    @Test
    fun parseFlights_extractsCodes_and_enrich_resolvesCoordinates() {
        val csv = "Flight Date,Flight Number,Airline,From,To,Aircraft,Seat,Class,Notes,Distance\n" +
                "2024-05-27,FH123,Wizz Air,LYON / LYON SAINT-EXUPERY (LYS/LFLL),TIRANA / RINAS (TIA/LATI),A21N,22A,Economy,hello,1200\n"

        val flights = Csv.parseFlights(csv)
        assertEquals(1, flights.size)
        assertEquals("LYS", flights[0].departureIata)
        assertEquals("TIA", flights[0].arrivalIata)
        assertEquals("A21N", flights[0].aircraftType)

        val enriched = Enricher.enrich(flights[0], ref())
        assertEquals("Lyon Saint-Exupery Airport", enriched.departureName)
        assertEquals("Tirana Intl", enriched.arrivalName)
        assertEquals("Wizz Air", enriched.airlineName)
        assertEquals("Airbus A321neo", enriched.aircraftName)
        assertTrue("distance should be positive", enriched.distance > 0)
        // No duration is kept: estimated from the distance where shown ("~").
        assertEquals(0, enriched.durationMinutes)
        assertTrue("duration should be estimated from distance", FlightTimes.duration(enriched)!!.let { it.estimated && it.minutes > 0 })
    }

    @Test
    fun parseDurationMinutes_handlesFormats() {
        assertEquals(150, Csv.parseDurationMinutes("2:30"))
        assertEquals(150, Csv.parseDurationMinutes("2:30:00"))
        assertEquals(150, Csv.parseDurationMinutes("2h 30m"))
        assertEquals(90, Csv.parseDurationMinutes("90"))
        assertEquals(0, Csv.parseDurationMinutes(""))
    }

    @Test
    fun normalizeCabinClass_mapsCodesToReadableNames() {
        assertEquals("Economy", Enricher.normalizeCabinClass("1"))
        assertEquals("Economy", Enricher.normalizeCabinClass("0"))
        assertEquals("Economy", Enricher.normalizeCabinClass("Y"))
        assertEquals("Economy", Enricher.normalizeCabinClass("economy"))
        assertEquals("Business", Enricher.normalizeCabinClass("B"))
        assertEquals("Business", Enricher.normalizeCabinClass("J"))
        assertEquals("First", Enricher.normalizeCabinClass("F"))
        assertEquals("Premium Economy", Enricher.normalizeCabinClass("PE"))
        assertEquals("", Enricher.normalizeCabinClass(""))
        assertEquals("MyClass", Enricher.normalizeCabinClass("MyClass"))
    }

    @Test
    fun seatPositions_countWindowMiddleAisle_inThatOrder() {
        val flights = listOf(
            Flight(id = "1", flightDate = 0L, seatNumber = "22A", seatType = "Aisle"),
            Flight(id = "2", flightDate = 0L, seatNumber = "22A", seatType = "Window"),
            Flight(id = "3", flightDate = 0L, seatNumber = "1C", seatType = "Aisle"),
            Flight(id = "4", flightDate = 0L, seatNumber = "9B"),
        )
        val seats = Stats.seatPositions(flights)
        assertEquals(listOf("Window" to 1, "Aisle" to 2), seats.map { it.label to it.count })
    }

    @Test
    fun topCabinClass_returnsMostFlown() {
        val flights = listOf(
            Flight(id = "1", flightDate = 0L, cabinClass = "Economy"),
            Flight(id = "2", flightDate = 0L, cabinClass = "Economy"),
            Flight(id = "3", flightDate = 0L, cabinClass = "Business"),
        )
        val top = Stats.topCabinClass(flights)
        assertEquals("Economy", top?.label)
        assertEquals(2, top?.count)
        assertEquals(null, Stats.topCabinClass(emptyList()))
    }

    @Test
    fun wideBodyCount_detectsNamesAndCodes() {
        val flights = listOf(
            Flight(id = "1", flightDate = 0L, aircraftName = "Airbus A380-800", aircraftType = ""),
            Flight(id = "2", flightDate = 0L, aircraftName = "Boeing 777-300ER", aircraftType = ""),
            Flight(id = "3", flightDate = 0L, aircraftName = "Airbus A320neo", aircraftType = ""),
            Flight(id = "4", flightDate = 0L, aircraftName = "", aircraftType = "A21N"),
            Flight(id = "5", flightDate = 0L, aircraftName = "", aircraftType = "B789"),
            Flight(id = "6", flightDate = 0L, aircraftName = "", aircraftType = "A388"),
            Flight(id = "7", flightDate = 0L, aircraftName = "", aircraftType = "E190"),
            Flight(id = "8", flightDate = 0L, aircraftName = "", aircraftType = "388"),
        )
        assertEquals(5, Stats.wideBodyCount(flights))
        assertEquals(listOf("1", "2", "5", "6", "8"), Stats.wideBodyFlights(flights).map { it.id })
    }

    @Test
    fun categoryFlightLists_matchTheirCounts() {
        val flights = (1..10).map {
            Flight(
                id = "$it", flightDate = 0L,
                depUtc = (when (it % 3) { 0 -> 6; 1 -> 23; else -> 12 }) * 3_600_000L, depUtcOffset = 0,
                cabinClass = if (it % 2 == 0) "Business" else "Economy",
                aircraftType = if (it <= 3) "A388" else "A320",
            )
        }
        assertEquals(Stats.earlyFlights(flights), Stats.earlyFlightList(flights).size)
        assertEquals(Stats.nightFlights(flights), Stats.nightFlightList(flights).size)
        assertEquals(5, Stats.flightsForCabinClass(flights, "Business").size)
        assertEquals(3, Stats.wideBodyFlights(flights).size)
        assertEquals(10, Stats.flightsForYear(flights, 1970).size)
    }

    @Test
    fun csvExportImport_roundTrip_preservesRegistrationTimesAndDuration() {
        val original = Flight(
            id = "1",
            flightDate = Format.parseIso("2026-09-01")!!,
            flightNumber = "LH400",
            airlineIata = "LH",
            departureIata = "FRA",
            arrivalIata = "JFK",
            aircraftType = "A333",
            registration = "D-AIKF",
            seatNumber = "14A",
            cabinClass = "Business",
            depUtc = Format.parseIso("2026-09-01")!! + (10 * 60 + 55) * 60_000L,
            arrUtc = Format.parseIso("2026-09-01")!! + (13 * 60 + 20) * 60_000L,
            distance = 6190.0,
        )
        val parsed = Csv.parseFlights(Csv.serialize(listOf(original))).single()
        assertEquals(original.flightDate, parsed.flightDate)
        assertEquals("D-AIKF", parsed.registration)
        assertEquals(original.depUtc, parsed.depUtc)
        assertEquals(original.arrUtc, parsed.arrUtc)
        assertEquals(6190.0, parsed.distance, 0.0)

        val enriched = Enricher.enrich(parsed, ref())
        assertEquals(145, FlightTimes.minutesBetween(enriched))
    }

    @Test
    fun parseFlightdiary_format_timesAndRegistration() {
        val csv = "Date,Flight number,From,To,Dep time,Arr time,Duration,Airline,Aircraft,Registration,Seat number,Flight class,Note\n" +
                "2021-12-23,AC876,Montreal (YUL/CYUL),Lyon (LYS/LFLL),21:30:00,11:00:00,07:30:00,Air Canada (AC/ACA),Airbus A330-300 (A333),C-GEG,,0,\n"
        val file = Csv.read(csv)
        assertEquals(1, file.flights.size)
        val f = file.flights[0]
        assertEquals("YUL", f.departureIata)
        assertEquals("LYS", f.arrivalIata)
        assertEquals("AC", f.airlineIata)
        assertEquals("A333", f.aircraftType)
        assertEquals("C-GEG", f.registration)
        // Local clocks, converted with the airports' zones as the flight comes in.
        val local = file.local.getValue(f.id)
        assertEquals(listOf(21, 30, 11, 0), listOf(local.depHour, local.depMinute, local.arrHour, local.arrMinute))
        assertEquals(450, f.durationMinutes)
        val (admitted, skipped) = Incoming.admitAll(file.flights, file.local, ref())
        assertEquals(0, skipped.flights)
        // 21:30 in Montreal (UTC−5) to 11:00 in Lyon (UTC+1): 7 h 30 m, as the file says; measured, so none is kept
        // once enriched (the import compares the file's with the times first).
        assertEquals(java.time.Instant.parse("2021-12-24T02:30:00Z").toEpochMilli(), admitted.single().depUtc)
        assertEquals(450, FlightTimes.minutesBetween(admitted.single()))
        assertEquals(450, admitted.single().durationMinutes)
        assertEquals(0, Enricher.enrich(admitted.single(), ref()).durationMinutes)
    }

    @Test
    fun parseFlightdiary_placeholdersForMissingAirlineAndAircraft() {
        val csv = "\nDate,Flight number,From,To,Dep time,Arr time,Duration,Airline,Aircraft,Registration,Seat number,Seat type,Flight class,Flight reason,Note,Dep_id,Arr_id,Airline_id,Aircraft_id\n" +
                "2024-03-01,W61234,Tirana / Tirana Intl (TIA/LATI),Lyon / Lyon Saint-Exupery (LYS/LFLL),10:55:00,13:20:00,02:25:00,Wizz Air (W6/WZZ),Airbus A321neo (A21N),,12A,1,1,1,,1,2,3,4\n" +
                "2024-03-02,,Lyon / Lyon Saint-Exupery (LYS/LFLL),Tirana / Tirana Intl (TIA/LATI),09:00:00,11:10:00,02:10:00, (/), (),,,0,1,4,,2,1,0,0\n"
        val flights = Csv.parseFlights(csv)
        assertEquals(2, flights.size)

        val missing = flights[1]
        assertEquals("", missing.airlineIata)
        assertEquals("", missing.airlineName)
        assertEquals("", missing.aircraftType)
        assertEquals("", missing.aircraftName)

        val enriched = flights.map { Enricher.enrich(it, ref()) }
        assertEquals("", enriched[1].airlineName)
        assertEquals("", enriched[1].aircraftName)
        assertEquals(listOf("Wizz Air"), Stats.topAirlines(enriched).map { it.label })
        assertEquals(listOf("Airbus A321neo"), Stats.topAircraft(enriched).map { it.label })
    }

    @Test
    fun midnight_isARealTime_notMissing() {
        // FR24 won't accept 00:00 (users enter 00:01 instead); Arctern must keep 00:00 as a real time.
        val csv = "Date,Flight number,From,To,Dep time,Arr time,Airline,Aircraft\n" +
                "2024-03-01,W61234,Tirana (TIA/LATI),Lyon (LYS/LFLL),00:00:00,02:25:00,Wizz Air (W6/WZZ),Airbus A321neo (A21N)\n" +
                "2024-03-02,W61235,Tirana (TIA/LATI),Lyon (LYS/LFLL),21:35:00,00:00:00,Wizz Air (W6/WZZ),Airbus A321neo (A21N)\n"
        val file = Csv.read(csv)
        val (depMidnight, arrMidnight) = Incoming.admitAll(file.flights, file.local, ref()).first.map { Enricher.enrich(it, ref()) }
        fun local(f: Flight, kind: FlightTimes.Kind) = FlightTimes.clock(f, kind, inUtc = false)!!.let { it.hour to it.minute }
        assertEquals(0 to 0, local(depMidnight, FlightTimes.Kind.SCHEDULED_DEPARTURE))
        assertEquals(0 to 0, local(arrMidnight, FlightTimes.Kind.SCHEDULED_ARRIVAL))
        assertEquals(145, FlightTimes.minutesBetween(depMidnight))
        assertEquals(145, FlightTimes.minutesBetween(arrMidnight)) // arrives at midnight the next day

        val (depAgain, arrAgain) = Csv.parseFlights(Csv.serialize(listOf(depMidnight, arrMidnight)))
        assertEquals(depMidnight.depUtc, depAgain.depUtc)
        assertEquals(arrMidnight.arrUtc, arrAgain.arrUtc)
    }

    @Test
    fun normalizeSeatTypeReasonAndClass_mapFlightradar24Codes() {
        assertEquals(listOf("", "Window", "Middle", "Aisle"), listOf("0", "1", "2", "3").map(Enricher::normalizeSeatType))
        assertEquals(listOf("Window", "Aisle", ""), listOf("W", "aisle", "").map(Enricher::normalizeSeatType))
        assertEquals(listOf("", "Leisure", "Business", "Crew", "Other"),
            listOf("0", "1", "2", "3", "4").map(Enricher::normalizeFlightReason))
        assertEquals(listOf("Leisure", "Crew"), listOf("leisure", "C").map(Enricher::normalizeFlightReason))
        assertEquals(listOf("Business", "First", "Premium Economy", "Private"),
            listOf("2", "3", "4", "5").map(Enricher::normalizeCabinClass))
    }

    @Test
    fun parseFlightdiary_seatTypeClassAndReason() {
        val csv = "Date,Flight number,From,To,Dep time,Arr time,Duration,Airline,Aircraft,Registration,Seat number,Seat type,Flight class,Flight reason,Note,Dep_id,Arr_id,Airline_id,Aircraft_id\n" +
                "2024-03-01,W61234,Tirana / Tirana Intl (TIA/LATI),Lyon / Lyon Saint-Exupery (LYS/LFLL),10:55:00,13:20:00,02:25:00,Wizz Air (W6/WZZ),Airbus A321neo (A21N),,3C,3,2,3,,1,2,3,4\n" +
                "2024-03-02,W61235,Lyon / Lyon Saint-Exupery (LYS/LFLL),Tirana / Tirana Intl (TIA/LATI),09:00:00,11:10:00,02:10:00,Wizz Air (W6/WZZ),Airbus A321neo (A21N),,,0,1,0,,2,1,3,4\n"
        val (set, unset) = Csv.parseFlights(csv).map { Enricher.enrich(it, ref()) }
        assertEquals("Aisle", set.seatType)
        assertEquals("Business", set.cabinClass)
        assertEquals("Crew", set.flightReason)
        assertEquals("", unset.seatType)
        assertEquals("Economy", unset.cabinClass)
        assertEquals("", unset.flightReason)
    }

    @Test
    fun csvExportImport_roundTrip_preservesSeatTypeAndReason() {
        val original = Flight(
            id = "1",
            flightDate = Format.parseIso("2026-09-01")!!,
            departureIata = "LYS",
            arrivalIata = "TIA",
            seatType = "Window",
            flightReason = "Business",
        )
        val parsed = Csv.parseFlights(Csv.serialize(listOf(original))).single()
        assertEquals("Window", parsed.seatType)
        assertEquals("Business", parsed.flightReason)
    }

    @Test
    fun enrich_cseries_becomesA220() {
        val ref = ReferenceData(
            mapOf(
                "CDG" to Airport("CDG", "LFPG", "Paris CDG", "Paris", "France", 49.0, 2.5, "Europe/Paris"),
                "JFK" to Airport("JFK", "KJFK", "New York JFK", "New York", "USA", 40.6, -73.8, "America/New_York"),
            ),
            emptyMap(),
            mapOf(
                "CS3" to Plane("CS3", "BCS3", "Bombardier CS300"),
                "BCS3" to Plane("CS3", "BCS3", "Bombardier CS300"),
                "CS1" to Plane("CS1", "BCS1", "Bombardier CS100"),
                "BCS1" to Plane("CS1", "BCS1", "Bombardier CS100"),
                "223" to Plane("223", "BCS3", "Airbus A220-300"),
            ),
        )
        val byName = Enricher.enrich(
            Flight(id = "1", flightDate = 0L, departureIata = "CDG", arrivalIata = "JFK", aircraftName = "Bombardier CS300"),
            ref,
        )
        assertEquals("Airbus A220-300", byName.aircraftName)
        assertEquals("BCS3", byName.aircraftType)

        val byCode = Enricher.enrich(Flight(id = "2", flightDate = 0L, aircraftType = "CS1"), ref)
        assertEquals("Airbus A220-100", byCode.aircraftName)
        assertEquals("BCS1", byCode.aircraftType)

        val byIcao = Enricher.enrich(Flight(id = "3", flightDate = 0L, aircraftType = "BCS3"), ref)
        assertEquals("Airbus A220-300", byIcao.aircraftName)
        assertEquals("BCS3", byIcao.aircraftType)

        val alreadyA220 = Enricher.enrich(Flight(id = "4", flightDate = 0L, aircraftType = "223"), ref)
        assertEquals("Airbus A220-300", alreadyA220.aircraftName)
        assertEquals("223", alreadyA220.aircraftType)
    }

    /** Local clocks [dh]:[dm] and [ah]:[am] on [date] between [dep] and [arr], converted ([LocalTimes.applyTo]); null when they can't be. */
    private fun localFlight(date: String, dh: Int, dm: Int, ah: Int, am: Int, dep: Airport, arr: Airport): Flight? =
        LocalTimes(depHour = dh, depMinute = dm, arrHour = ah, arrMinute = am)
            .applyTo(Flight(id = "x", flightDate = Format.parseIso(date)!!, departureIata = dep.iata, arrivalIata = arr.iata), dep, arr)

    @Test
    fun localTimes_useSeasonalDstOffsets() {
        val cdg = Airport("CDG", "LFPG", "Paris CDG", "Paris", "France", 49.0, 2.5, "Europe/Paris")
        val jfk = Airport("JFK", "KJFK", "New York JFK", "New York", "USA", 40.6, -73.8, "America/New_York")
        // 2026-03-14: US already on DST (UTC-4), France not yet (UTC+1) -> 7h15m
        assertEquals(435, localFlight("2026-03-14", 13, 35, 15, 50, cdg, jfk)?.let(FlightTimes::minutesBetween))
        // 2026-01-15: US UTC-5, France UTC+1 -> 8h15m
        assertEquals(495, localFlight("2026-01-15", 13, 35, 15, 50, cdg, jfk)?.let(FlightTimes::minutesBetween))
    }

    @Test
    fun localTimes_wrapToTheNextDay_withZones() {
        val cdg = Airport("CDG", "LFPG", "Paris CDG", "Paris", "France", 49.0, 2.5, "Europe/Paris")
        val tne = Airport("TNE", "LFPV", "Toulouse", "Toulouse", "France", 43.6, 1.36, "Europe/Paris")
        assertEquals(840, localFlight("2026-01-15", 21, 0, 11, 0, cdg, tne)?.let(FlightTimes::minutesBetween))
    }

    @Test
    fun localTimes_withoutZones_cantBeConverted() {
        val a = Airport("AAA", "AAAA", "A", "A", "A", 0.0, 0.0)
        val b = Airport("BBB", "BBBB", "B", "B", "B", 0.0, 0.0)
        assertNull(localFlight("1970-01-01", 13, 35, 15, 50, a, b))
    }

    @Test
    fun parseAirports_toleratesNullTimezoneFields() {
        val json = """[
            {"iata":"JFK","icao":"KJFK","name":"JFK","city":"New York","country":"USA","latitude":40.6,"longitude":-73.8,"timezone":-5.0,"tzDatabase":"America/New_York"},
            {"iata":"XXX","icao":"XXXX","name":"X","city":"X","country":"X","latitude":1.0,"longitude":2.0,"timezone":null,"tzDatabase":null},
            {"iata":"YYY","icao":"YYYY","name":"Y","city":"Y","country":"Y","latitude":3.0,"longitude":4.0}
        ]"""
        val airports = ReferenceData.parseAirports(json)
        assertEquals("America/New_York", airports["JFK"]?.tz)
        assertEquals(-5.0, airports["JFK"]?.tzOffset)
        assertEquals("", airports["XXX"]?.tz)
        assertEquals(null, airports["XXX"]?.tzOffset)
        assertEquals("", airports["YYY"]?.tz)
        assertEquals(null, airports["YYY"]?.tzOffset)
    }

    @Test
    fun exports_keepTextWithControlCharacters() {
        val notes = "Row 12\r\nwindow,\t\"quiet\"\rback\\slash \u0007"
        val f = Flight(id = "c", flightDate = Format.parseIso("2025-05-01")!!, departureIata = "LHR", arrivalIata = "SIN", notes = notes)
        // CSV: a carriage return alone ends a row unless the field is quoted.
        assertEquals(notes, Csv.parseFlights(Csv.serialize(listOf(f))).single().notes)
        // JSON: every control character escaped, so a JSON reader gets the text back.
        assertEquals(notes, org.json.JSONArray(Csv.toJson(listOf(f))).getJSONObject(0).getString("notes"))
    }

    @Test
    fun csv_byteOrderMark_headerNamesOnly_andUtcOffsets() {
        // A byte-order mark before the header is no part of its first cell.
        assertEquals(1, Csv.parseFlights("\uFEFFDate,From,To\n2025-01-01,LHR,SIN\n").size)
        // With a header, a column the file lacks stays empty: "From" isn't read as the flight number.
        val bare = Csv.parseFlights("Date,From,To\n2025-01-01,LHR,SIN\n").single()
        assertEquals("" to "", bare.flightNumber to bare.airlineName)
        assertEquals("XQ12", Csv.parseFlights("Date,Flight,From,To\n2025-01-01,XQ12,LHR,SIN\n").single().flightNumber)
        // A date and time with an offset is that instant, whatever the file's time mode.
        fun dep(cell: String) = Csv.parseFlights("Date,From,To,Departure time\n2025-01-01,LHR,SIN,$cell\n").single().depUtc
        val at0855 = java.time.Instant.parse("2025-01-01T08:55:00Z").toEpochMilli()
        assertEquals(at0855, dep("2025-01-01T10:55+02:00"))
        assertEquals(at0855, dep("2025-01-01 10:55:00 +0200"))
        assertEquals(at0855, dep("2025-01-01T05:55-03"))
        assertEquals(at0855, dep("2025-01-01T08:55Z"))
        // A 12-hour clock, with its date (a file in UTC).
        fun depUtc(cell: String) = Csv.parseFlights("Date,From,To,Departure time\n2025-01-01,LHR,SIN,$cell\n", timesAreUtc = true).single().depUtc
        val at2055 = java.time.Instant.parse("2025-01-01T20:55:00Z").toEpochMilli()
        assertEquals(at2055, depUtc("2025-01-01 08:55 PM"))
        assertEquals(at2055, depUtc("2025-01-01 20:55"))
        assertEquals(java.time.Instant.parse("2025-01-01T00:10:00Z").toEpochMilli(), depUtc("2025-01-01 12:10 a.m."))
        // Dates are a real yyyy-MM-dd at the start, or none: the row is skipped.
        assertEquals(null, Format.parseIso("2026-02-30"))
        assertEquals(null, Format.parseIso("05-27-2026"))
        assertEquals(null, Format.parseIso("2026-13-01"))
        assertEquals(Format.parseIso("2026-05-27"), Format.parseIso("2026-05-27 08:55"))
        assertEquals("2026-05-27", Format.iso(Format.parseIso("2026-05-27")!!))
        assertEquals(0, Csv.parseFlights("Date,From,To\n27-05-2026,LHR,SIN\n").size)
        // An airline known only by its ICAO code keeps it in the export: "(/LFH)" is read back.
        val icaoOnly = Csv.parseFlights("Date,From,To\n2025-01-01,LHR,SIN\n").single().copy(airlineIcao = "LFH")
        assertEquals("LFH", Csv.parseFlights(Csv.serialize(listOf(icaoOnly))).single().airlineIcao)
    }
}
