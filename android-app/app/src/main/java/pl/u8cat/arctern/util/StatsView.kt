package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import pl.u8cat.arctern.ui.screens.busiestMonth

/**
 * What the Stats tab shows for all years ([year] 0) or one year: everything it works out from the flights taken. Kept by
 * the cache ([LogbookEngine]); [of] works it out afresh, as the tab did, and is what the cache is checked against.
 */
data class StatsView(
    val year: Int,
    val aircraft: List<Stats.Ranked>,
    val airlines: List<Stats.Ranked>,
    val routes: List<Stats.Ranked>,
    val airports: List<Stats.Ranked>,
    val registrations: List<Stats.Ranked>,
    val countries: List<Stats.Ranked>,
    val early: List<Flight>,
    val night: List<Flight>,
    val wideBody: List<Flight>,
    val busiestYear: Pair<Int, Int>?,
    /** The busiest month (0 = January) and its flights ([busiestMonth]). */
    val topMonth: Pair<Int, Int>?,
    val delays: TimeStats.Delays,
    val records: Records.All,
    val seatPositions: List<Stats.Ranked>,
    val classes: List<Stats.Ranked>,
    val reasons: List<Stats.Ranked>,
    val scopes: List<Stats.Ranked>,
    val continents: List<Stats.Ranked>,
    val spend: Money.Spend?,
    val delaysByAirline: List<TimeStats.DelayGroup>,
    val delaysByRoute: List<TimeStats.DelayGroup>,
    val delaysByDeparture: List<TimeStats.DelayGroup>,
    val yearCounts: List<Pair<Int, Int>>,
    /** Flights by month (12): all years' together, or the year's. */
    val monthlyCounts: List<Int>,
    val weekdayCounts: List<Int>,
    val overall: OverallStats,
    val airTotal: TimeStats.AirTotal,
) {
    companion object {
        /**
         * The view of [taken] (the flights taken, as the app lists them) for [year] (0: all years), worked out afresh as
         * the Stats tab did: prices in [currency] at [rates] with [book]'s methods, airlines as [CardSettings.codeshare].
         */
        fun of(taken: List<Flight>, year: Int, ref: ReferenceData?, currency: String, rates: ExchangeRates.History?, book: PaymentBook): StatsView {
            val flights = if (year == 0) taken else Stats.flightsForYear(taken, year)
            val taxi = ref?.taxiTimes ?: TaxiTimes()
            val delays = TimeStats.delays(flights, taxi)
            val airportNames = Stats.AirportNames(flights)
            return StatsView(
                year = year,
                aircraft = Stats.topAircraft(flights),
                airlines = Stats.topAirlines(flights),
                routes = Stats.topRoutes(flights),
                airports = Stats.topAirports(flights),
                registrations = Stats.topRegistrations(flights),
                countries = Stats.topCountries(flights),
                early = Stats.earlyFlightList(flights),
                night = Stats.nightFlightList(flights),
                wideBody = Stats.wideBodyFlights(flights),
                busiestYear = Stats.busiestYear(flights),
                topMonth = busiestMonth(flights),
                delays = delays,
                records = Records.of(flights, ref),
                seatPositions = Stats.seatPositions(flights),
                classes = Stats.cabinClasses(flights),
                reasons = Stats.reasons(flights),
                scopes = Stats.scopes(flights, ref),
                continents = Stats.continents(flights, ref),
                spend = Money.spend(flights, currency, rates, book),
                delaysByAirline = TimeStats.delaysBy(delays) { CardSettings.airline(it) },
                delaysByRoute = TimeStats.delaysBy(delays) { airportNames.route(it) },
                delaysByDeparture = TimeStats.delaysBy(delays) { airportNames.departure(it) },
                yearCounts = Stats.yearCounts(flights),
                monthlyCounts = if (year == 0) Stats.monthlyCountsAll(taken) else Stats.monthlyCounts(taken, year),
                weekdayCounts = Stats.weekdayCounts(flights),
                overall = Stats.overall(flights, taxi),
                airTotal = TimeStats.airTotal(flights, taxi),
            )
        }
    }
}

/**
 * The Stats views as the cache builds them ([LogbookEngine]): a year's from its flights' facts (level 2, redone only
 * when one of them changed); all years' from the years' views where adding up or joining them gives exactly what
 * working it out afresh does, and from the facts of every flight where the order of the flights decides (sums of
 * distances and prices, rankings, names of airports).
 */
internal object StatsViews {
    /** The view of [year]'s flights' [facts], in the order the app lists them; prices toward [currency]. */
    fun year(year: Int, facts: List<FlightFacts>, ref: ReferenceData?, currency: String): StatsView {
        val flights = facts.map { it.flight }
        val delays = TimeStats.Delays(facts.mapNotNull { it.delay })
        val monthly = IntArray(12).also { m -> facts.forEach { m[it.statsMonth]++ } }.toList()
        return view(
            year, facts, flights, delays, ref, currency,
            early = facts.filter { it.derived.localHour in 5..7 }.map { it.flight },
            night = facts.filter { it.derived.localHour.let { h -> h >= 22 || h in 0..4 } }.map { it.flight },
            wideBody = facts.filter { it.derived.wideBody }.map { it.flight },
            counts = LinkedHashMap<Int, Int>().also { m -> facts.forEach { m[it.statsYear] = (m[it.statsYear] ?: 0) + 1 } },
            records = LogbookFolds.records(facts, ref, facts.sortedBy { it.departureOrDate }),
            monthly = monthly,
            weekdays = IntArray(7).also { w -> facts.forEach { w[it.weekday]++ } }.toList(),
            air = airTotal(facts),
        )
    }

    /**
     * The view of all years: [facts] of every flight in the order the app lists them, [years] each year's view in the
     * order the years first come ([contiguous]: each year's flights come together, so joining the years' lists keeps the
     * order); [rank] a flight's place by departure (the records' first of equal ones).
     */
    fun all(facts: List<FlightFacts>, years: List<StatsView>, contiguous: Boolean, rank: (Flight) -> Int, ref: ReferenceData?, currency: String): StatsView {
        val flights = facts.map { it.flight }
        fun join(part: (StatsView) -> List<Flight>, whole: () -> List<Flight>) = if (contiguous) years.flatMap(part) else whole()
        val monthly = IntArray(12).also { m -> years.forEach { v -> v.monthlyCounts.forEachIndexed { i, n -> m[i] += n } } }.toList()
        val weekdays = IntArray(7).also { w -> years.forEach { v -> v.weekdayCounts.forEachIndexed { i, n -> w[i] += n } } }.toList()
        return view(
            0, facts, flights,
            delays = TimeStats.Delays(if (contiguous) years.flatMap { it.delays.delays } else facts.mapNotNull { it.delay }),
            ref = ref, currency = currency,
            early = join({ it.early }) { facts.filter { it.derived.localHour in 5..7 }.map { it.flight } },
            night = join({ it.night }) { facts.filter { it.derived.localHour.let { h -> h >= 22 || h in 0..4 } }.map { it.flight } },
            wideBody = join({ it.wideBody }) { facts.filter { it.derived.wideBody }.map { it.flight } },
            // In the order the years first come, as counting flight by flight would put them.
            counts = LinkedHashMap<Int, Int>().also { m -> years.forEach { m[it.year] = it.overall.totalFlights } },
            records = LogbookFolds.mergeRecords(years.map { it.records }, rank),
            monthly = monthly,
            weekdays = weekdays,
            air = years.map { it.airTotal }.fold(TimeStats.AirTotal(0L, 0, 0, 0)) { a, b ->
                TimeStats.AirTotal(a.minutes + b.minutes, a.flights + b.flights, a.estimatedFlights + b.estimatedFlights, a.withoutTime + b.withoutTime)
            },
        )
    }

    /** As [TimeStats.airTotal]. */
    private fun airTotal(facts: List<FlightFacts>): TimeStats.AirTotal {
        var total = 0L
        var counted = 0
        var estimated = 0
        var without = 0
        for (x in facts) {
            val t = x.airTime
            if (t == null) without++ else {
                total += t.minutes
                counted++
                if (t.estimated) estimated++
            }
        }
        return TimeStats.AirTotal(total, counted, estimated, without)
    }

    /**
     * The view from its parts: the rankings as Stats ranks [flights] (no lookups), the rest from the facts or given;
     * [counts] flights by year in the order the years first come.
     */
    private fun view(
        year: Int, facts: List<FlightFacts>, flights: List<Flight>, delays: TimeStats.Delays, ref: ReferenceData?, currency: String,
        early: List<Flight>, night: List<Flight>, wideBody: List<Flight>, counts: Map<Int, Int>, records: Records.All,
        monthly: List<Int>, weekdays: List<Int>, air: TimeStats.AirTotal,
    ): StatsView {
        val airportNames = Stats.AirportNames(flights)
        // As Stats.busiestYear, whose map is filled in the order the years come.
        val byYear = HashMap<Int, Int>().also { m -> counts.forEach { (y, n) -> m[y] = n } }
        return StatsView(
            year = year,
            aircraft = Stats.topAircraft(flights),
            airlines = Stats.topAirlines(flights),
            routes = Stats.topRoutes(flights),
            airports = Stats.topAirports(flights),
            registrations = Stats.topRegistrations(flights),
            countries = Stats.topCountries(flights),
            early = early,
            night = night,
            wideBody = wideBody,
            busiestYear = byYear.entries.maxByOrNull { it.value }?.let { it.key to it.value },
            // As busiestMonth: 2 flights or more, ties to the latest month.
            topMonth = monthly.withIndex().filter { it.value > 1 }.maxWithOrNull(compareBy({ it.value }, { it.index }))?.let { it.index to it.value },
            delays = delays,
            records = records,
            seatPositions = Stats.seatPositions(flights),
            classes = Stats.cabinClasses(flights),
            reasons = Stats.reasons(flights),
            scopes = LogbookFolds.rank(facts) { listOf(it.derived.scope) },
            continents = LogbookFolds.rank(facts) { it.derived.continents },
            spend = LogbookFolds.spend(LogbookFolds.trips(facts), currency),
            delaysByAirline = TimeStats.delaysBy(delays) { CardSettings.airline(it) },
            delaysByRoute = TimeStats.delaysBy(delays) { airportNames.route(it) },
            delaysByDeparture = TimeStats.delaysBy(delays) { airportNames.departure(it) },
            // As Stats.yearCounts: every year from the first to the last.
            yearCounts = if (counts.isEmpty()) emptyList() else (counts.keys.min()..counts.keys.max()).map { it to (counts[it] ?: 0) },
            monthlyCounts = monthly,
            weekdayCounts = weekdays,
            overall = Stats.overall(flights, ref?.taxiTimes ?: TaxiTimes()),
            airTotal = air,
        )
    }
}
