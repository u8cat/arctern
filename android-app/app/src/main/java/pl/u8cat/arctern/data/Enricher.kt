package pl.u8cat.arctern.data

import java.util.Locale
import kotlin.math.asin
import kotlin.math.tan
import kotlin.math.pow
import kotlin.math.atan2
import kotlin.math.atan
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Flight enrichment: computes the distance and the times' UTC offsets and fills in names from reference data.
 * Returns a new Flight.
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
     * Only the derived values of [enrich], for flights already saved (e.g. after a reference data update): the UTC
     * offsets and the distance worked out anew with today's airports, a duration kept only while the times don't measure
     * one ([givenMinutes]), and missing airline codes filled from the flight number or the airline's name. Airport and
     * airline names, cities and countries stay as stored, since the user may have changed them; other fields are left
     * alone. A backup's flights, which are stored flights, come in by this too, so that a logbook's own backup finds its
     * flights as they are.
     */
    fun refreshDerived(stored: Flight, ref: ReferenceData): Flight {
        val flight = stored.withoutNullCodes()
        val depCode = flight.departureIata.ifEmpty { flight.departureIcao }
        val arrCode = flight.arrivalIata.ifEmpty { flight.arrivalIcao }
        val dep = ref.airportOn(depCode, flight.flightDate) ?: ref.airport(depCode)
        val arr = ref.airportOn(arrCode, flight.flightDate) ?: ref.airport(arrCode)
        val timed = FlightTimes.resolve(flight, dep, arr)
        // Missing airline codes, from the flight number or the name (flights imported without them).
        val airline = if (flight.airlineIata.isEmpty() || flight.airlineIcao.isEmpty()) airlineOn(flight, ref) else null
        return timed.copy(
            airlineIata = timed.airlineIata.ifEmpty { airline?.iata.orEmpty() },
            airlineIcao = timed.airlineIcao.ifEmpty { airline?.icao.orEmpty() },
            durationMinutes = givenMinutes(timed),
            distance = distanceOf(timed, dep, arr),
            trackDistance = timed.trackDistance?.takeIf { it.isFinite() },
        )
    }

    /**
     * The duration [f] keeps: one given (a file's) only while its times don't measure one ([FlightTimes.minutesBetween],
     * which then is its duration); 0 otherwise. The app's estimate from the distance is never kept ([FlightTimes.duration]).
     */
    private fun givenMinutes(f: Flight): Int = if (f.durationMinutes > 0 && FlightTimes.minutesBetween(f) == null) f.durationMinutes else 0

    /**
     * Along an attached track, else between the airports (geodesic on WGS-84); a stored or imported value only without
     * either. Never a value that isn't a finite number (a damaged or hostile file's "NaN"): 0, unknown, instead.
     */
    private fun distanceOf(f: Flight, dep: Airport?, arr: Airport?): Double =
        (f.trackDistance?.takeIf { it.isFinite() } ?: airportDistanceKm(dep, arr) ?: f.distance).takeIf { it.isFinite() } ?: 0.0

    /**
     * An airport code of 4 characters in an IATA field (an ICAO code typed or imported there) moved to the ICAO field,
     * when that is empty or the same, for the IATA code to be found.
     */
    internal fun withIcaoCodesInPlace(flight: Flight): Flight {
        fun icao(code: String) = code.trim().length == 4
        var f = flight
        if (icao(flight.departureIata) && (flight.departureIcao.isBlank() || flight.departureIcao.trim().equals(flight.departureIata.trim(), ignoreCase = true))) {
            f = f.copy(departureIata = "", departureIcao = flight.departureIata.trim().uppercase(Locale.ROOT))
        }
        if (icao(flight.arrivalIata) && (flight.arrivalIcao.isBlank() || flight.arrivalIcao.trim().equals(flight.arrivalIata.trim(), ignoreCase = true))) {
            f = f.copy(arrivalIata = "", arrivalIcao = flight.arrivalIata.trim().uppercase(Locale.ROOT))
        }
        return f
    }

    fun enrich(given: Flight, ref: ReferenceData): Flight {
        val flight = withIcaoCodesInPlace(given)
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
            // A duration given (a file's, or kept by the form) stays while the times don't measure one; none is estimated.
            durationMinutes = givenMinutes(timed),
        )
    }
}
