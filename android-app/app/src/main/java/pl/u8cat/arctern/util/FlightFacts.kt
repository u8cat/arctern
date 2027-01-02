package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Airport
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.data.TaxiTimes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Level 1 of the statistics' and passports' cache ([LogbookEngine]): what they read from one flight, worked out once and
 * kept while the flight and what it depends on stay the same. [derived] needs the reference data (places, taxi times,
 * aircraft names) and is kept on the phone too ([LogbookFiles]); [age] needs the flight's [aircraft]; [payments] the
 * currency, the exchange rates and the payment methods. The rest follows cheaply from the flight itself. Each value is
 * worked out by the same code the statistics use (or a copy of it, noted), so what is built from facts equals what is
 * worked out afresh.
 */
class FlightFacts internal constructor(
    val flight: Flight,
    /** [hash] of [flight], worked out once per flight: how the facts kept on the phone are matched. */
    val flightHash: ByteArray,
    val derived: Derived,
    /** The aircraft [age] was worked out from (null: none linked), so a change to it is seen. */
    val aircraft: Aircraft?,
    val age: Age?,
    val payments: List<PaymentFact>,
    codeshare: Codeshare,
) {
    /** What needs the reference data. */
    data class Derived(
        /** [FlightTimes.localDepartureHour], -1 without one (Stats' early and night flights). */
        val localHour: Int,
        val wideBody: Boolean,
        /** [TimeStats.airTime]. */
        val airMinutes: Int?,
        val airEstimated: Boolean,
        /** [TimeStats.arrivalDelay]. */
        val delayMinutes: Int?,
        val delayEstimated: Boolean,
        /**
         * [FlightTimes.duration]: measured, else a file's, else estimated from the distance. The estimate is kept here
         * only (the database and files never hold it), with whether the duration is an estimate ("~").
         */
        val durationMinutes: Int?,
        val durationEstimated: Boolean,
        /** The speed record as [Records.of] takes it: under the impossible speed, estimated unless along a track and timed. */
        val speedKmh: Double?,
        val speedEstimated: Boolean,
        /** [Records.timeZonesCrossed] when above 0. */
        val zones: Double?,
        /** Where it left and arrived as the flight date had the codes, placed (not at 0°, 0°); null when not found. */
        val dep: Airport?,
        val arr: Airport?,
        /** [Stats.scope]. */
        val scope: String,
        /** The labels [Stats.continents] counts the flight under. */
        val continents: List<String>,
        /** The continents of the departure and arrival countries by name ([ReferenceData.continentOf]). */
        val depContinent: String?,
        val arrContinent: String?,
        /** The type's name as the passport gives it: the bundled name, else as given. */
        val typeName: String?,
        val emissions: Emissions.Amount?,
    )

    /** The aircraft's type and age in whole months on the flight date, as the passport's oldest and newest take them. */
    data class Age(val type: String, val months: Int)

    /**
     * A payment as [Money.spend] takes it: its points program's label (null: money), what it cost, its amount as money
     * and that money's currency as given ("" none; [amount] null for points without a value), and the amount converted
     * into the user's currency when it is another one (null: not converted).
     */
    data class PaymentFact(val points: String?, val cost: Double, val amount: Double?, val currency: String, val converted: Double?)

    val departureOrDate: Long = FlightTimes.departureOrDate(flight)

    /** The passport's year, month (1–12) and day of the year (month × 100 + day). */
    val year: Int = Passport.year(flight.flightDate)
    val month: Int = Passport.month(flight.flightDate)
    val dayOfYear: Int = Passport.dayOfYear(flight.flightDate)

    /** The year and month (0 = January) as Stats reads them ([Format.year], a calendar of the phone's locale). */
    val statsYear: Int
    val statsMonth: Int

    init {
        val c = calendar(flight.flightDate)
        statsYear = c.get(Calendar.YEAR)
        statsMonth = c.get(Calendar.MONTH)
    }

    /** The weekday of the flight date, 0 = Monday. */
    val weekday: Int = LocalDate.ofEpochDay(Math.floorDiv(flight.flightDate, DAY_MS)).dayOfWeek.value - 1

    /** The airline it counts under, and the flight as places with room for one airline show it ([CardSettings]). */
    val airline: String = CardSettings.airline(flight, codeshare)
    val shown: Flight = CardSettings.shown(flight, codeshare)

    val delay: TimeStats.Delay? = derived.delayMinutes?.let { TimeStats.Delay(flight, it, derived.delayEstimated) }
    val airTime: TimeStats.AirTime? = derived.airMinutes?.let { TimeStats.AirTime(it, derived.airEstimated) }

    /** Both ends placed: a route on the passport's map. */
    val positions: Pair<Airport, Airport>? = derived.dep?.let { d -> derived.arr?.let { a -> d to a } }

    /** What the statistics and passports of this flight can differ by: the flight, its aircraft's age and its payments. */
    val digest: ByteArray by lazy {
        // Most have neither: the flight's hash alone then.
        if (age == null && payments.isEmpty()) flightHash else sinks.get()!!.digest {
            bytes(flightHash)
            opt(age) { string(it.type); int(it.months) }
            list(payments) { p ->
                opt(p.points) { string(it) }; double(p.cost); opt(p.amount) { double(it) }; string(p.currency); opt(p.converted) { double(it) }
            }
        }
    }

    companion object {
        private const val DAY_MS = 86_400_000L

        /** What [f] gives with [ref] ([taxi]: its taxi times, else the defaults). */
        fun derive(f: Flight, ref: ReferenceData?, taxi: TaxiTimes): Derived {
            // As Records.of: along a track the distance flown, else the displacement with DESNZ's 8 %; no impossible speed.
            val tracked = f.trackDistance != null
            val speed = TimeStats.speed(f, taxi, if (tracked) f.distance else f.distance * Emissions.UPLIFT)?.takeIf { it.kmh < Connections.FLIGHT_ERROR_KMH }
            val air = TimeStats.airTime(f, taxi)
            val delay = TimeStats.arrivalDelay(f, taxi)
            val duration = FlightTimes.duration(f, taxi)?.takeIf { it.minutes > 0 }
            // As the passport's and Records' places: the code's airport on the flight date, else today's.
            fun place(iata: String, icao: String): Airport? = ref?.let { r ->
                iata.ifEmpty { icao }.ifEmpty { null }?.let { r.airportOn(it, f.flightDate) ?: r.airport(it) }
            }?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
            return Derived(
                localHour = FlightTimes.localDepartureHour(f) ?: -1,
                wideBody = Stats.wideBodyFlights(listOf(f)).isNotEmpty(),
                airMinutes = air?.minutes,
                airEstimated = air?.estimated == true,
                delayMinutes = delay?.minutes,
                delayEstimated = delay?.estimated == true,
                durationMinutes = duration?.minutes,
                durationEstimated = duration?.estimated == true,
                speedKmh = speed?.kmh,
                speedEstimated = speed != null && (speed.estimated || !tracked),
                zones = Records.timeZonesCrossed(f)?.takeIf { it > 0 },
                dep = place(f.departureIata, f.departureIcao),
                arr = place(f.arrivalIata, f.arrivalIcao),
                scope = Stats.scope(f, ref),
                continents = Stats.continents(listOf(f), ref).map { it.label },
                depContinent = ref?.continentOf(f.departureCountry),
                arrContinent = ref?.continentOf(f.arrivalCountry),
                // As the passport's typeName.
                typeName = (ref?.plane(f.aircraftType)?.name ?: f.aircraftName.ifEmpty { f.aircraftType }).trim().ifEmpty { null },
                emissions = Emissions.of(f),
            )
        }

        /** The age of [a] when [f] flew on it, as the passport's ages: from its build date; none before it. */
        fun age(f: Flight, a: Aircraft?, typeName: String?): Age? {
            a ?: return null
            val built = Passport.builtOn(a.built) ?: return null
            val flown = Instant.ofEpochMilli(f.flightDate).atOffset(ZoneOffset.UTC).toLocalDate()
            val months = ChronoUnit.MONTHS.between(built, flown).toInt().takeIf { it >= 0 } ?: return null
            return Age(a.model.ifEmpty { typeName.orEmpty() }, months)
        }

        /** [f]'s payments as [Money.spend] reads them, toward [target] at [rates] with [book]'s methods. */
        fun payments(f: Flight, target: String, rates: ExchangeRates.History?, book: PaymentBook): List<PaymentFact> {
            val to = target.uppercase(Locale.ROOT)
            return f.payments.map { p ->
                val money = Money.moneyOf(p, book)
                val converted = money?.takeIf { to.isNotEmpty() }?.let { (amount, raw) ->
                    val currency = raw.ifEmpty { "?" }
                    if (currency == to) null else rates?.convert(amount, currency, to, Money.rateDay(p, f))
                }
                PaymentFact(book.pointsOf(p)?.let { Payments.pointsLabel(it) }, p.cost, money?.first, money?.second.orEmpty(), converted)
            }
        }

        /** The calendar [Format.year] makes (UTC, the phone's locale), one per thread, made again when the locale changes. */
        private val calendars = ThreadLocal<Pair<Locale, Calendar>>()

        private fun calendar(millis: Long): Calendar {
            val locale = Locale.getDefault(Locale.Category.FORMAT)
            val c = calendars.get()?.takeIf { it.first == locale }?.second
                ?: Calendar.getInstance(TimeZone.getTimeZone("UTC")).also { calendars.set(locale to it) }
            c.timeInMillis = millis
            return c
        }

        /** One per thread: a digest is worked out by one thread at a time. */
        private val sinks: ThreadLocal<DigestSink> = ThreadLocal.withInitial { DigestSink() }

        /** SHA-256 of [f]'s every field ([LogbookCodec.flight]): any change to the flight changes it. */
        fun hash(f: Flight): ByteArray = sinks.get()!!.digest { LogbookCodec.flight(this, f) }

        private val HEX = "0123456789abcdef".toCharArray()

        internal fun hex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for ((i, b) in bytes.withIndex()) {
                out[2 * i] = HEX[b.toInt() shr 4 and 0xF]
                out[2 * i + 1] = HEX[b.toInt() and 0xF]
            }
            return String(out)
        }
    }
}
