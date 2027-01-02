package pl.u8cat.arctern

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.Passport
import pl.u8cat.arctern.util.Stats

/** The passport's home airport: where the most time between flights was spent, not where most flights left. */
class HomeAirport018Test {
    private fun at(text: String) = Instant.parse(text).toEpochMilli()
    private fun day(text: String) = LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private var n = 0
    private fun flight(from: String, to: String, out: String, lands: String) =
        Flight(id = "h${n++}", flightDate = day(out.take(10)), departureIata = from, arrivalIata = to, depUtc = at(out), arrUtc = at(lands))

    private fun home(flights: List<Flight>, year: Int? = null, now: String = "2026-12-31T12:00:00Z"): String? {
        val taken = if (year == null) flights else flights.filter { Passport.year(it.flightDate) == year }
        return Passport.home(taken, null, year, at(now))
    }

    @Test
    fun aRoundTrip_isHomeWhereItStartedAndEnded_thoughEachEndHasOneDeparture() {
        val flights = listOf(
            flight("PEK", "LHR", "2026-03-01T01:00:00Z", "2026-03-01T12:00:00Z"),
            flight("LHR", "PEK", "2026-03-15T14:00:00Z", "2026-03-16T04:00:00Z"),
        )
        // 2 weeks in London, the rest of the year after the return at PEK.
        assertEquals("PEK", home(flights))
        assertEquals("PEK", home(flights, year = 2026))
    }

    @Test
    fun aHubConnectedThroughTwicePerTrip_isNotHome() {
        val flights = listOf(
            flight("LUX", "FRA", "2026-02-01T06:00:00Z", "2026-02-01T07:00:00Z"),
            flight("FRA", "JFK", "2026-02-01T09:00:00Z", "2026-02-01T18:00:00Z"),
            flight("JFK", "FRA", "2026-02-08T22:00:00Z", "2026-02-09T07:00:00Z"),
            flight("FRA", "LUX", "2026-02-09T09:00:00Z", "2026-02-09T10:00:00Z"),
            flight("LUX", "FRA", "2026-05-01T06:00:00Z", "2026-05-01T07:00:00Z"),
            flight("FRA", "SIN", "2026-05-01T09:00:00Z", "2026-05-02T03:00:00Z"),
            flight("SIN", "FRA", "2026-05-10T15:00:00Z", "2026-05-11T05:00:00Z"),
            flight("FRA", "LUX", "2026-05-11T07:00:00Z", "2026-05-11T08:00:00Z"),
        )
        // FRA has the most departures (4, LUX 2), but only hours between flights there.
        assertEquals(4, flights.count { it.departureIata == "FRA" })
        assertEquals("LUX", home(flights))
    }

    @Test
    fun afterAMove_homeFollowsWhereTheTimeIsSpent() {
        val flights = listOf(
            // Years at AMS, with short trips.
            flight("AMS", "BCN", "2023-04-01T08:00:00Z", "2023-04-01T10:00:00Z"),
            flight("BCN", "AMS", "2023-04-05T18:00:00Z", "2023-04-05T20:00:00Z"),
            flight("AMS", "LIS", "2024-06-01T08:00:00Z", "2024-06-01T11:00:00Z"),
            flight("LIS", "AMS", "2024-06-04T18:00:00Z", "2024-06-04T21:00:00Z"),
            // A move to Singapore on 2025-01-10, then a trip a few days back to AMS and another.
            flight("AMS", "SIN", "2025-01-10T10:00:00Z", "2025-01-11T06:00:00Z"),
            flight("SIN", "AMS", "2026-06-01T15:00:00Z", "2026-06-02T07:00:00Z"),
            flight("AMS", "SIN", "2026-06-06T10:00:00Z", "2026-06-07T06:00:00Z"),
        )
        // All time: from the start of 2023 to the move, ~24 months at AMS; by mid-2027, ~29 months at SIN since.
        assertEquals("SIN", home(flights, now = "2027-06-30T00:00:00Z"))
        // 2024 was spent at AMS; 2026 mostly at SIN, though it has as many departures from AMS.
        assertEquals("AMS", home(flights, year = 2024))
        assertEquals("SIN", home(flights, year = 2026))
    }

    @Test
    fun aTripByLand_splitsItsTimeBetweenItsEnds() {
        val flights = listOf(
            flight("WAW", "LHR", "2026-01-10T08:00:00Z", "2026-01-10T11:00:00Z"),
            // A train from London to Paris, then home from CDG 10 days later.
            flight("CDG", "WAW", "2026-01-20T08:00:00Z", "2026-01-20T10:00:00Z"),
        )
        val stays = Passport.stays(flights, Stats.AirportNames(flights), day("2026-01-01"), at("2026-03-01T00:00:00Z"))
        val day = 86_400_000L
        // Neither end has a stay of its own: nothing to go by, so half and half.
        assertEquals(stays["LHR"], stays["CDG"])
        assertEquals((stays["LHR"] ?: 0) + (stays["CDG"] ?: 0), at("2026-01-20T08:00:00Z") - at("2026-01-10T11:00:00Z"))
        assertEquals(true, (stays["WAW"] ?: 0) > 39 * day)
        assertEquals("WAW", home(flights, now = "2026-03-01T00:00:00Z"))
    }

    @Test
    fun aTripByLand_isSharedByItsEndsTimes_asTheRoundsSettle() {
        val h = 3_600_000L
        val d = 24 * h
        val t0 = at("2026-01-01T00:00:00Z")
        fun leg(from: String, to: String, out: Long, hours: Long) =
            Flight(id = "s${n++}", flightDate = out - Math.floorMod(out, d), departureIata = from, arrivalIata = to, depUtc = out, arrUtc = out + hours * h)
        val a = leg("ORD", "JFK", t0, 2)
        val b = leg("JFK", "BOS", a.arrUtc!! + 90 * d, 1) // 90 days at JFK
        val c = leg("BOS", "ORD", b.arrUtc!! + 10 * d, 2) // 10 days at BOS
        val e = leg("ORD", "BOS", c.arrUtc!! + 2 * h, 2)
        val f = leg("JFK", "ORD", e.arrUtc!! + 50 * d, 2) // landed at BOS, left from JFK 50 days later: by land
        val flights = listOf(a, b, c, e, f)
        val stays = Passport.stays(flights, Stats.AirportNames(flights), t0, f.arrUtc!!)
        // Shared 90 to 10, as the stays of their own are: 45 days at JFK, 5 at BOS (not 25 and 25).
        assertEquals(135.0, (stays["JFK"] ?: 0L).toDouble() / d, 0.001)
        assertEquals(15.0, (stays["BOS"] ?: 0L).toDouble() / d, 0.001)
        assertEquals(2.0 / 24, (stays["ORD"] ?: 0L).toDouble() / d, 1e-9)
    }

    @Test
    fun theSettledSplit_doesNotDependOnTheFirstRound_whenAnEndHasStaysOfItsOwn() {
        val h = 3_600_000L
        val d = 24 * h
        val t0 = at("2026-01-01T00:00:00Z")
        fun leg(from: String, to: String, out: Long) = Flight(id = "u${n++}", flightDate = out - Math.floorMod(out, d), departureIata = from, arrivalIata = to, depUtc = out, arrUtc = out + h)
        val a = leg("ORD", "JFK", t0)
        val b = leg("JFK", "BOS", a.arrUtc!! + 90 * d)
        val c = leg("BOS", "ORD", b.arrUtc!! + 10 * d)
        val e = leg("ORD", "BOS", c.arrUtc!! + h)
        val f = leg("JFK", "ORD", e.arrUtc!! + 50 * d) // by land from BOS to JFK
        val g = leg("ORD", "SEA", f.arrUtc!! + h)
        val k = leg("PDX", "ORD", g.arrUtc!! + 8 * d) // by land from SEA to PDX: neither has a stay of its own
        val flights = listOf(a, b, c, e, f, g, k)
        val waits = Passport.waits(flights, Stats.AirportNames(flights), t0, k.arrUtc!!)
        val land = waits.indices.filter { waits[it].at != waits[it].next }
        assertEquals(2, land.size)
        val usual = Passport.splits(waits)
        for (first in listOf(0.01, 0.3, 0.9, 0.999)) {
            val other = Passport.splits(waits, DoubleArray(waits.size) { first })
            // BOS to JFK settles at the same 10 % (10 days at BOS against 90 at JFK), whatever the first round said: to
            // within the rounds' minute (1e-4 of 50 days is 7 minutes).
            assertEquals(0.1, usual.share[land[0]], 1e-4)
            assertEquals(usual.share[land[0]], other.share[land[0]], 1e-4)
            // SEA to PDX has nothing to go by: it keeps whatever the first round gave it.
            assertEquals(first, other.share[land[1]], 1e-9)
        }
        assertEquals(0.5, usual.share[land[1]], 1e-9)
    }

    @Test
    fun staysAndTripsByLandMixed_settle_andNoTimeIsLostOrMadeUp() {
        val d = 86_400_000L
        val t0 = at("2025-01-01T00:00:00Z")
        // Stays at BCN, MAD, MAD, OPO; trips by land LIS → OPO, SVQ → VLC, BCN → LIS; then at MAD until now.
        val legs = listOf("MAD" to "BCN", "BCN" to "LIS", "OPO" to "MAD", "MAD" to "SVQ", "VLC" to "MAD", "MAD" to "BCN", "LIS" to "OPO", "OPO" to "MAD")
        val flights = legs.mapIndexed { i, (from, to) ->
            val out = t0 + i * 17 * d + (i % 3) * 5 * d
            Flight(id = "c$i", flightDate = out - Math.floorMod(out, d), departureIata = from, arrivalIata = to, depUtc = out, arrUtc = out + 7_200_000L)
        }
        val until = t0 + 400 * d
        val stays = Passport.stays(flights, Stats.AirportNames(flights), t0, until)
        // Every wait is shared in full, to the millisecond: from the first landing to now, less the time flying.
        val flying = flights.drop(1).sumOf { it.arrUtc!! - it.depUtc!! }
        assertEquals(until - flights.first().arrUtc!! - flying, stays.values.sum())
        // The rounds settle well before their cap.
        val rounds = Passport.splits(Passport.waits(flights, Stats.AirportNames(flights), t0, until)).rounds
        assertEquals(true, rounds in 2..50)
        // MAD, with the longest stays of its own, is home.
        assertEquals("MAD", Passport.home(flights, null, null, until))
    }

    @Test
    fun eachBookSharesItsTripsByItsOwnStays_notAllTimes() {
        val flights = listOf(
            flight("ZRH", "LIS", "2020-01-01T08:00:00Z", "2020-01-01T10:00:00Z"),
            flight("LIS", "ZRH", "2020-01-05T08:00:00Z", "2020-01-05T10:00:00Z"),
            // Five years at ZRH, then 2025: 90 days at GVA, a trip, and 181 days until the next flight leaves from ZRH.
            flight("ZRH", "GVA", "2025-01-01T08:00:00Z", "2025-01-01T10:00:00Z"),
            flight("GVA", "OSL", "2025-04-01T08:00:00Z", "2025-04-01T10:00:00Z"),
            flight("OSL", "GVA", "2025-04-03T08:00:00Z", "2025-04-03T10:00:00Z"),
            flight("ZRH", "ATH", "2025-10-01T08:00:00Z", "2025-10-01T10:00:00Z"),
            flight("ATH", "CPH", "2025-10-03T08:00:00Z", "2025-10-03T10:00:00Z"),
        )
        // All time ZRH, by years of stays; but 2025 has only its first 8 hours at ZRH, so 2025's trip by land goes to GVA.
        assertEquals("ZRH", home(flights, now = "2025-12-31T12:00:00Z"))
        assertEquals("GVA", home(flights, year = 2025, now = "2025-12-31T12:00:00Z"))
    }

    @Test
    fun aLandTravelRecorded_saysWhereTheTimeWent_insteadOfTheEstimate() {
        val flights = listOf(
            flight("WAW", "LHR", "2026-01-10T08:00:00Z", "2026-01-10T11:00:00Z"),
            flight("CDG", "WAW", "2026-01-20T08:00:00Z", "2026-01-20T10:00:00Z"),
        )
        // The train from London to Paris on 12 January, 09:00 to 12:30.
        fun land(id: String, from: String, out: String, to: String, arrives: String) =
            LandTravel(id, day(out.take(10)), departureIata = from, departureUtc = at(out), arrivalIata = to, arrivalUtc = at(arrives))
        val train = land("t", "LHR", "2026-01-12T09:00:00Z", "CDG", "2026-01-12T12:30:00Z")
        val names = Stats.AirportNames(flights)
        val stays = Passport.stays(flights, names, day("2026-01-01"), at("2026-03-01T00:00:00Z"), listOf(train))
        assertEquals(at("2026-01-12T09:00:00Z") - at("2026-01-10T11:00:00Z"), stays["LHR"])
        assertEquals(at("2026-01-20T08:00:00Z") - at("2026-01-12T12:30:00Z"), stays["CDG"])
        // A trip by land from home to Kraków and back: at KRK in between, not at WAW.
        val out = land("o", "WAW", "2026-02-01T08:00:00Z", "KRK", "2026-02-01T12:00:00Z")
        val back = land("b", "KRK", "2026-02-05T18:00:00Z", "WAW", "2026-02-05T22:00:00Z")
        val withTrip = Passport.stays(flights, names, day("2026-01-01"), at("2026-03-01T00:00:00Z"), listOf(train, out, back))
        assertEquals(at("2026-02-05T18:00:00Z") - at("2026-02-01T12:00:00Z"), withTrip["KRK"])
        assertEquals((stays["WAW"] ?: 0L) - (at("2026-02-05T22:00:00Z") - at("2026-02-01T08:00:00Z")), withTrip["WAW"])
        // In a book, only the year's land travels count (by their departure date).
        val book = Passport.Book.of(flights, emptyList(), null, TaxiTimes(), 2026, now = at("2026-03-01T00:00:00Z"), landTravels = listOf(train, out, back))
        assertEquals("WAW", book.home)
    }

    @Test
    fun aYearsPassport_goesByItsOwnFlightsOnly_soNoOtherYearChangesIt() {
        val y2024 = listOf(
            flight("AMS", "LIS", "2024-06-01T08:00:00Z", "2024-06-01T11:00:00Z"),
            flight("LIS", "AMS", "2024-06-04T18:00:00Z", "2024-06-04T21:00:00Z"),
        )
        val others = listOf(
            flight("LIS", "AMS", "2023-11-01T08:00:00Z", "2023-11-01T11:00:00Z"),
            flight("AMS", "SIN", "2025-01-10T10:00:00Z", "2025-01-11T06:00:00Z"),
            flight("SIN", "LIS", "2026-06-01T15:00:00Z", "2026-06-02T07:00:00Z"),
        )
        val now = at("2026-12-31T12:00:00Z")
        fun book(flights: List<Flight>) = Passport.Book.of(flights, emptyList(), null, TaxiTimes(), 2024, now = now)
        assertEquals("AMS", book(y2024).home)
        assertEquals(book(y2024).home, book(y2024 + others).home)
        // The year begins at its first flight's departure airport and ends at its last one's arrival airport.
        val stays = Passport.stays(y2024, Stats.AirportNames(y2024), day("2024-01-01"), day("2025-01-01"))
        assertEquals(day("2025-01-01") - at("2024-06-04T21:00:00Z") + at("2024-06-01T08:00:00Z") - day("2024-01-01"), stays["AMS"])
    }

    @Test
    fun theLeastSensibleStay_growsWithTheLandJourney() {
        // 1,000 km: 1,200 km by road at 100 km/h is 12 hours, at 1.1 hours of travel a day about 11 days.
        assertEquals(10.9, Passport.minimalStayDays(1000.0), 0.05)
        assertEquals(0.38, Passport.minimalStayDays(35.0), 0.01)
    }

    @Test
    fun anEndWithNoStayOfItsOwn_getsAtLeastItsLeastSensibleStay() {
        val muc = Airport("MUC", "EDDM", "Munich", "Munich", "Germany", 48.3538, 11.7861)
        val ham = Airport("HAM", "EDDH", "Hamburg", "Hamburg", "Germany", 53.6304, 9.9882)
        val ref = ReferenceData(mapOf("MUC" to muc, "HAM" to ham), emptyMap(), emptyMap())
        val flights = listOf(
            flight("HAM", "OSL", "2026-01-01T08:00:00Z", "2026-01-01T10:00:00Z"),
            flight("OSL", "HAM", "2026-01-05T08:00:00Z", "2026-01-05T10:00:00Z"),
            flight("HAM", "OSL", "2026-03-01T08:00:00Z", "2026-03-01T10:00:00Z"),
            // Landing at MUC, leaving 30 days later from HAM, 600 km away by land.
            flight("OSL", "MUC", "2026-03-05T08:00:00Z", "2026-03-05T10:00:00Z"),
            flight("HAM", "OSL", "2026-04-04T10:00:00Z", "2026-04-04T12:00:00Z"),
        )
        val names = Stats.AirportNames(flights)
        val until = at("2026-04-04T12:00:00Z")
        val day = 86_400_000.0
        val least = Passport.minimalStayDays(Enricher.geodesicKm(muc.lat, muc.lon, ham.lat, ham.lon))
        assertEquals(6.5, least, 0.2)
        // Without places, MUC has nothing to go by and HAM takes the whole month (to within the rounds' minute).
        assertEquals(true, (Passport.stays(flights, names, day("2026-01-01"), until)["MUC"] ?: 0L) < 60_000L)
        // With them, MUC first gets its least sensible stay, then a small share of the rest (HAM has far more of its own).
        val stays = Passport.stays(flights, names, day("2026-01-01"), until, emptyList(), ref)
        val atMuc = (stays["MUC"] ?: 0L) / day
        assertEquals(true, atMuc >= least - 1e-6 && atMuc < least + 4)
        // The month is all there, between the two.
        assertEquals(30.0, atMuc + ((stays["HAM"] ?: 0L) - (at("2026-03-01T08:00:00Z") - at("2026-01-05T10:00:00Z")) - (at("2026-01-01T08:00:00Z") - at("2026-01-01T00:00:00Z"))) / day, 1e-6)
    }

    @Test
    fun aWaitBetweenTwoAirportsOfACity_isAStayAtBoth_soAFarTripDoesNotTakeTheCitysTime() {
        val jfk = Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.6398, -73.7789)
        val ewr = Airport("EWR", "KEWR", "Newark", "Newark", "United States", 40.6925, -74.1687)
        val phl = Airport("PHL", "KPHL", "Philadelphia", "Philadelphia", "United States", 39.8719, -75.2411)
        val ref = ReferenceData(mapOf("JFK" to jfk, "EWR" to ewr, "PHL" to phl), emptyMap(), emptyMap())
        val flights = listOf(
            flight("LAX", "JFK", "2026-01-01T06:00:00Z", "2026-01-01T12:00:00Z"),
            // Home from JFK, away again from EWR 30 days later: 15 days at each, both New York.
            flight("EWR", "ORD", "2026-01-31T12:00:00Z", "2026-01-31T15:00:00Z"),
            flight("ORD", "PHL", "2026-02-02T12:00:00Z", "2026-02-02T14:00:00Z"),
            // Landed in Philadelphia, home by train, away from JFK 30 days later.
            flight("JFK", "LAX", "2026-03-04T14:00:00Z", "2026-03-04T20:00:00Z"),
        )
        val names = Stats.AirportNames(flights)
        val until = at("2026-03-04T20:00:00Z")
        val day = 86_400_000.0
        val stays = Passport.stays(flights, names, day("2026-01-01"), until, emptyList(), ref)
        // The same-city wait, half at each.
        assertEquals(15.0, (stays["EWR"] ?: 0L) / day, 1e-6)
        // PHL: its least sensible stay (150 km: 1.6 days), then a tenth of the rest (1.6 days against JFK's 15): about 4.4.
        // Without the same-city stays JFK would have none of its own, and PHL would take the month.
        assertEquals(4.4, (stays["PHL"] ?: 0L) / day, 0.2)
        assertEquals(true, (stays["JFK"] ?: 0L) / day > 40.0)
        assertEquals("JFK", Passport.home(flights, ref, 2026, until))
    }

    @Test
    fun aYearsBook_beginsAtItsFirstAirport_andPicksOnlyAmongItsAirports() {
        val flights = listOf(
            flight("OSL", "BKK", "2025-12-20T10:00:00Z", "2025-12-21T04:00:00Z"),
            // Back from Bangkok on 20 January: 2026 holds 19 days in Bangkok, then the rest of the year at OSL.
            flight("BKK", "OSL", "2026-01-20T10:00:00Z", "2026-01-20T22:00:00Z"),
        )
        assertEquals("OSL", home(flights, year = 2026))
        // 2025: before its first flight the traveler counts as at OSL from New Year, so OSL.
        assertEquals("OSL", home(flights, year = 2025))
    }

    @Test
    fun withoutAnyStay_itFallsBackToDepartures_thenTheLatest() {
        val one = listOf(flight("ZRH", "GVA", "2026-01-01T00:00:00Z", "2026-01-01T01:00:00Z"))
        // Leaving at New Year and now before the landing: no stay anywhere yet, so the one departure decides.
        assertEquals("ZRH", home(one, now = "2026-01-01T00:30:00Z"))
        assertNull(Passport.home(emptyList(), null, null, at("2026-12-31T12:00:00Z")))
    }

    @Test
    fun airportsMoreThanADegreeApartNorthToSouth_areNeverNearby() {
        // The home airport skips the geodesic for them: a degree of latitude is at least 110.57 km, at the equator.
        assertEquals(110.574, Enricher.geodesicKm(0.0, 0.0, 1.0, 0.0), 0.001)
        val rnd = java.util.Random(18)
        repeat(10_000) {
            val lat = -89.0 + 177.0 * rnd.nextDouble()
            val km = Enricher.geodesicKm(lat, 360.0 * rnd.nextDouble() - 180.0, lat + 1.0 + 1e-9, 360.0 * rnd.nextDouble() - 180.0)
            assertEquals(true, km > Passport.NEARBY_KM)
        }
    }

    @Test
    fun aLargeLogbooksHome_isAsWhenTheTimeAroundEachAirportIsWorkedOutAfresh() {
        // Made-up airports, 20 places of 3 each up to 1.2° off its middle north to south and 0.8° east to west: some
        // within 100 km of each other, some just more than a degree of latitude apart.
        val rnd = java.util.Random(18)
        val codes = List(60) { "Q" + "$it".padStart(2, '0') }
        val middles = List(20) { (110.0 * rnd.nextDouble() - 50.0) to (360.0 * rnd.nextDouble() - 180.0) }
        val ref = ReferenceData(codes.mapIndexed { i, code ->
            val (lat, lon) = middles[i / 3]
            code to Airport(code, "", code, code, "", lat + 1.2 * (2 * rnd.nextDouble() - 1), lon + 0.8 * (2 * rnd.nextDouble() - 1))
        }.toMap(), emptyMap(), emptyMap())
        var t = at("2025-01-01T06:00:00Z")
        var here = 0
        val flights = List(300) { i ->
            // Mostly on from where it landed; else from another airport of that place, or from anywhere (a trip by land).
            val from = when (rnd.nextInt(10)) { 0 -> here / 3 * 3 + rnd.nextInt(3); 1 -> rnd.nextInt(60); else -> here }
            here = rnd.nextInt(60)
            val out = t + (1 + rnd.nextInt(20 * 24)) * 3_600_000L
            t = out + 3 * 3_600_000L
            Flight(id = "q$i", flightDate = out - Math.floorMod(out, 86_400_000L), departureIata = codes[from], arrivalIata = codes[here], depUtc = out, arrUtc = t)
        }
        val now = at("2035-01-01T00:00:00Z")
        // As the home airport was picked before: each candidate's time around it summed again for every comparison.
        fun afresh(year: Int?): String? {
            val taken = if (year == null) flights else flights.filter { Passport.year(it.flightDate) == year }
            val names = Stats.AirportNames(taken)
            val from = day("${year ?: Passport.year(taken.minOf { FlightTimes.departureOrDate(it) })}-01-01")
            val until = minOf(now, year?.let { day("${it + 1}-01-01") } ?: Long.MAX_VALUE)
            val stay = Passport.stays(taken, names, from, until, emptyList(), ref)
            fun around(code: String): Long = stay.entries.sumOf { (c, ms) ->
                val a = ref.airport(code)!!
                val b = ref.airport(c)!!
                if (c == code || Enricher.geodesicKm(a.lat, a.lon, b.lat, b.lon) <= Passport.NEARBY_KM) ms else 0L
            }
            val departures = taken.groupingBy { names.departure(it) }.eachCount()
            val lastOut = taken.groupBy { names.departure(it) }.mapValues { (_, l) -> l.maxOf { FlightTimes.departureOrDate(it) } }
            return taken.flatMap { listOf(names.departure(it), names.arrival(it)) }.distinct()
                .maxWithOrNull(compareBy({ around(it) }, { stay[it] ?: 0L }, { departures[it] ?: 0 }, { lastOut[it] ?: Long.MIN_VALUE }))
        }
        val years = flights.map { Passport.year(it.flightDate) }.distinct()
        assertEquals(true, years.size > 3)
        for (year in years + listOf(null)) {
            val taken = if (year == null) flights else flights.filter { Passport.year(it.flightDate) == year }
            assertEquals("$year", afresh(year), Passport.home(taken, ref, year, now))
        }
    }
}
