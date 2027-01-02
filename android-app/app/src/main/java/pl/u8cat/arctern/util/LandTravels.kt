package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID

/**
 * The rules of land travels ([LandTravel]): how their times are typed and shown, what the form checks, when a backup's
 * is one the user has already, and where the form's pickers start. Pure, for tests.
 */
object LandTravels {
    private const val DAY = 86_400_000L
    private const val MINUTE = 60_000L

    /** An airport's code as the app keeps it: IATA, else ICAO, trimmed and in capitals. */
    fun code(iata: String, icao: String): String = iata.trim().ifEmpty { icao.trim() }.uppercase(Locale.ROOT)

    /** The airport of [code] on [date] (UTC-midnight millis), else today's; null for an empty or unknown code. */
    fun airport(ref: ReferenceData?, code: String, date: Long): Airport? =
        if (code.isBlank() || ref == null) null else ref.airportOn(code, date) ?: ref.airport(code)

    /**
     * The zone an end's times are typed and shown in: UTC in UTC mode ([utc]), else the airport's own (as a flight's,
     * [FlightTimes.zoneOf]), UTC where that is unknown.
     */
    fun zone(airport: Airport?, utc: Boolean): ZoneId = if (utc) ZoneOffset.UTC else FlightTimes.zoneOf(airport) ?: ZoneOffset.UTC

    /**
     * The instant [zone]'s clocks show [minutes] after midnight on [date] (UTC-midnight millis); a time the clocks skipped
     * (they went forward) is read as late as the gap, as a flight's is.
     */
    fun instant(date: Long, minutes: Int, zone: ZoneId): Long = FlightTimes.wallToInstant(FlightTimes.wall(date, minutes), zone)

    /** Whether [zone]'s clocks skipped [minutes] after midnight on [date] (they went forward): it is saved later ([instant]). */
    fun skipped(date: Long, minutes: Int, zone: ZoneId): Boolean {
        val local = Instant.ofEpochMilli(FlightTimes.wall(date, minutes)).atOffset(ZoneOffset.UTC).toLocalDateTime()
        return zone.rules.getValidOffsets(local).isEmpty()
    }

    /** [instant] as [zone]'s clocks show it: its date (UTC-midnight millis) and the minutes after midnight. */
    fun wall(instant: Long, zone: ZoneId): Pair<Long, Int> {
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(instant)).totalSeconds * 1000L
        val local = instant + offset
        return Math.floorDiv(local, DAY) * DAY to (Math.floorMod(local, DAY) / MINUTE).toInt()
    }

    /** [LandTravel.travelDate]: the departure's date where it leaves ([zone]), as a flight's date is kept. */
    fun travelDate(departure: Long, zone: ZoneId): Long = wall(departure, zone).first

    /**
     * Why a land travel can't be saved as the form holds it, for the user; null when it can. [from] and [to] are the
     * airports typed (null: none, or a code the app doesn't know), [departure] and [arrival] the instants (null: a date or
     * time missing).
     */
    fun problem(from: Airport?, to: Airport?, departure: Long?, arrival: Long?): String? = when {
        from == null -> "Pick the departure airport from the list, or type its code."
        to == null -> "Pick the arrival airport from the list, or type its code."
        departure == null -> "Set the departure date and time."
        arrival == null -> "Set the arrival date and time."
        arrival < departure -> "The arrival is before the departure."
        else -> null
    }

    /**
     * [instant] on [zone]'s clocks, with the days after [travelDate], as a flight's times are shown after its date
     * ([Format.clock] makes it "12:30+1"); [utc]: the clock is in UTC.
     */
    fun clock(instant: Long, travelDate: Long, zone: ZoneId, utc: Boolean): FlightTimes.Clock {
        val (date, minutes) = wall(instant, zone)
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(instant)).totalSeconds / 60
        return FlightTimes.Clock(minutes / 60, minutes % 60, Math.floorDiv(date - travelDate, DAY).toInt(), utc, if (utc) 0 else offset)
    }

    /**
     * "09:00 → 12:30+1": when it left and arrived, in UTC ([utc]) or each local at its airport, where a time whose
     * airport's zone is unknown is in UTC and says so ("11:00 UTC").
     */
    fun times(t: LandTravel, ref: ReferenceData?, utc: Boolean): String {
        fun text(instant: Long, iata: String, icao: String): String {
            val a = airport(ref, code(iata, icao), t.travelDate)
            val inUtc = utc || FlightTimes.zoneOf(a) == null
            val c = clock(instant, t.travelDate, zone(a, utc), inUtc)
            return Format.clock(c) + if (inUtc && !utc) " UTC" else ""
        }
        return text(t.departureUtc, t.departureIata, t.departureIcao) + " → " + text(t.arrivalUtc, t.arrivalIata, t.arrivalIcao)
    }

    /** How long it took, in minutes (0 when it arrived as it left). */
    fun minutes(t: LandTravel): Int = ((t.arrivalUtc - t.departureUtc) / MINUTE).toInt().coerceAtLeast(0)

    /** Whether it has left by [now]: those that haven't are listed under Upcoming, as flights still to leave are. */
    fun departedBy(t: LandTravel, now: Long): Boolean = t.departureUtc <= now

    /**
     * Whether a search finds it: [query] in either airport's code (IATA or ICAO) or, from [ref], its name, city or
     * country, as a flight's stored ones are searched.
     */
    fun matches(t: LandTravel, query: String, ref: ReferenceData?): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        fun m(vararg fields: String) = fields.any { it.contains(q, ignoreCase = true) }
        fun end(iata: String, icao: String): Boolean {
            val a = airport(ref, code(iata, icao), t.travelDate)
            return m(iata, icao) || a != null && m(a.name, a.city, a.country)
        }
        return end(t.departureIata, t.departureIcao) || end(t.arrivalIata, t.arrivalIcao)
    }

    /** Whether [a] and [b] are the same journey: the same airports (by code) and times, whatever their ids. */
    fun same(a: LandTravel, b: LandTravel): Boolean =
        a.departureUtc == b.departureUtc && a.arrivalUtc == b.arrivalUtc &&
            code(a.departureIata, a.departureIcao) == code(b.departureIata, b.departureIcao) &&
            code(a.arrivalIata, a.arrivalIcao) == code(b.arrivalIata, b.arrivalIcao)

    /**
     * What a backup's [incoming] land travels add to the user's [existing] ones: each that isn't there already ([same]),
     * once; one whose id is in use gets a new one ([newId]).
     */
    fun toAdd(existing: List<LandTravel>, incoming: List<LandTravel>, newId: () -> String = { UUID.randomUUID().toString() }): List<LandTravel> {
        val kept = existing.toMutableList()
        val ids = existing.mapTo(HashSet()) { it.id }
        val added = mutableListOf<LandTravel>()
        for (t in incoming) {
            if (kept.any { same(it, t) }) continue
            val id = if (t.id in ids) generateSequence { newId() }.first { it !in ids } else t.id
            val travel = t.copy(id = id)
            ids += id
            kept += travel
            added += travel
        }
        return added
    }

    /**
     * Where the form's pickers start for a new land travel: the latest arrival by [now] of [flights] (not cancelled, and
     * left by then as the time rules have it, [FlightTimes.departedBy]: one with only a date once its date is over) at
     * the airport [code] (IATA or ICAO) when one arrived there, else of any; null when none has arrived by then. A
     * journey by land most often starts from where a flight landed.
     */
    fun startNear(flights: List<Flight>, code: String, now: Long, taxi: TaxiTimes = ReferenceData.loaded()?.taxiTimes ?: TaxiTimes()): Long? {
        // Left first: a flight with only a date would otherwise count as arrived in its date's first hours ([arrival]).
        val arrived = flights.filter { !it.cancelled && FlightTimes.departedBy(it, now) }
            .mapNotNull { f -> arrival(f, taxi).takeIf { it <= now }?.let { f to it } }
        val c = code.trim().uppercase(Locale.ROOT)
        val there = if (c.isEmpty()) emptyList() else arrived.filter { (f, _) ->
            f.arrivalIata.equals(c, ignoreCase = true) || f.arrivalIcao.equals(c, ignoreCase = true)
        }
        return there.ifEmpty { arrived }.maxOfOrNull { it.second }
    }

    /**
     * Why a land travel doesn't connect the legs around it ([Connections.landIssues]), for the user, in the present tense
     * (the legs may be still to come): "This land travel starts at LHR, but the flight before it lands at AMS." Times
     * ("This land travel leaves at 09:00, but the flight before it arrives at 10:30.") are both on the clocks of the land
     * travel's end ([ref] for its zone), or in UTC ([utc], or where that zone is unknown, said so), with their dates
     * when these differ.
     */
    fun issueText(i: Connections.LandIssue, ref: ReferenceData? = null, utc: Boolean = false): String {
        val leg = if (i.flight != null) "flight" else "land travel"
        val mine = i.time
        val theirs = i.otherTime
        if (mine != null && theirs != null) {
            val a = airport(ref, i.at, Math.floorDiv(mine, DAY) * DAY)
            val clocks = zone(a, utc)
            val marked = !utc && FlightTimes.zoneOf(a) == null
            val (myDate, myMinutes) = wall(mine, clocks)
            val (theirDate, theirMinutes) = wall(theirs, clocks)
            fun text(date: Long, minutes: Int) = Format.time(minutes / 60, minutes % 60) + (if (marked) " UTC" else "") +
                if (myDate != theirDate) " on ${Format.dateShort(date)}" else ""
            val at = text(myDate, myMinutes)
            val other = text(theirDate, theirMinutes)
            return if (i.departure) "This land travel leaves at $at, but the $leg before it arrives at $other."
            else "This land travel arrives at $at, but the $leg after it leaves at $other."
        }
        return if (i.departure) "This land travel starts at ${i.at}, but the $leg before it ${if (i.flight != null) "lands" else "ends"} at ${i.there}."
        else "This land travel ends at ${i.at}, but the $leg after it ${if (i.flight != null) "leaves from" else "starts at"} ${i.there}."
    }

    /**
     * When [f] arrived: at the gate, else landed, else as planned, else its departure plus its duration (a file's, else
     * estimated from its distance: [FlightTimes.duration]; as the passport has it).
     */
    private fun arrival(f: Flight, taxi: TaxiTimes): Long =
        f.actualArrUtc ?: f.landingUtc ?: f.arrUtc ?: (FlightTimes.departureOrDate(f) + (FlightTimes.duration(f, taxi)?.minutes ?: 0) * MINUTE)
}
