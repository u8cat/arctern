package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.ReferenceData
import java.util.Locale

/**
 * The fields compared when an imported flight meets an existing entry, and how to copy them. Airports and distance
 * are left out: matching flights share the route, and the distance follows from it.
 */
object FlightFields {
    enum class Key {
        DEPARTURE, ACTUAL_DEPARTURE, TAKEOFF, LANDING, ARRIVAL, ACTUAL_ARRIVAL, FLIGHT_NUMBER, AIRLINE, OPERATED_BY,
        AIRCRAFT, REGISTRATION, DEPARTURE_INFO, ARRIVAL_INFO, BAGGAGE_BELT, SEAT, SEAT_TYPE, CLASS, REASON, BOOKING,
        PRICE, STATUS, NOTES, DATA_SOURCE, DURATION,
    }

    /** A value that is compared and copied as a unit; [read] gives its comparable form, "" when empty. */
    class Part(val read: (Flight) -> String, val copy: (to: Flight, from: Flight) -> Flight)

    class Field(val key: Key, val label: String, val parts: List<Part>)

    private fun code(s: String) = s.replace(" ", "").uppercase(Locale.ROOT)

    /** A terminal by its name alone: "Terminal 4", "4" and "T4" are one terminal; "Evans Terminal" is "EVANS". */
    private fun terminal(s: String): String =
        code(s).replace("TERMINAL", "").replace(Regex("^T(?=\\d)"), "").ifEmpty { code(s) }
    private fun name(s: String) = s.trim().lowercase(Locale.ROOT)

    private fun text(get: (Flight) -> String, set: Flight.(String) -> Flight, normalize: (String) -> String = ::name) =
        Part({ normalize(get(it)) }, { to, from -> to.set(get(from)) })

    /** An instant to the minute: times written to the minute (exports) match those with seconds (tracks). */
    private fun minute(millis: Long): String = Math.floorDiv(millis, 60_000L).toString()

    private fun departure(f: Flight): String =
        f.depUtc?.let(::minute) ?: if (f.depHour >= 0) "local ${f.depLocalDate ?: f.flightDate} ${f.depHour}:${f.depMinute}" else ""

    private fun arrival(f: Flight): String =
        f.arrUtc?.let(::minute) ?: if (f.arrHour >= 0) "local ${f.arrLocalDate ?: ""} ${f.arrHour}:${f.arrMinute}" else ""

    /**
     * With both times known the duration follows from them, so it is not compared on its own. Only its minutes are
     * compared: the same duration estimated on one side and given on the other is no conflict, and the side that is
     * kept keeps its mark ([Flight.durationEstimated], copied with the minutes).
     */
    private fun duration(f: Flight): String =
        if (FlightTimes.minutesBetween(f) != null) "" else f.durationMinutes.takeIf { it > 0 }?.toString() ?: ""

    /** An actual time: its UTC instant, or the local date and time still waiting for the airport's zone. */
    private fun time(utc: (Flight) -> Long?, local: (Flight) -> Long?, set: Flight.(Long?, Long?) -> Flight) =
        Part({ utc(it)?.let(::minute) ?: local(it)?.let { m -> "local ${minute(m)}" } ?: "" }, { to, from -> to.set(utc(from), local(from)) })

    val all: List<Field> = listOf(
        Field(Key.DEPARTURE, "Scheduled departure", listOf(
            Part(::departure) { to, from ->
                to.copy(flightDate = from.flightDate, depHour = from.depHour, depMinute = from.depMinute,
                    depLocalDate = from.depLocalDate, depUtc = from.depUtc, depUtcOffset = from.depUtcOffset)
            },
            Part({ if (it.scheduledEstimated) "estimated" else "" }, { to, from -> to.copy(scheduledEstimated = from.scheduledEstimated) }),
        )),
        Field(Key.ACTUAL_DEPARTURE, "Actual departure", listOf(time(Flight::actualDepUtc, Flight::actualDepLocal) { u, l -> copy(actualDepUtc = u, actualDepLocal = l) })),
        Field(Key.TAKEOFF, "Takeoff", listOf(time(Flight::takeoffUtc, Flight::takeoffLocal) { u, l -> copy(takeoffUtc = u, takeoffLocal = l) })),
        Field(Key.LANDING, "Landing", listOf(time(Flight::landingUtc, Flight::landingLocal) { u, l -> copy(landingUtc = u, landingLocal = l) })),
        Field(Key.ARRIVAL, "Scheduled arrival", listOf(Part(::arrival) { to, from ->
            to.copy(arrHour = from.arrHour, arrMinute = from.arrMinute, arrUtc = from.arrUtc, arrUtcOffset = from.arrUtcOffset,
                arrLocalDate = from.arrLocalDate)
        })),
        Field(Key.ACTUAL_ARRIVAL, "Actual arrival", listOf(time(Flight::actualArrUtc, Flight::actualArrLocal) { u, l -> copy(actualArrUtc = u, actualArrLocal = l) })),
        Field(Key.FLIGHT_NUMBER, "Flight number", listOf(text(Flight::flightNumber, { copy(flightNumber = it) }, ::code))),
        Field(Key.AIRLINE, "Airline", listOf(
            text(Flight::airlineIata, { copy(airlineIata = it) }, ::code),
            text(Flight::airlineIcao, { copy(airlineIcao = it) }, ::code),
            text(Flight::airlineName, { copy(airlineName = it) }),
        )),
        Field(Key.OPERATED_BY, "Operated by", listOf(
            text(Flight::operatingAirlineCode, { copy(operatingAirlineCode = it) }, ::code),
            text(Flight::operatingAirlineName, { copy(operatingAirlineName = it) }),
            text(Flight::operatingFlightNumber, { copy(operatingFlightNumber = it) }, ::code),
        )),
        Field(Key.AIRCRAFT, "Aircraft", listOf(
            text(Flight::aircraftType, { copy(aircraftType = it) }, ::code),
            text(Flight::aircraftName, { copy(aircraftName = it) }),
        )),
        Field(Key.REGISTRATION, "Registration", listOf(text(Flight::registration, { copy(registration = it) }, ::code))),
        Field(Key.DEPARTURE_INFO, "Departure terminal, gate, runway", listOf(
            text(Flight::depTerminal, { copy(depTerminal = it) }, ::terminal),
            text(Flight::depGate, { copy(depGate = it) }, ::code),
            text(Flight::depRunway, { copy(depRunway = it) }, ::code),
        )),
        Field(Key.ARRIVAL_INFO, "Arrival terminal, gate, runway", listOf(
            text(Flight::arrTerminal, { copy(arrTerminal = it) }, ::terminal),
            text(Flight::arrGate, { copy(arrGate = it) }, ::code),
            text(Flight::arrRunway, { copy(arrRunway = it) }, ::code),
        )),
        Field(Key.BAGGAGE_BELT, "Baggage belt", listOf(text(Flight::baggageBelt, { copy(baggageBelt = it) }, ::code))),
        Field(Key.SEAT, "Seat", listOf(text(Flight::seatNumber, { copy(seatNumber = it) }, ::code))),
        Field(Key.SEAT_TYPE, "Seat type", listOf(text(Flight::seatType, { copy(seatType = it) }))),
        Field(Key.CLASS, "Class", listOf(text(Flight::cabinClass, { copy(cabinClass = it) }))),
        Field(Key.REASON, "Reason", listOf(text(Flight::flightReason, { copy(flightReason = it) }))),
        Field(Key.BOOKING, "Booking reference", listOf(text(Flight::bookingReference, { copy(bookingReference = it) }, ::code))),
        // How it was paid goes together: amounts, currencies, methods, payees, items and dates (as ids: the imported
        // payments refer to the user's methods and payees by now).
        Field(Key.PRICE, "Price", listOf(Part({ f -> f.payments.joinToString("; ") { p ->
            "${Format.plainAmount(p.amount)} ${p.currency} ${p.method} ${p.adjustment} ${p.payee} ${p.item} ${p.date}"
        } }) { to, from -> to.copy(payments = from.payments) })),
        Field(Key.STATUS, "Status", listOf(
            Part({ if (it.cancelled) "cancelled" else "" }, { to, from -> to.copy(cancelled = from.cancelled) }),
            text(Flight::divertedTo, { copy(divertedTo = it) }, ::code),
        )),
        Field(Key.NOTES, "Notes", listOf(text(Flight::notes, { copy(notes = it) }, String::trim))),
        Field(Key.DATA_SOURCE, "Data source", listOf(text(Flight::dataSource, { copy(dataSource = it) }, String::trim))),
        Field(Key.DURATION, "Duration", listOf(Part(::duration) { to, from ->
            to.copy(durationMinutes = from.durationMinutes, durationEstimated = from.durationEstimated)
        })),
    )

    /** Fields where the two flights differ at all, including where only one of them has a value. */
    fun differing(a: Flight, b: Flight): List<Field> = all.filter { f -> f.parts.any { it.read(a) != it.read(b) } }

    /** Fields where both flights have a value and the values differ. */
    fun conflicting(a: Flight, b: Flight): List<Field> = all.filter { f ->
        f.parts.any { p ->
            val x = p.read(a)
            val y = p.read(b)
            x.isNotEmpty() && y.isNotEmpty() && x != y
        }
    }

    /**
     * Whether [a] and [b], flights of one date, name the same airline, if in other words: a flight stored under an
     * airline's earlier name and the same flight read from a file, named as on its date. Their airline codes agree (each
     * the same or on one side only, one of them on both) and both names are set and the same, or names of the airline
     * those codes meant on the date ([ReferenceData.airlineNames]).
     */
    fun sameAirline(a: Flight, b: Flight, ref: ReferenceData): Boolean {
        val iatas = code(a.airlineIata) to code(b.airlineIata)
        val icaos = code(a.airlineIcao) to code(b.airlineIcao)
        fun agree(p: Pair<String, String>) = p.first.isEmpty() || p.second.isEmpty() || p.first == p.second
        fun shared(p: Pair<String, String>) = p.first.isNotEmpty() && p.first == p.second
        if (!agree(iatas) || !agree(icaos) || !(shared(iatas) || shared(icaos))) return false
        val x = name(a.airlineName)
        val y = name(b.airlineName)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val iata = iatas.first.ifEmpty { iatas.second }
        val icao = icaos.first.ifEmpty { icaos.second }
        val record = ref.airlineOn(iata, a.flightDate)?.takeIf { icao.isEmpty() || it.icao.isEmpty() || it.icao.equals(icao, ignoreCase = true) }
            ?: ref.airlineOn(icao, a.flightDate)?.takeIf { iata.isEmpty() || it.iata.isEmpty() || it.iata.equals(iata, ignoreCase = true) }
            ?: return false
        val names = ref.airlineNames(record).map(::name)
        return x in names && y in names
    }

    fun isEmpty(field: Field, f: Flight): Boolean = field.parts.all { it.read(f).isEmpty() }

    /** [base] with each empty part filled from [other]. */
    fun fillGaps(base: Flight, other: Flight): Flight = all.flatMap { it.parts }.fold(base) { acc, p ->
        if (p.read(acc).isEmpty() && p.read(other).isNotEmpty()) p.copy(acc, other) else acc
    }

    /** [base] with all of [field] taken from [from]. */
    fun take(base: Flight, from: Flight, field: Field): Flight = field.parts.fold(base) { acc, p -> p.copy(acc, from) }
}
