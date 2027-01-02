package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import java.util.Locale

/**
 * The parts of the statistics and passports that the cache ([LogbookEngine]) works out from [FlightFacts] instead of
 * flights: each a copy of the statistics' own code (named at each) with the per-flight work read from the facts, in the
 * same order, so the results equal theirs to the last bit.
 */
internal object LogbookFolds {
    /** [Records.of] of [facts], the northernmost and southernmost judged in [sorted] ([facts] by departure, stably). */
    fun records(facts: List<FlightFacts>, ref: ReferenceData?, sorted: List<FlightFacts>): Records.All {
        val distances = facts.filter { it.flight.distance > 0 }.map { Records.FlightRecord(it.flight, it.flight.distance) }
        val times = facts.filter { it.flight.durationMinutes > 0 }
            .map { Records.FlightRecord(it.flight, it.flight.durationMinutes.toDouble(), it.derived.durationEstimated) }
        val speeds = facts.mapNotNull { x -> x.derived.speedKmh?.let { Records.FlightRecord(x.flight, it, x.derived.speedEstimated) } }
        val zones = facts.mapNotNull { x -> x.derived.zones?.let { Records.FlightRecord(x.flight, it) } }
        var north: Records.AirportRecord? = null
        var south: Records.AirportRecord? = null
        if (ref != null) for (x in sorted) {
            for (a in listOfNotNull(x.derived.dep, x.derived.arr)) {
                if (north == null || a.lat > north.airport.lat) north = Records.AirportRecord(a, x.flight)
                if (south == null || a.lat < south.airport.lat) south = Records.AirportRecord(a, x.flight)
            }
        }
        return Records.All(
            longestDistance = distances.top(most = true),
            shortestDistance = distances.top(most = false),
            longestTime = times.top(most = true),
            shortestTime = times.top(most = false),
            fastest = speeds.top(most = true),
            slowest = speeds.top(most = false),
            northernmost = north,
            southernmost = south,
            mostTimeZones = zones.top(most = true),
        )
    }

    /**
     * The records of all the years' flights from each year's ([parts]): the top of the tops (Records' order ties to the
     * latest, whatever the order); the northernmost and southernmost the first reached in departure order ([rank]: a
     * flight's place in it), as [Records.of] keeps the first of equal ones.
     */
    fun mergeRecords(parts: List<Records.All>, rank: (Flight) -> Int): Records.All {
        fun pick(get: (Records.All) -> Records.FlightRecord?, most: Boolean) = parts.mapNotNull(get).top(most)
        fun first(get: (Records.All) -> Records.AirportRecord?, north: Boolean): Records.AirportRecord? {
            var best: Records.AirportRecord? = null
            for (r in parts.mapNotNull(get).sortedBy { rank(it.flight) }) {
                val b = best
                if (b == null || (if (north) r.airport.lat > b.airport.lat else r.airport.lat < b.airport.lat)) best = r
            }
            return best
        }
        return Records.All(
            longestDistance = pick({ it.longestDistance }, most = true),
            shortestDistance = pick({ it.shortestDistance }, most = false),
            longestTime = pick({ it.longestTime }, most = true),
            shortestTime = pick({ it.shortestTime }, most = false),
            fastest = pick({ it.fastest }, most = true),
            slowest = pick({ it.slowest }, most = false),
            northernmost = first({ it.northernmost }, north = true),
            southernmost = first({ it.southernmost }, north = false),
            mostTimeZones = pick({ it.mostTimeZones }, most = true),
        )
    }

    /** As Records' own top: the highest ([most]) or lowest; of equal ones the latest date, then departure, then id. */
    private fun List<Records.FlightRecord>.top(most: Boolean): Records.FlightRecord? = maxWithOrNull { a, b ->
        (if (most) a.value.compareTo(b.value) else b.value.compareTo(a.value)).takeIf { it != 0 }
            ?: compareValuesBy(a, b, { it.flight.flightDate }, { FlightTimes.departureOrDate(it.flight) }, { it.flight.id })
    }

    /** As Stats' own rank: the labels [keys] gives each flight, most flights first, then the longer, then by name. */
    fun rank(facts: List<FlightFacts>, keys: (FlightFacts) -> List<String>): List<Stats.Ranked> {
        val count = HashMap<String, Int>()
        val km = HashMap<String, Double>()
        for (x in facts) for (k in keys(x).filter { it.isNotEmpty() }.distinct()) {
            count[k] = (count[k] ?: 0) + 1
            km[k] = (km[k] ?: 0.0) + x.flight.distance
        }
        return count.entries.map { Stats.Ranked(it.key, it.value, km[it.key] ?: 0.0) }
            .sortedWith(compareByDescending<Stats.Ranked> { it.count }.thenByDescending { it.distanceKm }.thenBy { it.label })
    }

    /** As [Groups.trips]: in time order (departure, else date; then id), each grouped flight joining the trip before. */
    fun trips(facts: List<FlightFacts>): List<List<FlightFacts>> {
        val out = mutableListOf<MutableList<FlightFacts>>()
        for (x in facts.filter { !it.flight.cancelled }.sortedWith(compareBy({ it.departureOrDate }, { it.flight.id }))) {
            if (x.flight.grouped && out.isNotEmpty()) out.last() += x else out += mutableListOf(x)
        }
        return out
    }

    /**
     * [Money.spend] over [trips] toward [target], from the payments' facts; [perTrip], when given, gets each trip with
     * what [Money.spend] of that trip alone gives as its total (null: no payment, or one not converted).
     */
    fun spend(trips: List<List<FlightFacts>>, target: String, perTrip: MutableList<Pair<List<FlightFacts>, Double?>>? = null): Money.Spend? {
        val byCurrency = sortedMapOf<String, Double>()
        val byPoints = sortedMapOf<String, Double>()
        var count = 0
        var total = 0.0
        var km = 0.0
        var converted = 0
        var fromOther = false
        val unconverted = sortedSetOf<String>()
        var noCurrency = false
        val unvalued = sortedSetOf<String>()
        val to = target.uppercase(Locale.ROOT)
        for (trip in trips) {
            val paid = trip.flatMap { it.payments }
            if (paid.isEmpty()) {
                perTrip?.add(trip to null)
                continue
            }
            count++
            var tripTotal = 0.0
            var tripOk = to.isNotEmpty()
            for (p in paid) {
                p.points?.let { label -> byPoints[label] = (byPoints[label] ?: 0.0) + p.cost }
                val amount = p.amount
                if (amount == null) {
                    tripOk = false
                    if (to.isNotEmpty()) unvalued += p.points!!
                    continue
                }
                val raw = p.currency
                val currency = raw.ifEmpty { "?" }
                if (p.points == null) byCurrency[currency] = (byCurrency[currency] ?: 0.0) + amount
                val value = when {
                    to.isEmpty() -> null
                    currency == to -> amount.also { if (p.points != null) fromOther = true }
                    else -> p.converted?.also { fromOther = true }
                }
                if (value == null) {
                    tripOk = false
                    if (to.isNotEmpty()) { if (raw.isEmpty()) noCurrency = true else unconverted += currency }
                } else tripTotal += value
            }
            if (tripOk) {
                converted++
                total += tripTotal
                km += trip.sumOf { it.flight.distance }
            }
            // Money.spend of the trip alone: its total is the trip's, when every payment converted.
            perTrip?.add(trip to (if (tripOk) tripTotal else null))
        }
        if (count == 0) return null
        val hasTotal = converted > 0
        return Money.Spend(
            byCurrency = byCurrency,
            byPoints = byPoints,
            trips = count,
            target = to,
            total = if (hasTotal) total else null,
            perTrip = if (hasTotal) total / converted else null,
            perKm = if (hasTotal && km > 0) total / km else null,
            unconverted = unconverted,
            noCurrency = noCurrency,
            unvalued = unvalued,
            converted = fromOther,
        )
    }

    /** As [Emissions.total]. */
    fun emissions(facts: List<FlightFacts>): Emissions.Amount = facts.mapNotNull { it.derived.emissions }.fold(Emissions.NONE, Emissions.Amount::plus)
}
