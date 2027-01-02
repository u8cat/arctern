package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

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
     * flight of it as cards show it ([CardSettings.shown], for its icon).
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

    /**
     * What a book's flights cost: [spend] as Stats adds it up ([Money.spend]), and the trips its total holds: [trips] of
     * them, with [flights] flights.
     */
    data class Spending(
        val spend: Money.Spend,
        val trips: Int,
        val flights: Int,
        /**
         * In the total's currency by the year of each trip's first flight, every year from the first such trip to the
         * last; in a year's book by month (1–12, every month). Empty without a total.
         */
        val overTime: List<Pair<Int, Double>>,
        /** By the cabin of each trip's longest flight ("Not given" without one), the most first; none left out. */
        val byCabin: List<Pair<String, Double>>,
        /** The trip that cost the most, with what it cost. */
        val most: Pair<List<Flight>, Double>?,
    )

    // A data class: the cached books ([LogbookEngine]) are checked against Book.of worked out afresh.
    data class Book(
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
        /** The page 1 map's middle longitude ([PassportMap.middle]): the fewest routes across its edge, home nearest it. */
        val mapMiddle: Double,
        val types: List<TypeCount>,
        val makers: List<Pair<String, Int>>,
        val tail: Tail?,
        val oldest: Aged?, val newest: Aged?,
        val favoriteSeat: String?, val favoriteSeatTimes: Int,
        val positions: List<Stats.Ranked>,
        val cabins: List<Stats.Ranked>,
        /** Flights with neither a seat number nor a seat type. */
        val withoutSeat: Int,
        /** Flights with a seat number but no seat type (window, middle or aisle): in [positions] they are none. */
        val seatWithoutType: Int,
        val delays: TimeStats.Delays,
        val punctual: List<TimeStats.DelayGroup>,
        /** What the flights cost; null when none has a payment. */
        val spending: Spending?,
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
             * their ages, [ref] for places, [taxi] for air time; what they cost in [currency] (the user's, "" for none)
             * at [rates], with the payment methods of [payments].
             */
            fun of(
                flights: List<Flight>, aircraft: List<Aircraft>, ref: ReferenceData?, taxi: TaxiTimes, year: Int? = null,
                currency: String = "", rates: ExchangeRates.History? = null, payments: PaymentBook = Payments.book,
                now: Long = System.currentTimeMillis(),
                // The user's land travels (the home airport's stays).
                landTravels: List<LandTravel> = emptyList(),
            ): Book {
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
                val home = home(taken, ref, year, now, if (year == null) landTravels else landTravels.filter { Passport.year(it.travelDate) == year })
                val homeAirport = home?.let { ref?.airport(it) }
                val drawn = routes(taken, positions)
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
                    routes = drawn,
                    mapMiddle = PassportMap.middle(drawn.map { it.depLon to it.arrLon }, homeAirport?.lon),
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
                    seatWithoutType = taken.count { it.seatNumber.isNotBlank() && it.seatType.isBlank() },
                    delays = delays,
                    punctual = TimeStats.delaysBy(delays) { CardSettings.airline(it) }.filter { it.label.isNotEmpty() && it.delays.count >= MIN_PUNCTUAL },
                    spending = spending(taken, year, currency, rates, payments),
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

    /**
     * What [flights] (a book's: a year's only that year's, trips rebuilt from them as Stats does) cost in [currency]; null
     * when none has a payment. A trip is in the total when [Money.spend] adds it up: every payment converted.
     */
    private fun spending(flights: List<Flight>, year: Int?, currency: String, rates: ExchangeRates.History?, payments: PaymentBook): Spending? {
        val spend = Money.spend(flights, currency, rates, payments) ?: return null
        // Each trip alone, as Money.spend adds it up: null without a payment, or with one that can't be converted.
        val added = Groups.trips(flights).mapNotNull { trip -> Money.spend(trip, currency, rates, payments)?.total?.let { trip to it } }
        val overTime = when {
            added.isEmpty() -> emptyList()
            year == null -> added.groupBy({ Passport.year(it.first.first().flightDate) }, { it.second })
                .let { by -> years(by.keys).map { y -> y to by[y].orEmpty().sum() } }
            else -> added.groupBy({ Passport.month(it.first.first().flightDate) }, { it.second })
                .let { by -> (1..12).map { m -> m to by[m].orEmpty().sum() } }
        }
        return Spending(
            spend = spend,
            trips = added.size,
            flights = added.sumOf { it.first.size },
            overTime = overTime,
            // Ties to the trip's first flight of that length.
            byCabin = added.groupBy({ (trip, _) -> trip.maxBy { it.distance }.cabinClass.trim().ifEmpty { "Not given" } }, { it.second })
                .map { (cabin, costs) -> cabin to costs.sum() }.filter { it.second > 0 }.sortedByDescending { it.second },
            most = added.maxByOrNull { it.second },
        )
    }

    /** Within this of an airport, a stay counts as around it: the city's other airports, a trip by land to the next flight. */
    const val NEARBY_KM = 100.0

    /**
     * The home airport of the book of [year] (null: all time): of the airports its flights ([taken]) left from or arrived
     * at, the one stayed around longest in the book's time ([stays] on the book's flights and [land] travels only, so
     * a book never changes with another year's; at it or within [NEARBY_KM], grouped after [stays] has shared the
     * trips by land not recorded); ties to the longer stay at the airport itself, then the more departures, then the later last one.
     * A connection is a short stay and a trip's destination a longer one, so home is where the time between trips is spent.
     */
    internal fun home(taken: List<Flight>, ref: ReferenceData?, year: Int?, now: Long, land: List<LandTravel> = emptyList()): String? {
        val names = Stats.AirportNames(taken)
        val candidates = taken.flatMap { listOf(names.departure(it), names.arrival(it)) }.filter { it.isNotEmpty() }.distinct()
        if (candidates.isEmpty()) return null
        // The book's time: its year, or all time from the start of the first flight's year; until now at the latest.
        val from = yearStart(year ?: Passport.year(taken.minOf { FlightTimes.departureOrDate(it) }))
        val until = minOf(now, year?.let { yearStart(it + 1) } ?: Long.MAX_VALUE)
        val stay = stays(taken, names, from, until, land, ref)
        val places = Places(ref)
        // Each candidate's once: the comparisons below ask for both sides' again and again.
        val around = candidates.associateWith { code -> stay.entries.sumOf { (c, ms) -> if (c == code || places.near(code, c)) ms else 0L } }
        val departures = taken.groupingBy { names.departure(it) }.eachCount()
        val lastOut = taken.groupBy { names.departure(it) }.mapValues { (_, l) -> l.maxOf { FlightTimes.departureOrDate(it) } }
        return candidates.maxWithOrNull(compareBy({ around.getValue(it) }, { stay[it] ?: 0L }, { departures[it] ?: 0 }, { lastOut[it] ?: Long.MIN_VALUE }))
    }

    /**
     * Airports' places by code ([ref]'s; none at 0°, 0°, where one without coordinates sits) and the geodesic from one to
     * another, each worked out once: a book asks about the same airports again and again, and the geodesic is iterative.
     */
    private class Places(private val ref: ReferenceData?) {
        private val places = HashMap<String, Airport?>()
        private val distances = HashMap<Pair<String, String>, Double>()

        fun of(code: String): Airport? =
            if (code in places) places[code] else ref?.airport(code)?.takeIf { it.lat != 0.0 || it.lon != 0.0 }.also { places[code] = it }

        /**
         * The geodesic from [a] to [b] in km, that way round (the other way it may differ in the last digit); null
         * without both places.
         */
        fun km(a: String, b: String): Double? {
            val p = of(a) ?: return null
            val q = of(b) ?: return null
            return distances.getOrPut(a to b) { Enricher.geodesicKm(p.lat, p.lon, q.lat, q.lon) }
        }

        /**
         * Whether [b] is within [NEARBY_KM] of [a] ([km]); not without both places. A degree of latitude is at least
         * 110.57 km (at the equator) and no way between two latitudes is shorter than the meridian's, so airports more
         * than a degree apart north to south are farther, without working out the geodesic.
         */
        fun near(a: String, b: String): Boolean {
            val p = of(a) ?: return false
            val q = of(b) ?: return false
            if (abs(p.lat - q.lat) > 1.0) return false
            return km(a, b)?.let { it <= NEARBY_KM } == true
        }
    }

    /** A land journey's distance by road or rail over the straight (great-circle) one (Newell 1980; Ballou et al. 2002). */
    internal const val LAND_CIRCUITY = 1.2
    /** A land journey's average speed in km/h: an assumption (motorway driving, intercity rail). */
    internal const val LAND_KMH = 100.0
    /** Hours spent travelling a day, on average over time: the travel time budget (Zahavi; Schafer and Victor 2000). */
    internal const val TRAVEL_HOURS_PER_DAY = 1.1

    /**
     * The least sensible stay, in days, at an end of a trip by land [km] long (straight line): the journey's hours
     * ([LAND_CIRCUITY], [LAND_KMH]) spread over days at the travel time budget ([TRAVEL_HOURS_PER_DAY]); nobody travels
     * half a day by land to leave at once. 1,000 km: about 11 days.
     */
    internal fun minimalStayDays(km: Double): Double = LAND_CIRCUITY * km / LAND_KMH / TRAVEL_HOURS_PER_DAY

    /**
     * [waits] with each trip by land's end that has no stay of its own (no wait at it alone among [waits]) given its
     * [minimalStayDays] as a stay of its own, at most half the trip: the trip's first part at the airport arrived at, its
     * last part at the one left from; the rest stays a trip by land for [splits]. Without the two airports' [places], none.
     */
    private fun withMinimalStays(waits: List<Wait>, places: Places): List<Wait> {
        val own = waits.filter { it.at == it.next }.map { it.at }.toSet()
        return waits.flatMap { w ->
            if (w.at == w.next || w.at.isEmpty() || w.next.isEmpty()) return@flatMap listOf(w)
            val km = places.km(w.at, w.next) ?: return@flatMap listOf(w)
            val least = (minimalStayDays(km) * DAY_MS).toLong()
            val half = (w.end - w.start) / 2
            val first = if (w.at in own) 0L else minOf(least, half)
            val last = if (w.next in own) 0L else minOf(least, half)
            listOf(Wait(w.at, w.at, w.start, w.start + first), Wait(w.at, w.next, w.start + first, w.end - last), Wait(w.next, w.next, w.end - last, w.end))
                .filter { it.end > it.start }
        }
    }

    /**
     * [waits] with each wait between two airports within [NEARBY_KM] of each other (landed at JFK, the next leg from
     * EWR) as stays, half at each: the traveler stayed around that city, not on a trip by land to estimate; so a city's
     * airports have stays of their own when trips by land elsewhere are shared. Without the two airports' [places], as is.
     */
    private fun withSameCityStays(waits: List<Wait>, places: Places): List<Wait> =
        waits.flatMap { w ->
            if (w.at == w.next || !places.near(w.at, w.next)) return@flatMap listOf(w)
            val mid = w.start + (w.end - w.start) / 2
            listOf(Wait(w.at, w.at, w.start, mid), Wait(w.next, w.next, mid, w.end)).filter { it.end > it.start }
        }

    /** Most rounds of [splits]; they stop sooner once no airport's time moves by a minute. */
    internal const val SPLIT_ROUNDS = 1000
    private const val SPLIT_SETTLED_MS = 60_000.0
    private const val DAY_MS = 86_400_000.0

    /** The time from a flight's arrival at [at] to the next flight's departure from [next] ([at] again: a stay there). */
    internal class Wait(val at: String, val next: String, val start: Long, val end: Long)

    /** Each wait's share at the airport arrived at ([splits]), and the rounds it took to settle. */
    internal class Split(val share: DoubleArray, val rounds: Int)

    private fun yearStart(year: Int): Long = LocalDate.of(year, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** A leg of a book's timeline: a flight, or a land travel the user recorded. */
    private class Leg(val from: String, val leaves: Long, val to: String, val arrives: Long)

    /**
     * The waits of a book's [flights] and [land] travels, in time order (a flight by [FlightTimes.departureOrDate]),
     * within [from] until [until]: at the first leg's departure airport from [from] (the year's start: where the year
     * began), between legs (at the airport arrived at until the next leg leaves; from another airport, a trip by land not
     * recorded), and at the last leg's arrival airport until [until] (the year's end or now). The legs themselves (in the
     * air, on the road) count nowhere. Only the book's own legs: no other year's change it.
     */
    internal fun waits(
        flights: List<Flight>, names: Stats.AirportNames, from: Long, until: Long, land: List<LandTravel> = emptyList(), taxi: TaxiTimes = TaxiTimes(),
    ): List<Wait> {
        val legs = (flights.map { f ->
            val leftAt = FlightTimes.departureOrDate(f)
            // Without an arrival, its duration after it left: a file's, else estimated from its distance ([taxi]).
            Leg(names.departure(f), leftAt, names.arrival(f), f.actualArrUtc ?: f.landingUtc ?: f.arrUtc ?: (leftAt + (FlightTimes.duration(f, taxi)?.minutes ?: 0) * 60_000L))
        } + land.map { Leg(names.of(it.departureIata, it.departureIcao), it.departureUtc, names.of(it.arrivalIata, it.arrivalIcao), maxOf(it.departureUtc, it.arrivalUtc)) })
            .sortedBy { it.leaves }
        val first = legs.firstOrNull() ?: return emptyList()
        return (listOf(Wait(first.from, first.from, from, first.leaves)) + legs.mapIndexed { i, leg ->
            val following = legs.getOrNull(i + 1)
            if (following == null) Wait(leg.to, leg.to, leg.arrives, until) else Wait(leg.to, following.from, leg.arrives, following.leaves)
        }).map { Wait(it.at, it.next, maxOf(it.start, from), minOf(it.end, until)) }.filter { it.end > it.start }
    }

    /**
     * For each wait, the share of its time at the airport arrived at; a trip by land (the next flight leaving from another
     * airport) gives the rest to that one. Each round shares every such trip by its two airports' times in the round before
     * (its own stays and its shares, among [waits]: a book's), every airport starting with a day (half and half); the rounds
     * stop once no airport's time moves by a minute ([SPLIT_ROUNDS] at most). This is the EM estimate of where the days
     * were: it never lowers a concave likelihood, so it converges to its maximum. An airport with no stay of its own,
     * joined by trips to one with stays, ends up with none of their time; trips among airports none of which has a stay of
     * its own keep the first round's half and half. [start] gives the first round's shares instead (for tests: the
     * result doesn't depend on them wherever an airport of the trip has a stay of its own).
     */
    internal fun splits(waits: List<Wait>, start: DoubleArray? = null): Split {
        val share = DoubleArray(waits.size) { 0.5 }
        val trips = waits.indices.filter { waits[it].at != waits[it].next && waits[it].at.isNotEmpty() && waits[it].next.isNotEmpty() }
        if (trips.isEmpty()) return Split(share, 0)
        val known = HashMap<String, Double>()
        for (w in waits) if (w.at == w.next) known.merge(w.at, (w.end - w.start).toDouble(), Double::plus)
        val airports = trips.flatMap { listOf(waits[it].at, waits[it].next) }.toSet()
        var time: Map<String, Double> = airports.associateWith { DAY_MS }
        repeat(SPLIT_ROUNDS) { round ->
            for (i in trips) share[i] = if (round == 0 && start != null) start[i]
                else time.getValue(waits[i].at).let { a -> a / (a + time.getValue(waits[i].next)) }
            val next = airports.associateWithTo(HashMap()) { known[it] ?: 0.0 }
            for (i in trips) {
                val length = (waits[i].end - waits[i].start).toDouble()
                next.merge(waits[i].at, length * share[i], Double::plus)
                next.merge(waits[i].next, length * (1 - share[i]), Double::plus)
            }
            val settled = airports.all { abs(next.getValue(it) - time.getValue(it)) < SPLIT_SETTLED_MS }
            time = next
            if (settled) return Split(share, round + 1)
        }
        return Split(share, SPLIT_ROUNDS)
    }

    /**
     * Milliseconds spent at each airport within [from] until [until] (a book's time) by a book's [flights] ([waits]):
     * and [land] travels: each wait at its airport; one between two airports of a city half at each ([withSameCityStays]);
     * a trip by land not recorded first at the airport arrived at and then at the next one, as [splits] shares it by the
     * book's own stays, an end with no stay of its own first given its least sensible stay ([withMinimalStays], with
     * [ref]'s places).
     */
    internal fun stays(
        flights: List<Flight>, names: Stats.AirportNames, from: Long, until: Long, land: List<LandTravel> = emptyList(), ref: ReferenceData? = null,
    ): Map<String, Long> {
        val stays = HashMap<String, Long>()
        fun add(code: String, start: Long, end: Long) {
            if (code.isNotEmpty() && end > start) stays[code] = (stays[code] ?: 0L) + (end - start)
        }
        val places = Places(ref)
        val waits = withMinimalStays(withSameCityStays(waits(flights, names, from, until, land, ref?.taxiTimes ?: TaxiTimes()), places), places)
        val share = splits(waits).share
        waits.forEachIndexed { i, w ->
            if (w.at == w.next) add(w.at, w.start, w.end)
            else (w.start + ((w.end - w.start) * share[i]).toLong()).let { mid -> add(w.at, w.start, mid); add(w.next, mid, w.end) }
        }
        return stays
    }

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
            // The flight as shown, so its icon is of the airline the row is named for (the operating one, when cards show that).
            AirlineCount(name, list.size, year(since), year(list.last().flightDate), CardSettings.shown(list.first()), since)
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
