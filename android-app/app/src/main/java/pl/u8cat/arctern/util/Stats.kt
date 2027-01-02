package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.util.Format
import java.util.Locale

data class FlightRoute(
    val depLat: Double, val depLon: Double,
    val arrLat: Double, val arrLon: Double,
    val flight: Flight? = null,
    /** The flight hasn't left yet. */
    val upcoming: Boolean = false,
)

data class OverallStats(
    val totalFlights: Int,
    val totalDistanceKm: Double,
    val totalDurationMinutes: Int,
    val uniqueAirlines: Int,
    val uniqueCountries: Int,
    val uniqueAirports: Int,
)

object Stats {

    /** [taxi]: the taxi times a duration estimated from the distance takes ([FlightTimes.duration]). */
    fun overall(flights: List<Flight>, taxi: TaxiTimes = TaxiTimes()): OverallStats {
        val airlines = HashSet<String>()
        val countries = HashSet<String>()
        val airports = HashSet<String>()
        val names = AirportNames(flights)
        var distance = 0.0
        var duration = 0
        for (f in flights) {
            CardSettings.airline(f).takeIf { it.isNotEmpty() }?.let { airlines.add(it) } // a codeshare: as Settings → Flight card picks
            if (f.departureCountry.isNotEmpty()) countries.add(f.departureCountry)
            if (f.arrivalCountry.isNotEmpty()) countries.add(f.arrivalCountry)
            names.departure(f).takeIf { it.isNotEmpty() }?.let { airports.add(it) }
            names.arrival(f).takeIf { it.isNotEmpty() }?.let { airports.add(it) }
            distance += f.distance
            duration += FlightTimes.duration(f, taxi)?.minutes ?: 0
        }
        return OverallStats(
            totalFlights = flights.size,
            totalDistanceKm = distance,
            totalDurationMinutes = duration,
            uniqueAirlines = airlines.size,
            uniqueCountries = countries.size,
            uniqueAirports = airports.size,
        )
    }

    /** 12 monthly counts for the given year (UTC). */
    fun monthlyCounts(flights: List<Flight>, year: Int): List<Int> {
        val counts = IntArray(12)
        for (f in flights) {
            if (Format.year(f.flightDate) != year) continue
            counts[monthOf(f)]++
        }
        return counts.toList()
    }

    /** The month of a flight's date, 0 = January (UTC, as the flight date is stored). */
    private fun monthOf(f: Flight): Int {
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = f.flightDate
        return cal.get(java.util.Calendar.MONTH)
    }

    /** The flights in [month] (0 = January): those a bar of [monthlyCounts] or [monthlyCountsAll] counts. */
    fun flightsForMonth(flights: List<Flight>, month: Int): List<Flight> = flights.filter { monthOf(it) == month }

    fun years(flights: List<Flight>): List<Int> =
        flights.map { Format.year(it.flightDate) }.toSet().sortedDescending()

    /** Monthly counts across ALL years (for the "All" filter). */
    fun monthlyCountsAll(flights: List<Flight>): List<Int> {
        val counts = IntArray(12)
        for (f in flights) counts[monthOf(f)]++
        return counts.toList()
    }

    /** Routes with resolved coordinates, for the map; those of the flights in [upcoming] (ids) are marked so. */
    fun mapRoutes(flights: List<Flight>, ref: ReferenceData, upcoming: Set<String> = emptySet()): List<FlightRoute> {
        val out = mutableListOf<FlightRoute>()
        for (f in flights) {
            val depCode = f.departureIata.ifEmpty { f.departureIcao }
            val arrCode = f.arrivalIata.ifEmpty { f.arrivalIcao }
            // Where the code pointed on the flight date (airports move but keep their codes), else today's entry.
            val dep = ref.airportOn(depCode, f.flightDate) ?: ref.airport(depCode) ?: continue
            val arr = ref.airportOn(arrCode, f.flightDate) ?: ref.airport(arrCode) ?: continue
            if (dep.lat == 0.0 && dep.lon == 0.0) continue
            if (arr.lat == 0.0 && arr.lon == 0.0) continue
            out += FlightRoute(dep.lat, dep.lon, arr.lat, arr.lon, f, upcoming = f.id in upcoming)
        }
        return out
    }

    // --- Rankings ---

    /**
     * One name per airport, whichever of its codes a flight has: an end with only an ICAO code takes the IATA code that
     * another of [flights] gives that ICAO code, so the airport counts once; "" for an end with neither code.
     */
    class AirportNames(flights: List<Flight>) {
        private val iataOf = HashMap<String, String>()

        init {
            for (f in flights) {
                link(f.departureIata, f.departureIcao)
                link(f.arrivalIata, f.arrivalIcao)
            }
        }

        private fun link(iata: String, icao: String) {
            iata(iata)?.let { if (icao.isNotBlank()) iataOf.putIfAbsent(norm(icao), it) }
        }

        private fun norm(code: String) = code.trim().uppercase(Locale.ROOT)

        /** An IATA code: 3 characters (an ICAO code typed where the IATA one goes is none). */
        private fun iata(code: String) = norm(code).takeIf { it.length == 3 }

        fun of(iata: String, icao: String): String = iata(iata) ?: norm(icao).ifEmpty { norm(iata) }.let { iataOf[it] ?: it }

        fun departure(f: Flight): String = of(f.departureIata, f.departureIcao)

        fun arrival(f: Flight): String = of(f.arrivalIata, f.arrivalIcao)

        /** "DEP → ARR", or "" when an end has no code. */
        fun route(f: Flight): String {
            val dep = departure(f)
            val arr = arrival(f)
            return if (dep.isNotEmpty() && arr.isNotEmpty()) "$dep → $arr" else ""
        }
    }

    /** A ranked item: how many flights, and their total distance (km). Lists can be ranked by either. */
    data class Ranked(val label: String, val count: Int, val distanceKm: Double = 0.0)

    /** Ranks the labels [keys] gives each flight, most flights first. */
    private fun rank(flights: List<Flight>, keys: (Flight) -> List<String>): List<Ranked> {
        val count = HashMap<String, Int>()
        val km = HashMap<String, Double>()
        for (f in flights) for (k in keys(f).filter { it.isNotEmpty() }.distinct()) {
            count[k] = (count[k] ?: 0) + 1
            km[k] = (km[k] ?: 0.0) + f.distance
        }
        return count.entries.map { Ranked(it.key, it.value, km[it.key] ?: 0.0) }
            .sortedWith(compareByDescending<Ranked> { it.count }.thenByDescending { it.distanceKm }.thenBy { it.label })
    }

    fun topAircraft(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(it.aircraftName.ifEmpty { it.aircraftType }) }

    fun topAirlines(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(CardSettings.airline(it)) }

    fun topRoutes(flights: List<Flight>): List<Ranked> = AirportNames(flights).let { names -> rank(flights) { listOf(names.route(it)) } }

    fun topAirports(flights: List<Flight>): List<Ranked> =
        AirportNames(flights).let { names -> rank(flights) { listOf(names.departure(it), names.arrival(it)) } }

    /** A registration as compared: trimmed and upper-cased ("d-aaaa " and "D-AAAA" are one aircraft). */
    fun registration(f: Flight): String = f.registration.trim().uppercase(Locale.ROOT)

    fun topRegistrations(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(registration(it)) }

    fun topCabinClass(flights: List<Flight>): Ranked? = cabinClasses(flights).firstOrNull()

    fun topCountries(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(it.departureCountry, it.arrivalCountry) }

    // --- Breakdowns (each flight counted once) ---

    /** Window / Middle / Aisle (the seat type), in that order; flights without one are left out. */
    fun seatPositions(flights: List<Flight>): List<Ranked> {
        val order = listOf("Window", "Middle", "Aisle")
        return rank(flights) { listOf(it.seatType) }.sortedBy { order.indexOf(it.label).let { i -> if (i < 0) order.size else i } }
    }

    fun cabinClasses(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(it.cabinClass) }

    fun reasons(flights: List<Flight>): List<Ranked> = rank(flights) { listOf(it.flightReason) }

    const val DOMESTIC = "Domestic"
    const val CONTINENTAL = "International, same continent"
    const val INTERCONTINENTAL = "Intercontinental"

    /** Domestic (both airports in one country), international within a continent, or intercontinental. */
    fun scope(f: Flight, ref: ReferenceData?): String {
        if (f.departureCountry.isEmpty() || f.arrivalCountry.isEmpty()) return ""
        if (f.departureCountry == f.arrivalCountry) return DOMESTIC
        val a = continent(f.departureIata, f.departureIcao, f.flightDate, ref)
        val b = continent(f.arrivalIata, f.arrivalIcao, f.flightDate, ref)
        return when {
            a == null || b == null -> "International"
            a == b -> CONTINENTAL
            else -> INTERCONTINENTAL
        }
    }

    fun scopes(flights: List<Flight>, ref: ReferenceData?): List<Ranked> = rank(flights) { listOf(scope(it, ref)) }

    private fun continent(iata: String, icao: String, date: Long, ref: ReferenceData?): String? {
        val code = iata.ifEmpty { icao }.ifEmpty { return null }
        val a = ref?.let { it.airportOn(code, date) ?: it.airport(code) } ?: return null
        return ref.continent(a)
    }

    val CONTINENT_NAMES = mapOf(
        "AF" to "Africa", "AN" to "Antarctica", "AS" to "Asia", "EU" to "Europe",
        "NA" to "North America", "OC" to "Oceania", "SA" to "South America",
    )

    /** Flights touching each continent (departure or arrival there). */
    fun continents(flights: List<Flight>, ref: ReferenceData?): List<Ranked> = rank(flights) { f ->
        listOfNotNull(
            continent(f.departureIata, f.departureIcao, f.flightDate, ref),
            continent(f.arrivalIata, f.arrivalIcao, f.flightDate, ref),
        ).map { CONTINENT_NAMES[it] ?: it }
    }

    fun flightsForContinent(flights: List<Flight>, name: String, ref: ReferenceData?): List<Flight> = flights.filter { f ->
        listOfNotNull(
            continent(f.departureIata, f.departureIcao, f.flightDate, ref),
            continent(f.arrivalIata, f.arrivalIcao, f.flightDate, ref),
        ).any { (CONTINENT_NAMES[it] ?: it) == name }
    }

    /** Flights per weekday of the (local) flight date, Monday first: 7 counts. */
    fun weekdayCounts(flights: List<Flight>): List<Int> {
        val counts = IntArray(7)
        for (f in flights) counts[weekdayOf(f)]++
        return counts.toList()
    }

    /** The weekday of a flight's date, 0 = Monday. */
    private fun weekdayOf(f: Flight): Int = java.time.LocalDate.ofEpochDay(Math.floorDiv(f.flightDate, 86_400_000L)).dayOfWeek.value - 1

    /** The flights on [weekday] (0 = Monday): those a bar of [weekdayCounts] counts. */
    fun flightsForWeekday(flights: List<Flight>, weekday: Int): List<Flight> = flights.filter { weekdayOf(it) == weekday }

    /** Flights per year, oldest first, every year between the first and the last (0 for years without flights). */
    fun yearCounts(flights: List<Flight>): List<Pair<Int, Int>> {
        if (flights.isEmpty()) return emptyList()
        val byYear = flights.groupingBy { Format.year(it.flightDate) }.eachCount()
        return (byYear.keys.min()..byYear.keys.max()).map { it to (byYear[it] ?: 0) }
    }

    fun longestFlight(flights: List<Flight>): Flight? = flights.maxByOrNull { it.distance }

    /** Local hour of departure, -1 if unknown. Early/night statistics are about the clock at the airport. */
    private fun localHour(f: Flight): Int = FlightTimes.localDepartureHour(f) ?: -1

    /** Flights that left between 05:00 and 07:59, local time at the departure airport. */
    fun earlyFlightList(flights: List<Flight>): List<Flight> = flights.filter { localHour(it) in 5..7 }

    fun earlyFlights(flights: List<Flight>): Int = earlyFlightList(flights).size

    /** Flights that left between 22:00 and 04:59, local time at the departure airport (after midnight included). */
    fun nightFlightList(flights: List<Flight>): List<Flight> = flights.filter { localHour(it).let { h -> h >= 22 || h in 0..4 } }

    fun nightFlights(flights: List<Flight>): Int = nightFlightList(flights).size

    private val WIDE_BODY_MARKERS = listOf(
        "A30", "A33", "A34", "A35", "A38", "A310",  // Airbus wide-bodies (names/ICAO)
        "B74", "B76", "B77", "B78",                 // Boeing wide-bodies (names/ICAO)
        "747", "767", "777", "787",                 // Boeing wide-bodies (names)
        "DC10", "MD11", "L101", "IL86", "IL96",
    )

    private val WIDE_BODY_IATA = setOf(
        "300", "310",
        "330", "331", "332", "333", "338", "339", "30A", "30B",
        "342", "343", "345", "346",
        "351", "359",
        "388",
        "741", "742", "743", "744", "748",
        "762", "763", "764",
        "772", "773", "778", "779", "77E", "77F", "77L", "77W", "77X",
        "781", "787", "788", "789", "78J", "78X",
        "D10", "DC1", "M11", "MD1", "IL8", "IL9",
    )

    private fun isWideBody(f: Flight): Boolean {
        val type = f.aircraftType.uppercase()
        val name = f.aircraftName.uppercase()
        return WIDE_BODY_MARKERS.any { type.contains(it) || name.contains(it) } || type in WIDE_BODY_IATA
    }

    fun wideBodyFlights(flights: List<Flight>): List<Flight> = flights.filter { isWideBody(it) }

    fun wideBodyCount(flights: List<Flight>): Int = wideBodyFlights(flights).size

    fun averageDistance(flights: List<Flight>): Double =
        if (flights.isEmpty()) 0.0 else flights.sumOf { it.distance } / flights.size

    fun averageDurationMinutes(flights: List<Flight>, taxi: TaxiTimes = TaxiTimes()): Int =
        if (flights.isEmpty()) 0 else flights.sumOf { FlightTimes.duration(it, taxi)?.minutes ?: 0 } / flights.size

    fun busiestYear(flights: List<Flight>): Pair<Int, Int>? {
        val m = HashMap<Int, Int>()
        for (f in flights) {
            val y = Format.year(f.flightDate)
            m[y] = (m[y] ?: 0) + 1
        }
        return m.entries.maxByOrNull { it.value }?.let { it.key to it.value }
    }

    // --- Drill-down filters (used by the ranking detail view) ---

    fun flightsForAircraft(flights: List<Flight>, label: String): List<Flight> =
        flights.filter { it.aircraftName.ifEmpty { it.aircraftType } == label }

    fun flightsForAirline(flights: List<Flight>, label: String): List<Flight> =
        flights.filter { CardSettings.airline(it) == label }

    fun flightsForRoute(flights: List<Flight>, label: String): List<Flight> =
        AirportNames(flights).let { names -> flights.filter { names.route(it) == label } }

    fun flightsForAirport(flights: List<Flight>, code: String): List<Flight> =
        AirportNames(flights).let { names -> flights.filter { names.departure(it) == code || names.arrival(it) == code } }

    fun flightsForRegistration(flights: List<Flight>, reg: String): List<Flight> =
        flights.filter { registration(it) == reg }

    fun flightsForSeatType(flights: List<Flight>, seatType: String): List<Flight> =
        flights.filter { it.seatType == seatType }

    fun flightsForReason(flights: List<Flight>, reason: String): List<Flight> =
        flights.filter { it.flightReason == reason }

    fun flightsForScope(flights: List<Flight>, scope: String, ref: ReferenceData?): List<Flight> =
        flights.filter { scope(it, ref) == scope }

    fun flightsForCountry(flights: List<Flight>, country: String): List<Flight> =
        flights.filter { it.departureCountry == country || it.arrivalCountry == country }

    fun flightsForCabinClass(flights: List<Flight>, cabinClass: String): List<Flight> =
        flights.filter { it.cabinClass == cabinClass }

    fun flightsForYear(flights: List<Flight>, year: Int): List<Flight> =
        flights.filter { Format.year(it.flightDate) == year }
}
