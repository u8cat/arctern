package pl.u8cat.arctern.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * What the user tells the Dashboard about a flight that's coming or just over, kept apart from the logbook: the
 * departure and arrival they now expect ([departs], [arrives]: instants, for a flight running late or early), and whether
 * its "Just landed" card was put away ([dismissed]). Never stored with the flight.
 */
data class FlightNote(val departs: Long? = null, val arrives: Long? = null, val dismissed: Boolean = false) {
    val isEmpty: Boolean get() = departs == null && arrives == null && !dismissed
}

/**
 * The Dashboard's rules (pure): which flight is on top, which come this week, which was just taken, from the flights'
 * times and the user's [FlightNote]s. And the notes themselves: kept in `filesDir/dashboard.json` and in backups as
 * their own part ([FILE]), each dropped once its flight arrived more than [KEEP_MS] ago.
 */
object DashboardNotes {
    const val FILE = "dashboard.json"
    const val VERSION = 1

    /** How long after it arrived a flight's note and its "Just landed" card last. */
    const val KEEP_MS = 48 * 3_600_000L

    /** How long before its departure a flight offers the Now buttons (left the gate, took off, landed, at the gate). */
    const val STEPS_BEFORE_MS = 3_600_000L

    /** The other coming flights listed: those leaving within a week. */
    const val WEEK_MS = 7 * 24 * 3_600_000L

    /** Every flight's note, by flight id; empty ones are never kept. */
    var notes by mutableStateOf<Map<String, FlightNote>>(emptyMap())
        private set

    // ---------- times and status ----------

    /**
     * When [f] leaves: as it did (off the gate, else take-off), else as the user expects ([n]), else as planned; with only
     * a date, at the end of it ([FlightTimes.leavesAt]: still to come all that day).
     */
    fun departs(f: Flight, n: FlightNote?): Long = f.actualDepUtc ?: f.takeoffUtc ?: n?.departs ?: FlightTimes.leavesAt(f)

    /**
     * Whether a time of day tells when [f] leaves: recorded or planned ([FlightTimes.hasDepartureTime]), or expected by the
     * user ([n]). Without one (a flight with only a date) nothing is reckoned from its departure: no arrival by its
     * duration, no "on the way" or "just landed" but by times recorded.
     */
    fun timed(f: Flight, n: FlightNote?): Boolean = n?.departs != null || FlightTimes.hasDepartureTime(f)

    /**
     * When [f] gets to the gate: as it did, else (once landed) its landing plus the usual taxi to the gate, else as the user
     * expects, else as planned, later by as much as it left the gate late, else (with a time it leaves, [timed]) its
     * departure plus its duration (a file's, else estimated from its distance: [FlightTimes.duration]); never before it
     * landed. Null when nothing tells.
     */
    fun arrives(f: Flight, n: FlightNote?): Long? {
        f.actualArrUtc?.let { return it }
        val late = f.actualDepUtc?.let { a -> f.depUtc?.let { p -> (a - p).coerceAtLeast(0) } } ?: 0L
        // Landed early or late, neither the plan nor an estimate made before tells any more: the landing does.
        val expected = f.landingUtc?.plus(TaxiTimes.DEFAULT_IN * 60_000L) ?: n?.arrives ?: f.arrUtc?.plus(late)
            ?: FlightTimes.duration(f)?.minutes?.takeIf { timed(f, n) }?.let { departs(f, n) + it * 60_000L }
        return listOfNotNull(expected, f.landingUtc).maxOrNull()
    }

    /**
     * On the way at [now]: it has left, and isn't at the gate yet (by [arrives]; without one, for a day at most). A recorded
     * gate or take-off time means it has left even when [now] is a little behind it (a clock that ticks once a minute);
     * a flight with only a date ([timed]) has left only by a time recorded.
     */
    fun onTheWay(f: Flight, n: FlightNote?, now: Long): Boolean {
        if (f.cancelled || f.actualArrUtc != null) return false
        val leaves = departs(f, n)
        if (!hasLeft(f) && (leaves > now || !timed(f, n))) return false
        val at = arrives(f, n) ?: return now - leaves < FlightTimes.UNDER_WAY_MS
        return now < at
    }

    /**
     * How far along [f] is at [now], from 0 to 1: all the way once it has landed (or is at the gate), so a flight landed
     * early shows as flown; before that by time, from its departure to its arrival ([arrives]); none while no arrival tells.
     */
    fun progress(f: Flight, n: FlightNote?, now: Long): Float {
        if (f.landingUtc != null || f.actualArrUtc != null) return 1f
        val from = departs(f, n)
        val to = arrives(f, n)?.takeIf { it > from } ?: return 0f
        return ((now - from).toFloat() / (to - from)).coerceIn(0f, 1f)
    }

    /** Whether [f] has a time recorded that it can only have when it has left. */
    private fun hasLeft(f: Flight) = f.actualDepUtc != null || f.takeoffUtc != null || f.landingUtc != null || f.actualArrUtc != null

    /**
     * At the gate by [now], when it arrived ([arrives]; a recorded gate time always counts); null when not yet or unknown.
     * A flight with only a date ([timed]) has arrived only by a time recorded, not by one the user expects.
     */
    fun arrivedAt(f: Flight, n: FlightNote?, now: Long): Long? = when {
        f.cancelled -> null
        f.actualArrUtc != null -> f.actualArrUtc
        !timed(f, n) && !hasLeft(f) -> null
        else -> arrives(f, n)?.takeIf { it <= now && !onTheWay(f, n, now) }
    }

    /** Whether [f]'s "Just landed" card shows at [now]: it arrived within [KEEP_MS], and the card wasn't put away. */
    fun justLanded(f: Flight, n: FlightNote?, now: Long): Boolean =
        n?.dismissed != true && arrivedAt(f, n, now)?.let { now - it <= KEEP_MS } == true

    /**
     * Whether [f] offers the Now buttons at [now]: from [STEPS_BEFORE_MS] before it leaves (with only a date, before that
     * date begins, read as UTC: it may leave any time on it) until it is at the gate.
     */
    fun stepsShown(f: Flight, n: FlightNote?, now: Long): Boolean {
        val from = if (timed(f, n)) departs(f, n) else f.flightDate
        return !f.cancelled && f.actualArrUtc == null && from - now <= STEPS_BEFORE_MS && arrivedAt(f, n, now) == null
    }

    /** What the Dashboard shows: the flight on top ([onTheWay] or the next), the others leaving within a week, the one just taken. */
    data class View(val top: Flight?, val topOnTheWay: Boolean, val coming: List<Flight>, val landed: Flight?)

    fun view(flights: List<Flight>, notes: Map<String, FlightNote>, now: Long): View {
        val live = flights.filter { !it.cancelled }
        val onWay = live.filter { onTheWay(it, notes[it.id], now) }.minByOrNull { departs(it, notes[it.id]) }
        val ahead = live.filter { departs(it, notes[it.id]) > now && !hasLeft(it) }.sortedBy { departs(it, notes[it.id]) }
        val top = onWay ?: ahead.firstOrNull()
        val coming = ahead.filter { it.id != top?.id && departs(it, notes[it.id]) - now <= WEEK_MS }
        val landed = live.filter { it.id != top?.id && justLanded(it, notes[it.id], now) }.maxByOrNull { arrives(it, notes[it.id]) ?: 0L }
        return View(top, onWay != null, coming, landed)
    }

    /**
     * [n] with the user now expecting [f] to leave at [at]: its expected arrival moves by as much. A flight with only a
     * date ([timed]) had no time to move from: its arrival stays as it was.
     */
    fun withDeparture(f: Flight, n: FlightNote?, at: Long): FlightNote {
        val before = n?.departs ?: f.depUtc ?: departs(f, n).takeIf { timed(f, n) }
        val arrival = if (before == null) n?.arrives else (n?.arrives ?: f.arrUtc)?.plus(at - before)
        return (n ?: FlightNote()).copy(departs = at, arrives = arrival)
    }

    /** [n] with the user now expecting [f] at the gate at [at]. */
    fun withArrival(n: FlightNote?, at: Long): FlightNote = (n ?: FlightNote()).copy(arrives = at)

    /** [instant]'s minutes after midnight on the clock [offsetMinutes] from UTC (UTC's when unknown). */
    fun minutesOfDay(instant: Long, offsetMinutes: Int?): Int =
        (Math.floorMod(instant + (offsetMinutes ?: 0) * MINUTE, DAY) / MINUTE).toInt()

    /**
     * The instant [minutes] after midnight on the clock [offsetMinutes] from UTC (UTC's when unknown) nearest to [near]:
     * a time typed for a flight is taken on the day around the time it was expected.
     */
    fun nearest(minutes: Int, offsetMinutes: Int?, near: Long): Long {
        val offset = (offsetMinutes ?: 0) * MINUTE
        val sameDay = Math.floorDiv(near + offset, DAY) * DAY + minutes * MINUTE - offset
        return listOf(sameDay - DAY, sameDay, sameDay + DAY).minBy { kotlin.math.abs(it - near) }
    }

    private const val MINUTE = 60_000L
    private const val DAY = 24 * 60 * MINUTE

    /** Whether the note of [f] is over at [now]: the flight arrived more than [KEEP_MS] ago (or left that long before, with no arrival). */
    fun expired(f: Flight, n: FlightNote?, now: Long): Boolean =
        arrives(f, n)?.let { now - it > KEEP_MS } ?: (now - departs(f, n) > FlightTimes.UNDER_WAY_MS + KEEP_MS)

    /** The [notes] still needed at [now]: not empty, of flights still in the logbook ([flights] by id), not [expired]. */
    fun pruned(notes: Map<String, FlightNote>, flights: Map<String, Flight>, now: Long): Map<String, FlightNote> =
        notes.filter { (id, n) -> val f = flights[id]; f != null && !n.isEmpty && !expired(f, n, now) }

    // ---------- the file ----------

    /** `{"version": 1, "flights": [{flightId, departs, arrives, dismissed}]}`, times as epoch millis, each only when set. */
    fun toJson(notes: Map<String, FlightNote>): JSONObject = JSONObject().put("version", VERSION).put(
        "flights",
        JSONArray().apply {
            notes.forEach { (id, n) ->
                if (n.isEmpty) return@forEach
                put(JSONObject().put("flightId", id).apply {
                    n.departs?.let { put("departs", it) }
                    n.arrives?.let { put("arrives", it) }
                    if (n.dismissed) put("dismissed", true)
                })
            }
        },
    )

    /** The notes in [json] ([toJson]); those without a flight id, or empty, are left out. */
    fun fromJson(json: JSONObject): Map<String, FlightNote> {
        val list = json.optJSONArray("flights") ?: return emptyMap()
        val out = LinkedHashMap<String, FlightNote>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val id = o.optString("flightId").takeIf { it.isNotBlank() } ?: continue
            fun time(key: String) = if (o.has(key)) o.optLong(key).takeIf { it > 0 } else null
            val n = FlightNote(time("departs"), time("arrives"), o.optBoolean("dismissed", false))
            if (!n.isEmpty) out[id] = n
        }
        return out
    }

    // ---------- kept on the phone ----------

    fun load(context: Context) {
        notes = runCatching { fromJson(JSONObject(File(context.filesDir, FILE).readText())) }.getOrDefault(emptyMap())
    }

    /** Sets the note of flight [id] (an empty one removes it) and saves. */
    fun set(context: Context, id: String, note: FlightNote) {
        notes = if (note.isEmpty) notes - id else notes + (id to note)
        save(context)
    }

    /** Keeps only [kept] (a restore, or what [pruned] leaves) and saves when that changes anything. */
    fun replace(context: Context, kept: Map<String, FlightNote>) {
        if (kept == notes) return
        notes = kept
        save(context)
    }

    private fun save(context: Context) {
        val file = File(context.filesDir, FILE)
        if (notes.isEmpty()) {
            file.delete()
            return
        }
        val part = File(context.filesDir, "$FILE.part")
        runCatching {
            part.writeText(toJson(notes).toString())
            if (!part.renameTo(file)) part.delete()
        }
    }
}
