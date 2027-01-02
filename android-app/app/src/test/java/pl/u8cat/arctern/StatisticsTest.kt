package pl.u8cat.arctern

import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.Emissions
import pl.u8cat.arctern.util.ExchangeRates
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Milestones
import pl.u8cat.arctern.util.Money
import pl.u8cat.arctern.util.Records
import pl.u8cat.arctern.util.Stats
import pl.u8cat.arctern.util.TimeStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** Task 3 statistics: delays, time in the air, emissions, records, milestones, spending. Made-up flights only. */
class StatisticsTest {

    private fun utc(iso: String) = Instant.parse(iso).toEpochMilli()

    private fun flight(id: String, from: String, to: String, dep: String, arr: String, km: Double = 1000.0) = Flight(
        id = id, flightDate = Format.parseIso(dep.take(10))!!, departureIata = from, arrivalIata = to,
        depUtc = utc(dep), arrUtc = utc(arr), distance = km,
    )

    private val taxi = TaxiTimes(mapOf("JFK" to (28 to 10)))
    private val base = flight("a", "LHR", "JFK", "2025-03-01T10:00:00Z", "2025-03-01T18:00:00Z", 5555.0)

    @Test
    fun delay_isMeasuredAtTheGate_orEstimatedFromLandingPlusTaxiIn() {
        val exact = base.copy(actualArrUtc = utc("2025-03-01T18:25:00Z"), landingUtc = utc("2025-03-01T18:05:00Z"))
        assertEquals(TimeStats.Delay(exact, 25, estimated = false), TimeStats.arrivalDelay(exact, taxi))
        val landed = base.copy(landingUtc = utc("2025-03-01T18:05:00Z")) // + 10 min taxi at JFK
        assertEquals(TimeStats.Delay(landed, 15, estimated = true), TimeStats.arrivalDelay(landed, taxi))
        val otherAirport = base.copy(arrivalIata = "BOS", landingUtc = utc("2025-03-01T17:40:00Z")) // default 7 min
        assertEquals(-13, TimeStats.arrivalDelay(otherAirport, taxi)!!.minutes)
        assertNull(TimeStats.arrivalDelay(base, taxi)) // no actual time at all
        assertNull(TimeStats.arrivalDelay(exact.copy(scheduledEstimated = true), taxi))
        assertNull(TimeStats.arrivalDelay(exact.copy(divertedTo = "EWR"), taxi))
    }

    @Test
    fun delaySummary_countsEarlyAsZero_andUsesThe15MinuteRule() {
        val late = base.copy(id = "late", actualArrUtc = utc("2025-03-01T19:00:00Z")) // 60 late
        val bit = base.copy(id = "bit", actualArrUtc = utc("2025-03-01T18:14:00Z")) // 14 late: on time
        val early = base.copy(id = "early", actualArrUtc = utc("2025-03-01T17:40:00Z")) // 20 early
        val d = TimeStats.delays(listOf(late, bit, early, base), taxi)
        assertEquals(3, d.count)
        assertEquals(74, d.totalLateMinutes)
        assertEquals(74 / 3.0, d.averageLateMinutes, 1e-9)
        assertEquals(2, d.onTimeCount)
        assertEquals("late", d.worst!!.flight.id)
        assertEquals(20, d.earlyMinutes)
        assertEquals(listOf("late", "bit"), d.mostDelayed.map { it.flight.id })
    }

    @Test
    fun airTime_isTakeoffToLanding_orEstimatedWithTaxiTimes() {
        val measured = base.copy(takeoffUtc = utc("2025-03-01T10:20:00Z"), landingUtc = utc("2025-03-01T17:50:00Z"))
        assertEquals(TimeStats.AirTime(450, false), TimeStats.airTime(measured, taxi))
        // Scheduled 8 h gate to gate, less 15 min taxi out at LHR (default) and 10 in at JFK.
        assertEquals(TimeStats.AirTime(455, true), TimeStats.airTime(base, taxi))
        val onlyDuration = Flight(id = "d", flightDate = 0L, departureIata = "AAA", arrivalIata = "BBB", durationMinutes = 30)
        assertEquals(TimeStats.AirTime(15, true), TimeStats.airTime(onlyDuration, taxi)) // at least half the block
        val total = TimeStats.airTotal(listOf(measured, base, Flight(id = "x", flightDate = 0L)), taxi)
        assertEquals(905L, total.minutes)
        assertEquals(1, total.estimatedFlights)
        assertEquals(1, total.withoutTime)
    }

    @Test
    fun amounts_showTheCurrencysSign_andItsUsualDecimals() {
        assertEquals("US$1,000.00", Format.money(1000.0, "USD", sign = true))
        assertEquals("CN\u00A51,000.00", Format.money(1000.0, "CNY", sign = true))
        assertEquals("JP\u00A51,235", Format.money(1234.6, "JPY", sign = true)) // yen have no decimals
        assertEquals("CHF 1,000.00", Format.money(1000.0, "CHF", sign = true)) // no well-known sign: the code
        assertEquals("KWD 10.000", Format.money(10.0, "KWD"))
        assertEquals("EUR 860.00", Format.money(860.0, "EUR")) // without sign: the code, as on flight cards
    }

    @Test
    fun emissions_followTheDesnzFactors_byDistanceBandAndClass() {
        val short = Flight(id = "s", flightDate = 0L, distance = 1000.0, cabinClass = "Economy")
        val e = Emissions.of(short)!!
        assertEquals(73.44, e.co2, 1e-9)
        assertEquals(0.9, e.n2o, 1e-9)
        assertEquals(125.76, e.withNonCo2, 1e-9) // DESNZ's "with RF" total ≈ CO2 × 1.7 + CH4 + N2O
        assertEquals(e.co2 * 1.7 + e.ch4 + e.n2o, e.withNonCo2, 0.05)
        // The gases' own masses, back from CO2e with DESNZ's AR5 warming potentials (CH4 28, N2O 265).
        assertEquals(0.9 / 265, e.n2oMass, 1e-12)
        assertEquals(0.01 / 28, e.ch4Mass, 1e-12)
        assertEquals("3.40\u2006\u2060g", Format.mass(e.n2oMass, significant = 3))
        assertEquals("360\u2006\u2060mg", Format.mass(e.ch4Mass, significant = 2))
        assertEquals("57\u2006\u2060g", Format.mass(0.0567, significant = 2))
        assertEquals("1.2\u2006\u2060kg", Format.mass(1.234, significant = 2))
        assertEquals("120\u2006\u2060t", Format.mass(123_456.0, significant = 2))
        assertEquals(0.13395, Emissions.factor(300.0, "Business").co2, 0.0) // short hops: the domestic factor
        assertEquals(0.19795, Emissions.factor(8000.0, "Business").co2, 0.0)
        assertEquals(0.10922, Emissions.factor(8000.0, "Premium Economy").co2, 0.0)
        assertEquals(0.07344, Emissions.factor(2000.0, "Premium Economy").co2, 0.0) // short-haul has no premium factor
        assertEquals(0.08913, Emissions.factor(8000.0, "").co2, 0.0) // class unknown: average passenger
        assertNull(Emissions.of(short.copy(distance = 0.0)))
        assertEquals(2, Emissions.total(listOf(short, short.copy(id = "t"))).flights)
        // Along a track, the distance already is the route flown: DESNZ's 8% uplift comes off.
        val tracked = short.copy(distance = 1080.0, trackDistance = 1080.0)
        assertEquals(73.44, Emissions.of(tracked)!!.co2, 1e-9)
        // The band by the distance the factors apply to: 530 km along a track is 491 km as the crow flies, domestic.
        val near = short.copy(distance = 530.0, trackDistance = 530.0)
        assertEquals(Emissions.factor(490.0, short.cabinClass).co2 * 530.0 / 1.08, Emissions.of(near)!!.co2, 1e-9)
    }

    @Test
    fun records_timeZonesTheShortWay_andAirportsByLatitude() {
        val west = base.copy(depUtcOffset = 600, arrUtcOffset = -600) // UTC+10 → UTC−10: 4 h the short way
        assertEquals(4.0, Records.timeZonesCrossed(west)!!, 0.0)
        assertEquals(5.5, Records.timeZonesCrossed(base.copy(depUtcOffset = 0, arrUtcOffset = 330))!!, 0.0)
        val north = Airport("KEF", "BIKF", "Keflavik", "Reykjavik", "Iceland", 63.98, -22.6)
        val south = Airport("AKL", "NZAA", "Auckland", "Auckland", "New Zealand", -37.0, 174.8)
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.45)
        val ref = ReferenceData(listOf(north, south, lhr).associateBy { it.iata }, emptyMap(), emptyMap())
        val a = flight("1", "LHR", "KEF", "2025-01-01T10:00:00Z", "2025-01-01T13:00:00Z").copy(
            takeoffUtc = utc("2025-01-01T10:15:00Z"), landingUtc = utc("2025-01-01T13:00:00Z"))
        val b = flight("2", "LHR", "AKL", "2025-02-01T10:00:00Z", "2025-02-02T12:00:00Z", 18000.0)
        val r = Records.of(listOf(a, b), ref)
        assertEquals("KEF", r.northernmost!!.airport.iata)
        assertEquals("AKL", r.southernmost!!.airport.iata)
        assertEquals("2", r.longestDistance!!.flight.id)
        // Speeds estimated from accurate planned times count too: 26 h less both default taxi times (15 + 7 min).
        // Without a track, the route is taken as 8% longer than the airports' straight line, as for CO₂.
        assertEquals("2", r.fastest!!.flight.id)
        assertEquals(18000.0 * 1.08 / (1538 / 60.0), r.fastest!!.value, 1e-9)
        assertTrue(r.fastest!!.estimated)
        assertEquals("1", r.slowest!!.flight.id) // measured takeoff to landing, but no track: still an estimate
        assertEquals(1000.0 * 1.08 / (165 / 60.0), r.slowest!!.value, 1e-9)
        assertTrue(r.slowest!!.estimated)
        // With a track, its distance in the air, as measured.
        val tracked = Records.of(listOf(a.copy(trackDistance = 1050.0, distance = 1050.0)), ref).fastest!!
        assertEquals(1050.0 / (165 / 60.0), tracked.value, 1e-9)
        assertFalse(tracked.estimated)
    }

    @Test
    fun aFlightThatLeft_withOnlyItsPlannedArrival_isTimedByItsPlannedTimes() {
        // Planned 10:00–18:00 (8 h); left the gate at 12:00, its arrival not recorded. Whatever its age, an actual
        // departure never goes with a planned arrival: duration, speed and time in the air all go by the planned times.
        val f = base.copy(actualDepUtc = utc("2025-03-01T12:00:00Z"))
        assertEquals(8 * 60, FlightTimes.minutesBetween(f)) // not 6 h, from its actual departure
        assertEquals(TimeStats.Speed(5555.0 / (455 / 60.0), estimated = true), TimeStats.speed(f, taxi))
        assertEquals(TimeStats.AirTime(455, true), TimeStats.airTime(f, taxi))
        // Arrived at 19:00, its actual times: 7 h gate to gate, 6 h 35 m in the air (less 15 + 10 min taxi).
        val arrived = f.copy(actualArrUtc = utc("2025-03-01T19:00:00Z"))
        assertEquals(7 * 60, FlightTimes.minutesBetween(arrived))
        assertEquals(TimeStats.Speed(5555.0 / (395 / 60.0), estimated = true), TimeStats.speed(arrived, taxi))
        assertEquals(TimeStats.AirTime(395, true), TimeStats.airTime(arrived, taxi))
    }

    @Test
    fun speed_takeoffAndLanding_thenGateTimes_thenAccuratePlannedTimes() {
        fun kmh(minutes: Int) = 5555.0 / (minutes / 60.0)
        // Planned 10:00–18:00, less the taxi times (LHR the default 15 min out, JFK 10 min in): 7 h 35 m.
        assertEquals(TimeStats.Speed(kmh(455), estimated = true), TimeStats.speed(base, taxi))
        // Planned times that are only estimates give no speed…
        val guessed = base.copy(scheduledEstimated = true)
        assertNull(TimeStats.speed(guessed, taxi))
        // …but actual gate times do: 10:05 + 15 → 17:50 − 10.
        val gates = guessed.copy(actualDepUtc = utc("2025-03-01T10:05:00Z"), actualArrUtc = utc("2025-03-01T17:50:00Z"))
        assertEquals(TimeStats.Speed(kmh(440), estimated = true), TimeStats.speed(gates, taxi))
        // Takeoff and landing win, measured.
        val flown = gates.copy(takeoffUtc = utc("2025-03-01T10:30:00Z"), landingUtc = utc("2025-03-01T17:30:00Z"))
        assertEquals(TimeStats.Speed(kmh(420), estimated = false), TimeStats.speed(flown, taxi))
        // A takeoff alone never goes with the planned arrival: both planned, as durations pair times.
        assertEquals(TimeStats.Speed(kmh(455), estimated = true), TimeStats.speed(base.copy(takeoffUtc = utc("2025-03-01T10:30:00Z")), taxi))
        // With the gate arrival, the takeoff goes with it (10:30 → 17:50 − 10 min).
        val offAndIn = base.copy(takeoffUtc = utc("2025-03-01T10:30:00Z"), actualArrUtc = utc("2025-03-01T17:50:00Z"))
        assertEquals(TimeStats.Speed(kmh(430), estimated = true), TimeStats.speed(offAndIn, taxi))
        // A short hop whose taxi times outlast it: at least half the time gate to gate (20 min → 10 min).
        val hop = flight("h", "LHR", "LGW", "2025-03-01T10:00:00Z", "2025-03-01T10:20:00Z", 100.0)
        assertEquals(TimeStats.Speed(600.0, estimated = true), TimeStats.speed(hop, taxi))
        assertNull(TimeStats.speed(base.copy(cancelled = true), taxi))
        assertNull(TimeStats.speed(base.copy(divertedTo = "BOS"), taxi))
        assertNull(TimeStats.speed(base.copy(distance = 0.0), taxi))
    }

    @Test
    fun velocity_isTheDisplacementOverTheSameTimeInTheAir() {
        // 7 h 35 m in the air, as for the speed; 5,000 km straight from airport to airport.
        assertEquals(TimeStats.Speed(5000.0 / (455 / 60.0), estimated = true), TimeStats.speed(base, taxi, km = 5000.0))
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.45)
        val jfk = Airport("JFK", "KJFK", "John F. Kennedy", "New York", "United States", 40.64, -73.78)
        val ref = ReferenceData(listOf(lhr, jfk).associateBy { it.iata }, emptyMap(), emptyMap())
        val straight = Math.round(Enricher.geodesicKm(51.47, -0.45, 40.64, -73.78) * 1000) / 1000.0
        // The displacement is the airports' straight line, whatever distance a track gave the flight.
        assertEquals(straight, Enricher.displacementKm(base.copy(trackDistance = 5900.0, distance = 5900.0), ref)!!, 0.0)
        assertNull(Enricher.displacementKm(base.copy(arrivalIata = "XXX"), ref))
    }

    @Test
    fun milestones_firstsAndRoundNumbers_inTimeOrder() {
        val one = flight("1", "LHR", "FRA", "2025-01-01T08:00:00Z", "2025-01-01T09:30:00Z", 30_000.0)
            .copy(departureCountry = "United Kingdom", arrivalCountry = "Germany", registration = "D-AAAA", airlineName = "Air One")
        val two = flight("2", "FRA", "SIN", "2025-01-02T08:00:00Z", "2025-01-02T20:00:00Z", 10_300.0)
            .copy(departureCountry = "Germany", arrivalCountry = "Singapore", registration = "d-aaaa", airlineName = "Air One")
        val m = Milestones.of(listOf(two, one), ref = null)
        assertEquals(listOf("1st flight"), m.filter { it.flight.id == "1" }.map { it.text }) // only that, the first time
        val second = m.filter { it.flight.id == "2" }.map { it.text }
        assertTrue(second.contains("Flown once around the Earth"))
        assertTrue(second.contains("First time in Singapore"))
        assertTrue(second.contains("First time at SIN"))
        assertTrue(second.contains("On D-AAAA again (2nd time)"))
        assertFalse(second.any { it.startsWith("First flight with") }) // same airline as before
        // An end without a code is no airport: no "First time at ?".
        val noCode = flight("3", "SIN", "", "2025-01-03T08:00:00Z", "2025-01-03T10:00:00Z")
        assertFalse(Milestones.of(listOf(one, two, noCode), ref = null).any { it.text.startsWith("First time at ?") })
        val typed = Milestones.of(listOf(one, two.copy(aircraftName = "Airbus A350-900")), ref = null)
        assertTrue(typed.any { it.text == "First Airbus A350-900 flight" })
        // An ICAO code typed where the IATA code goes is the same airport as its IATA code.
        val icao = flight("4", "EGLL", "FRA", "2025-01-04T08:00:00Z", "2025-01-04T09:30:00Z").copy(departureIcao = "EGLL")
        val names = Stats.AirportNames(listOf(icao, one.copy(departureIcao = "EGLL")))
        assertEquals("LHR", names.departure(icao))
        assertEquals("21st", Milestones.ordinal(21))
        assertEquals("112th", Milestones.ordinal(112))
    }

    // Frankfurter's monthly averages (USD base): RUB not quoted after February 2022 here.
    private val rates = ExchangeRates.parse(
        "date,base,quote,rate\n" +
            "2022-02-01,USD,CNY,6.4000\n2022-02-01,USD,RUB,77.0\n2022-02-01,USD,EUR,0.8800\n" +
            "2025-02-01,USD,CNY,7.0000\n2025-02-01,USD,EUR,0.9600\n" +
            "2025-03-01,USD,CNY,7.2000\n2025-03-01,USD,EUR,0.9300\n"
    )!!

    @Test
    fun exchangeRates_areThoseOfTheMonth_orTheMonthBefore() {
        fun day(iso: String) = java.time.LocalDate.parse(iso).toEpochDay()
        assertEquals(7.2, rates.rate("CNY", day("2025-03-20"))!!, 0.0)
        assertEquals(7.0, rates.rate("cny", day("2025-02-28"))!!, 0.0)
        assertEquals(7.2, rates.rate("CNY", day("2025-04-10"))!!, 0.0) // after the last month: the latest
        val nextYear = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusYears(1).toEpochDay() // always in the future
        assertEquals(7.2, rates.rate("CNY", nextYear)!!, 0.0)
        assertNull(rates.rate("CNY", day("2020-01-01"))) // before the first
        assertNull(rates.rate("RUB", day("2025-03-04"))) // no longer quoted
        assertEquals(77.0, rates.rate("RUB", day("2022-02-14"))!!, 0.0)
        assertEquals(1.0, rates.rate("USD", day("1990-01-01"))!!, 0.0) // the base
        assertEquals(72.0, rates.convert(10.0, "USD", "CNY", day("2025-03-04"))!!, 1e-9)
        assertEquals(7.2 / 0.93, rates.convert(1.0, "EUR", "CNY", day("2025-03-04"))!!, 1e-9)
        assertNull(rates.convert(1.0, "XYZ", "CNY", day("2025-03-04")))
        assertNull(ExchangeRates.parse("Date,USD\n2025-03-04,1.05\n")) // not Frankfurter's format
        assertTrue(ExchangeRates.URL_HISTORY.startsWith("https://api.frankfurter.dev/v2/rates.csv?from=1999-01-01&group=month&base=USD&quotes="))
    }

    @Test
    fun spending_isPerTrip_convertedAtThePurchaseOrFlightDate() {
        // Bought in February (1 USD = 7.0 CNY); flown in March (7.2).
        val out = flight("a", "LHR", "FRA", "2025-03-04T08:00:00Z", "2025-03-04T09:30:00Z", 600.0)
            .copy(payments = listOf(Payment(100.0, "USD", date = Format.parseIso("2025-02-28"))))
        val on = flight("b", "FRA", "SIN", "2025-03-04T11:00:00Z", "2025-03-05T04:00:00Z", 10_000.0).copy(grouped = true)
        val home = flight("c", "SIN", "LHR", "2025-03-09T15:00:00Z", "2025-03-10T05:00:00Z", 10_900.0).copy(payments = listOf(Payment(760.0, "CNY")))
        val spend = Money.spend(listOf(out, on, home), "CNY", rates)!!
        assertEquals(2, spend.trips)
        assertEquals(mapOf("CNY" to 760.0, "USD" to 100.0), spend.byCurrency)
        assertEquals(1460.0, spend.total!!, 1e-9) // 100 USD at the purchase month's 7.0
        assertEquals(730.0, spend.perTrip!!, 1e-9)
        assertEquals(1460.0 / 21_500.0, spend.perKm!!, 1e-12) // the connection's distance counts with its trip
        assertTrue(spend.converted)
        val atFlightDate = Money.spend(listOf(out.copy(payments = listOf(Payment(100.0, "USD")))), "CNY", rates)!!
        assertEquals(720.0, atFlightDate.total!!, 1e-9)
        val noRates = Money.spend(listOf(out, home), "CNY", null)!!
        assertEquals(setOf("USD"), noRates.unconverted)
        assertEquals(760.0, noRates.total!!, 1e-9)
    }

    private fun asset(name: String) =
        listOf("src/main/assets/$name", "app/src/main/assets/$name").map { File(it) }.first { it.exists() }.readText()

    @Test
    fun bundledTables_load_andCoverEveryCountry() {
        val taxi = TaxiTimes.parse(asset("taxi-times.json"))
        assertTrue(taxi.known("JFK"))
        assertEquals(TaxiTimes.DEFAULT_OUT, taxi.outMinutes("ZZZ"))
        val continents = ReferenceData.parseContinents(asset("continents.json"))
        assertEquals("AS", continents["China"])
        assertEquals("NA", continents["Mexico"])
        val countries = ReferenceData.parseAirportsWithHistory(asset("airports.json")).first.values.map { it.country }.filter { it.isNotEmpty() }.toSet()
        assertEquals(emptySet<String>(), countries - continents.keys)
    }

    @Test
    fun flightsCountOnceTheyHaveLeft() {
        val now = utc("2025-03-01T10:30:00Z")
        assertTrue(FlightTimes.departedBy(base, now))
        assertFalse(FlightTimes.departedBy(base.copy(depUtc = utc("2025-03-01T11:00:00Z")), now))
        assertTrue(FlightTimes.departedBy(base.copy(depUtc = utc("2025-03-01T11:00:00Z"), actualDepUtc = utc("2025-03-01T10:25:00Z")), now))
        val dateOnly = Flight(id = "d", flightDate = Format.parseIso("2025-03-02")!!)
        assertFalse(FlightTimes.departedBy(dateOnly, now))
    }

    @Test
    fun breakdowns_scopeContinentsWeekdaysYears() {
        val lhr = Airport("LHR", "EGLL", "Heathrow", "London", "United Kingdom", 51.47, -0.45)
        val man = Airport("MAN", "EGCC", "Manchester", "Manchester", "United Kingdom", 53.35, -2.27)
        val fra = Airport("FRA", "EDDF", "Frankfurt", "Frankfurt", "Germany", 50.03, 8.56)
        val jfk = Airport("JFK", "KJFK", "Kennedy", "New York", "United States", 40.64, -73.78)
        val svo = Airport("SVO", "UUEE", "Sheremetyevo", "Moscow", "Russia", 55.97, 37.41)
        val ovb = Airport("OVB", "UNNT", "Tolmachevo", "Novosibirsk", "Russia", 55.01, 82.65)
        val continents = mapOf("United Kingdom" to "EU", "Germany" to "EU", "United States" to "NA", "Russia" to "EU")
        val ref = ReferenceData(listOf(lhr, man, fra, jfk, svo, ovb).associateBy { it.iata }, emptyMap(), emptyMap(), continents = continents)
        fun f(id: String, a: Airport, b: Airport, date: String) = Flight(id = id, flightDate = Format.parseIso(date)!!,
            departureIata = a.iata, arrivalIata = b.iata, departureCountry = a.country, arrivalCountry = b.country)
        val flights = listOf(f("1", lhr, man, "2025-03-03"), f("2", lhr, fra, "2025-03-04"), f("3", fra, jfk, "2023-03-05"))
        assertEquals(Stats.DOMESTIC, Stats.scope(flights[0], ref))
        assertEquals(Stats.CONTINENTAL, Stats.scope(flights[1], ref))
        assertEquals(Stats.INTERCONTINENTAL, Stats.scope(flights[2], ref))
        assertEquals("AS", ref.continent(ovb)) // Russia east of the Urals
        assertEquals("EU", ref.continent(svo))
        assertEquals(listOf("Europe" to 3, "North America" to 1), Stats.continents(flights, ref).map { it.label to it.count })
        assertEquals(listOf(1, 1, 0, 0, 0, 0, 1), Stats.weekdayCounts(flights)) // Mon 3 Mar 2025, Tue 4 Mar 2025, Sun 5 Mar 2023
        assertEquals(listOf(2023 to 1, 2024 to 0, 2025 to 2), Stats.yearCounts(flights))
        // A bar's flights are the ones it counts.
        assertEquals(listOf("1"), Stats.flightsForWeekday(flights, 0).map { it.id })
        assertEquals(listOf("3"), Stats.flightsForWeekday(flights, 6).map { it.id })
        for (d in 0..6) assertEquals(Stats.weekdayCounts(flights)[d], Stats.flightsForWeekday(flights, d).size)
        for (m in 0..11) assertEquals(Stats.monthlyCountsAll(flights)[m], Stats.flightsForMonth(flights, m).size)
        assertEquals(listOf("1", "2", "3"), Stats.flightsForMonth(flights, 2).map { it.id }) // all in March
    }

    @Test
    fun anAirportCountsOnce_whicheverCodeAFlightHas() {
        val both = flight("b", "LHR", "JFK", "2025-04-01T10:00:00Z", "2025-04-01T18:00:00Z").copy(departureIcao = "EGLL")
        val icaoOnly = flight("i", "", "CDG", "2025-04-03T10:00:00Z", "2025-04-03T11:15:00Z").copy(departureIcao = "EGLL")
        val flights = listOf(both, icaoOnly)
        assertEquals(3, Stats.overall(flights).uniqueAirports) // LHR, JFK, CDG
        assertEquals(Stats.Ranked("LHR", 2, 2000.0), Stats.topAirports(flights).first())
        assertEquals(listOf("b", "i"), Stats.flightsForAirport(flights, "LHR").map { it.id })
        assertEquals(listOf("i"), Stats.flightsForRoute(flights, "LHR → CDG").map { it.id })
        // Not "First time at EGLL" on the second flight: it is LHR again.
        assertFalse(Milestones.of(flights, ref = null).any { it.text.startsWith("First time at EGLL") })
    }

    @Test
    fun registrations_areComparedTrimmedAndUpperCased() {
        val a = base.copy(id = "a", registration = "d-aaaa ")
        val b = base.copy(id = "b", registration = "D-AAAA")
        assertEquals(listOf(Stats.Ranked("D-AAAA", 2, 11110.0)), Stats.topRegistrations(listOf(a, b)))
        assertEquals(listOf("a", "b"), Stats.flightsForRegistration(listOf(a, b), "D-AAAA").map { it.id })
    }

    @Test
    fun timeRecords_areMarkedWhenTheDurationIsAnEstimate() {
        val timed = base.copy(id = "t", durationMinutes = 480)
        // No times and none given: estimated from the distance (49 minutes in the air, and the taxiing).
        val guessed = Flight(id = "g", flightDate = base.flightDate, departureIata = "LHR", arrivalIata = "FRA", distance = 650.0)
        val r = Records.of(listOf(timed, guessed), null)
        assertEquals("t" to false, r.longestTime!!.let { it.flight.id to it.estimated })
        assertEquals("g" to true, r.shortestTime!!.let { it.flight.id to it.estimated })
    }
}
