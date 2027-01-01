package pl.u8cat.arctern.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import java.text.NumberFormat
import java.util.Locale

/**
 * How flights were paid: the user's payment methods (points programs among them) and payees ([book], kept up to date
 * from the database by the app, as Compose state), the names payments show, prices as text, and the CSV "Payment
 * breakdown".
 */
object Payments {
    /** The user's payment methods and payees. */
    var book by mutableStateOf(PaymentBook())

    /** The lowest adjustment a payment or method can have: cashback of 100 %, which makes it cost nothing. */
    const val MIN_ADJUSTMENT = -1.0

    /** Whether [fraction] can be an adjustment: no cashback over 100 %. */
    fun adjustmentOk(fraction: Double): Boolean = fraction >= MIN_ADJUSTMENT - 1e-12

    /**
     * When a flight was bought: the earliest date of its [payments], money back left out (a refund, often after the
     * flight, isn't when it was bought); null when none has one.
     */
    fun boughtOn(payments: List<Payment>): Long? = payments.filter { it.amount >= 0 }.mapNotNull { it.date }.minOrNull()

    /**
     * Who received [p] for [f]: the payee's name; for the built-in payees, the flight's ticketing airline, or its
     * operating airline (the ticketing one when there is no codeshare). Empty when not known.
     */
    fun payeeName(p: Payment, f: Flight, book: PaymentBook = this.book): String {
        val ticket = f.airlineName.ifBlank { f.airlineIata.ifBlank { f.airlineIcao } }
        return when (p.payee) {
            null -> ""
            Payee.TICKET_AIRLINE -> ticket
            Payee.OPERATING_AIRLINE -> f.operatingAirlineName.ifBlank { f.operatingAirlineCode }.ifBlank { ticket }
            else -> book.payee(p.payee)?.name.orEmpty()
        }
    }

    /** A points method's points as amounts name them: "Flying Blue miles", or "Avios" when the name has the unit. */
    fun pointsLabel(m: PaymentMethod): String =
        if (m.name.contains(m.pointsUnit, ignoreCase = true)) m.name else "${m.name} ${m.pointsUnit}"

    /** "25,000 Flying Blue miles". */
    fun points(amount: Double, m: PaymentMethod): String =
        NumberFormat.getNumberInstance(Format.numberLocale).apply { maximumFractionDigits = 0 }.format(amount) + " " + pointsLabel(m)

    /** What 100 of a points method's points are worth, "100 miles = USD 1.00"; null when not valued. */
    fun pointsWorth(m: PaymentMethod): String? =
        m.pointValue?.let { "100 ${m.pointsUnit} = " + Format.money(it * 100, m.pointCurrency) }

    /** A total as shown: "CNY 1,234.50", or its parts when they can't be added up ("CNY 899.00 + EUR 35.00"). */
    fun format(total: Money.Total): String =
        if (total.amount != null) Format.money(total.amount, total.currency)
        else total.parts.joinToString(" + ") { if (it.points != null) points(it.amount, it.points) else Format.money(it.amount, it.currency) }

    /** What [f] cost as text ([Money.total]); empty without payments. */
    fun price(f: Flight, book: PaymentBook = this.book, rates: ExchangeRates.History? = ExchangeRates.current): String =
        Money.total(f, book, rates)?.let(::format).orEmpty()

    // The CSV's "Payment breakdown": payments separated by ";", each
    //   <item> <amount> [<currency> | <unit>] [by "<method>" (<type>[, <±n>%])] [(<±n>%)] [to "<payee>" (<type>) | to [Ticket airline] | to [Operating airline]] [on <yyyy-MM-dd>]
    // Names are quoted ("" for a quote inside), and so is a unit of more than one word; the adjustment comes with the
    // method, or alone when there is none. Points read in their method's unit: 25000 miles by "Flying Blue" (points).

    /** [payments] as the CSV's "Payment breakdown". */
    fun breakdown(payments: List<Payment>, book: PaymentBook = this.book): String = payments.joinToString("; ") { p ->
        buildString {
            append(p.item).append(' ').append(Format.plainAmount(p.amount))
            val method = book.method(p.method)
            val points = book.pointsOf(p)
            if (points != null) append(' ').append(points.pointsUnit.let { if (it.any(Char::isWhitespace)) quote(it) else it })
            else if (p.currency.isNotBlank()) append(' ').append(p.currency.trim().uppercase(Locale.ROOT))
            val adjustment = if (p.adjustment != 0.0) percent(p.adjustment) else null
            if (method != null) {
                append(" by ").append(quote(method.name)).append(" (").append(method.type.lowercase(Locale.ROOT))
                adjustment?.let { append(", ").append(it) }
                append(')')
            } else if (adjustment != null) append(" (").append(adjustment).append(')')
            when (p.payee) {
                null -> Unit
                Payee.TICKET_AIRLINE -> append(" to [Ticket airline]")
                Payee.OPERATING_AIRLINE -> append(" to [Operating airline]")
                else -> book.payee(p.payee)?.let { append(" to ").append(quote(it.name)).append(" (").append(payeeType(it.type)).append(')') }
            }
            p.date?.let { append(" on ").append(Format.iso(it)) }
        }
    }

    /** "+3%", "-1%", "+2.5%". */
    /** A fee (+) or cashback (−) for the screen, in the user's number style: "+2.5 %", "+2,5 %". */
    fun percentShown(fraction: Double): String {
        val number = java.math.BigDecimal.valueOf(fraction * 100).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return (if (fraction > 0) "+" else "") + number.replace('.', Format.decimalPoint()) + Format.UNIT_SPACE + "%"
    }

    /** A fee (+) or cashback (−) as files write it: "+2.5%". */
    fun percent(fraction: Double): String {
        val number = java.math.BigDecimal.valueOf(fraction * 100).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return (if (fraction > 0) "+" else "") + number + "%"
    }

    /**
     * A percentage as typed ("3", "+3%", "-1.5 %", "−1", "2,5" with a decimal comma), as a fraction; null if it isn't
     * one, as for "NaN", "Infinity" or "1e999", which toDoubleOrNull reads.
     */
    fun parsePercent(text: String): Double? =
        text.trim().replace('−', '-').replace(',', '.').removeSuffix("%").trim().removePrefix("+").toDoubleOrNull()
            ?.takeIf { it.isFinite() }?.div(100)

    private fun payeeType(type: String) = if (type == Payee.Type.OTA) type else type.lowercase(Locale.ROOT)

    private fun quote(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

    /**
     * Payment methods and payees named in a file, numbered as they come (ids from 1), for the payments read from it;
     * the importer matches them to the user's ([pl.u8cat.arctern.data.FlightRepository.adopt]).
     */
    class FileBook {
        private val methods = mutableListOf<PaymentMethod>()
        private val payees = mutableListOf<Payee>().apply { addAll(Payee.BUILT_IN) }

        /** A method by type and name; [unit] is a new points method's. */
        fun method(name: String, type: String, adjustment: Double, unit: String = ""): Long =
            methods.firstOrNull { it.type == type && PaymentBook.same(it.name, name) }?.id
                ?: (methods.size + 1L).also {
                    methods += PaymentMethod(it, name.trim(), type, adjustment, if (type == PaymentMethod.Type.POINTS) unit.trim() else "")
                }

        fun payee(name: String, type: String): Long = payees.firstOrNull { it.type == type && PaymentBook.same(it.name, name) }?.id
            ?: (payees.size + 1L).also { payees += Payee(it, name.trim(), type) }

        fun toBook() = PaymentBook(methods.toList(), payees.toList())
    }

    /** The payments a "Payment breakdown" cell lists, naming their methods and payees in [book]; empty if none. */
    fun parseBreakdown(text: String, book: FileBook): List<Payment> =
        splitOutsideQuotes(text, ';').mapNotNull { parseOne(it.trim(), book) }

    private sealed interface Token {
        data class Word(val text: String) : Token
        data class Quoted(val text: String) : Token
        data class Group(val text: String) : Token // (…)
        data class Bracket(val text: String) : Token // […]
    }

    private fun tokens(s: String): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < s.length) {
                        if (s[i] == '"') {
                            if (i + 1 < s.length && s[i + 1] == '"') { sb.append('"'); i += 2; continue }
                            i++
                            break
                        }
                        sb.append(s[i++])
                    }
                    out += Token.Quoted(sb.toString())
                }
                c == '(' || c == '[' -> {
                    val close = if (c == '(') ')' else ']'
                    val end = s.indexOf(close, i + 1).let { if (it < 0) s.length else it }
                    val inner = s.substring(i + 1, end).trim()
                    out += if (c == '(') Token.Group(inner) else Token.Bracket(inner)
                    i = end + 1
                }
                else -> {
                    val start = i
                    while (i < s.length && !s[i].isWhitespace() && s[i] != '"' && s[i] != '(' && s[i] != '[') i++
                    out += Token.Word(s.substring(start, i))
                }
            }
        }
        return out
    }

    private fun parseOne(s: String, book: FileBook): Payment? {
        if (s.isEmpty()) return null
        val t = tokens(s)
        var i = 0
        // What it paid for: the words before the amount.
        val itemWords = mutableListOf<String>()
        var amount: Double? = null
        while (i < t.size) {
            val w = t[i] as? Token.Word ?: break
            // Only a finite number is an amount ("NaN", "Infinity" and "1e999" are read by toDoubleOrNull too).
            val n = w.text.replace('−', '-').replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() }
            i++
            if (n != null) { amount = n; break }
            itemWords += w.text
        }
        amount ?: return null
        val itemText = itemWords.joinToString(" ")
        val item = Payment.Item.ALL.firstOrNull { it.equals(itemText, ignoreCase = true) } ?: Payment.Item.OTHER.takeIf { itemText.isNotBlank() } ?: Payment.Item.TICKET
        // The currency, or for points their unit: which one, the method's type says.
        val unit = when (val u = t.getOrNull(i)) {
            is Token.Quoted -> u.text.also { i++ }
            is Token.Word -> u.text.takeIf { it.lowercase(Locale.ROOT) !in KEYWORDS }?.also { i++ }
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }
        val currency = unit?.takeIf { it.matches(Regex("[A-Za-z]{3}")) }?.uppercase(Locale.ROOT).orEmpty()
        var method: Long? = null
        var adjustment = 0.0
        var payee: Long? = null
        var date: Long? = null
        while (i < t.size) {
            val tok = t[i]
            val word = (tok as? Token.Word)?.text?.lowercase(Locale.ROOT)
            when {
                word == "by" -> {
                    val name = (t.getOrNull(i + 1) as? Token.Quoted)?.text ?: (t.getOrNull(i + 1) as? Token.Word)?.text.orEmpty()
                    val group = (t.getOrNull(i + 2) as? Token.Group)?.text.orEmpty()
                    val parts = group.split(',').map { it.trim() }
                    val type = PaymentMethod.Type.ALL.firstOrNull { it.equals(parts.firstOrNull(), ignoreCase = true) }
                        ?: if (unit != null && currency.isEmpty()) PaymentMethod.Type.POINTS else PaymentMethod.Type.CREDIT_CARD
                    adjustment = parts.drop(1).firstNotNullOfOrNull { parsePercent(it) } ?: 0.0
                    if (name.isNotBlank()) method = book.method(name, type, adjustment, unit.orEmpty())
                    i += if (group.isNotEmpty()) 3 else 2
                }
                word == "to" -> {
                    when (val next = t.getOrNull(i + 1)) {
                        is Token.Bracket -> {
                            payee = when {
                                next.text.equals("Ticket airline", ignoreCase = true) -> Payee.TICKET_AIRLINE
                                next.text.equals("Operating airline", ignoreCase = true) -> Payee.OPERATING_AIRLINE
                                else -> null
                            }
                            i += 2
                        }
                        is Token.Quoted, is Token.Word -> {
                            val name = (next as? Token.Quoted)?.text ?: (next as Token.Word).text
                            val group = (t.getOrNull(i + 2) as? Token.Group)?.text.orEmpty()
                            // An airline is the flight's ticketing airline; a payee of no known type, an online agency.
                            payee = when {
                                group.equals(Payee.Type.AIRLINE, ignoreCase = true) -> Payee.TICKET_AIRLINE
                                name.isBlank() -> null
                                else -> book.payee(name, Payee.Type.ALL.firstOrNull { it.equals(group, ignoreCase = true) } ?: Payee.Type.OTA)
                            }
                            i += if (group.isNotEmpty()) 3 else 2
                        }
                        else -> i++
                    }
                }
                word == "on" -> {
                    date = (t.getOrNull(i + 1) as? Token.Word)?.text?.let { Format.parseIso(it) }
                    i += 2
                }
                tok is Token.Group -> {
                    parsePercent(tok.text)?.let { adjustment = it }
                    i++
                }
                else -> i++
            }
        }
        // Points without a method named ("20000 Avios") are those of a points method named after them.
        if (method == null && unit != null && currency.isEmpty() && unit.any { it.isLetter() }) {
            method = book.method(unit, PaymentMethod.Type.POINTS, 0.0, unit)
        }
        val points = book.toBook().method(method)?.isPoints == true
        return Payment(amount, if (points) "" else currency, method, adjustment, payee, item, date)
    }

    private val KEYWORDS = setOf("by", "to", "on")

    /** [s] split at [sep] outside double quotes. */
    private fun splitOutsideQuotes(s: String, sep: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        for (c in s) {
            when {
                c == '"' -> { quoted = !quoted; sb.append(c) }
                c == sep && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
        }
        out += sb.toString()
        return out.filter { it.isNotBlank() }
    }
}
