package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import java.util.Locale

/**
 * A passport as the cache builds it ([LogbookEngine]): [Passport.Book.of] line by line, with what it works out per flight
 * read from [FlightFacts] and what depends on other years given ([Cross]), so the result equals Book.of's.
 */
internal object PassportBuild {
    /**
     * What a year's passport takes from the flights before it: how many flights up to the end of its year ([number]),
     * each airline's first flight date among them ([firstDate]), the countries reached in earlier years ([seen]), the
     * first flight date of all ([since]) and its [milestones].
     */
    class Cross(
        val number: Int,
        val firstDate: (String) -> Long?,
        val seen: Set<String>,
        val since: Long?,
        val milestones: List<Milestones.Milestone>,
    )

    /** The all-time passport's parts added up from the years' passports (level 2): each exactly what Book.of adds up. */
    class Merged(
        val airMinutes: Long,
        val emissionsOverTime: List<Pair<Int, Double>>,
        val flightsOverTime: List<Pair<Int, Int>>,
        val days: Map<Int, Int>,
        val records: Records.All,
    )

    /** Lookups kept between updates (with the reference data they came from). */
    class Memo(val ref: ReferenceData?) {
        private val cities = HashMap<String, String>()
        private val geodesics = HashMap<List<Double>, Double>()
        private val middles = HashMap<Pair<List<Pair<Double, Double>>, Double?>, Double>()

        fun city(code: String): String = cities.getOrPut(code) { ref?.airport(code)?.city.orEmpty() }

        fun km(a: Airport, b: Airport): Double = geodesics.getOrPut(listOf(a.lat, a.lon, b.lat, b.lon)) { pl.u8cat.arctern.data.Enricher.geodesicKm(a.lat, a.lon, b.lat, b.lon) }

        fun middle(routes: List<Pair<Double, Double>>, home: Double?): Double {
            if (middles.size > 256) middles.clear()
            return middles.getOrPut(routes to home) { PassportMap.middle(routes, home) }
        }
    }

    /**
     * The book of [year] (null: all time) of [taken], its flights' facts in departure order, with [home] worked out for
     * it, [cross] the rest ([merged]: the all-time book's sums from the years'); prices toward [currency].
     */
    fun book(
        year: Int?, taken: List<FlightFacts>, cross: Cross, home: String?, ref: ReferenceData?, currency: String, memo: Memo,
        merged: Merged? = null,
    ): Passport.Book {
        val flights = taken.map { it.flight }
        val names = Stats.AirportNames(flights)
        val countries = countries(taken)
        val positions = taken.mapNotNull { it.positions }
        val delays = TimeStats.Delays(taken.mapNotNull { it.delay })
        val homeAirport = home?.let { ref?.airport(it) }
        val drawn = routes(flights, positions)
        val visited = positions.flatMap { listOf(it.first, it.second) }.distinctBy { it.iata.ifEmpty { it.icao } }
        val types = types(taken)
        val ages = taken.mapNotNull { x -> x.age?.let { Passport.Aged(it.type, it.months, x.flight) } }
        val seats = flights.map { it.seatNumber.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount()
        return Passport.Book(
            year = year,
            flights = flights,
            number = cross.number,
            km = flights.sumOf { it.distance },
            airMinutes = merged?.airMinutes ?: taken.sumOf { (it.airTime?.minutes ?: 0).toLong() },
            airlines = airlines(taken, cross.firstDate),
            airports = airports(flights, names, memo),
            countries = countries,
            newCountries = if (year == null) emptyList() else countries.filter { it.name !in cross.seen },
            continents = continents(countries, ref),
            home = home,
            // Either way counts; shown from home when home is one end.
            mostFlown = flights.map { listOf(names.departure(it), names.arrival(it)).sorted() }.filter { p -> p.none { it.isEmpty() } }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                ?.let { p -> (if (p[1] == home) p.reversed() else p).joinToString(" – ") },
            since = cross.since,
            routes = drawn,
            mapMiddle = memo.middle(drawn.map { it.depLon to it.arrLon }, homeAirport?.lon),
            north = visited.maxByOrNull { it.lat }, south = visited.minByOrNull { it.lat },
            types = types,
            makers = types.groupBy { it.name.substringBefore(' ') }.map { (k, v) -> k to v.sumOf { it.flights } }.sortedByDescending { it.second },
            tail = Stats.topRegistrations(flights).firstOrNull { it.count > 1 }?.let { r ->
                val on = taken.filter { Stats.registration(it.flight) == r.label }
                Passport.Tail(r.label, on.firstNotNullOfOrNull { it.derived.typeName }.orEmpty(), on.map { it.flight })
            },
            oldest = ages.maxByOrNull { it.months },
            newest = ages.minByOrNull { it.months },
            favoriteSeat = seats.maxByOrNull { it.value }?.key,
            favoriteSeatTimes = seats.maxOfOrNull { it.value } ?: 0,
            positions = Stats.seatPositions(flights),
            cabins = Stats.cabinClasses(flights),
            withoutSeat = flights.count { it.seatNumber.isBlank() && it.seatType.isBlank() },
            seatWithoutType = flights.count { it.seatNumber.isNotBlank() && it.seatType.isBlank() },
            delays = delays,
            punctual = TimeStats.delaysBy(delays) { CardSettings.airline(it) }.filter { it.label.isNotEmpty() && it.delays.count >= Passport.MIN_PUNCTUAL },
            spending = spending(taken, year, currency),
            emissions = LogbookFolds.emissions(taken),
            emissionsOverTime = merged?.emissionsOverTime ?: if (year == null) {
                taken.groupBy { it.year }.let { by -> years(by.keys).map { y -> y to LogbookFolds.emissions(by[y].orEmpty()).co2 } }
            } else {
                taken.groupBy { it.month }.let { m -> (1..12).map { it to LogbookFolds.emissions(m[it].orEmpty()).co2 } }
            },
            emissionsByCabin = taken.groupBy { it.flight.cabinClass.trim().ifEmpty { "Not given" } }
                .map { (c, list) -> c to LogbookFolds.emissions(list).co2 }.filter { it.second > 0 }.sortedByDescending { it.second },
            mostEmissions = taken.mapNotNull { x -> x.derived.emissions?.let { x.flight to it.co2 } }.maxByOrNull { it.second },
            // Taken is in departure order already: Records' own sort keeps it.
            records = merged?.records ?: LogbookFolds.records(taken, ref, taken),
            farthest = homeAirport?.let { h -> visited.map { it to memo.km(h, it) }.maxByOrNull { it.second } },
            days = merged?.days ?: taken.groupingBy { it.dayOfYear }.eachCount(),
            flightsOverTime = merged?.flightsOverTime ?: if (year == null) {
                taken.groupingBy { it.year }.eachCount().let { by -> years(by.keys).map { y -> y to (by[y] ?: 0) } }
            } else {
                taken.groupingBy { it.month }.eachCount().let { m -> (1..12).map { it to (m[it] ?: 0) } }
            },
            busiestMonth = taken.groupingBy { it.month }.eachCount().filter { it.value > 1 }
                .maxWithOrNull(compareBy({ it.value }, { it.key }))?.let { Passport.Busiest(Passport.MONTHS[it.key - 1], it.value) },
            busiestDay = flights.groupingBy { it.flightDate }.eachCount().filter { it.value > 1 }.maxWithOrNull(compareBy({ it.value }, { it.key }))
                ?.let { Passport.Busiest(Format.date(it.key), it.value) },
            longestGap = flights.zipWithNext().maxByOrNull { (a, b) -> b.flightDate - a.flightDate }?.takeIf { (a, b) -> b.flightDate > a.flightDate },
            milestones = cross.milestones,
        )
    }

    /** [book] with the parts that come from earlier years ([cross]) as they are now; the rest is its own year's. */
    fun patch(book: Passport.Book, cross: Cross): Passport.Book {
        val airlines = book.airlines.map { a ->
            val since = cross.firstDate(a.name) ?: a.firstDate
            if (since == a.firstDate) a else a.copy(firstYear = Passport.year(since), firstDate = since)
        }
        val newCountries = if (book.year == null) emptyList() else book.countries.filter { it.name !in cross.seen }
        return if (book.number == cross.number && airlines == book.airlines && newCountries == book.newCountries && book.since == cross.since &&
            book.milestones == cross.milestones
        ) book else book.copy(number = cross.number, airlines = airlines, newCountries = newCountries, since = cross.since, milestones = cross.milestones)
    }

    /** Every year from the first of [present] to the last. */
    private fun years(present: Set<Int>): List<Int> = if (present.isEmpty()) emptyList() else (present.min()..present.max()).toList()

    /** As Book.of's airports: departures and arrivals counted, most first; each with the first city given, else the bundled one. */
    private fun airports(flights: List<Flight>, names: Stats.AirportNames, memo: Memo): List<Passport.AirportCount> {
        val count = LinkedHashMap<String, Int>()
        val city = HashMap<String, String>()
        for (f in flights) {
            for ((code, place) in listOf(names.departure(f) to f.departureCity, names.arrival(f) to f.arrivalCity)) {
                if (code.isEmpty()) continue
                count[code] = (count[code] ?: 0) + 1
                if (place.isNotEmpty()) city.putIfAbsent(code, place)
            }
        }
        return count.entries.map { (code, n) -> Passport.AirportCount(code, city[code] ?: memo.city(code), n) }
            .sortedWith(compareByDescending<Passport.AirportCount> { it.flights }.thenBy { it.code })
    }

    /** As Book.of's countries: each from the first flight there, with its continent. */
    private fun countries(taken: List<FlightFacts>): List<Passport.Country> {
        val out = LinkedHashMap<String, Passport.Country>()
        for (x in taken) {
            val f = x.flight
            if (f.departureCountry.isNotBlank() && f.departureCountry !in out) {
                out[f.departureCountry] = Passport.Country(f.departureCountry, f, f.departureIata, x.derived.depContinent)
            }
            if (f.arrivalCountry.isNotBlank() && f.arrivalCountry !in out) {
                out[f.arrivalCountry] = Passport.Country(f.arrivalCountry, f, f.arrivalIata, x.derived.arrContinent)
            }
        }
        return out.values.toList()
    }

    private fun continents(countries: List<Passport.Country>, ref: ReferenceData?): List<Passport.Continent> {
        val totals = ref?.countriesPerContinent.orEmpty()
        return listOf("EU", "AS", "NA", "SA", "AF", "OC").map { code ->
            Passport.Continent(code, Stats.CONTINENT_NAMES.getValue(code), totals[code] ?: 0, countries.filter { it.continent == code })
        }
    }

    /** As Book.of's airlines, each first flown on [firstDate] (among the flights up to the book's end). */
    private fun airlines(taken: List<FlightFacts>, firstDate: (String) -> Long?): List<Passport.AirlineCount> =
        taken.filter { it.airline.isNotEmpty() }.groupBy { it.airline }.map { (name, list) ->
            val since = firstDate(name) ?: list.first().flight.flightDate
            Passport.AirlineCount(name, list.size, Passport.year(since), Passport.year(list.last().flight.flightDate), list.first().shown, since)
        }.sortedWith(compareByDescending<Passport.AirlineCount> { it.flights }.thenBy { it.name })

    /** As Book.of's routes: each once either way, with how often it was flown. */
    private fun routes(flights: List<Flight>, positions: List<Pair<Airport, Airport>>): List<Passport.Route> {
        if (flights.isEmpty()) return emptyList()
        return positions.groupBy { (a, b) -> listOf(a.lat to a.lon, b.lat to b.lon).sortedWith(compareBy({ it.first }, { it.second })) }
            .map { (_, list) -> list.first().let { (a, b) -> Passport.Route(a.lat, a.lon, b.lat, b.lon, list.size) } }
            .sortedBy { it.flown }
    }

    /** As Book.of's types, from the facts' type names and times in the air. */
    private fun types(taken: List<FlightFacts>): List<Passport.TypeCount> =
        taken.mapNotNull { x -> x.derived.typeName?.let { it to x } }.groupBy({ it.first }, { it.second }).map { (name, list) ->
            Passport.TypeCount(name, list.size, list.sumOf { (it.airTime?.minutes ?: 0).toLong() })
        }.sortedWith(compareByDescending<Passport.TypeCount> { it.flights }.thenBy { it.name })

    /** As Book.of's spending: the trips of the book's flights, a year's rebuilt from its own. */
    private fun spending(taken: List<FlightFacts>, year: Int?, currency: String): Passport.Spending? {
        val perTrip = ArrayList<Pair<List<FlightFacts>, Double?>>()
        val spend = LogbookFolds.spend(LogbookFolds.trips(taken), currency, perTrip) ?: return null
        val added = perTrip.mapNotNull { (trip, total) -> total?.let { trip.map { x -> x.flight } to it } }
        val overTime = when {
            added.isEmpty() -> emptyList()
            year == null -> added.groupBy({ Passport.year(it.first.first().flightDate) }, { it.second })
                .let { by -> years(by.keys).map { y -> y to by[y].orEmpty().sum() } }
            else -> added.groupBy({ Passport.month(it.first.first().flightDate) }, { it.second })
                .let { by -> (1..12).map { m -> m to by[m].orEmpty().sum() } }
        }
        return Passport.Spending(
            spend = spend,
            trips = added.size,
            flights = added.sumOf { it.first.size },
            overTime = overTime,
            byCabin = added.groupBy({ (trip, _) -> trip.maxBy { it.distance }.cabinClass.trim().ifEmpty { "Not given" } }, { it.second })
                .map { (cabin, costs) -> cabin to costs.sum() }.filter { it.second > 0 }.sortedByDescending { it.second },
            most = added.maxByOrNull { it.second },
        )
    }
}
