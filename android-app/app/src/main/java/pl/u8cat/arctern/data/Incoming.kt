package pl.u8cat.arctern.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Local dates and times a flight comes with from outside the database, never stored: a CSV file's local cells, or the
 * times older versions kept while an airport's time zone was unknown (their databases, backups, import queues and edit
 * histories). They are converted to UTC with the airports' zones as the flight comes in ([Incoming.admit]). The scheduled
 * departure's clock ([depHour], [depMinute]; -1 none) is on [depDate] (UTC-midnight millis; null: the flight date), the
 * scheduled arrival's on [arrDate] (null: the first such time after the departure); the actual gate times, takeoff and
 * landing are wall values (the clock written as epoch millis, as if it were UTC: [FlightTimes.wall]).
 */
data class LocalTimes(
    val depHour: Int = -1,
    val depMinute: Int = -1,
    val depDate: Long? = null,
    val arrHour: Int = -1,
    val arrMinute: Int = -1,
    val arrDate: Long? = null,
    val actualDep: Long? = null,
    val actualArr: Long? = null,
    val takeoff: Long? = null,
    val landing: Long? = null,
) {
    val isEmpty: Boolean
        get() = depHour !in 0..23 && arrHour !in 0..23 && actualDep == null && actualArr == null && takeoff == null && landing == null

    /** The wall value of [kind], the scheduled ones on their dates (an arrival without one on the flight date), as a file shows it. */
    fun wall(f: Flight, kind: FlightTimes.Kind): Long? = when (kind) {
        FlightTimes.Kind.SCHEDULED_DEPARTURE -> clock(depHour, depMinute)?.let { FlightTimes.wall(depDate ?: f.flightDate, it) }
        FlightTimes.Kind.ACTUAL_DEPARTURE -> actualDep
        FlightTimes.Kind.TAKEOFF -> takeoff
        FlightTimes.Kind.LANDING -> landing
        FlightTimes.Kind.SCHEDULED_ARRIVAL -> clock(arrHour, arrMinute)?.let { FlightTimes.wall(arrDate ?: f.flightDate, it) }
        FlightTimes.Kind.ACTUAL_ARRIVAL -> actualArr
    }

    /**
     * [f] with these times in UTC, converted in its airports' zones ([dep], [arr]), and its offsets worked out anew; a
     * UTC time [f] has wins over a local one. Dated times are converted directly; a scheduled arrival without a date, and
     * clocks of [f] typed without one, follow the placement rules ([FlightTimes.place]). Null when a time can't be
     * converted: its airport has no zone.
     */
    fun applyTo(f: Flight, dep: Airport?, arr: Airport?): Flight? {
        if (isEmpty) return f
        val depZone = FlightTimes.zoneOf(dep)
        val arrZone = FlightTimes.zoneOf(arr)
        fun converted(utc: Long?, wall: Long?, zone: ZoneId?): Long? = utc ?: if (wall != null && zone != null) FlightTimes.wallToInstant(wall, zone) else null
        val known = FlightTimes.Instants(
            f.depUtc, f.arrUtc,
            converted(f.actualDepUtc, actualDep, depZone), converted(f.actualArrUtc, actualArr, arrZone),
            converted(f.takeoffUtc, takeoff, depZone), converted(f.landingUtc, landing, arrZone),
        )
        val clocks = FlightTimes.Clocks(
            schedDep = clock(depHour, depMinute), schedArr = clock(arrHour, arrMinute),
            schedArrDays = arrDate?.let { Math.floorDiv(it - f.flightDate, DAY).toInt() },
            schedDepDays = depDate?.let { Math.floorDiv(it - f.flightDate, DAY).toInt() },
        )
        val p = FlightTimes.place(known, clocks, LocalDate.ofEpochDay(Math.floorDiv(f.flightDate, DAY)), depZone, arrZone)
        // Every time placed, or the flight can't be taken as it is.
        if ((clocks.schedDep != null && p.schedDep == null) || (clocks.schedArr != null && p.schedArr == null) ||
            (actualDep != null && p.actualDep == null) || (actualArr != null && p.actualArr == null) ||
            (takeoff != null && p.takeoff == null) || (landing != null && p.landing == null)
        ) return null
        return FlightTimes.resolve(
            f.copy(depUtc = p.schedDep, arrUtc = p.schedArr, actualDepUtc = p.actualDep, actualArrUtc = p.actualArr, takeoffUtc = p.takeoff, landingUtc = p.landing),
            dep, arr,
        )
    }

    /** Puts these times into [o] under the keys older versions wrote them with (as [fromJson] reads them). */
    fun putInto(o: JSONObject) {
        o.put("depHour", depHour).put("depMinute", depMinute).put("arrHour", arrHour).put("arrMinute", arrMinute)
        depDate?.let { o.put("depLocalDate", it) }
        arrDate?.let { o.put("arrLocalDate", it) }
        actualDep?.let { o.put("actualDepLocal", it) }
        actualArr?.let { o.put("actualArrLocal", it) }
        takeoff?.let { o.put("takeoffLocal", it) }
        landing?.let { o.put("landingLocal", it) }
    }

    companion object {
        private const val DAY = 86_400_000L

        val NONE = LocalTimes()

        private fun clock(hour: Int, minute: Int): Int? = if (hour in 0..23) hour * 60 + minute.coerceIn(0, 59) else null

        /** The local times a flight of an older version's file had ([putInto]); none for one written since. */
        fun fromJson(o: JSONObject): LocalTimes {
            fun long(key: String) = if (o.has(key) && !o.isNull(key)) o.getLong(key) else null
            fun int(key: String) = if (o.has(key) && !o.isNull(key)) o.getInt(key) else -1
            return LocalTimes(
                int("depHour"), int("depMinute"), long("depLocalDate"), int("arrHour"), int("arrMinute"), long("arrLocalDate"),
                long("actualDepLocal"), long("actualArrLocal"), long("takeoffLocal"), long("landingLocal"),
            ).takeIf { !it.isEmpty } ?: NONE
        }
    }
}

/**
 * Flights coming in from outside the database, as the logbook takes them: a file (CSV, backup, the import conflict
 * queue, the edit history, Flightera's answer) or an older version's database. Every airport a flight names — departure,
 * arrival and the one it was diverted to — must be a known one ([unknownAirports]); its local times are converted with
 * those airports' zones ([LocalTimes.applyTo]); a duration is kept only as given ([givenDuration]).
 */
object Incoming {
    /**
     * [flight] as the logbook takes it; null when it can't come in, with the codes of the airports the reference data
     * doesn't know ([unknown]; empty when a time couldn't be converted instead).
     */
    class Admitted(val flight: Flight?, val unknown: List<String> = emptyList())

    /** Flights left out for airports the reference data doesn't know: how many, and those airports' codes ("" for none given). */
    data class Skipped(val flights: Int = 0, val codes: List<String> = emptyList()) {
        operator fun plus(a: Admitted): Skipped = if (a.flight != null) this else Skipped(flights + 1, (codes + a.unknown).distinct())
    }

    /** [f]'s departure and arrival airports as the app reads them: the code's airport on the flight date, else today's. */
    fun airports(f: Flight, ref: ReferenceData): Pair<Airport?, Airport?> =
        on(f.departureIata.ifEmpty { f.departureIcao }, f.flightDate, ref) to on(f.arrivalIata.ifEmpty { f.arrivalIcao }, f.flightDate, ref)

    private fun on(code: String, date: Long, ref: ReferenceData): Airport? =
        code.trim().takeIf { it.isNotEmpty() }?.let { ref.airportOn(it, date) ?: ref.airport(it) }

    /**
     * The codes of [f]'s airports the reference data doesn't know, as a stored flight names them (the IATA code, else the
     * ICAO code): departure, arrival, and the airport it was diverted to when given. A missing departure or arrival is
     * "". Empty when every one is known.
     */
    fun unknownAirports(f: Flight, ref: ReferenceData): List<String> {
        val (dep, arr) = airports(f, ref)
        return buildList {
            if (dep == null) add(f.departureIata.ifEmpty { f.departureIcao }.trim().uppercase())
            if (arr == null) add(f.arrivalIata.ifEmpty { f.arrivalIcao }.trim().uppercase())
            val diverted = f.divertedTo.trim().uppercase()
            if (diverted.isNotEmpty() && on(diverted, f.flightDate, ref) == null) add(diverted)
        }
    }

    /**
     * [f] (its codes as a stored flight has them: [Enricher.withIcaoCodesInPlace] done) as the logbook takes it, with
     * [local] times and its duration's [mark] as the file had them ([givenDuration]). Out when an airport is unknown or
     * a local time can't be converted.
     */
    fun admit(f: Flight, local: LocalTimes, mark: Boolean?, ref: ReferenceData): Admitted {
        val unknown = unknownAirports(f, ref)
        if (unknown.isNotEmpty()) return Admitted(null, unknown)
        val (dep, arr) = airports(f, ref)
        val timed = local.applyTo(f, dep, arr) ?: return Admitted(null)
        val minutes = givenDuration(timed, f, local, mark, dep, arr, ref.taxiTimes)
        return Admitted(if (minutes == timed.durationMinutes) timed else timed.copy(durationMinutes = minutes))
    }

    /**
     * [flights] of a file with their [local] times (by flight id) as [admit] takes them, their durations given ([mark]
     * false: a CSV file's Duration column), in order: those that come in, and those skipped.
     */
    fun admitAll(flights: List<Flight>, local: Map<String, LocalTimes>, ref: ReferenceData, mark: Boolean? = false): Pair<List<Flight>, Skipped> {
        var skipped = Skipped()
        val admitted = flights.mapNotNull { f ->
            val a = admit(Enricher.withIcaoCodesInPlace(f), local[f.id] ?: LocalTimes.NONE, mark, ref)
            skipped += a
            a.flight
        }
        return admitted to skipped
    }

    /**
     * The duration [f] keeps (minutes; 0: none), [f] with its times in UTC, [stored] as it came (its local times still
     * [local]). A duration is kept only as given; the app's estimates aren't kept (the statistics work them out:
     * [FlightTimes.duration]), nor one the times measure (dropped here when judged, else as the flight is enriched or
     * refreshed, after an import has compared it with the times). [mark] says how the file had it: true for the app's
     * estimate (0.1.8 builds that flagged them), false for one given; null (older files and databases, which didn't say)
     * judges it by value, once: with both scheduled clocks, exactly what they give read in one zone (what the app
     * estimated while a zone was unknown); without, exactly the time in the air alone at 800 km/h (before 0.1.7) or with
     * the airports' taxi times (0.1.7), by the flight's distance as given, along its track or between its airports
     * ([dep], [arr]) — an estimate; anything else is as given.
     */
    fun givenDuration(f: Flight, stored: Flight, local: LocalTimes, mark: Boolean?, dep: Airport?, arr: Airport?, taxi: TaxiTimes): Int {
        val d = f.durationMinutes
        if (d <= 0 || mark == true) return 0
        if (mark == false) return d
        if (FlightTimes.minutesBetween(f) != null) return 0 // measured: worked out from the times, not kept
        val depClock = clockOf(stored.depUtc, stored.depUtcOffset, local.depHour, local.depMinute)
        val arrClock = clockOf(stored.arrUtc, stored.arrUtcOffset, local.arrHour, local.arrMinute)
        if (depClock != null && arrClock != null) {
            // Both clocks in one zone, wrapping past midnight.
            val oneZone = if (arrClock >= depClock) arrClock - depClock else 24 * 60 - depClock + arrClock
            return if (d == oneZone) 0 else d
        }
        val from = f.departureIata.ifEmpty { dep?.iata.orEmpty() }
        val to = f.arrivalIata.ifEmpty { arr?.iata.orEmpty() }
        val estimate = listOfNotNull(stored.distance, stored.trackDistance, Enricher.airportDistanceKm(dep, arr))
            .filter { it > 0 && it.isFinite() }
            .any { d == (it / FlightTimes.ESTIMATE_KMH * 60.0).roundToInt() || d == FlightTimes.estimatedMinutes(it, from, to, taxi) }
        return if (estimate) 0 else d
    }

    /** A scheduled time's clock as the app showed it, minutes after midnight: a UTC time at its stored offset, else a local clock. */
    private fun clockOf(utc: Long?, offset: Int?, hour: Int, minute: Int): Int? = when {
        utc != null -> Math.floorMod(Math.floorDiv(utc, 60_000L) + (offset ?: 0), 24 * 60L).toInt()
        hour in 0..23 -> hour * 60 + minute.coerceIn(0, 59)
        else -> null
    }
}
