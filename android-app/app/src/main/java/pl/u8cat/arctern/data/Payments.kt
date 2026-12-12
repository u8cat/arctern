package pl.u8cat.arctern.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * One transaction towards a flight's price (DB v4): [amount] in [currency] (an ISO 4217 code; empty when paid in points,
 * those of the [method], one of type Points), paid with [method] to [payee] (ids in [PaymentBook]; null: not known).
 * [adjustment] is the method's fee (+) or cashback (−) as a fraction, at least −1 (cashback of at most 100 %): the
 * payment costs amount × (1 + adjustment). A negative amount is money back, such as a refund. [item] says what it paid
 * for ([Item]); [date] is when (a date, as flightDate; null: not known). The earliest date of a flight's payments is
 * when it was bought ([pl.u8cat.arctern.util.Payments.boughtOn]). A trip's payments sit on its first flight, in the
 * order given.
 */
data class Payment(
    val amount: Double,
    val currency: String = "",
    val method: Long? = null,
    val adjustment: Double = 0.0,
    val payee: Long? = null,
    val item: String = Item.TICKET,
    val date: Long? = null,
) {
    /** What the payment cost, with the method's fee or cashback. */
    val cost: Double get() = amount * (1 + adjustment)

    /** Whether it says more than the plain price fields can (amount, currency, date): a method, a payee, an adjustment or another item. */
    val hasDetails: Boolean get() = method != null || payee != null || adjustment != 0.0 || item != Item.TICKET

    /** What a payment can be for, as stored. */
    object Item {
        const val TICKET = "Ticket"
        const val TAXES = "Taxes & fees"
        const val SEAT = "Seat"
        const val BAGGAGE = "Baggage"
        const val UPGRADE = "Upgrade"
        const val CHANGE_FEE = "Change fee"
        const val OTHER = "Other"
        val ALL = listOf(TICKET, TAXES, SEAT, BAGGAGE, UPGRADE, CHANGE_FEE, OTHER)
    }
}

/** A [Payment] as stored: the flight it belongs to and its place among that flight's payments ([seq], from 1). */
@Entity(
    tableName = "prices",
    primaryKeys = ["flightId", "seq"],
    foreignKeys = [
        ForeignKey(entity = Flight::class, parentColumns = ["id"], childColumns = ["flightId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = PaymentMethod::class, parentColumns = ["id"], childColumns = ["method"]),
        ForeignKey(entity = Payee::class, parentColumns = ["id"], childColumns = ["payee"]),
    ],
    indices = [Index("method"), Index("payee")],
)
data class PriceRow(
    val flightId: String,
    val seq: Int,
    val amount: Double,
    val currency: String,
    val method: Long?,
    val adjustment: Double,
    val payee: Long?,
    val item: String,
    val date: Long?,
) {
    fun toPayment() = Payment(amount, currency, method, adjustment, payee, item, date)

    companion object {
        fun of(flightId: String, seq: Int, p: Payment) = PriceRow(flightId, seq, p.amount, p.currency, p.method, p.adjustment, p.payee, p.item, p.date)
    }
}

/**
 * A way of paying: [name] is the user's own label (never a card number); [type] one of [Type]. New payments with it
 * start with [defaultAdjustment]. A [Type.POINTS] method is a points or miles program, which [name] names ("Flying
 * Blue"): its amounts read as "25,000 [unit]", and one point is worth [pointValue] in [pointCurrency] (null: not valued,
 * so its payments can't be converted into money). Other methods leave these empty.
 */
@Entity(tableName = "payment_methods")
data class PaymentMethod(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,
    val defaultAdjustment: Double = 0.0,
    val unit: String = "",
    val pointValue: Double? = null,
    val pointCurrency: String = "",
) {
    val isPoints: Boolean get() = type == Type.POINTS

    /** What its points are called: [unit], else "points". */
    val pointsUnit: String get() = unit.trim().ifEmpty { "points" }

    object Type {
        const val DEBIT_CARD = "Debit card"
        const val CREDIT_CARD = "Credit card"
        const val BANK_ACCOUNT = "Bank account"
        const val MOBILE_WALLET = "Mobile wallet"
        const val CASH = "Cash"
        const val POINTS = "Points"
        const val VOUCHER = "Voucher"
        val ALL = listOf(DEBIT_CARD, CREDIT_CARD, BANK_ACCOUNT, MOBILE_WALLET, CASH, POINTS, VOUCHER)
    }
}

/**
 * Who received a payment: [type] one of [Type]. Two built-in payees stand for a flight's own airlines, resolved for
 * each flight when shown ([TICKET_AIRLINE], [OPERATING_AIRLINE]); they can't be renamed or deleted.
 */
@Entity(tableName = "payees")
data class Payee(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String,
) {
    val builtIn: Boolean get() = id == TICKET_AIRLINE || id == OPERATING_AIRLINE

    object Type {
        const val OTA = "OTA"
        const val TRAVEL_AGENT = "Travel agent"
        const val TICKET_AIRLINE = "Ticket airline"
        const val OPERATING_AIRLINE = "Operating airline"

        /** The types a payee of the user's can have: airlines are the built-in payees'. */
        val ALL = listOf(OTA, TRAVEL_AGENT)

        /** Not a type a payee can have: a payee named as an airline in a file (or an early backup) is the ticketing airline. */
        const val AIRLINE = "Airline"
    }

    companion object {
        /** Ids of the built-in payees, made with the table. */
        const val TICKET_AIRLINE = 1L
        const val OPERATING_AIRLINE = 2L
        val BUILT_IN = listOf(
            Payee(TICKET_AIRLINE, "[Ticket airline]", Type.TICKET_AIRLINE),
            Payee(OPERATING_AIRLINE, "[Operating airline]", Type.OPERATING_AIRLINE),
        )

        /** SQL that adds the built-in payees to a new or upgraded database. */
        val INSERT_BUILT_IN = BUILT_IN.map { "INSERT OR IGNORE INTO payees (id, name, type) VALUES (${it.id}, '${it.name}', '${it.type}')" }
    }
}

/** The payment methods and payees, for looking up a [Payment]'s ids. */
data class PaymentBook(
    val methods: List<PaymentMethod> = emptyList(),
    val payees: List<Payee> = Payee.BUILT_IN,
) {
    private val methodById by lazy { methods.associateBy { it.id } }
    private val payeeById by lazy { payees.associateBy { it.id } }

    fun method(id: Long?): PaymentMethod? = id?.let { methodById[it] }
    fun payee(id: Long?): Payee? = id?.let { payeeById[it] }

    /** The points method a payment is counted in (its points' program); null for money. */
    fun pointsOf(p: Payment): PaymentMethod? = method(p.method)?.takeIf { it.isPoints }

    /** The method with this name and type, compared case-insensitively. */
    fun findMethod(name: String, type: String): PaymentMethod? =
        methods.firstOrNull { it.type == type && same(it.name, name) }

    fun findPayee(name: String, type: String): Payee? = payees.firstOrNull { it.type == type && same(it.name, name) }

    companion object {
        fun same(a: String, b: String) = a.trim().lowercase(Locale.ROOT) == b.trim().lowercase(Locale.ROOT)
    }
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payment_methods ORDER BY name COLLATE NOCASE")
    fun observeMethods(): Flow<List<PaymentMethod>>

    @Query("SELECT * FROM payees ORDER BY id <= 2 DESC, name COLLATE NOCASE")
    fun observePayees(): Flow<List<Payee>>

    @Query("SELECT * FROM payment_methods")
    suspend fun methods(): List<PaymentMethod>

    @Query("SELECT * FROM payees")
    suspend fun payees(): List<Payee>

    @Insert
    suspend fun insertMethod(m: PaymentMethod): Long

    @Update
    suspend fun updateMethod(m: PaymentMethod)

    @Insert
    suspend fun insertPayee(p: Payee): Long

    @Update
    suspend fun updatePayee(p: Payee)

    @Query("SELECT COUNT(*) FROM prices WHERE method = :id")
    suspend fun methodUses(id: Long): Int

    @Query("SELECT COUNT(*) FROM prices WHERE payee = :id")
    suspend fun payeeUses(id: Long): Int

    @Query("UPDATE prices SET method = :into WHERE method = :from")
    suspend fun moveMethod(from: Long, into: Long)

    @Query("UPDATE prices SET payee = :into WHERE payee = :from")
    suspend fun movePayee(from: Long, into: Long)

    @Query("DELETE FROM payment_methods WHERE id = :id")
    suspend fun deleteMethod(id: Long)

    @Query("DELETE FROM payees WHERE id = :id AND id > 2")
    suspend fun deletePayee(id: Long)

    /** Moves [from]'s payments to [into], then deletes [from]. */
    @Transaction
    suspend fun mergeMethod(from: Long, into: Long) {
        moveMethod(from, into)
        deleteMethod(from)
    }

    @Transaction
    suspend fun mergePayee(from: Long, into: Long) {
        if (from <= Payee.OPERATING_AIRLINE) return
        movePayee(from, into)
        deletePayee(from)
    }

    @Query("DELETE FROM payment_methods")
    suspend fun clearMethods()

    @Query("DELETE FROM payees WHERE id > 2")
    suspend fun clearPayees()
}
