package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import java.util.Locale

/**
 * Milestones: firsts and round numbers, each tied to the flight that reached it (as AirTrail shows them), in time
 * order. The very first flight is only "1st flight", not also the first time at its airports, airline and so on.
 */
object Milestones {
    enum class Kind { NTH_FLIGHT, DISTANCE, NEW_COUNTRY, NEW_AIRPORT, NEW_AIRLINE, NEW_AIRCRAFT, NEW_CLASS, SAME_AIRCRAFT }

    data class Milestone(val flight: Flight, val kind: Kind, val text: String)

    /** Earth's equatorial circumference (2π × 6,378.137 km) and the Moon's mean distance (NASA). */
    const val EARTH_KM = 40_075.017
    const val MOON_KM = 384_400.0

    private val ROUND_NUMBERS = listOf(1, 10, 25, 50)

    private fun isRound(n: Int) = n in ROUND_NUMBERS || (n >= 100 && n % 100 == 0)

    fun ordinal(n: Int): String = n.toString() + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    /** [country] as it reads in a sentence: "the" before the names that take it ("the United States", "the Netherlands"). */
    fun countryInText(country: String): String {
        val c = country.trim()
        val takesThe = c.startsWith("United ") || c.endsWith(" Islands") || c.endsWith(" Republic") || c.startsWith("Republic of") ||
            c in setOf("Netherlands", "Philippines", "Bahamas", "Maldives", "Gambia", "Comoros", "Seychelles", "Vatican City")
        return if (takesThe) "the $c" else c
    }

    /** A cabin as it reads in a sentence: the usual ones with "class" ("First class", "Premium Economy class"). */
    fun cabinInText(cabin: String): String {
        val c = cabin.trim()
        return if (c.lowercase(Locale.ROOT) in setOf("economy", "premium economy", "business", "first")) "$c class" else c
    }

    /** Milestones of [flights] (flights taken: past, not cancelled), oldest first; a codeshare's airline as [codeshare] picks it. */
    fun of(flights: List<Flight>, ref: ReferenceData?, codeshare: Codeshare = CardSettings.codeshare): List<Milestone> {
        val out = mutableListOf<Milestone>()
        val airports = HashSet<String>()
        val names = Stats.AirportNames(flights)
        val countries = HashSet<String>()
        val airlines = HashSet<String>()
        val aircraft = HashSet<String>()
        val classes = HashSet<String>()
        val tails = HashMap<String, Int>()
        var km = 0.0
        flights.sortedBy { FlightTimes.departureOrDate(it) }.forEachIndexed { i, f ->
            val n = i + 1
            val first = n == 1
            if (isRound(n)) out += Milestone(f, Kind.NTH_FLIGHT, "${ordinal(n)} flight")
            val before = km
            km += f.distance
            val laps = (km / EARTH_KM).toInt()
            if (laps > (before / EARTH_KM).toInt()) {
                out += Milestone(f, Kind.DISTANCE, if (laps == 1) "Flown once around the Earth" else "Flown $laps times around the Earth")
            }
            if (before < MOON_KM && km >= MOON_KM) out += Milestone(f, Kind.DISTANCE, "Flown the distance to the Moon")

            for (country in listOf(f.departureCountry, f.arrivalCountry)) {
                if (country.isNotEmpty() && countries.add(country) && !first) out += Milestone(f, Kind.NEW_COUNTRY, "First time in ${countryInText(country)}")
            }
            for ((iata, icao, city) in listOf(Triple(f.departureIata, f.departureIcao, f.departureCity), Triple(f.arrivalIata, f.arrivalIcao, f.arrivalCity))) {
                val code = names.of(iata, icao) // an end without a code is no airport to count
                if (code.isNotEmpty() && airports.add(code) && !first) {
                    val place = city.ifEmpty { ref?.airport(code)?.city.orEmpty() }
                    out += Milestone(f, Kind.NEW_AIRPORT, "First time at $code" + if (place.isNotEmpty()) " ($place)" else "")
                }
            }
            val airline = CardSettings.airline(f, codeshare)
            if (airline.isNotEmpty() && airlines.add(airline) && !first) out += Milestone(f, Kind.NEW_AIRLINE, "First flight with $airline")
            val type = f.aircraftName.ifEmpty { f.aircraftType }
            if (type.isNotEmpty() && aircraft.add(type) && !first) out += Milestone(f, Kind.NEW_AIRCRAFT, "First $type flight")
            val cabin = f.cabinClass.trim()
            if (cabin.isNotEmpty() && classes.add(cabin.lowercase(Locale.ROOT)) && !first) out += Milestone(f, Kind.NEW_CLASS, "First time in ${cabinInText(cabin)}")
            val tail = f.registration.trim().uppercase(Locale.ROOT)
            if (tail.isNotEmpty()) {
                val times = (tails[tail] ?: 0) + 1
                tails[tail] = times
                if (times > 1) out += Milestone(f, Kind.SAME_AIRCRAFT, "On $tail again (${ordinal(times)} time)")
            }
        }
        return out
    }
}
