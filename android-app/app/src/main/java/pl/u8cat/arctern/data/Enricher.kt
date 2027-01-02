package pl.u8cat.arctern.data

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.asin
import kotlin.math.tan
import kotlin.math.pow
import kotlin.math.atan2
import kotlin.math.atan
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Flight enrichment: computes distance, duration and fills in names from
 * reference data. Returns a new Flight.
 */
object Enricher {

    private const val EARTH_RADIUS_KM = 6371.0

    /** Maps numeric/abbreviated cabin class codes to readable names (e.g. "1" -> "Economy"). */
    fun normalizeCabinClass(raw: String): String {
        val v = raw.trim()
        if (v.isEmpty()) return ""
        return when (v.uppercase(Locale.ROOT)) {
            "0", "1", "Y", "M", "ECON", "ECO", "ECONOMY", "TOURIST", "COACH" -> "Economy"
            "2", "B", "C", "J", "R", "BIZ", "BUSINESS", "CLUB", "PREMIER" -> "Business"
            "3", "F", "FIRST", "SUITE" -> "First"
            "4", "PE", "PY", "W", "PREMIUM", "PREMIUM ECONOMY", "PREMIUM Y", "ECONOMY+" -> "Premium Economy"
            "5", "PRIVATE" -> "Private"
            else -> v
        }
    }

    /** Flightradar24 codes 1/2/3 (0 = not set), OpenFlights W/M/A, or the names themselves. */
    fun normalizeSeatType(raw: String): String {
        val v = raw.trim()
        return when (v.uppercase(Locale.ROOT)) {
            "", "0" -> ""
            "1", "W", "WINDOW" -> "Window"
            "2", "M", "MIDDLE" -> "Middle"
            "3", "A", "AISLE" -> "Aisle"
            else -> v
        }
    }

    /** Flightradar24 codes 1/2/3/4 (0 = not set), OpenFlights L/B/C/O, or the names themselves. */
    fun normalizeFlightReason(raw: String): String {
        val v = raw.trim()
        return when (v.uppercase(Locale.ROOT)) {
            "", "0" -> ""
            "1", "L", "LEISURE" -> "Leisure"
            "2", "B", "BUSINESS" -> "Business"
            "3", "C", "CREW" -> "Crew"
            "4", "O", "OTHER" -> "Other"
            else -> v
        }
    }

    /**
     * Shortest distance in km between two points on the WGS-84 ellipsoid (geodesic, Vincenty's inverse formula:
     * accurate to well under a metre). Falls back to [haversine] for nearly antipodal points, where it does not
     * converge.
     */
    fun geodesicKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1.isNaN() || lon1.isNaN() || lat2.isNaN() || lon2.isNaN()) return 0.0
        val a = 6378137.0
        val f = 1 / 298.257223563
        val b = a * (1 - f)
        // The difference the short way, across the date line too (-180° to 180°).
        val l = Math.toRadians(((lon2 - lon1) % 360 + 540) % 360 - 180)
        val u1 = atan((1 - f) * tan(Math.toRadians(lat1)))
        val u2 = atan((1 - f) * tan(Math.toRadians(lat2)))
        val sinU1 = sin(u1)
        val cosU1 = cos(u1)
        val sinU2 = sin(u2)
        val cosU2 = cos(u2)
        var lambda = l
        repeat(200) {
            val sinLambda = sin(lambda)
            val cosLambda = cos(lambda)
            val sinSigma = sqrt((cosU2 * sinLambda).pow(2) + (cosU1 * sinU2 - sinU1 * cosU2 * cosLambda).pow(2))
            if (sinSigma == 0.0) return 0.0 // same point
            val cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            val sigma = atan2(sinSigma, cosSigma)
            val sinAlpha = cosU1 * cosU2 * sinLambda / sinSigma
            val cos2Alpha = 1 - sinAlpha * sinAlpha
            val cos2SigmaM = if (cos2Alpha != 0.0) cosSigma - 2 * sinU1 * sinU2 / cos2Alpha else 0.0 // along the equator
            val c = f / 16 * cos2Alpha * (4 + f * (4 - 3 * cos2Alpha))
            val previous = lambda
            lambda = l + (1 - c) * f * sinAlpha *
                (sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM)))
            if (abs(lambda) > PI) return haversine(lat1, lon1, lat2, lon2)
            if (abs(lambda - previous) < 1e-12) {
                val uSq = cos2Alpha * (a * a - b * b) / (b * b)
                val bigA = 1 + uSq / 16384 * (4096 + uSq * (-768 + uSq * (320 - 175 * uSq)))
                val bigB = uSq / 1024 * (256 + uSq * (-128 + uSq * (74 - 47 * uSq)))
                val deltaSigma = bigB * sinSigma * (cos2SigmaM + bigB / 4 * (cosSigma * (-1 + 2 * cos2SigmaM * cos2SigmaM) -
                    bigB / 6 * cos2SigmaM * (-3 + 4 * sinSigma * sinSigma) * (-3 + 4 * cos2SigmaM * cos2SigmaM)))
                return b * bigA * (sigma - deltaSigma) / 1000.0
            }
        }
        return haversine(lat1, lon1, lat2, lon2)
    }

    /** The geodesic distance between two airports in km, rounded to the metre; null without both positions. */
    /**
     * A flight's displacement: the straight (geodesic) line between its airports as they were on its date, in km; null
     * without both positions. Its distance ([Flight.distance]) follows an attached track instead.
     */
    fun displacementKm(f: Flight, ref: ReferenceData): Double? {
        fun on(iata: String, icao: String): Airport? {
            val code = iata.ifEmpty { icao }
            return if (code.isEmpty()) null else ref.airportOn(code, f.flightDate) ?: ref.airport(code)
        }
        return airportDistanceKm(on(f.departureIata, f.departureIcao), on(f.arrivalIata, f.arrivalIcao))
    }

    fun airportDistanceKm(dep: Airport?, arr: Airport?): Double? {
        if (dep == null || arr == null) return null
        if ((dep.lat == 0.0 && dep.lon == 0.0) || (arr.lat == 0.0 && arr.lon == 0.0)) return null // unknown position
        return Math.round(geodesicKm(dep.lat, dep.lon, arr.lat, arr.lon) * 1000) / 1000.0
    }

    /** Great-circle distance on a sphere (mean radius): the fallback of [geodesicKm]. */
    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1.isNaN() || lon1.isNaN() || lat2.isNaN() || lon2.isNaN()) return 0.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * asin(sqrt(a))
        return EARTH_RADIUS_KM * c
    }

    private val CSERIES_CODES = setOf("CS1", "CS3", "BCS1", "BCS3")

    /**
     * CSeries is now Airbus A220; older data still carries the old name/codes.
     * Returns (name, icao) for the A220 equivalent, or null when not a CSeries.
     */
    private fun cseriesToA220(type: String, name: String): Pair<String, String>? {
        val t = type.uppercase(Locale.ROOT)
        val n = name.uppercase(Locale.ROOT)
        if (t !in CSERIES_CODES && "CS100" !in n && "CS300" !in n && "CSERIES" !in n) return null
        val is100 = t in setOf("CS1", "BCS1") || "CS100" in n
        return if (is100) "Airbus A220-100" to "BCS1" else "Airbus A220-300" to "BCS3"
    }

    /**
     * Flight duration in minutes, converting local dep/arr times to UTC with each
     * airport's timezone. IANA zones (Airport.tz) resolve DST per date; without zone
     * data this falls back to assuming both airports share a timezone.
     */
    fun durationMinutes(flightDate: Long, depHour: Int, depMinute: Int, arrHour: Int, arrMinute: Int,
                        dep: Airport?, arr: Airport?): Int {
        if (depHour !in 0..23 || arrHour !in 0..23 || depMinute !in 0..59 || arrMinute !in 0..59) return 0
        val depZone = FlightTimes.zoneOf(dep)
        val arrZone = FlightTimes.zoneOf(arr)
        if (depZone != null && arrZone != null) {
            val date = LocalDate.ofInstant(Instant.ofEpochMilli(flightDate), ZoneOffset.UTC)
            val depInstant = ZonedDateTime.of(date, LocalTime.of(depHour, depMinute), depZone).toInstant()
            fun arrAt(d: LocalDate): Instant =
                ZonedDateTime.of(d, LocalTime.of(arrHour, arrMinute), arrZone).toInstant()
            val arrInstant = if (arrAt(date) > depInstant) arrAt(date) else arrAt(date.plusDays(1))
            return Duration.between(depInstant, arrInstant).toMinutes().toInt()
        }
        // ponytail: no zone data — assume one shared timezone, wrap to next day if arr < dep
        val depMin = depHour * 60 + depMinute
        val arrMin = arrHour * 60 + arrMinute
        return if (arrMin >= depMin) arrMin - depMin else (24 * 60 - depMin) + arrMin
    }

    /**
     * The flight's airline: the one its codes clearly meant on its date (when both codes are known they must agree),
     * else, when it has no codes, the one its flight number's code meant then ("UO" of "UO123"; codes pass to other
     * airlines), else the one with its name. Without any, the name from the import file is kept.
     */
    private fun airlineOn(flight: Flight, ref: ReferenceData): Airline? {
        val iata = flight.airlineIata
        val icao = flight.airlineIcao
        val byIata = ref.airlineOn(iata, flight.flightDate)
        val byIcao = ref.airlineOn(icao, flight.flightDate)
        return when {
            byIata != null && (icao.isEmpty() || byIata.icao.isEmpty() || byIata.icao.equals(icao, true)) -> byIata
            byIcao != null && (iata.isEmpty() || byIcao.iata.isEmpty() || byIcao.iata.equals(iata, true)) -> byIcao
            else -> null
        } ?: designator(flight.flightNumber)?.takeIf { iata.isEmpty() && icao.isEmpty() } // codes that disagree: none
            ?.let { ref.airlineOn(it, flight.flightDate) }
            ?: ref.airlineByName(flight.airlineName)
    }

    /**
     * The codes, with the text "null" cleared: before app 0.1.2 the reference data read JSON null as "null" on devices,
     * and enriching copied it into flights (e.g. the ICAO code of an old airport that has none).
     */
    private fun Flight.withoutNullCodes(): Flight {
        fun clean(code: String) = if (code.equals("null", ignoreCase = true)) "" else code
        val cleaned = copy(
            departureIata = clean(departureIata), departureIcao = clean(departureIcao),
            arrivalIata = clean(arrivalIata), arrivalIcao = clean(arrivalIcao),
            airlineIata = clean(airlineIata), airlineIcao = clean(airlineIcao),
        )
        return if (cleaned == this) this else cleaned
    }

    private val DESIGNATOR_ICAO = Regex("""^([A-Z]{3})\s?\d""")
    private val DESIGNATOR_IATA = Regex("""^([A-Z][A-Z0-9]|[0-9][A-Z])\s?\d""")

    /** The airline code a flight number starts with: "UO" of "UO123", "3U" of "3U1234", "CSN" of "CSN1234"; else null. */
    fun designator(flightNumber: String): String? {
        val n = flightNumber.trim().uppercase(Locale.ROOT)
        return (DESIGNATOR_ICAO.find(n) ?: DESIGNATOR_IATA.find(n))?.groupValues?.get(1)
    }

    /**
     * Only the derived values of [enrich], for flights already saved (e.g. after a reference data update or the v2
     * migration): converts kept local times to UTC where the airports' zones are now known, recomputes duration and
     * distance (a duration the app estimated from the distance follows today's, [reestimated]; a given one stays), and
     * fills missing airline codes from the flight number or the airline's name. Airport and airline names, cities and
     * countries stay as stored, since the user may have changed them; other fields are left alone. A backup's flights,
     * which are stored flights, come in by this too, so that a logbook's own backup finds its flights as they are.
     * [legacy]: the one-time judging of durations kept before the app said which it estimated ([reestimated]).
     */
    fun refreshDerived(stored: Flight, ref: ReferenceData, legacy: Boolean = false): Flight {
        val flight = stored.withoutNullCodes()
        val depCode = flight.departureIata.ifEmpty { flight.departureIcao }
        val arrCode = flight.arrivalIata.ifEmpty { flight.arrivalIcao }
        val depOn = ref.airportOn(depCode, flight.flightDate)
        val arrOn = ref.airportOn(arrCode, flight.flightDate)
        val dep = depOn ?: ref.airport(depCode)
        val arr = arrOn ?: ref.airport(arrCode)
        val timed = FlightTimes.resolve(flight, dep, arr)
        // Missing airline codes, from the flight number or the name (flights imported without them).
        val airline = if (flight.airlineIata.isEmpty() || flight.airlineIcao.isEmpty()) airlineOn(flight, ref) else null
        val distance = distanceOf(timed, dep, arr)
        // Measured between times, it is no estimate any more.
        val (minutes, estimated) = FlightTimes.minutesBetween(timed)?.let { it to false }
            ?: reestimated(timed, distance, dep, arr, ref, legacy)
            ?: (timed.durationMinutes to timed.durationEstimated)
        return timed.copy(
            airlineIata = timed.airlineIata.ifEmpty { airline?.iata.orEmpty() },
            airlineIcao = timed.airlineIcao.ifEmpty { airline?.icao.orEmpty() },
            durationMinutes = minutes,
            durationEstimated = estimated,
            distance = distance,
            trackDistance = timed.trackDistance?.takeIf { it.isFinite() },
        )
    }

    /**
     * A flight of a backup from before 0.1.8, which doesn't say which durations the app estimated: its duration judged
     * once, as the start-up pass judges those stored before then ([refreshDerived] with `legacy`); the rest as it is.
     */
    fun withOldDurationJudged(f: Flight, ref: ReferenceData): Flight {
        if (f.durationEstimated) return f
        val judged = refreshDerived(f, ref, legacy = true)
        return if (judged.durationEstimated) f.copy(durationMinutes = judged.durationMinutes, durationEstimated = true) else f
    }

    /** The speed in the air of a duration estimated from the distance. */
    const val ESTIMATE_KMH = 800.0

    /**
     * A duration estimated from [distanceKm], gate to gate as durations are: the time in the air at [ESTIMATE_KMH], and
     * the typical taxi out at [from] and in at [to] (IATA codes; elsewhere [TaxiTimes.DEFAULT_OUT] and
     * [TaxiTimes.DEFAULT_IN]).
     */
    fun estimatedMinutes(distanceKm: Double, from: String, to: String, taxi: TaxiTimes): Int =
        (distanceKm / ESTIMATE_KMH * 60.0 + taxi.outMinutes(from) + taxi.inMinutes(to)).roundToInt()

    /** The time in the air alone at [ESTIMATE_KMH]: what an estimate from the distance once was, without the taxiing. */
    private fun airOnlyMinutes(distanceKm: Double): Int = (distanceKm / ESTIMATE_KMH * 60.0).roundToInt()

    /**
     * A stored or imported duration without times it can be measured between, and whether it is an estimate, where
     * that changes: one the app estimated from the distance ([Flight.durationEstimated], not both scheduled clocks,
     * which give it) is estimated again from [distance] and today's taxi times ([estimatedMinutes]), so it follows a
     * distance since changed. A duration given (not marked) is never touched, except in the one-time [legacy] judging of
     * durations kept before the mark existed, which has only their values to go by: exactly an estimate as the app once
     * made it, the time in the air alone (before 0.1.7) or with the taxiing (0.1.7), by the flight's distance (as given,
     * or now) or its airports', is taken for one and estimated again; exactly what two clocks give while a time zone is
     * unknown is marked as the estimate it is ([byClocks]). Null: the duration stays as it is.
     */
    private fun reestimated(f: Flight, distance: Double, dep: Airport?, arr: Airport?, ref: ReferenceData, legacy: Boolean): Pair<Int, Boolean>? {
        val d = f.durationMinutes
        if (d <= 0 || (!f.durationEstimated && !legacy)) return null
        if ((f.depUtc != null || f.depHour >= 0) && (f.arrUtc != null || f.arrHour >= 0)) { // the clocks give it
            return if (f.durationEstimated) null else byClocks(f, dep, arr)?.takeIf { it.second && it.first == d }
        }
        if (distance <= 0) return null
        val from = f.departureIata.ifEmpty { dep?.iata.orEmpty() }
        val to = f.arrivalIata.ifEmpty { arr?.iata.orEmpty() }
        val estimate = estimatedMinutes(distance, from, to, ref.taxiTimes) to true
        if (f.durationEstimated) return estimate
        val old = listOfNotNull(f.distance, distance, airportDistanceKm(dep, arr)).filter { it > 0 && it.isFinite() }
            .any { d == airOnlyMinutes(it) || d == estimatedMinutes(it, from, to, ref.taxiTimes) }
        return estimate.takeIf { old }
    }

    /**
     * Along an attached track, else between the airports (geodesic on WGS-84); a stored or imported value only without
     * either. Never a value that isn't a finite number (a damaged or hostile file's "NaN"): 0, unknown, instead.
     */
    private fun distanceOf(f: Flight, dep: Airport?, arr: Airport?): Double =
        (f.trackDistance?.takeIf { it.isFinite() } ?: airportDistanceKm(dep, arr) ?: f.distance).takeIf { it.isFinite() } ?: 0.0

    /**
     * Duration from the UTC times when both are known (they are the source of truth), else the stored or imported
     * duration unless the app estimated it (that one is worked out again), else the local clocks ([byClocks]); with
     * whether it is an estimate. 0 when none of these gives one.
     */
    private fun durationOf(f: Flight, dep: Airport?, arr: Airport?): Pair<Int, Boolean> {
        FlightTimes.minutesBetween(f)?.let { return it to false }
        if (f.durationMinutes > 0 && !f.durationEstimated) return f.durationMinutes to false
        return byClocks(f, dep, arr) ?: (0 to false)
    }

    /**
     * The duration between the two scheduled clocks, and whether it is an estimate: read in one shared zone when a
     * zone is unknown, so it may be off by the difference. Null without both, or when they give none.
     */
    private fun byClocks(f: Flight, dep: Airport?, arr: Airport?): Pair<Int, Boolean>? {
        val d = FlightTimes.departure(f, inUtc = false) ?: return null
        val a = FlightTimes.arrival(f, inUtc = false) ?: return null
        val from = dep.takeIf { !d.utc }
        val to = arr.takeIf { !a.utc }
        val minutes = durationMinutes(f.depLocalDate ?: f.flightDate, d.hour, d.minute, a.hour, a.minute, from, to)
        return if (minutes > 0) minutes to (FlightTimes.zoneOf(from) == null || FlightTimes.zoneOf(to) == null) else null
    }

    /**
     * An airport code of 4 characters in an IATA field (an ICAO code typed or imported there) moved to the ICAO field,
     * when that is empty or the same, for the IATA code to be found.
     */
    private fun Flight.withIcaoCodesInPlace(): Flight {
        fun icao(code: String) = code.trim().length == 4
        var f = this
        if (icao(departureIata) && (departureIcao.isBlank() || departureIcao.trim().equals(departureIata.trim(), ignoreCase = true))) {
            f = f.copy(departureIata = "", departureIcao = departureIata.trim().uppercase(Locale.ROOT))
        }
        if (icao(arrivalIata) && (arrivalIcao.isBlank() || arrivalIcao.trim().equals(arrivalIata.trim(), ignoreCase = true))) {
            f = f.copy(arrivalIata = "", arrivalIcao = arrivalIata.trim().uppercase(Locale.ROOT))
        }
        return f
    }

    fun enrich(given: Flight, ref: ReferenceData): Flight {
        val flight = given.withIcaoCodesInPlace()
        // Codes get reused, so names come only from an entry that clearly applied on the flight date (overriding the
        // often-outdated names in import files). Coordinates/timezone fall back to today's entry for the code.
        val depCode = flight.departureIata.ifEmpty { flight.departureIcao }
        val arrCode = flight.arrivalIata.ifEmpty { flight.arrivalIcao }
        val depOn = ref.airportOn(depCode, flight.flightDate)
        val arrOn = ref.airportOn(arrCode, flight.flightDate)
        val dep = depOn ?: ref.airport(depCode)
        val arr = arrOn ?: ref.airport(arrCode)
        val timed = FlightTimes.resolve(flight, dep, arr)
        val airline = airlineOn(flight, ref)
        val plane = ref.plane(flight.aircraftType.ifEmpty { flight.aircraftName })
            ?: ref.planeByName(flight.aircraftName)
        val a220 = cseriesToA220(flight.aircraftType, flight.aircraftName.ifEmpty { plane?.name.orEmpty() })

        val distance = distanceOf(flight, dep, arr)
        val operating = flight.operatingAirlineCode.takeIf { it.isNotEmpty() }?.let { ref.airlineOn(it, flight.flightDate) ?: ref.airline(it) }

        // A duration given (a file's, the form's, a stored one the app didn't estimate) is kept as given; one the app
        // estimated is worked out again, as if there were none.
        var (duration, estimated) = durationOf(timed, dep, arr)
        // Estimated from the distance when no times are available, gate to gate with the taxiing.
        if (duration <= 0 && distance > 0) {
            duration = estimatedMinutes(distance, timed.departureIata.ifEmpty { dep?.iata.orEmpty() }, timed.arrivalIata.ifEmpty { arr?.iata.orEmpty() }, ref.taxiTimes)
            estimated = true
        }

        return timed.copy(
            departureIata = if (flight.departureIata.isEmpty()) dep?.iata ?: flight.departureIata else flight.departureIata,
            departureIcao = if (flight.departureIcao.isEmpty()) dep?.icao ?: flight.departureIcao else flight.departureIcao,
            departureName = depOn?.name ?: flight.departureName,
            departureCity = depOn?.city ?: flight.departureCity.ifEmpty { dep?.city.orEmpty() },
            departureCountry = depOn?.country ?: flight.departureCountry.ifEmpty { dep?.country.orEmpty() },
            arrivalIata = if (flight.arrivalIata.isEmpty()) arr?.iata ?: flight.arrivalIata else flight.arrivalIata,
            arrivalIcao = if (flight.arrivalIcao.isEmpty()) arr?.icao ?: flight.arrivalIcao else flight.arrivalIcao,
            arrivalName = arrOn?.name ?: flight.arrivalName,
            arrivalCity = arrOn?.city ?: flight.arrivalCity.ifEmpty { arr?.city.orEmpty() },
            arrivalCountry = arrOn?.country ?: flight.arrivalCountry.ifEmpty { arr?.country.orEmpty() },
            airlineName = airline?.name ?: flight.airlineName,
            // Codes found from the flight number or the name fill missing ones (icons and lookups go by code).
            airlineIata = flight.airlineIata.ifEmpty { airline?.iata.orEmpty() },
            airlineIcao = flight.airlineIcao.ifEmpty { airline?.icao.orEmpty() },
            operatingAirlineName = operating?.name ?: flight.operatingAirlineName,
            divertedTo = flight.divertedTo.trim().uppercase(Locale.ROOT),
            aircraftType = a220?.second ?: flight.aircraftType.ifEmpty { plane?.icao.orEmpty() },
            // The name the user or the imported file gave wins ("Boeing 767-300ER (B763)" stays a 767-300ER); the
            // type's default name only fills a missing one, or one that is just the code.
            aircraftName = a220?.first ?: flight.aircraftName.trim().takeUnless { n ->
                n.isEmpty() || n.equals(flight.aircraftType, ignoreCase = true) || n.equals(plane?.icao, ignoreCase = true) ||
                    n.equals(plane?.iata, ignoreCase = true)
            } ?: plane?.name ?: flight.aircraftName,
            cabinClass = normalizeCabinClass(flight.cabinClass),
            seatType = normalizeSeatType(flight.seatType),
            flightReason = normalizeFlightReason(flight.flightReason),
            distance = distance,
            trackDistance = flight.trackDistance?.takeIf { it.isFinite() },
            durationMinutes = duration,
            durationEstimated = estimated,
        )
    }
}
