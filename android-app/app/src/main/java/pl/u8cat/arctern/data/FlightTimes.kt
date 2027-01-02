package pl.u8cat.arctern.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Flight times. A flight stores UTC instants — scheduled departure/arrival (depUtc/arrUtc), actual gate departure and
 * arrival, takeoff and landing — plus each airport's UTC offset (depUtcOffset/arrUtcOffset, shared by the times at
 * that airport). A local time whose airport has no known time zone is kept as a local date and time (depHour/arrHour
 * on depLocalDate/arrLocalDate, by default the flight date, or the …Local wall clocks) and converted by [resolve] once
 * the zone is known. The flight date is an anchor that the user and the airline give; each time has its own date.
 *
 * The flight date is the date flight trackers give a flight: the local date of the scheduled departure. It is the
 * same in local and UTC time mode, so lists and statistics by date don't change with the setting, and every time's
 * "+1"/"−1" day marker counts from it ([Clock.dayShift]). Durations, speeds and time in the air take gate times that go
 * together, both actual or both planned ([gates]); other statistics and checks use actual gate times when known
 * ([effectiveDeparture], [effectiveArrival]).
 */
object FlightTimes {
    private const val MINUTE = 60_000L
    private const val DAY = 86_400_000L

    /** The six times of a flight, in the order they happen. */
    enum class Kind(val label: String, val departureSide: Boolean) {
        SCHEDULED_DEPARTURE("Scheduled departure", true),
        ACTUAL_DEPARTURE("Actual departure", true),
        TAKEOFF("Takeoff", true),
        LANDING("Landing", false),
        SCHEDULED_ARRIVAL("Scheduled arrival", false),
        ACTUAL_ARRIVAL("Actual arrival", false),
    }

    /**
     * A time as shown: wall clock, days after the flight date (in UTC mode too, so a UTC time can be on the day before),
     * and what the clock refers to. [utc] means the clock is in UTC; otherwise it is local time with [offsetMinutes]
     * (null = the airport's offset is unknown).
     */
    data class Clock(val hour: Int, val minute: Int, val dayShift: Int, val utc: Boolean, val offsetMinutes: Int?)

    /**
     * Wall clocks in minutes after midnight, null where not given. [schedDepDays]: the scheduled departure is on the
     * flight date plus that many days (null: on the flight date). [schedArrDays]: the scheduled arrival is on the
     * flight date plus that many days (an explicitly chosen arrival date; null = first such time after departure).
     */
    data class Clocks(
        val schedDep: Int? = null,
        val schedArr: Int? = null,
        val actualDep: Int? = null,
        val actualArr: Int? = null,
        val takeoff: Int? = null,
        val landing: Int? = null,
        val schedArrDays: Int? = null,
        val schedDepDays: Int? = null,
    )

    /** UTC instants (epoch millis), null where unknown. */
    data class Instants(
        val schedDep: Long? = null,
        val schedArr: Long? = null,
        val actualDep: Long? = null,
        val actualArr: Long? = null,
        val takeoff: Long? = null,
        val landing: Long? = null,
    )

    fun utc(f: Flight, kind: Kind): Long? = when (kind) {
        Kind.SCHEDULED_DEPARTURE -> f.depUtc
        Kind.ACTUAL_DEPARTURE -> f.actualDepUtc
        Kind.TAKEOFF -> f.takeoffUtc
        Kind.LANDING -> f.landingUtc
        Kind.SCHEDULED_ARRIVAL -> f.arrUtc
        Kind.ACTUAL_ARRIVAL -> f.actualArrUtc
    }

    /**
     * A local date and time still waiting for its airport's time zone, as the wall clock written as epoch millis (as if
     * it were UTC). The scheduled departure is on the flight date; a scheduled arrival without a date is shown on it too.
     */
    fun localWall(f: Flight, kind: Kind): Long? = when (kind) {
        Kind.SCHEDULED_DEPARTURE -> clockOf(f.depHour, f.depMinute)?.let { (f.depLocalDate ?: f.flightDate) + it * MINUTE }
        Kind.ACTUAL_DEPARTURE -> f.actualDepLocal
        Kind.TAKEOFF -> f.takeoffLocal
        Kind.LANDING -> f.landingLocal
        Kind.SCHEDULED_ARRIVAL -> clockOf(f.arrHour, f.arrMinute)?.let { (f.arrLocalDate ?: f.flightDate) + it * MINUTE }
        Kind.ACTUAL_ARRIVAL -> f.actualArrLocal
    }

    private fun clockOf(hour: Int, minute: Int): Int? = if (hour in 0..23) hour * 60 + minute.coerceIn(0, 59) else null

    /** The local date and time [wall] (see [localWall]) in [zone], as a UTC instant. */
    fun wallToInstant(wall: Long, zone: ZoneId): Long =
        LocalDateTime.ofEpochSecond(Math.floorDiv(wall, 1000L), 0, ZoneOffset.UTC).atZone(zone).toInstant().toEpochMilli()

    /** A local date ([date], UTC-midnight millis) and clock (minutes after midnight) as a wall value (see [localWall]). */
    fun wall(date: Long, minutes: Int): Long = Math.floorDiv(date, DAY) * DAY + minutes * MINUTE

    /**
     * The time zone of [f]'s departure ([departure]) or arrival airport, by its code on the flight date, from the reference
     * data once read; null when unknown. Replaceable in tests.
     */
    internal var zoneFor: (Flight, Boolean) -> ZoneId? = { f, departure ->
        ReferenceData.loaded()?.let { r ->
            val code = if (departure) f.departureIata.ifEmpty { f.departureIcao } else f.arrivalIata.ifEmpty { f.arrivalIcao }
            code.takeIf { it.isNotEmpty() }?.let { zoneOf(r.airportOn(it, f.flightDate) ?: r.airport(it)) }
        }
    }

    fun clock(f: Flight, kind: Kind, inUtc: Boolean): Clock? {
        val utc = utc(f, kind)
        // The airport's offset at that very instant (summer or winter time, whichever it was then), else the one stored
        // with the flight for its airport.
        val offset = utc?.takeIf { !inUtc }?.let { u -> zoneFor(f, kind.departureSide)?.let { offsetMinutes(it, u) } }
            ?: if (kind.departureSide) f.depUtcOffset else f.arrUtcOffset
        return when {
            utc != null && (inUtc || offset == null) -> clockAt(utc, 0, f.flightDate, utc = true)
            utc != null -> clockAt(utc, offset!!, f.flightDate, utc = false)
            else -> localWall(f, kind)?.let { clockAt(it, 0, f.flightDate, utc = false).copy(offsetMinutes = null) }
        }
    }

    fun departure(f: Flight, inUtc: Boolean): Clock? = clock(f, Kind.SCHEDULED_DEPARTURE, inUtc)

    fun arrival(f: Flight, inUtc: Boolean): Clock? = clock(f, Kind.SCHEDULED_ARRIVAL, inUtc)

    /** The departure as it happened if known, else as scheduled (also for lists). */
    fun effectiveDepartureClock(f: Flight, inUtc: Boolean): Clock? =
        clock(f, Kind.ACTUAL_DEPARTURE, inUtc) ?: departure(f, inUtc)

    fun effectiveDeparture(f: Flight): Long? = f.actualDepUtc ?: f.depUtc

    fun effectiveArrival(f: Flight): Long? = f.actualArrUtc ?: f.arrUtc

    /**
     * For putting flights in time order: the departure instant, else the flight date (a flight with only a date at the
     * start of it). Kept so since trips were first chained: stored trips rely on this order ([pl.u8cat.arctern.util.Groups]).
     */
    fun departureOrDate(f: Flight): Long = effectiveDeparture(f) ?: f.flightDate

    /**
     * Whether the flight has left by [now]: its actual departure, takeoff or scheduled departure is past. Without
     * those, its local departure clock, read as UTC; with only a date, the end of that date, read as UTC (on its date it
     * is still to come), or its landing or gate arrival once recorded, if earlier. Statistics count only flights that
     * have left; the others are upcoming.
     */
    fun departedBy(f: Flight, now: Long): Boolean = leavesAt(f) <= now

    /** Whether anything tells the time of day [f] leaves, not just its date. */
    fun hasDepartureTime(f: Flight): Boolean =
        f.actualDepUtc != null || f.takeoffUtc != null || f.depUtc != null || f.actualDepLocal != null || f.takeoffLocal != null || f.depHour >= 0

    /** When the flight leaves, as [departedBy] reckons it (a local clock without its zone read as UTC). */
    fun leavesAt(f: Flight): Long {
        f.actualDepUtc?.let { return it }
        f.takeoffUtc?.let { return it }
        f.depUtc?.let { return it }
        f.actualDepLocal?.let { return it }
        f.takeoffLocal?.let { return it }
        val day = f.depLocalDate ?: f.flightDate
        if (f.depHour >= 0) return day + (f.depHour * 60L + f.depMinute) * MINUTE
        // Only a date: it may leave any time that day, so it is still to come until the day is over; a flight that has
        // landed has left, though.
        return minOf(day + DAY, f.landingUtc ?: f.actualArrUtc ?: Long.MAX_VALUE)
    }

    /** Local hour of departure (for early/night statistics), or null if unknown. */
    fun localDepartureHour(f: Flight): Int? = effectiveDepartureClock(f, inUtc = false)?.takeIf { !it.utc }?.hour

    /**
     * The gate departure and arrival a duration is measured between, from [from]'s departure to [to]'s arrival (a trip's
     * first and last flights; one flight's own by default), whether either is an estimate, and whether they are the
     * [planned] times (else actual ones, a runway time among them standing in for its gate time).
     */
    data class Gates(val departure: Long?, val arrival: Long?, val estimated: Boolean, val planned: Boolean)

    /**
     * Gate times that go together ([Gates]): both actual, else both planned. An actual time is never set against a
     * planned one, or a flight hours late would come out hours short or long. Only an actual departure with a landing
     * (no gate arrival) takes the landing plus the arrival airport's usual taxi in ([taxi]), and an actual arrival with a
     * takeoff (no gate departure) the takeoff less the usual taxi out: estimates. Planned times count as estimated when
     * marked so. Durations, speeds and time in the air all pair times so, whatever the flight's age.
     */
    fun gates(from: Flight, to: Flight = from, taxi: TaxiTimes = ReferenceData.loaded()?.taxiTimes ?: TaxiTimes()): Gates {
        val gateOut = from.actualDepUtc
        val gateIn = to.actualArrUtc
        val takeoff = from.takeoffUtc
        val landing = to.landingUtc
        return when {
            gateOut != null && gateIn != null -> Gates(gateOut, gateIn, estimated = false, planned = false)
            gateOut != null && landing != null -> Gates(gateOut,
                landing + taxi.inMinutes(to.arrivalIata.ifEmpty { to.arrivalIcao }) * MINUTE, estimated = true, planned = false)
            gateIn != null && takeoff != null -> Gates(
                takeoff - taxi.outMinutes(from.departureIata.ifEmpty { from.departureIcao }) * MINUTE, gateIn, estimated = true, planned = false)
            else -> Gates(from.depUtc, to.arrUtc, estimated = from.scheduledEstimated || to.scheduledEstimated, planned = true)
        }
    }

    /** Minutes gate to gate ([gates]: both actual, else both planned), when both ends are known and in that order. */
    fun minutesBetween(f: Flight): Int? = gates(f).let { span(it.departure, it.arrival) }

    /**
     * How long after it left a flight with no arrival to go by counts as on the way on the Dashboard
     * ([DashboardNotes.onTheWay], [DashboardNotes.expired]).
     */
    const val UNDER_WAY_MS = 24 * 3_600_000L

    /**
     * Minutes from [from] to [to] when both are known and in that order: between the minutes their clocks show (seconds
     * dropped, as the clocks drop them), so a duration shown beside two times is the difference of those times.
     */
    fun span(from: Long?, to: Long?): Int? =
        if (from != null && to != null && to > from) (Math.floorDiv(to, MINUTE) - Math.floorDiv(from, MINUTE)).toInt() else null

    /** Whether this time is only an estimate: a scheduled time the user marked as estimated. */
    fun isEstimated(f: Flight, kind: Kind): Boolean =
        f.scheduledEstimated && (kind == Kind.SCHEDULED_DEPARTURE || kind == Kind.SCHEDULED_ARRIVAL)

    /**
     * The departure used for checks ([effectiveDeparture]) is an estimate: an estimated schedule and no
     * actual time in UTC (one still waiting for its time zone isn't used, so it doesn't count either).
     */
    fun departureEstimated(f: Flight): Boolean = f.scheduledEstimated && f.actualDepUtc == null

    fun arrivalEstimated(f: Flight): Boolean = f.scheduledEstimated && f.actualArrUtc == null

    /**
     * The flight's duration is an estimate: measured between two known instants, when an end is estimated ([gates]);
     * without them, when the app estimated it ([Flight.durationEstimated]: from the distance, or from local clocks
     * without a known time zone), not when it was given (typed, or from a file).
     */
    fun durationEstimated(f: Flight): Boolean {
        val g = gates(f)
        return if (span(g.departure, g.arrival) != null) g.estimated else f.durationEstimated && f.durationMinutes > 0
    }

    /** Actual minus scheduled gate time in minutes (positive = late); null when unknown or the schedule is estimated. */
    fun delayMinutes(f: Flight, departure: Boolean): Int? {
        if (f.scheduledEstimated) return null
        val actual = if (departure) f.actualDepUtc else f.actualArrUtc
        val scheduled = if (departure) f.depUtc else f.arrUtc
        return if (actual != null && scheduled != null) Math.round((actual - scheduled) / MINUTE.toDouble()).toInt() else null
    }

    /** The local date of [instant] in [zone], as UTC-midnight millis. */
    fun localDateMillis(instant: Long, zone: ZoneId): Long = localDate(instant, zone).toEpochDay() * DAY

    /**
     * The dates of the times typed in the flight form, in [Kind] order, each as the UTC-midnight millis of its date in
     * the zone it is typed in: UTC in UTC mode, else the airport's local time (an airport whose zone is unknown is
     * reckoned in its wall clock as if it were UTC). [clocks] are minutes after midnight; a [picked] date is kept with
     * its clock. The others follow from the flight date and the other times by the rules of [place]: the scheduled
     * departure is on the flight date in local time (typed in UTC: on the UTC date that makes it so), the scheduled
     * arrival is the first such time after it, and so on. Null where there is no clock.
     */
    fun formDates(flightDate: Long, clocks: List<Int?>, picked: List<Long?>, inUtc: Boolean, depZone: ZoneId?, arrZone: ZoneId?): List<Long?> {
        val kinds = Kind.entries
        val depTyped: ZoneId = if (inUtc) ZoneOffset.UTC else depZone ?: ZoneOffset.UTC
        val arrTyped: ZoneId = if (inUtc) ZoneOffset.UTC else arrZone ?: ZoneOffset.UTC
        fun typed(i: Int) = if (kinds[i].departureSide) depTyped else arrTyped
        fun picked(i: Int): Long? {
            val day = picked.getOrNull(i) ?: return null
            val clock = clocks.getOrNull(i) ?: return null
            return at(LocalDate.ofEpochDay(Math.floorDiv(day, DAY)), clock, typed(i))
        }
        val day = LocalDate.ofEpochDay(Math.floorDiv(flightDate, DAY))
        val i = { kind: Kind -> kinds.indexOf(kind) }
        val schedDep = picked(i(Kind.SCHEDULED_DEPARTURE)) ?: clocks.getOrNull(i(Kind.SCHEDULED_DEPARTURE))?.let { c ->
            if (!inUtc || depZone == null) at(day, c, depTyped)
            else (-1L..1L).map { at(day.plusDays(it), c, ZoneOffset.UTC) }.firstOrNull { localDate(it, depZone) == day } ?: at(day, c, ZoneOffset.UTC)
        }
        val placed = place(
            Instants(schedDep, picked(i(Kind.SCHEDULED_ARRIVAL)), picked(i(Kind.ACTUAL_DEPARTURE)), picked(i(Kind.ACTUAL_ARRIVAL)),
                picked(i(Kind.TAKEOFF)), picked(i(Kind.LANDING))),
            Clocks(clocks.getOrNull(i(Kind.SCHEDULED_DEPARTURE)), clocks.getOrNull(i(Kind.SCHEDULED_ARRIVAL)),
                clocks.getOrNull(i(Kind.ACTUAL_DEPARTURE)), clocks.getOrNull(i(Kind.ACTUAL_ARRIVAL)),
                clocks.getOrNull(i(Kind.TAKEOFF)), clocks.getOrNull(i(Kind.LANDING))),
            day, depTyped, arrTyped,
        )
        return kinds.mapIndexed { k, kind ->
            val instant = when (kind) {
                Kind.SCHEDULED_DEPARTURE -> placed.schedDep
                Kind.ACTUAL_DEPARTURE -> placed.actualDep
                Kind.TAKEOFF -> placed.takeoff
                Kind.LANDING -> placed.landing
                Kind.SCHEDULED_ARRIVAL -> placed.schedArr
                Kind.ACTUAL_ARRIVAL -> placed.actualArr
            }
            if (clocks.getOrNull(k) == null) null else instant?.let { localDateMillis(it, typed(k)) }
        }
    }

    /** Scheduled times typed as UTC clocks on a UTC date (see [placeUtc]). */
    fun utcTimes(flightDate: Long, depHour: Int, depMinute: Int, arrHour: Int, arrMinute: Int): Pair<Long?, Long?> {
        fun clock(h: Int, m: Int) = if (h in 0..23) h * 60 + m.coerceIn(0, 59) else null
        val placed = placeUtc(flightDate, Clocks(schedDep = clock(depHour, depMinute), schedArr = clock(arrHour, arrMinute)))
        return placed.schedDep to placed.schedArr
    }

    fun utcOnFlightDate(flightDate: Long, hour: Int, minute: Int): Long =
        flightDate + (hour * 60 + minute.coerceIn(0, 59)) * MINUTE

    /** Clocks typed in UTC on the UTC date [flightDate], placed by the rules of [place]; [resolve] then sets the local date. */
    fun placeUtc(flightDate: Long, clocks: Clocks, known: Instants = Instants()): Instants =
        place(known, clocks, LocalDate.ofEpochDay(Math.floorDiv(flightDate, DAY)), ZoneOffset.UTC, ZoneOffset.UTC)

    /**
     * Puts wall clocks on the time line, keeping instants already known. Scheduled departure: on [date]. Scheduled
     * arrival: on its chosen date if any, else the first such time after the departure. Actual departure: nearest the scheduled one. Takeoff: first
     * at or after the gate departure. Actual arrival: nearest the scheduled arrival, else first after the departure.
     * Landing: last at or before the gate arrival, else nearest the scheduled arrival, else first after takeoff.
     * A clock waits while its airport's zone is unknown or a time it is placed from is still waiting.
     */
    fun place(known: Instants, clocks: Clocks, date: LocalDate, depZone: ZoneId?, arrZone: ZoneId?): Instants {
        var sd = known.schedDep
        var sa = known.schedArr
        var ad = known.actualDep
        var aa = known.actualArr
        var to = known.takeoff
        var la = known.landing
        fun waiting(clock: Int?, instant: Long?) = clock != null && instant == null

        if (sd == null && clocks.schedDep != null && depZone != null) sd = at(date.plusDays((clocks.schedDepDays ?: 0).toLong()), clocks.schedDep, depZone)
        val depWaits = waiting(clocks.schedDep, sd)
        if (sa == null && clocks.schedArr != null && arrZone != null && clocks.schedArrDays != null) {
            sa = at(date.plusDays(clocks.schedArrDays.toLong()), clocks.schedArr, arrZone)
        } else if (sa == null && clocks.schedArr != null && arrZone != null && !depWaits) {
            sa = if (sd != null) firstAfter(sd, clocks.schedArr, arrZone) else at(date, clocks.schedArr, arrZone)
        }
        if (ad == null && clocks.actualDep != null && depZone != null && !depWaits) {
            ad = nearest(sd ?: at(date, 12 * 60, depZone), clocks.actualDep, depZone)
        }
        val gateOutWaits = depWaits || waiting(clocks.actualDep, ad)
        if (to == null && clocks.takeoff != null && depZone != null && !gateOutWaits) {
            val gateOut = ad ?: sd
            to = if (gateOut != null) firstAtOrAfter(gateOut, clocks.takeoff, depZone) else nearest(at(date, 12 * 60, depZone), clocks.takeoff, depZone)
        }
        val arrWaits = waiting(clocks.schedArr, sa)
        if (aa == null && clocks.actualArr != null && arrZone != null && !arrWaits && !gateOutWaits) {
            val departed = ad ?: sd
            aa = when {
                sa != null -> nearest(sa, clocks.actualArr, arrZone)
                departed != null -> firstAfter(departed, clocks.actualArr, arrZone)
                else -> nearest(at(date, 12 * 60, arrZone), clocks.actualArr, arrZone)
            }
        }
        val gateInWaits = waiting(clocks.actualArr, aa)
        if (la == null && clocks.landing != null && arrZone != null && !arrWaits && !gateInWaits && !waiting(clocks.takeoff, to) && !gateOutWaits) {
            val after = to ?: ad ?: sd
            la = when {
                aa != null -> lastAtOrBefore(aa, clocks.landing, arrZone)
                sa != null -> nearest(sa, clocks.landing, arrZone)
                after != null -> firstAfter(after, clocks.landing, arrZone)
                else -> nearest(at(date, 12 * 60, arrZone), clocks.landing, arrZone)
            }
        }
        return Instants(sd, sa, ad, aa, to, la)
    }

    /**
     * Brings a flight's times into stored form with the airports' time zones: converts waiting local times to UTC
     * once the zone is known (a dated one directly; a scheduled arrival without a date by [place]) and fills in the UTC
     * offsets. The flight date stays as given: an anchor, not necessarily the scheduled departure's local date.
     */
    fun resolve(f: Flight, dep: Airport?, arr: Airport?): Flight {
        val depZone = zoneOf(dep)
        val arrZone = zoneOf(arr)
        val date = LocalDate.ofEpochDay(Math.floorDiv(f.flightDate, DAY))
        fun converted(utc: Long?, wall: Long?, zone: ZoneId?): Long? = utc ?: if (wall != null && zone != null) wallToInstant(wall, zone) else null
        val known = Instants(
            f.depUtc, f.arrUtc,
            converted(f.actualDepUtc, f.actualDepLocal, depZone), converted(f.actualArrUtc, f.actualArrLocal, arrZone),
            converted(f.takeoffUtc, f.takeoffLocal, depZone), converted(f.landingUtc, f.landingLocal, arrZone),
        )
        val clocks = Clocks(
            schedDep = clockOf(f.depHour, f.depMinute), schedArr = clockOf(f.arrHour, f.arrMinute),
            schedArrDays = f.arrLocalDate?.let { ((it - f.flightDate) / DAY).toInt() },
            schedDepDays = f.depLocalDate?.let { ((it - f.flightDate) / DAY).toInt() },
        )
        val p = place(known, clocks, date, depZone, arrZone)
        val depWaits = clocks.schedDep != null && p.schedDep == null
        val arrWaits = clocks.schedArr != null && p.schedArr == null
        val depAnchor = p.schedDep ?: p.actualDep ?: p.takeoff
        val arrAnchor = p.schedArr ?: p.actualArr ?: p.landing
        return f.copy(
            depHour = if (depWaits) f.depHour else -1,
            depMinute = if (depWaits) f.depMinute else -1,
            arrHour = if (arrWaits) f.arrHour else -1,
            arrMinute = if (arrWaits) f.arrMinute else -1,
            arrLocalDate = if (arrWaits) f.arrLocalDate else null,
            depLocalDate = if (depWaits) f.depLocalDate else null,
            depUtc = p.schedDep,
            arrUtc = p.schedArr,
            actualDepUtc = p.actualDep,
            actualArrUtc = p.actualArr,
            takeoffUtc = p.takeoff,
            landingUtc = p.landing,
            actualDepLocal = if (p.actualDep == null) f.actualDepLocal else null,
            actualArrLocal = if (p.actualArr == null) f.actualArrLocal else null,
            takeoffLocal = if (p.takeoff == null) f.takeoffLocal else null,
            landingLocal = if (p.landing == null) f.landingLocal else null,
            depUtcOffset = depAnchor?.let { u -> depZone?.let { offsetMinutes(it, u) } },
            arrUtcOffset = arrAnchor?.let { u -> arrZone?.let { offsetMinutes(it, u) } },
        )
    }

    /** The airport's IANA zone (DST-aware), else its fixed UTC offset, else null. */
    fun zoneOf(a: Airport?): ZoneId? {
        if (a == null) return null
        if (a.tz.isNotEmpty()) {
            try { return ZoneId.of(a.tz) } catch (e: Exception) { /* fall back to the fixed offset */ }
        }
        return a.tzOffset?.let { ZoneOffset.ofTotalSeconds((it * 3600.0).roundToInt()) }
    }

    private fun clockAt(instant: Long, offset: Int, flightDate: Long, utc: Boolean): Clock {
        val wall = instant + offset * MINUTE
        val minuteOfDay = (Math.floorMod(wall, DAY) / MINUTE).toInt()
        val dayShift = (Math.floorDiv(wall, DAY) - Math.floorDiv(flightDate, DAY)).toInt()
        return Clock(minuteOfDay / 60, minuteOfDay % 60, dayShift, utc, if (utc) 0 else offset)
    }

    private fun at(date: LocalDate, minutes: Int, zone: ZoneId): Long =
        ZonedDateTime.of(date, LocalTime.of(minutes / 60 % 24, minutes % 60), zone).toInstant().toEpochMilli()

    private fun localDate(instant: Long, zone: ZoneId) = Instant.ofEpochMilli(instant).atZone(zone).toLocalDate()

    /** The instant nearest [anchor] at which the clock in [zone] shows [minutes]. */
    private fun nearest(anchor: Long, minutes: Int, zone: ZoneId): Long {
        val d = localDate(anchor, zone)
        return listOf(d.minusDays(1), d, d.plusDays(1)).map { at(it, minutes, zone) }.minBy { abs(it - anchor) }
    }

    /** The first instant after [after] at which the clock in [zone] shows [minutes]. */
    private fun firstAfter(after: Long, minutes: Int, zone: ZoneId): Long {
        var day = localDate(after, zone)
        var t = at(day, minutes, zone)
        while (t <= after) {
            day = day.plusDays(1)
            t = at(day, minutes, zone)
        }
        return t
    }

    private fun firstAtOrAfter(from: Long, minutes: Int, zone: ZoneId): Long =
        if (at(localDate(from, zone), minutes, zone) == from) from else firstAfter(from, minutes, zone)

    /** The last instant at or before [until] at which the clock in [zone] shows [minutes]. */
    private fun lastAtOrBefore(until: Long, minutes: Int, zone: ZoneId): Long {
        var day = localDate(until, zone)
        var t = at(day, minutes, zone)
        while (t > until) {
            day = day.minusDays(1)
            t = at(day, minutes, zone)
        }
        return t
    }

    private fun offsetMinutes(zone: ZoneId, utc: Long): Int =
        zone.rules.getOffset(Instant.ofEpochMilli(utc)).totalSeconds / 60
}
