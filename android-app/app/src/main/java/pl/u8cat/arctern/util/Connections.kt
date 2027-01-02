package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Enricher
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import kotlin.math.roundToInt

/**
 * Checks the logbook for flights and connections that can't have happened (flights not cancelled, with departure and
 * arrival known; gate times, actual when known):
 * - error (red circle with a white cross): flights that overlap; a change of airport that would need over [IMPOSSIBLE_KMH] in the gap; a flight
 *   averaging [FLIGHT_ERROR_KMH] or more (or arriving before it leaves), gate to gate as durations pair the times
 *   ([FlightTimes.gates]: both actual or both planned);
 * - warning (⚠️): a gap shorter than a realistic connection — [CHECK_IN_MINUTES] plus ground travel at [GROUND_KMH]
 *   when the airports differ, [MIN_CONNECTION_MINUTES] at the same airport; a flight averaging [FLIGHT_WARNING_KMH]
 *   or more; the same flight entered twice (same flight number, date and airports, neither cancelled; see
 *   [duplicateIssues]). Warnings can be silenced per flight (Flight.confirmed); errors can't. What can't happen is an
 *   error even when it comes from estimated times: an estimate that describes it is wrong;
 * - connected flights (Flight.grouped, see [Groups]): an error when the flight before doesn't land where the connected
 *   one leaves (or there is none), or when a connected flight has its own price; a warning when it has its own booking
 *   reference. Both belong to the trip's first flight;
 * - each flight on its own ([flightIssues]): errors for an actual time (gate out, takeoff, landing, gate in) over
 *   [FUTURE_MINUTES] after now, cancelled or not; times out of order (gate out, takeoff, landing, gate in;
 *   planned departure and arrival), a flight both cancelled and diverted, a diversion to its own destination, a
 *   payment over [PAID_AFTER_DAYS] days after the flight date (for a trip's payments, its last flight's) and cashback
 *   over 100 %; warnings for a taxi over [MAX_TAXI_OUT_MINUTES] or [MAX_TAXI_IN_MINUTES], leaving [EARLY_MINUTES] early
 *   or [LATE_MINUTES] late, taking over [LONG_FLIGHT_MINUTES] or, over [SLOW_MIN_KM], averaging below [SLOW_KMH] in the
 *   air, a cancelled flight with actual times or a track, departure and arrival at one airport, a payment up to
 *   [PAID_AFTER_DAYS] days after the flight date (time zones far apart can make it real), and an A seat that isn't a
 *   window seat. Money back (a negative payment) can come at any time;
 * - land travels ([landIssues]): an error for one that doesn't connect the legs around it, in place or in time.
 */
object Connections {
    const val IMPOSSIBLE_KMH = 200.0
    const val CHECK_IN_MINUTES = 60
    const val GROUND_KMH = 40.0
    const val MIN_CONNECTION_MINUTES = 30
    const val FLIGHT_ERROR_KMH = 2000.0
    const val FLIGHT_WARNING_KMH = 1000.0
    const val MAX_TAXI_OUT_MINUTES = 180
    const val MAX_TAXI_IN_MINUTES = 120
    const val EARLY_MINUTES = 120
    const val LATE_MINUTES = 24 * 60
    const val LONG_FLIGHT_MINUTES = 20 * 60

    /** An actual time may be this many minutes after now (clocks differ a little); later, it hasn't happened yet. */
    const val FUTURE_MINUTES = 5

    /**
     * A payment can be dated this many days after the flight date when the payer's time zone is far ahead of the
     * departure airport's (UTC+14 and UTC−12 are 26 hours apart); later than that, it can't be.
     */
    const val PAID_AFTER_DAYS = 2

    /** An A seat ("12A"), a window seat on nearly every aircraft; made once, as every flight is checked. */
    private val WINDOW_A_SEAT = Regex("""\d+A""")
    const val SLOW_KMH = 200.0
    const val SLOW_MIN_KM = 300.0

    enum class Level { ERROR, WARNING }
    enum class Kind {
        FLIGHT_SPEED, OVERLAP, TOO_FAST, TOO_SHORT, TRIP_PAYMENT, TRIP_BREAK,
        TIME_ORDER, TAXI, OFF_SCHEDULE, FLIGHT_LONG, FLIGHT_SLOW,
        CANCELLED_FLOWN, CANCELLED_DIVERTED, DIVERTED_HOME, SAME_AIRPORT, PAID_AFTER, CASHBACK_OVER, SEAT_TYPE,
        FUTURE_TIME, DUPLICATE,
    }

    /**
     * One problem. For a connection, [other] is the flight before or after it, [from] is where the earlier flight
     * lands and [to] where the later one leaves, and [neededMinutes] the realistic connection time (for
     * [Kind.TOO_SHORT]). For [Kind.FLIGHT_SPEED], [other] is null and [gapMinutes] is the flight's own duration. For
     * [Kind.PAID_AFTER], [from] is what was paid for, [to] the payment's date (yyyy-MM-dd), [gapMinutes] how long after
     * the flight date, and [other] the trip's last flight when that is another; for [Kind.CASHBACK_OVER], [from] is
     * what was paid for and [to] the adjustment ("-120%"). For [Kind.FUTURE_TIME], [from] is the time's name ("gate
     * out", "takeoff", "landing", "gate in") and [gapMinutes] how long after now it was when checked; for
     * [Kind.DUPLICATE], [other] is another entry of the same flight and [from] and [to] its airports.
     */
    data class Issue(
        val level: Level,
        val kind: Kind,
        val other: Flight?,
        val otherIsEarlier: Boolean,
        val from: String,
        val to: String,
        val gapMinutes: Long,
        val distanceKm: Double,
        val neededMinutes: Int,
    ) {
        /** Average speed in km/h, for [Kind.FLIGHT_SPEED] and [Kind.TOO_FAST]. */
        val kmh: Double get() = if (gapMinutes <= 0) Double.POSITIVE_INFINITY else distanceKm / (gapMinutes / 60.0)
    }

    /**
     * A land travel that doesn't connect the legs around it ([landIssues]), always an error: it starts ([departure]) or
     * ends at [at], but the leg before it arrives at, or the one after it leaves from, [there]; that leg is [flight], or
     * a land travel when null. With [time] and [otherTime], it is the times that don't connect instead: it leaves at
     * [time] before the leg before it arrives ([otherTime]), or arrives at [time] after the leg after it leaves.
     */
    data class LandIssue(
        val departure: Boolean,
        val at: String,
        val there: String,
        val flight: Flight?,
        val time: Long? = null,
        val otherTime: Long? = null,
    )

    /**
     * The land travels that don't connect the legs around them, by id: with the flights (not cancelled; a diverted one
     * arriving where it was diverted to) and the land travels in time order (a flight by [FlightTimes.departureOrDate], a
     * land travel by its departure; at the same moment a flight first), a land travel must leave from the airport the
     * leg before it arrives at, and arrive at the one the leg after it leaves from, or one within [Passport.NEARBY_KM] of
     * it (the same city; positions from [ref], codes alone without it); and it can't leave before the leg before it
     * arrives, or arrive after the leg after it leaves, where both times are known: else the traveler would have been in
     * two places. Codes as [Stats.AirportNames] has them (IATA, else ICAO). No leg on a side, or no code there: no
     * airport to check on that side. A flight with no departure instant (only a date, or local times whose zone isn't
     * known) goes at the start of its date, but may leave any time that day: dated within a day of a land travel, it may
     * come on either side of it, so that land travel isn't checked at all; a side whose leg is such a flight sharing its
     * date with another isn't either (which of them comes last isn't known).
     */
    fun landIssues(flights: List<Flight>, land: List<LandTravel>, ref: ReferenceData? = null): Map<String, List<LandIssue>> {
        if (land.isEmpty()) return emptyMap()
        val flown = flights.filter { !it.cancelled }
        val names = Stats.AirportNames(flown)
        // [date]: the day its airports are looked up on; [leaves] and [arrives]: its instants, where known (a flight's at
        // the gate, else on the runway, else as planned).
        class Leg(
            val time: Long, val from: String, val to: String, val date: Long, val leaves: Long?, val arrives: Long?,
            val flight: Flight?, val travel: LandTravel?,
        )
        val legs = (flown.map { f ->
            val landed = f.divertedTo.trim().takeIf { it.isNotEmpty() }?.let { names.of(it, "") } ?: names.arrival(f)
            Leg(FlightTimes.departureOrDate(f), names.departure(f), landed, f.flightDate,
                f.actualDepUtc ?: f.takeoffUtc ?: f.depUtc, f.actualArrUtc ?: f.landingUtc ?: f.arrUtc, f, null)
        } + land.map { t ->
            Leg(t.departureUtc, names.of(t.departureIata, t.departureIcao), names.of(t.arrivalIata, t.arrivalIcao), t.travelDate,
                t.departureUtc, t.arrivalUtc, null, t)
        }).sortedWith(compareBy({ it.time }, { if (it.travel == null) 0 else 1 }, { it.travel?.id.orEmpty() }))
        val unordered = flown.filter { FlightTimes.effectiveDeparture(it) == null }
        val sharedDates = unordered.groupingBy { it.flightDate }.eachCount().filterValues { it > 1 }.keys
        fun known(leg: Leg): Boolean {
            val f = leg.flight ?: return true
            return FlightTimes.effectiveDeparture(f) != null || f.flightDate !in sharedDates
        }
        val places = HashMap<Pair<String, Long>, Airport?>()
        fun place(code: String, date: Long) = places.getOrPut(code to date) {
            LandTravels.airport(ref, code, date)?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
        }
        // The same airport, or one of the same city: landed at LHR, on by train from LCY.
        fun connects(a: String, aDate: Long, b: String, bDate: Long): Boolean {
            if (a.isEmpty() || b.isEmpty() || a == b) return true
            val p = place(a, aDate) ?: return false
            val q = place(b, bDate) ?: return false
            return Enricher.geodesicKm(p.lat, p.lon, q.lat, q.lon) <= Passport.NEARBY_KM
        }
        val out = HashMap<String, MutableList<LandIssue>>()
        legs.forEachIndexed { i, leg ->
            val t = leg.travel ?: return@forEachIndexed
            // Its dates (the departure's local one, and UTC's at each end), a day either side.
            val first = minOf(t.travelDate, Math.floorDiv(t.departureUtc, DAY) * DAY) - DAY
            val last = Math.floorDiv(maxOf(t.departureUtc, t.arrivalUtc), DAY) * DAY + DAY
            if (unordered.any { it.flightDate in first..last }) return@forEachIndexed
            val found = mutableListOf<LandIssue>()
            legs.getOrNull(i - 1)?.takeIf(::known)?.let { before ->
                if (!connects(before.to, before.date, leg.from, leg.date)) found += LandIssue(true, leg.from, before.to, before.flight)
                val arrived = before.arrives
                if (arrived != null && t.departureUtc < arrived) {
                    found += LandIssue(true, leg.from, before.to, before.flight, t.departureUtc, arrived)
                }
            }
            legs.getOrNull(i + 1)?.takeIf(::known)?.let { after ->
                if (!connects(leg.to, leg.date, after.from, after.date)) found += LandIssue(false, leg.to, after.from, after.flight)
                val leaves = after.leaves
                if (leaves != null && t.arrivalUtc > leaves) {
                    found += LandIssue(false, leg.to, after.from, after.flight, t.arrivalUtc, leaves)
                }
            }
            if (found.isNotEmpty()) out[t.id] = found
        }
        return out
    }

    private const val DAY = 86_400_000L

    /** The marker to show: error for any error, warning unless the user confirmed the flight, else null. */
    fun marker(f: Flight, issues: List<Issue>?): Level? = when {
        issues.isNullOrEmpty() -> null
        issues.any { it.level == Level.ERROR } -> Level.ERROR
        f.confirmed -> null
        else -> Level.WARNING
    }

    /** Issues per flight id; both flights of a pair get one. */
    fun check(flights: List<Flight>, ref: ReferenceData, now: Long = System.currentTimeMillis()): Map<String, List<Issue>> {
        val timed = flights.filter { !it.cancelled && dep(it) != null && arr(it) != null }.sortedBy { dep(it) }
        val out = mutableMapOf<String, MutableList<Issue>>()
        // A trip's payments, on its first flight, may be for any of its flights: the last one's date bounds them.
        val tripLast = HashMap<String, Flight>()
        for (trip in Groups.trips(flights)) {
            trip.maxBy { it.flightDate }.takeIf { it.id != trip.first().id }?.let { tripLast[trip.first().id] = it }
        }
        for (f in flights) flightIssues(f, tripLast[f.id], now).takeIf { it.isNotEmpty() }?.let { out.getOrPut(f.id) { mutableListOf() } += it }
        for (f in timed) {
            // Times out of order already say why a flight would arrive before it leaves.
            if (out[f.id].orEmpty().any { it.kind == Kind.TIME_ORDER }) continue
            (flightSpeedIssue(f) ?: slowIssue(f, ref.taxiTimes))?.let { out.getOrPut(f.id) { mutableListOf() } += it }
        }
        groupIssues(flights, out)
        duplicateIssues(flights, out)
        var last: Flight? = null // the flight seen so far that lands last
        for (f in timed) {
            val l = last
            if (l != null) pairIssue(l, f, ref)?.let { (found, kind, km, needed) ->
                val level = found
                val gap = (dep(f)!! - arr(l)!!) / 60_000
                val from = Format.code(l.arrivalIata, l.arrivalIcao)
                val to = Format.code(f.departureIata, f.departureIcao)
                out.getOrPut(l.id) { mutableListOf() } += Issue(level, kind, f, false, from, to, gap, km, needed)
                out.getOrPut(f.id) { mutableListOf() } += Issue(level, kind, l, true, from, to, gap, km, needed)
            }
            if (l == null || arr(f)!! > arr(l)!!) last = f
        }
        return out
    }

    /** Connected flights: a price or booking reference of their own; a flight before that lands elsewhere. */
    private fun groupIssues(flights: List<Flight>, out: MutableMap<String, MutableList<Issue>>) {
        if (flights.none { it.grouped && !it.cancelled }) return
        val previous = Groups.previousOf(flights)
        for (f in flights) {
            if (!f.grouped || f.cancelled) continue
            val prev = previous[f.id]
            val from = prev?.let { Format.code(it.arrivalIata, it.arrivalIcao) }.orEmpty()
            val to = Format.code(f.departureIata, f.departureIcao)
            val gap = prev?.let { p -> arr(p)?.let { a -> dep(f)?.let { d -> (d - a) / 60_000 } } } ?: 0L
            // A price of its own would count the trip's twice: an error. A booking reference alone may be right.
            if (f.payments.isNotEmpty() || f.bookingReference.isNotBlank()) {
                val level = if (f.payments.isNotEmpty()) Level.ERROR else Level.WARNING
                out.getOrPut(f.id) { mutableListOf() } += Issue(level, Kind.TRIP_PAYMENT, prev, true, from, to, gap, 0.0, 0)
            }
            if (prev == null || !FlightMerge.sameAirport(prev.arrivalIata, prev.arrivalIcao, f.departureIata, f.departureIcao)) {
                out.getOrPut(f.id) { mutableListOf() } += Issue(Level.ERROR, Kind.TRIP_BREAK, prev, true, from, to, gap, 0.0, 0)
            }
        }
    }

    /**
     * The same flight entered twice: neither cancelled, the same flight number (spaces and case aside; one without an
     * airline code also with the same airline name) on the same date, from and to the same airports. A warning, not an
     * error: a flight that turned back may be flown again the same day under its number. Each such flight gets one,
     * naming another entry, as both flights of a pair do.
     */
    private fun duplicateIssues(flights: List<Flight>, out: MutableMap<String, MutableList<Issue>>) {
        fun number(f: Flight) = f.flightNumber.filterNot { it.isWhitespace() }.uppercase(java.util.Locale.ROOT)
        fun same(a: Flight, b: Flight) =
            FlightMerge.sameAirport(a.departureIata, a.departureIcao, b.departureIata, b.departureIcao) &&
                FlightMerge.sameAirport(a.arrivalIata, a.arrivalIcao, b.arrivalIata, b.arrivalIcao) &&
                (Enricher.designator(a.flightNumber) != null || a.airlineName.trim().equals(b.airlineName.trim(), ignoreCase = true))
        val candidates = flights.filter { !it.cancelled && number(it).isNotEmpty() }.groupBy { number(it) to it.flightDate }
        for (group in candidates.values) {
            if (group.size < 2) continue
            group.forEachIndexed { i, f ->
                val j = group.indices.firstOrNull { it != i && same(f, group[it]) } ?: return@forEachIndexed
                val from = Format.code(f.departureIata, f.departureIcao)
                val to = Format.code(f.arrivalIata, f.arrivalIcao)
                out.getOrPut(f.id) { mutableListOf() } += Issue(Level.WARNING, Kind.DUPLICATE, group[j], j < i, from, to, 0, 0.0, 0)
            }
        }
    }

    /**
     * One flight's own problems, whatever the rest of the logbook. A [Kind.TIME_ORDER] issue has the two times' names
     * in [Issue.from] (the earlier one) and [Issue.to], and how much earlier the later one is in [Issue.gapMinutes];
     * [Kind.TAXI] has "out" or "in" and the minutes; [Kind.OFF_SCHEDULE] the minutes late (early: negative). [tripLast]
     * is the last flight of the trip [f] starts, when it has others: its payments may be for that one. [Kind.FUTURE_TIME]
     * is measured against [now].
     */
    fun flightIssues(f: Flight, tripLast: Flight? = null, now: Long = System.currentTimeMillis()): List<Issue> {
        val out = mutableListOf<Issue>()
        fun add(level: Level, kind: Kind, from: String = "", to: String = "", minutes: Long = 0, km: Double = 0.0) {
            out += Issue(level, kind, null, false, from, to, minutes, km, 0)
        }
        val depCode = Format.code(f.departureIata, f.departureIcao)
        val arrCode = Format.code(f.arrivalIata, f.arrivalIcao)
        // An actual time still to come hasn't happened: impossible, cancelled or not (UTC times only, as everywhere).
        for ((name, t) in listOf("gate out" to f.actualDepUtc, "takeoff" to f.takeoffUtc, "landing" to f.landingUtc, "gate in" to f.actualArrUtc)) {
            if (t != null && t - now > FUTURE_MINUTES * 60_000L) add(Level.ERROR, Kind.FUTURE_TIME, from = name, minutes = (t - now) / 60_000)
        }
        if (f.cancelled) {
            val actual = listOf(f.actualDepUtc, f.takeoffUtc, f.landingUtc, f.actualArrUtc, f.actualDepLocal,
                f.takeoffLocal, f.landingLocal, f.actualArrLocal).any { it != null }
            if (actual || f.trackDistance != null) add(Level.WARNING, Kind.CANCELLED_FLOWN)
            if (f.divertedTo.isNotBlank()) add(Level.ERROR, Kind.CANCELLED_DIVERTED) // not flown, yet landed elsewhere
        } else {
            // Gate out, takeoff, landing, gate in: each after the one before. Takeoff and landing can't be at the same
            // minute; a gate time may round to the runway's.
            val actual = listOf("gate out" to f.actualDepUtc, "takeoff" to f.takeoffUtc, "landing" to f.landingUtc, "gate in" to f.actualArrUtc)
                .mapNotNull { (name, t) -> t?.let { name to it } }
            for ((a, b) in actual.zipWithNext()) {
                val strict = a.first == "takeoff" && b.first == "landing"
                if (b.second < a.second || (strict && b.second == a.second)) {
                    add(Level.ERROR, Kind.TIME_ORDER, a.first, b.first, (a.second - b.second) / 60_000)
                }
            }
            val plannedDep = f.depUtc
            val plannedArr = f.arrUtc
            if (plannedDep != null && plannedArr != null && plannedArr <= plannedDep) {
                add(Level.ERROR, Kind.TIME_ORDER, "planned departure", "planned arrival",
                    (plannedDep - plannedArr) / 60_000)
            }
            val gateOut = f.actualDepUtc
            val takeoff = f.takeoffUtc
            val landing = f.landingUtc
            val gateIn = f.actualArrUtc
            if (gateOut != null && takeoff != null && (takeoff - gateOut) / 60_000 > MAX_TAXI_OUT_MINUTES) {
                add(Level.WARNING, Kind.TAXI, "out", minutes = (takeoff - gateOut) / 60_000)
            }
            if (landing != null && gateIn != null && (gateIn - landing) / 60_000 > MAX_TAXI_IN_MINUTES) {
                add(Level.WARNING, Kind.TAXI, "in", minutes = (gateIn - landing) / 60_000)
            }
            val left = gateOut ?: takeoff
            if (plannedDep != null && left != null && !f.scheduledEstimated) {
                val late = (left - plannedDep) / 60_000
                if (late > LATE_MINUTES || late < -EARLY_MINUTES) add(Level.WARNING, Kind.OFF_SCHEDULE, minutes = late)
            }
            // Gate to gate as durations are (FlightTimes.gates): an actual departure never against a planned arrival.
            val gates = FlightTimes.gates(f)
            val start = gates.departure
            val end = gates.arrival
            if (start != null && end != null && end > start) {
                val minutes = (end - start) / 60_000
                if (minutes > LONG_FLIGHT_MINUTES) add(Level.WARNING, Kind.FLIGHT_LONG, minutes = minutes)
            }
            val diverted = f.divertedTo.trim().uppercase(java.util.Locale.ROOT)
            if (diverted.isNotEmpty() && (diverted == f.arrivalIata.uppercase(java.util.Locale.ROOT) || diverted == f.arrivalIcao.uppercase(java.util.Locale.ROOT))) {
                add(Level.ERROR, Kind.DIVERTED_HOME, to = arrCode) // a diversion lands elsewhere
            }
            if (diverted.isEmpty() && depCode.isNotEmpty() && FlightMerge.sameAirport(f.departureIata, f.departureIcao, f.arrivalIata, f.arrivalIcao)) {
                add(Level.WARNING, Kind.SAME_AIRPORT, from = depCode)
            }
        }
        val end = (tripLast ?: f).flightDate
        for (p in f.payments) {
            val paid = p.date
            if (paid != null && paid > end && p.amount > 0) {
                val level = if (paid > end + PAID_AFTER_DAYS * 86_400_000L) Level.ERROR else Level.WARNING
                out += Issue(level, Kind.PAID_AFTER, tripLast, false, p.item, Format.iso(paid), (paid - end) / 60_000, 0.0, 0)
            }
            if (!Payments.adjustmentOk(p.adjustment)) add(Level.ERROR, Kind.CASHBACK_OVER, from = p.item, to = Payments.percentShown(p.adjustment))
        }
        val seat = f.seatNumber.trim().uppercase(java.util.Locale.ROOT)
        if (WINDOW_A_SEAT.matches(seat) && (f.seatType == "Middle" || f.seatType == "Aisle")) {
            add(Level.WARNING, Kind.SEAT_TYPE, from = seat, to = f.seatType.lowercase(java.util.Locale.ROOT))
        }
        return out
    }

    private fun dep(f: Flight) = FlightTimes.effectiveDeparture(f)
    private fun arr(f: Flight) = FlightTimes.effectiveArrival(f)

    private data class Found(val level: Level, val kind: Kind, val km: Double, val needed: Int)

    /**
     * The flight's own average speed over the great-circle distance, gate to gate as durations are ([FlightTimes.gates]):
     * both actual, else both planned, whatever the flight's age. An actual departure never goes with a planned arrival:
     * a flight that left late, its arrival not recorded, is timed by its planned times (not checked without both).
     */
    private fun flightSpeedIssue(f: Flight): Issue? {
        if (f.distance <= 0) return null
        val gates = FlightTimes.gates(f)
        val left = gates.departure ?: return null
        val arrives = gates.arrival ?: return null
        val minutes = (arrives - left) / 60_000
        val kmh = if (minutes <= 0) Double.POSITIVE_INFINITY else f.distance / (minutes / 60.0)
        val level = when {
            kmh >= FLIGHT_ERROR_KMH -> Level.ERROR // faster than Concorde gate to gate, estimated times or not
            kmh >= FLIGHT_WARNING_KMH -> Level.WARNING
            else -> return null
        }
        val from = Format.code(f.departureIata, f.departureIcao)
        val to = Format.code(f.arrivalIata, f.arrivalIcao)
        return Issue(level, Kind.FLIGHT_SPEED, null, false, from, to, minutes, f.distance, 0)
    }

    /**
     * Too slow: a flight of at least [SLOW_MIN_KM] averaging below [SLOW_KMH] in the air (takeoff to landing, else the
     * gate times, both actual or both planned, less the taxi times; see [TimeStats.speed]). [Issue.gapMinutes] is the
     * time in the air.
     */
    private fun slowIssue(f: Flight, taxi: TaxiTimes): Issue? {
        if (f.distance < SLOW_MIN_KM) return null
        val speed = TimeStats.speed(f, taxi) ?: return null
        if (speed.kmh >= SLOW_KMH) return null
        val minutes = (f.distance / speed.kmh * 60).roundToInt().toLong()
        val from = Format.code(f.departureIata, f.departureIcao)
        val to = Format.code(f.arrivalIata, f.arrivalIcao)
        return Issue(Level.WARNING, Kind.FLIGHT_SLOW, null, false, from, to, minutes, f.distance, 0)
    }

    private fun pairIssue(first: Flight, next: Flight, ref: ReferenceData): Found? {
        val gap = (dep(next)!! - arr(first)!!) / 60_000
        if (gap < 0) return Found(Level.ERROR, Kind.OVERLAP, 0.0, 0)
        if (FlightMerge.sameAirport(first.arrivalIata, first.arrivalIcao, next.departureIata, next.departureIcao)) {
            return if (gap < MIN_CONNECTION_MINUTES) Found(Level.WARNING, Kind.TOO_SHORT, 0.0, MIN_CONNECTION_MINUTES) else null
        }
        val a = airport(first.arrivalIata, first.arrivalIcao, first.flightDate, ref) ?: return null
        val b = airport(next.departureIata, next.departureIcao, next.flightDate, ref) ?: return null
        val km = Enricher.geodesicKm(a.lat, a.lon, b.lat, b.lon)
        if (gap == 0L || km / (gap / 60.0) > IMPOSSIBLE_KMH) return Found(Level.ERROR, Kind.TOO_FAST, km, 0)
        val needed = CHECK_IN_MINUTES + (km / GROUND_KMH * 60).roundToInt()
        return if (gap < needed) Found(Level.WARNING, Kind.TOO_SHORT, km, needed) else null
    }

    private fun airport(iata: String, icao: String, date: Long, ref: ReferenceData) =
        iata.ifEmpty { icao }.let { code -> ref.airportOn(code, date) ?: ref.airport(code) }
            ?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
}
