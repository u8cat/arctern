package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The flight passport's pages, worked out from the flights taken (past, not cancelled; [Book.of]): of all of them, or of
 * one year's. Pure: the passport screen only draws them. Each country, airport and airline counts from the first flight
 * that took the user there; in a year's book, what came first is still judged by all the flights before it.
 */
object Passport {
    /** A route on the map: its two ends, and how often it was flown either way. */
    data class Route(val depLat: Double, val depLon: Double, val arrLat: Double, val arrLon: Double, val flown: Int)

    /** A country reached, with the first flight there and its continent's code. */
    data class Country(val name: String, val first: Flight, val iata: String, val continent: String?)

    /** A continent's countries reached, of [total] it has. */
    data class Continent(val code: String, val name: String, val total: Int, val countries: List<Country>)

    /** An airport by how many flights left or reached it. */
    data class AirportCount(val code: String, val city: String, val flights: Int)

    /**
     * An airline by its flights, the years flown with it first (of all flights, [firstDate] that day) and last, and a
     * flight of it (for its icon).
     */
    data class AirlineCount(val name: String, val flights: Int, val firstYear: Int, val lastYear: Int, val sample: Flight, val firstDate: Long)

    /** An aircraft type by its flights and time on board. */
    data class TypeCount(val name: String, val flights: Int, val minutes: Long)

    /** An aircraft flown more than once: its registration, type and flights. */
    data class Tail(val registration: String, val type: String, val flights: List<Flight>)

    /** An aircraft's age when flown: [months] old, on [flight]. */
    data class Aged(val type: String, val months: Int, val flight: Flight)

    /** A day of the year by how many flights were on it, in all years. */
    data class Busiest(val label: String, val flights: Int)

    class Book(
        /** The year of a year's book; null for all the flights. */
        val year: Int?,
        val flights: List<Flight>,
        /** The number of the book's last flight among all flights taken (the latest's, in the all-time book). */
        val number: Int,
        val km: Double,
        val airMinutes: Long,
        val airlines: List<AirlineCount>,
        val airports: List<AirportCount>,
        val countries: List<Country>,
        /** A year's countries reached for the first time that year; none in the all-time book. */
        val newCountries: List<Country>,
        val continents: List<Continent>,
        val home: String?,
        val mostFlown: String?,
        val since: Long?,
        val routes: List<Route>,
        // The northernmost and southernmost; no easternmost or westernmost: on a sphere east and west have no end (as Records).
        val north: Airport?, val south: Airport?,
        val types: List<TypeCount>,
        val makers: List<Pair<String, Int>>,
        val tail: Tail?,
        val oldest: Aged?, val newest: Aged?,
        val favoriteSeat: String?, val favoriteSeatTimes: Int,
        val positions: List<Stats.Ranked>,
        val cabins: List<Stats.Ranked>,
        val withoutSeat: Int,
        val delays: TimeStats.Delays,
        val punctual: List<TimeStats.DelayGroup>,
        val emissions: Emissions.Amount,
        /** CO₂ by year, or in a year's book by month (1–12, every month). */
        val emissionsOverTime: List<Pair<Int, Double>>,
        val emissionsByCabin: List<Pair<String, Double>>,
        val mostEmissions: Pair<Flight, Double>?,
        val records: Records.All,
        val farthest: Pair<Airport, Double>?,
        val days: Map<Int, Int>,
        /** Flights by year, or in a year's book by month (1–12, every month). */
        val flightsOverTime: List<Pair<Int, Int>>,
        val busiestMonth: Busiest?,
        val busiestDay: Busiest?,
        val longestGap: Pair<Flight, Flight>?,
        val milestones: List<Milestones.Milestone>,
    ) {
        companion object {
            /**
             * The book of [flights] (all flights taken), or of [year]'s among them (by flight date), with [aircraft] for
             * their ages, [ref] for places, [taxi] for air time.
             */
            fun of(flights: List<Flight>, aircraft: List<Aircraft>, ref: ReferenceData?, taxi: TaxiTimes, year: Int? = null): Book {
                val all = flights.sortedBy { FlightTimes.departureOrDate(it) }
                // Up to the end of the book's year: what was first, and the flights' numbers, are judged by these.
                val upTo = if (year == null) all else all.filter { Passport.year(it.flightDate) <= year }
                val taken = if (year == null) all else upTo.filter { Passport.year(it.flightDate) == year }
                val names = Stats.AirportNames(taken)
                val airports = airports(taken, names, ref)
                val countries = countries(taken, ref)
                val positions = taken.mapNotNull { place(it, ref) }
                val air = TimeStats.airTotal(taken, taxi)
                val delays = TimeStats.delays(taken, taxi)
                val home = taken.groupingBy { names.departure(it) }.eachCount().filterKeys { it.isNotEmpty() }.maxByOrNull { it.value }?.key
                val homeAirport = home?.let { ref?.airport(it) }
                val visited = positions.flatMap { listOf(it.first, it.second) }.distinctBy { it.iata.ifEmpty { it.icao } }
                // Earlier by flight date, whatever their departure times (a flight dated 31 December can leave after one dated 1 January).
                val seen = if (year == null) emptySet() else countries(all.filter { Passport.year(it.flightDate) < year }, ref).map { it.name }.toSet()
                return Book(
                    year = year,
                    flights = taken,
                    number = upTo.size,
                    km = taken.sumOf { it.distance },
                    airMinutes = air.minutes,
                    airlines = airlines(taken, upTo),
                    airports = airports,
                    countries = countries,
                    newCountries = if (year == null) emptyList() else countries.filter { it.name !in seen },
                    continents = continents(countries, ref),
                    home = home,
                    // Either way counts; shown from home when home is one end.
                    mostFlown = taken.map { listOf(names.departure(it), names.arrival(it)).sorted() }.filter { p -> p.none { it.isEmpty() } }
                        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                        ?.let { p -> (if (p[1] == home) p.reversed() else p).joinToString(" – ") },
                    since = all.firstOrNull()?.flightDate,
                    routes = routes(taken, positions),
                    north = visited.maxByOrNull { it.lat }, south = visited.minByOrNull { it.lat },
                    types = types(taken, ref, taxi),
                    makers = types(taken, ref, taxi).groupBy { it.name.substringBefore(' ') }.map { (k, v) -> k to v.sumOf { it.flights } }
                        .sortedByDescending { it.second },
                    tail = Stats.topRegistrations(taken).firstOrNull { it.count > 1 }?.let { r ->
                        val on = taken.filter { Stats.registration(it) == r.label }
                        Tail(r.label, on.firstNotNullOfOrNull { typeName(it, ref) }.orEmpty(), on)
                    },
                    oldest = ages(taken, aircraft, ref).maxByOrNull { it.months },
                    newest = ages(taken, aircraft, ref).minByOrNull { it.months },
                    favoriteSeat = taken.map { it.seatNumber.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                        .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
                    favoriteSeatTimes = taken.map { it.seatNumber.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                        .groupingBy { it }.eachCount().maxOfOrNull { it.value } ?: 0,
                    positions = Stats.seatPositions(taken),
                    cabins = Stats.cabinClasses(taken),
                    withoutSeat = taken.count { it.seatNumber.isBlank() && it.seatType.isBlank() },
                    delays = delays,
                    punctual = TimeStats.delaysBy(delays) { CardSettings.airline(it) }.filter { it.label.isNotEmpty() && it.delays.count >= MIN_PUNCTUAL },
                    emissions = Emissions.total(taken),
                    emissionsOverTime = if (year == null) {
                        // Every year from the first to the last, none left out between (a year with no flights shows as none).
                        taken.groupBy { Passport.year(it.flightDate) }.let { by -> years(by.keys).map { y -> y to Emissions.total(by[y].orEmpty()).co2 } }
                    } else {
                        taken.groupBy { Passport.month(it.flightDate) }.let { m -> (1..12).map { it to Emissions.total(m[it].orEmpty()).co2 } }
                    },
                    emissionsByCabin = taken.groupBy { it.cabinClass.trim().ifEmpty { "Not given" } }
                        .map { (c, list) -> c to Emissions.total(list).co2 }.filter { it.second > 0 }.sortedByDescending { it.second },
                    mostEmissions = taken.mapNotNull { f -> Emissions.of(f)?.let { f to it.co2 } }.maxByOrNull { it.second },
                    records = Records.of(taken, ref),
                    farthest = homeAirport?.let { h -> visited.map { it to Enricher.geodesicKm(h.lat, h.lon, it.lat, it.lon) }.maxByOrNull { it.second } },
                    days = taken.groupingBy { dayOfYear(it.flightDate) }.eachCount(),
                    flightsOverTime = if (year == null) {
                        taken.groupingBy { Passport.year(it.flightDate) }.eachCount().let { by -> years(by.keys).map { y -> y to (by[y] ?: 0) } }
                    } else {
                        taken.groupingBy { Passport.month(it.flightDate) }.eachCount().let { m -> (1..12).map { it to (m[it] ?: 0) } }
                    },
                    // As the busiest day: 2 flights or more, ties to the latest.
                    busiestMonth = taken.groupingBy { Passport.month(it.flightDate) }.eachCount().filter { it.value > 1 }
                        .maxWithOrNull(compareBy({ it.value }, { it.key }))?.let { Busiest(MONTHS[it.key - 1], it.value) },
                    busiestDay = taken.groupingBy { it.flightDate }.eachCount().filter { it.value > 1 }.maxWithOrNull(compareBy({ it.value }, { it.key }))
                        ?.let { Busiest(Format.date(it.key), it.value) },
                    longestGap = taken.zipWithNext().maxByOrNull { (a, b) -> b.flightDate - a.flightDate }?.takeIf { (a, b) -> b.flightDate > a.flightDate },
                    // A year's: those reached that year, counted over all flights (the 100th flight, a first country).
                    milestones = Milestones.of(upTo, ref).let { m -> if (year == null) m else m.filter { Passport.year(it.flight.flightDate) == year } },
                )
            }
        }
    }

    /** Fewer delays measured than this, and an airline isn't ranked by how punctual it is. */
    const val MIN_PUNCTUAL = 3

    val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** Every year from the first of [present] to the last. */
    private fun years(present: Set<Int>): List<Int> = if (present.isEmpty()) emptyList() else (present.min()..present.max()).toList()

    private fun date(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC).toLocalDate()
    fun year(millis: Long): Int = date(millis).year
    fun month(millis: Long): Int = date(millis).monthValue

    /**
     * The busiest of [Book.flightsOverTime] (years, or a year's months), as the busiest month and day are: the most
     * flights, ties to the latest; null without flights.
     */
    fun busiest(overTime: List<Pair<Int, Int>>): Pair<Int, Int>? =
        overTime.filter { it.second > 0 }.maxWithOrNull(compareBy({ it.second }, { it.first }))

    /** Whole calendar months from the flight date [from] to [to]. */
    fun monthsBetween(from: Long, to: Long): Int = ChronoUnit.MONTHS.between(date(from), date(to)).toInt()

    /** A flight date's day in the calendar of all years: month × 100 + day (229 for 29 February). */
    fun dayOfYear(millis: Long): Int = date(millis).let { it.monthValue * 100 + it.dayOfMonth }

    /** Where [f] left and arrived, as its airports were on its date; null when either can't be placed. */
    private fun place(f: Flight, ref: ReferenceData?): Pair<Airport, Airport>? {
        ref ?: return null
        fun at(iata: String, icao: String) = iata.ifEmpty { icao }.ifEmpty { null }?.let { ref.airportOn(it, f.flightDate) ?: ref.airport(it) }
            ?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
        val dep = at(f.departureIata, f.departureIcao) ?: return null
        val arr = at(f.arrivalIata, f.arrivalIcao) ?: return null
        return dep to arr
    }

    /** Each route once, either way, with how often it was flown. */
    private fun routes(flights: List<Flight>, positions: List<Pair<Airport, Airport>>): List<Route> =
        positions.groupBy { (a, b) -> listOf(a.lat to a.lon, b.lat to b.lon).sortedWith(compareBy({ it.first }, { it.second })) }
            .map { (_, list) -> list.first().let { (a, b) -> Route(a.lat, a.lon, b.lat, b.lon, list.size) } }
            .sortedBy { it.flown }
            .also { if (flights.isEmpty()) return emptyList() }

    private fun airports(flights: List<Flight>, names: Stats.AirportNames, ref: ReferenceData?): List<AirportCount> {
        val count = LinkedHashMap<String, Int>()
        val city = HashMap<String, String>()
        for (f in flights) {
            for ((code, place) in listOf(names.departure(f) to f.departureCity, names.arrival(f) to f.arrivalCity)) {
                if (code.isEmpty()) continue
                count[code] = (count[code] ?: 0) + 1
                if (place.isNotEmpty()) city.putIfAbsent(code, place)
            }
        }
        return count.entries.map { (code, n) -> AirportCount(code, city[code] ?: ref?.airport(code)?.city.orEmpty(), n) }
            .sortedWith(compareByDescending<AirportCount> { it.flights }.thenBy { it.code })
    }

    private fun countries(flights: List<Flight>, ref: ReferenceData?): List<Country> {
        val out = LinkedHashMap<String, Country>()
        for (f in flights) {
            for ((name, iata) in listOf(f.departureCountry to f.departureIata, f.arrivalCountry to f.arrivalIata)) {
                if (name.isNotBlank() && name !in out) out[name] = Country(name, f, iata, ref?.continentOf(name))
            }
        }
        return out.values.toList()
    }

    private fun continents(countries: List<Country>, ref: ReferenceData?): List<Continent> {
        val totals = ref?.countriesPerContinent.orEmpty()
        return listOf("EU", "AS", "NA", "SA", "AF", "OC").map { code ->
            Continent(code, Stats.CONTINENT_NAMES.getValue(code), totals[code] ?: 0, countries.filter { it.continent == code })
        }
    }

    /** The airlines of [flights], each first flown as among [all] (flights from the first, in order). */
    private fun airlines(flights: List<Flight>, all: List<Flight>): List<AirlineCount> {
        val first = HashMap<String, Long>()
        // The earliest flight date with it, whatever the departure order.
        for (f in all) CardSettings.airline(f).takeIf { it.isNotEmpty() }?.let { first.merge(it, f.flightDate, ::minOf) }
        return flights.filter { CardSettings.airline(it).isNotEmpty() }.groupBy { CardSettings.airline(it) }.map { (name, list) ->
            val since = first[name] ?: list.first().flightDate
            AirlineCount(name, list.size, year(since), year(list.last().flightDate), list.first(), since)
        }.sortedWith(compareByDescending<AirlineCount> { it.flights }.thenBy { it.name })
    }

    /** The type's name as the app knows it ("Airbus A320"), else as given. */
    private fun typeName(f: Flight, ref: ReferenceData?): String? =
        (ref?.plane(f.aircraftType)?.name ?: f.aircraftName.ifEmpty { f.aircraftType }).trim().ifEmpty { null }

    private fun types(flights: List<Flight>, ref: ReferenceData?, taxi: TaxiTimes): List<TypeCount> =
        flights.mapNotNull { f -> typeName(f, ref)?.let { it to f } }.groupBy({ it.first }, { it.second }).map { (name, list) ->
            TypeCount(name, list.size, list.sumOf { (TimeStats.airTime(it, taxi)?.minutes ?: 0).toLong() })
        }.sortedWith(compareByDescending<TypeCount> { it.flights }.thenBy { it.name })

    /** Each flight's aircraft's age then, for aircraft with a build date ([Aircraft.built]). */
    private fun ages(flights: List<Flight>, aircraft: List<Aircraft>, ref: ReferenceData?): List<Aged> {
        val byId = aircraft.associateBy { it.id }
        return flights.mapNotNull { f ->
            val a = f.aircraftId?.let(byId::get) ?: return@mapNotNull null
            val built = builtOn(a.built) ?: return@mapNotNull null
            val months = ChronoUnit.MONTHS.between(built, date(f.flightDate)).toInt().takeIf { it >= 0 } ?: return@mapNotNull null
            Aged(a.model.ifEmpty { typeName(f, ref).orEmpty() }, months, f)
        }
    }

    /** A build date as kept ("2007", "2007-11", "2007-11-15"), as its first day. */
    fun builtOn(built: String): LocalDate? {
        val parts = built.split('-').mapNotNull { it.toIntOrNull() }
        return runCatching {
            when (parts.size) {
                1 -> LocalDate.of(parts[0], 1, 1)
                2 -> LocalDate.of(parts[0], parts[1], 1)
                3 -> LocalDate.of(parts[0], parts[1], parts[2])
                else -> null
            }
        }.getOrNull()
    }

    /** The two machine-readable lines of the data page, 44 characters each: the name (when shown) and the totals. */
    fun mrz(surname: String, given: String, flights: Int, km: Double, hours: Long, countries: Int, airports: Int, airlines: Int): Pair<String, String> {
        // Accents dropped (MARÍA → MARIA), then each run of other characters one filler, as on passports.
        fun clean(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]+"), "<").trim('<')
        fun pad(s: String) = (s + "<".repeat(44)).take(44)
        val name = if (surname.isBlank() && given.isBlank()) "" else clean(surname) + "<<" + clean(given)
        val totals = "%04dFLT<%07dKM<%04dH<%02dCTY<%02dAPT<%02dAL".format(Locale.ROOT, flights, Math.round(km), hours, countries, airports, airlines)
        return pad("P<ARC$name") to pad(totals)
    }
}
