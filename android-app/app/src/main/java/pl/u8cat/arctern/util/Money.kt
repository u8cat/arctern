package pl.u8cat.arctern.util

import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import java.util.Locale

/**
 * What the flights cost. A flight's [Payment]s count at what they cost after their method's fee or cashback
 * ([Payment.cost]); points at the value their method gives them. Each payment converts at the exchange rate of its
 * date, else of the day the flight was bought ([Payments.boughtOn]: its payments' earliest date), else of the flight
 * date. A price belongs to a trip: connected flights ([Groups]) share their first flight's payments, so averages are
 * per trip, and per km over the trip's flights.
 */
object Money {
    private const val DAY = 86_400_000L

    /** The day whose exchange rate converts [p], a payment of [f] (epoch day). */
    fun rateDay(p: Payment, f: Flight): Long = Math.floorDiv(p.date ?: Payments.boughtOn(f.payments) ?: f.flightDate, DAY)

    /** What [p] cost as money, with its currency: points at their method's value; null for points not valued. */
    fun moneyOf(p: Payment, book: PaymentBook): Pair<Double, String>? {
        val points = book.pointsOf(p) ?: return p.cost to p.currency.trim().uppercase(Locale.ROOT)
        val value = points.pointValue ?: return null
        return p.cost * value to points.pointCurrency.trim().uppercase(Locale.ROOT)
    }

    /** Part of a total that couldn't be added up: an amount of money in [currency], or of the points of [points]. */
    data class Part(val amount: Double, val currency: String = "", val points: PaymentMethod? = null)

    /**
     * A flight's payments added up: [amount] in [currency] (the first payment's), or null when some part couldn't be
     * converted, which [parts] then show (per currency, and per points method for points without a value).
     */
    data class Total(val amount: Double?, val currency: String, val parts: List<Part>)

    /** [f]'s payments added up; null when it has none. */
    fun total(f: Flight, book: PaymentBook, rates: ExchangeRates.History?): Total? {
        if (f.payments.isEmpty()) return null
        val parts = LinkedHashMap<String, Part>()
        var target: String? = null
        var sum = 0.0
        var ok = true
        for (p in f.payments) {
            val money = moneyOf(p, book)
            if (money == null) {
                val points = book.pointsOf(p)!!
                val key = "points:${points.id}"
                parts[key] = Part((parts[key]?.amount ?: 0.0) + p.cost, points = points)
                ok = false
                continue
            }
            val (amount, currency) = money
            parts[currency] = Part((parts[currency]?.amount ?: 0.0) + amount, currency)
            val to = target ?: currency.also { target = it }
            val value = if (currency == to) amount else rates?.convert(amount, currency, to, rateDay(p, f))
            if (value == null) ok = false else sum += value
        }
        return Total(if (ok && target != null) sum else null, target.orEmpty(), parts.values.toList())
    }

    data class Spend(
        val byCurrency: Map<String, Double>,
        /** Points paid, per label ([Payments.pointsLabel]). */
        val byPoints: Map<String, Double>,
        val trips: Int,
        val target: String,
        val total: Double?,
        val perTrip: Double?,
        val perKm: Double?,
        val unconverted: Set<String>,
        /** Some payments have no currency, so can't be converted. */
        val noCurrency: Boolean,
        /** Points without a value ([Payments.pointsLabel]), whose payments can't be converted. */
        val unvalued: Set<String>,
        /** Some payments were converted from another currency or from points. */
        val converted: Boolean,
    )

    fun spend(flights: List<Flight>, target: String, rates: ExchangeRates.History?, book: PaymentBook = Payments.book): Spend? {
        val byCurrency = sortedMapOf<String, Double>()
        val byPoints = sortedMapOf<String, Double>()
        var trips = 0
        var total = 0.0
        var km = 0.0
        var converted = 0
        var fromOther = false
        val unconverted = sortedSetOf<String>()
        var noCurrency = false
        val unvalued = sortedSetOf<String>()
        val to = target.uppercase(Locale.ROOT)
        for (trip in Groups.trips(flights)) {
            val paid = trip.flatMap { f -> f.payments.map { f to it } }
            if (paid.isEmpty()) continue
            trips++
            var tripTotal = 0.0
            var tripOk = to.isNotEmpty()
            for ((f, p) in paid) {
                book.pointsOf(p)?.let { points ->
                    val label = Payments.pointsLabel(points)
                    byPoints[label] = (byPoints[label] ?: 0.0) + p.cost
                }
                val money = moneyOf(p, book)
                if (money == null) {
                    tripOk = false
                    if (to.isNotEmpty()) unvalued += Payments.pointsLabel(book.pointsOf(p)!!)
                    continue
                }
                val (amount, raw) = money
                val currency = raw.ifEmpty { "?" }
                if (book.pointsOf(p) == null) byCurrency[currency] = (byCurrency[currency] ?: 0.0) + amount
                val value = when {
                    to.isEmpty() -> null
                    currency == to -> amount.also { if (book.pointsOf(p) != null) fromOther = true }
                    else -> rates?.convert(amount, currency, to, rateDay(p, f))?.also { fromOther = true }
                }
                if (value == null) {
                    tripOk = false
                    if (to.isNotEmpty()) { if (raw.isEmpty()) noCurrency = true else unconverted += currency }
                } else tripTotal += value
            }
            if (tripOk) {
                converted++
                total += tripTotal
                km += trip.sumOf { it.distance }
            }
        }
        if (trips == 0) return null
        val hasTotal = converted > 0
        return Spend(
            byCurrency = byCurrency,
            byPoints = byPoints,
            trips = trips,
            target = to,
            total = if (hasTotal) total else null,
            perTrip = if (hasTotal) total / converted else null,
            perKm = if (hasTotal && km > 0) total / km else null,
            unconverted = unconverted,
            noCurrency = noCurrency,
            unvalued = unvalued,
            converted = fromOther,
        )
    }
}
