package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.TaxiTimes
import kotlin.math.max
import kotlin.math.roundToInt
import pl.u8cat.arctern.data.FlightTimes

/**
 * Delays and time in the air.
 *
 * A flight's delay is how late it reached the gate, as the US DOT and EUROCONTROL measure it: the actual gate arrival
 * minus the scheduled arrival. When only the landing time is known, the gate arrival is estimated as landing plus the
 * airport's typical taxi-in time ([TaxiTimes]). Early arrivals count as 0 in averages and totals; a flight is on time
 * when it arrives less than [ON_TIME_MINUTES] late. Flights with estimated schedules, diverted or cancelled flights
 * have no delay.
 */
object TimeStats {
    const val ON_TIME_MINUTES = 15
    private const val MINUTE = 60_000L

    data class Delay(val flight: Flight, val minutes: Int, val estimated: Boolean) {
        /** Minutes late; early arrivals are 0. */
        val late: Int get() = max(0, minutes)
    }

    private fun arrCode(f: Flight) = f.arrivalIata.ifEmpty { f.arrivalIcao }
    private fun depCode(f: Flight) = f.departureIata.ifEmpty { f.departureIcao }
    private fun minutes(millis: Long) = (millis / MINUTE.toDouble()).roundToInt()

    fun arrivalDelay(f: Flight, taxi: TaxiTimes): Delay? {
        if (f.cancelled || f.scheduledEstimated || f.divertedTo.isNotEmpty()) return null
        val scheduled = f.arrUtc ?: return null
        f.actualArrUtc?.let { return Delay(f, minutes(it - scheduled), estimated = false) }
        val landed = f.landingUtc ?: return null
        return Delay(f, minutes(landed + taxi.inMinutes(arrCode(f)) * MINUTE - scheduled), estimated = true)
    }

    /**
     * Delays of a set of flights (only those whose delay is known or can be estimated). A data class: the cached
     * statistics ([LogbookEngine]) are checked against these worked out afresh.
     */
    data class Delays(val delays: List<Delay>) {
        val count get() = delays.size
        val estimatedCount get() = delays.count { it.estimated }
        val totalLateMinutes get() = delays.sumOf { it.late }
        val averageLateMinutes: Double get() = if (delays.isEmpty()) 0.0 else totalLateMinutes.toDouble() / delays.size
        val onTimeCount get() = delays.count { it.minutes < ON_TIME_MINUTES }
        val onTimeShare: Double get() = if (delays.isEmpty()) 0.0 else onTimeCount.toDouble() / delays.size
        val worst: Delay? get() = delays.maxByOrNull { it.minutes }?.takeIf { it.minutes > 0 }
        val early: List<Delay> get() = delays.filter { it.minutes < 0 }
        val earlyMinutes get() = early.sumOf { -it.minutes }
        val bestEarly: Delay? get() = early.minByOrNull { it.minutes }
        /** Most late first. */
        val mostDelayed: List<Delay> get() = delays.filter { it.minutes > 0 }.sortedByDescending { it.minutes }
    }

    fun delays(flights: List<Flight>, taxi: TaxiTimes) = Delays(flights.mapNotNull { arrivalDelay(it, taxi) })

    data class DelayGroup(val label: String, val delays: Delays)

    /** Delays per airline, route or airport ([key]), highest average first. */
    fun delaysBy(all: Delays, key: (Flight) -> String): List<DelayGroup> =
        all.delays.groupBy { key(it.flight) }.filterKeys { it.isNotBlank() }
            .map { (label, list) -> DelayGroup(label, Delays(list)) }
            .sortedWith(compareByDescending<DelayGroup> { it.delays.averageLateMinutes }.thenByDescending { it.delays.count })

    data class AirTime(val minutes: Int, val estimated: Boolean)

    /**
     * When a flight was in the air, [start] to [end]: takeoff to landing when both are known ([gateToGate] null, exact).
     * Else the gate times that go together as durations pair them ([FlightTimes.gates]: both actual, else both [planned];
     * never an actual time against a planned one, whatever the flight's age) less the airports' typical taxi times, a
     * known takeoff or landing among actual times as it is; [gateToGate] is the time between those gate times.
     */
    private class InAir(val start: Long, val end: Long, val gateToGate: Long?, val planned: Boolean)

    private fun inAir(f: Flight, taxi: TaxiTimes): InAir? {
        val off = f.takeoffUtc
        val on = f.landingUtc
        if (off != null && on != null) return InAir(off, on, null, planned = false)
        val gates = FlightTimes.gates(f, taxi = taxi)
        val gateOut = gates.departure ?: return null
        val gateIn = gates.arrival ?: return null
        val start = off?.takeIf { !gates.planned } ?: (gateOut + taxi.outMinutes(depCode(f)) * MINUTE)
        val end = on?.takeIf { !gates.planned } ?: (gateIn - taxi.inMinutes(arrCode(f)) * MINUTE)
        return InAir(start, end, gateIn - gateOut, gates.planned)
    }

    /**
     * Time in the air: takeoff to landing. When one or both are missing, the gate times that go together (both actual,
     * else both planned: [InAir]) less the airports' typical taxi times, at least half the time gate to gate; without
     * such times, the duration (a file's, else estimated from the distance: [FlightTimes.duration]) less both taxi times
     * (at least half of it, for very short flights).
     */
    fun airTime(f: Flight, taxi: TaxiTimes): AirTime? {
        val span = inAir(f, taxi)
        if (span == null) {
            val block = FlightTimes.duration(f, taxi)?.minutes?.takeIf { it > 0 } ?: return null
            return AirTime(max(block - taxi.outMinutes(depCode(f)) - taxi.inMinutes(arrCode(f)), block / 2), estimated = true)
        }
        val gateToGate = span.gateToGate
            ?: return if (span.end > span.start) AirTime(minutes(span.end - span.start), estimated = false) else null
        if (minutes(gateToGate) <= 0) return null
        return AirTime(max(minutes(span.end - span.start), minutes(gateToGate) / 2), estimated = true)
    }

    /** A flight's average speed in the air, [estimated] unless both takeoff and landing are known. */
    data class Speed(val kmh: Double, val estimated: Boolean)

    /**
     * Average speed in the air: [km] (the flight's distance, else e.g. its displacement for a velocity) over the time
     * in the air as [airTime] reckons it from times ([InAir]: takeoff to landing, else gate times both actual or both
     * planned, less the taxi times) — but not from planned times that are only estimates ([Flight.scheduledEstimated]),
     * and never from the duration alone. Null for a cancelled or diverted flight, or without such times.
     */
    fun speed(f: Flight, taxi: TaxiTimes, km: Double = f.distance): Speed? {
        if (km <= 0 || f.cancelled || f.divertedTo.isNotEmpty()) return null
        val span = inAir(f, taxi) ?: return null
        if (span.planned && f.scheduledEstimated) return null
        val gateToGate = span.gateToGate
        if (gateToGate != null && gateToGate <= 0) return null
        val airMs = if (gateToGate != null) max(span.end - span.start, gateToGate / 2) else span.end - span.start
        if (airMs <= 0) return null
        return Speed(km / (airMs / 3_600_000.0), estimated = gateToGate != null)
    }

    data class AirTotal(val minutes: Long, val flights: Int, val estimatedFlights: Int, val withoutTime: Int) {
        val days: Double get() = minutes / 1440.0
    }

    fun airTotal(flights: List<Flight>, taxi: TaxiTimes): AirTotal {
        var total = 0L
        var counted = 0
        var estimated = 0
        var without = 0
        for (f in flights) {
            val t = airTime(f, taxi)
            if (t == null) without++ else {
                total += t.minutes
                counted++
                if (t.estimated) estimated++
            }
        }
        return AirTotal(total, counted, estimated, without)
    }
}
