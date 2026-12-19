package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.data.Flight
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.abs

/**
 * Flightera's API (www.flightera.net/dapi/v1) with the user's own key, the [Online.Service.FLIGHTERA] service: a
 * flight's record by flight number and date, and an aircraft's by registration. Each answer costs the user a credit.
 */
object Flightera {
    private const val API = "https://www.flightera.net/dapi/v1"

    const val NO_KEY = "Add your Flightera API key in Settings → Online services."

    /** What Flightera answered: [Ok] with its JSON, or [Failed] with why, in words for the user. */
    sealed interface Answer {
        class Ok(val json: String) : Answer
        class Failed(val message: String) : Answer
    }

    /** Asks Flightera with [key]; [notFound] is what a 404 means here. Blocking: call off the main thread. */
    fun get(path: String, query: Map<String, String>, key: String, notFound: String): Answer {
        if (key.isBlank()) return Answer.Failed(NO_KEY)
        val q = query.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        val answer = WebApi.get("$API$path?$q", mapOf("X-Api-Key" to key))
            ?: return Answer.Failed("Couldn't reach Flightera. Check the internet connection and try again.")
        return if (answer.status == 200) Answer.Ok(answer.body) else Answer.Failed(problem(answer.status, answer.body, notFound))
    }

    /** Why a request failed, by Flightera's status and error code. */
    internal fun problem(status: Int, body: String, notFound: String): String {
        val code = runCatching { JSONObject(body).optString("code") }.getOrDefault("")
        return when {
            code == "date_out_of_range" -> "Your Flightera plan doesn't cover this date. A free key covers the last 7 days."
            status == 401 || status == 403 -> "Flightera didn't accept your API key. Check it in Settings → Online services."
            status == 402 -> "Your Flightera credits for this month are used up."
            status == 429 -> "Flightera is busy. Try again in a minute."
            status == 404 -> notFound
            else -> "Flightera couldn't answer. Try again later."
        }
    }

    /** The date Flightera files a flight under: its local departure date, which [Flight.flightDate] holds. */
    fun date(flightDate: Long): String = LocalDate.ofEpochDay(Math.floorDiv(flightDate, 86_400_000L)).toString()

    /** One flight leg as Flightera records it: times in epoch millis, "" or null for what it doesn't give. */
    data class Leg(
        val flightNumber: String,
        val departureIata: String,
        val departureIcao: String,
        val arrivalIata: String,
        val arrivalIcao: String,
        val departureTerminal: String = "",
        val departureGate: String = "",
        val arrivalTerminal: String = "",
        val arrivalGate: String = "",
        val baggageBelt: String = "",
        val registration: String = "",
        val model: String = "",
        val airlineIata: String = "",
        val airlineIcao: String = "",
        val airlineName: String = "",
        val status: String = "",
        val deviation: String = "",
        val divertedTo: String = "",
        val takeoff: Long? = null,
        val landing: Long? = null,
        val actualDeparture: Long? = null,
        val actualDepartureEstimated: Boolean = false,
        val actualArrival: Long? = null,
        val actualArrivalEstimated: Boolean = false,
        val gateOut: Long? = null,
        val gateOutQuality: String = "",
        val gateIn: Long? = null,
        val gateInQuality: String = "",
    )

    /** /flight/info's answer: an array of legs (or an object holding them as "flights"). */
    fun parseLegs(json: String): List<Leg> {
        val t = json.trim()
        val array = if (t.startsWith("[")) JSONArray(t) else JSONObject(t).optJSONArray("flights") ?: JSONArray()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map { o ->
            Leg(
                flightNumber = o.text("flnr"),
                departureIata = o.text("departure_iata"),
                departureIcao = o.text("departure_icao").ifEmpty { o.text("departure_ident") },
                arrivalIata = o.text("arrival_iata"),
                arrivalIcao = o.text("arrival_icao").ifEmpty { o.text("arrival_ident") },
                departureTerminal = o.text("departure_terminal"),
                departureGate = o.text("departure_gate"),
                arrivalTerminal = o.text("arrival_terminal"),
                arrivalGate = o.text("arrival_gate"),
                baggageBelt = o.text("arrival_baggage"),
                registration = o.text("reg").uppercase(Locale.ROOT),
                model = o.text("model").uppercase(Locale.ROOT),
                airlineIata = o.text("airline_iata"),
                airlineIcao = o.text("airline_icao"),
                airlineName = o.text("airline_name"),
                status = o.text("status"),
                deviation = o.text("deviation"),
                divertedTo = o.text("diverted_to_iata").ifEmpty { o.text("diverted_to_icao") }.ifEmpty { o.text("diverted_to_ident") },
                takeoff = o.instant("takeoff_utc"),
                landing = o.instant("landing_utc"),
                actualDeparture = o.instant("actual_departure_utc"),
                actualDepartureEstimated = o.optBoolean("actual_departure_is_estimated"),
                actualArrival = o.instant("actual_arrival_utc"),
                actualArrivalEstimated = o.optBoolean("actual_arrival_is_estimated"),
                gateOut = o.instant("gate_departure_utc"),
                gateOutQuality = o.text("gate_departure_quality"),
                gateIn = o.instant("gate_arrival_utc"),
                gateInQuality = o.text("gate_arrival_quality"),
            )
        }
    }

    /** The leg [f] flew: the one between its airports. */
    fun pick(legs: List<Leg>, f: Flight): Leg? = legs.firstOrNull {
        FlightMerge.sameAirport(f.departureIata, f.departureIcao, it.departureIata, it.departureIcao) &&
            FlightMerge.sameAirport(f.arrivalIata, f.arrivalIcao, it.arrivalIata, it.arrivalIcao)
    }

    /** [flight]: the flight with Flightera's values put in, where it has them; [notes]: what wasn't used, and why. */
    class Found(val flight: Flight, val notes: List<String>)

    /**
     * What [leg] says of [f]. Takeoff and landing are Flightera's measured times, else its actual times when they
     * aren't estimates (they are runway times); gate times are left out when only roughly estimated. A time still
     * waiting for its airport's zone is left alone, and so is a known aircraft type. Under another flight number than
     * the user's, the flight was a codeshare: Flightera's number and airline become the operating ones. Status
     * (cancelled, diverted) is only noted, never changed.
     */
    fun found(f: Flight, leg: Leg): Found {
        val notes = mutableListOf<String>()
        fun time(current: Long?, waiting: Long?, value: Long?) = if (waiting != null || value == null) current else value
        val takeoff = leg.takeoff ?: leg.actualDeparture.takeIf { !leg.actualDepartureEstimated }
        val landing = leg.landing ?: leg.actualArrival.takeIf { !leg.actualArrivalEstimated && leg.deviation.isEmpty() }
        val gateOut = leg.gateOut.takeIf { leg.gateOutQuality != "rough" }
        val gateIn = leg.gateIn.takeIf { leg.gateInQuality != "rough" }
        if ((leg.gateOut != null && gateOut == null) || (leg.gateIn != null && gateIn == null)) {
            notes += "Flightera's gate times for this flight are rough estimates, so they weren't used."
        }
        val depTerminal = terminal(leg.departureTerminal)
        val arrTerminal = terminal(leg.arrivalTerminal)
        var c = f.copy(
            actualDepUtc = time(f.actualDepUtc, f.actualDepLocal, gateOut),
            takeoffUtc = time(f.takeoffUtc, f.takeoffLocal, takeoff),
            landingUtc = time(f.landingUtc, f.landingLocal, landing),
            actualArrUtc = time(f.actualArrUtc, f.actualArrLocal, gateIn),
            depTerminal = depTerminal.ifEmpty { f.depTerminal },
            depGate = gate(leg.departureGate, depTerminal).ifEmpty { f.depGate },
            arrTerminal = arrTerminal.ifEmpty { f.arrTerminal },
            arrGate = gate(leg.arrivalGate, arrTerminal).ifEmpty { f.arrGate },
            baggageBelt = leg.baggageBelt.ifEmpty { f.baggageBelt },
            registration = leg.registration.ifEmpty { f.registration },
            aircraftType = if (f.aircraftType.isBlank() && f.aircraftName.isBlank()) leg.model else f.aircraftType,
        )
        if (f.flightNumber.isNotBlank() && leg.flightNumber.isNotEmpty() && code(leg.flightNumber) != code(f.flightNumber)) {
            c = c.copy(
                operatingFlightNumber = leg.flightNumber,
                operatingAirlineCode = leg.airlineIata.ifEmpty { leg.airlineIcao },
                operatingAirlineName = leg.airlineName,
            )
        }
        if (leg.status == "canc" && !f.cancelled) notes += "Flightera lists this flight as cancelled."
        if (leg.deviation.isNotEmpty() && f.divertedTo.isBlank()) {
            notes += if (leg.deviation == "returned") "Flightera says it returned to its departure airport."
            else "Flightera says it diverted" + (if (leg.divertedTo.isEmpty()) "." else " to ${leg.divertedTo}.")
        }
        return Found(c, notes)
    }

    /** [saved]: the user's flight with its empty values filled in; [proposed]: saved with the values that differ. */
    class Merge(val saved: Flight, val proposed: Flight)

    /**
     * Puts [found] into [stored] value by value: empty ones are filled in, ones that differ are proposed for the
     * user to decide. A time within 3 minutes of the user's counts as the same; status is never touched.
     */
    fun merge(stored: Flight, found: Flight): Merge {
        fun near(mine: Long?, theirs: Long?) = if (mine != null && theirs != null && abs(mine - theirs) <= 3 * 60_000L) mine else theirs
        val theirs = found.copy(
            actualDepUtc = near(stored.actualDepUtc, found.actualDepUtc),
            takeoffUtc = near(stored.takeoffUtc, found.takeoffUtc),
            landingUtc = near(stored.landingUtc, found.landingUtc),
            actualArrUtc = near(stored.actualArrUtc, found.actualArrUtc),
        )
        var saved = stored
        var proposed = stored
        for (field in FlightFields.all) {
            if (field.key == FlightFields.Key.STATUS) continue
            for (part in field.parts) {
                val mine = part.read(stored)
                val other = part.read(theirs)
                if (other.isEmpty() || other == mine) continue
                if (mine.isEmpty()) saved = part.copy(saved, theirs)
                proposed = part.copy(proposed, theirs)
            }
        }
        return Merge(saved, proposed)
    }

    /** A terminal as Flightera may give it, "Hongqiao(T2)": the part in brackets, else the whole. */
    internal fun terminal(text: String): String =
        Regex("""\(([^()]+)\)\s*$""").find(text.trim())?.groupValues?.get(1)?.trim() ?: text.trim()

    /** A gate, unless it is really a terminal ("T2", or the [terminal] itself), as Flightera's gates sometimes are. */
    internal fun gate(text: String, terminal: String): String {
        val g = text.trim()
        val isTerminal = Regex("""(?i)^(T\d+|terminal\b.*)$""").matches(g) || (terminal.isNotEmpty() && g.equals(terminal, ignoreCase = true))
        return if (isTerminal) "" else g
    }

    /** A flight number to ask for and compare: no spaces, upper case, no zeros before its number ("LH0400" is "LH400"). */
    internal fun code(s: String): String {
        val n = s.replace(" ", "").uppercase(Locale.ROOT)
        val designator = pl.u8cat.arctern.data.Enricher.designator(n) ?: return n
        val rest = n.removePrefix(designator)
        return designator + rest.trimStart('0').ifEmpty { rest.takeLast(1) }
    }

    internal fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name).trim()

    private fun JSONObject.instant(name: String): Long? =
        text(name).takeIf { it.isNotEmpty() }?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
}
