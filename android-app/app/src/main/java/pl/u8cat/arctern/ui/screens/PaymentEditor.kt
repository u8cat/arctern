package pl.u8cat.arctern.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pl.u8cat.arctern.data.Payee
import pl.u8cat.arctern.data.Payment
import pl.u8cat.arctern.data.PaymentBook
import pl.u8cat.arctern.data.PaymentMethod
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Payments
import pl.u8cat.arctern.util.Units
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale

/** A payment as the form edits it: its texts as typed. */
internal data class PaymentDraft(
    val amount: String = "",
    val currency: String = "",
    val method: Long? = null,
    /** Percent, as typed: "3" for a 3 % fee, "-1" for 1 % cashback. */
    val adjustment: String = "",
    val payee: Long? = null,
    val item: String = Payment.Item.TICKET,
    val date: Long? = null,
) {
    companion object {
        fun of(p: Payment) = PaymentDraft(Format.fieldAmount(p.amount), p.currency, p.method, percentText(p.adjustment), p.payee, p.item, p.date)
    }
}

/** [drafts] as plain values, each draft's fields in order one after the other: what saved state takes, and compares. */
internal fun draftValues(drafts: List<PaymentDraft>): ArrayList<Any?> =
    drafts.flatMapTo(ArrayList<Any?>()) { listOf(it.amount, it.currency, it.method, it.adjustment, it.payee, it.item, it.date) }

/** How many values [draftValues] gives per draft. */
private const val DRAFT_VALUES = 7

/**
 * Keeps payment drafts in saved state ([draftValues]), so that a tab switch, a configuration change or the app being
 * ended in the background doesn't lose them.
 */
internal val PaymentDraftsSaver = Saver<List<PaymentDraft>, ArrayList<Any?>>(
    save = { draftValues(it) },
    restore = { values ->
        values.chunked(DRAFT_VALUES) { v ->
            PaymentDraft(v[0] as String, v[1] as String, v[2] as Long?, v[3] as String, v[4] as Long?, v[5] as String, v[6] as Long?)
        }
    },
)

/**
 * The payments a single price opens "Advanced" with: the price as typed, read or not (its field there says so), in the
 * [currency] field's code, else the one typed with the amount, else the currency as typed; with its [date]. None when
 * neither a price nor a date was given.
 */
internal fun draftsFromPrice(price: String, currency: String, date: Long?): List<PaymentDraft> {
    if (price.isBlank() && date == null) return emptyList()
    val code = currency.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{3}")) }
        ?: parseAmount(price)?.second?.takeIf { it.isNotEmpty() }
        ?: currency.trim()
    return listOf(PaymentDraft(price.trim(), code, date = date))
}

/** A fraction as a percentage to type: 0.03 → "3", -0.015 → "-1.5", 0 → "". */
internal fun percentText(fraction: Double): String =
    if (fraction == 0.0) "" else BigDecimal.valueOf(fraction * 100).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        .replace('.', Format.decimalPoint())

/**
 * An amount as typed ("1,234.50", "-412", "CNY 899", "EUR -35", "1 234,50"), with the currency code typed along, if
 * any; null if none. A minus right before the number (spaces aside) makes it negative; a lone separator reads as the
 * user's number style has it ([Units.numbers]).
 */
internal fun parseAmount(text: String): Pair<Double, String>? {
    val t = text.trim().replace('−', '-')
    val first = t.indexOfFirst { it.isDigit() }
    val negative = first > 0 && t.substring(0, first).trimEnd().endsWith("-")
    return Format.parsePrice(t.replace("-", " "), Format.decimalPoint())?.let { (a, c) -> (if (negative) -a else a) to c }
}

/** The payment a draft makes, null when its amount isn't one. Paid in points, it has no currency of its own. */
internal fun PaymentDraft.toPayment(book: PaymentBook): Payment? {
    val (amount, typed) = parseAmount(this.amount) ?: return null
    val points = book.method(method)?.isPoints == true
    val code = currency.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{3}")) } ?: typed
    return Payment(amount, if (points) "" else code, method, Payments.parsePercent(adjustment) ?: 0.0, payee, item, date)
}

/** An adjustment as typed that can't be saved: not a percentage, or cashback over 100 %. */
internal fun adjustmentError(text: String): Boolean = text.isNotBlank() && Payments.parsePercent(text)?.let(Payments::adjustmentOk) != true

/** What an adjustment field says under it: why it is wrong, else [otherwise]. */
private fun adjustmentHint(text: String, otherwise: String?): String? = when {
    !adjustmentError(text) -> otherwise
    Payments.parsePercent(text) != null -> "Cashback can't be over 100%."
    else -> "A percentage: 3 for a 3% fee, -1 for 1% cashback."
}

/** Draws a "%" in [color] right after the number typed (not part of the text), once there is one. */
private class PercentAfter(private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val shown = buildAnnotatedString {
            append(text)
            withStyle(SpanStyle(color = color)) { append("%") }
        }
        return TransformedText(shown, object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset
            override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(text.length)
        })
    }
}

/**
 * A fee (+) or cashback (−) in percent, as typed: a number keyboard, digits, signs and the decimal point only, and a
 * gray "%" after the number. Under it, why the value is wrong, else [hint].
 */
@Composable
private fun AdjustmentField(value: String, onChange: (String) -> Unit, label: String, hint: String?, modifier: Modifier = Modifier) {
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    val percent = remember(gray) { PercentAfter(gray) }
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> onChange(typed.filter { it.isDigit() || it in ".,+-−" }) },
        label = { Text(label) },
        singleLine = true,
        isError = adjustmentError(value),
        supportingText = adjustmentHint(value, hint)?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        visualTransformation = percent,
        modifier = modifier,
    )
}

/** What the payment editors save through: each gives the saved entry's id. */
class PaymentActions(
    val saveMethod: (PaymentMethod, (Long) -> Unit) -> Unit,
    val savePayee: (Payee, (Long) -> Unit) -> Unit,
) {
    companion object {
        fun of(vm: ArcternViewModel) = PaymentActions({ m, done -> vm.saveMethod(m, done) }, { p, done -> vm.savePayee(p, done) })
    }
}

/** "Visa (Credit card)", "Flying Blue (Points)". */
internal fun methodLabel(m: PaymentMethod): String = "${m.name} (${m.type})"

/**
 * A user payee, "Trip.com (OTA)"; a built-in one as the airline it stands for, "China Eastern Airlines" (the operating
 * one falling back to the ticketing one), or its own name, "[Ticket airline]", while that airline isn't known.
 */
internal fun payeeLabel(p: Payee, ticketAirline: String, operatingAirline: String): String = when (p.id) {
    Payee.TICKET_AIRLINE -> ticketAirline.ifBlank { p.name }
    Payee.OPERATING_AIRLINE -> operatingAirline.ifBlank { ticketAirline }.ifBlank { p.name }
    else -> "${p.name} (${p.type})"
}

/**
 * The day a payment's date picker opens on: its own date ([own]); else the date of the last payment that has one
 * ([others], in order); else the flight date ([flightDate]) when the flight is in the past; else [today]. Dates as
 * flightDate (UTC-midnight millis of the day).
 */
internal fun paymentPickerStart(
    own: Long?,
    others: List<Long?>,
    flightDate: Long,
    today: Long = LocalDate.now().toEpochDay() * 86_400_000L,
): Long = own ?: others.lastOrNull { it != null } ?: minOf(flightDate, today)

/**
 * Every payment of a flight, each a card: what it was for, amount and currency (the unit, for points), the method with
 * its fee or cashback, the payee and the day ([paymentPickerStart] for one without a day; [flightDate] is the flight's).
 * [ticketAirline] and [operatingAirline] name the built-in payees; [operatingAirline] is empty when the ticketing
 * airline operates the flight, and then [Payee.OPERATING_AIRLINE] isn't offered (a payment that has it keeps it).
 */
@Composable
internal fun PaymentsEditor(
    drafts: List<PaymentDraft>,
    onChange: (List<PaymentDraft>) -> Unit,
    book: PaymentBook,
    ticketAirline: String,
    operatingAirline: String,
    currencyOpts: List<String>,
    defaultCurrency: String,
    actions: PaymentActions,
    flightDate: Long,
) {
    var pickingDate by remember { mutableStateOf<Int?>(null) }
    var newMethodFor by remember { mutableStateOf<Int?>(null) }
    var newPayeeFor by remember { mutableStateOf<Int?>(null) }
    fun set(i: Int, d: PaymentDraft) = onChange(drafts.toMutableList().also { it[i] = d })

    drafts.forEachIndexed { i, d ->
        val method = book.method(d.method)
        val points = method?.takeIf { it.isPoints }
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChoiceMenu("For", d.item, Payment.Item.ALL.map { it to it }, { set(i, d.copy(item = it)) }, Modifier.weight(1f))
                IconButton(onClick = { onChange(drafts.filterIndexed { j, _ -> j != i }) }) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Remove this payment")
                }
            }
            // Tops in line: centered, the amount's note under it would push the currency field half its height down.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                OutlinedTextField(
                    value = d.amount,
                    onValueChange = { set(i, d.copy(amount = it)) },
                    label = { Text(if (points != null) "Points" else "Amount") },
                    singleLine = true,
                    isError = d.amount.isNotBlank() && parseAmount(d.amount) == null,
                    supportingText = { Text("Negative for money back") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.weight(1.3f),
                )
                if (points != null) {
                    // Level with the amount typed: beside the field's box (under its label's room), not its note.
                    Box(Modifier.weight(1f).padding(start = 8.dp, top = 8.dp).heightIn(min = 56.dp), contentAlignment = Alignment.CenterStart) {
                        Text(points.pointsUnit, style = MaterialTheme.typography.bodyLarge)
                    }
                } else {
                    AutoCompleteField(
                        "Currency", d.currency, { set(i, d.copy(currency = it.substringBefore(" · "))) }, currencyOpts, Modifier.weight(1f),
                        isError = d.currency.isNotBlank() && !d.currency.trim().matches(Regex("[A-Za-z]{3}")),
                    )
                }
            }
            ChoiceMenu(
                "Paid with", method?.let(::methodLabel) ?: "—",
                listOf<Pair<Long?, String>>(null to "—") + book.methods.map { it.id to methodLabel(it) },
                { id ->
                    // A new method brings its usual fee or cashback along.
                    val m = book.method(id)
                    set(i, d.copy(method = id, adjustment = m?.let { percentText(it.defaultAdjustment) } ?: d.adjustment))
                },
                Modifier.fillMaxWidth(), newLabel = "New payment method…", onNew = { newMethodFor = i },
            )
            AdjustmentField(d.adjustment, { set(i, d.copy(adjustment = it)) }, "Fee (+) or cashback (−)", null, Modifier.fillMaxWidth())
            val payee = book.payee(d.payee)
            ChoiceMenu(
                "Paid to", payee?.let { payeeLabel(it, ticketAirline, operatingAirline) } ?: "—",
                listOf<Pair<Long?, String>>(null to "—") + book.payees
                    .filter { it.id != Payee.OPERATING_AIRLINE || operatingAirline.isNotBlank() }
                    .map { it.id to payeeLabel(it, ticketAirline, operatingAirline) },
                { set(i, d.copy(payee = it)) },
                Modifier.fillMaxWidth(), newLabel = "New payee…", onNew = { newPayeeFor = i },
            )
            PickerField(
                "Paid on", d.date?.let { Format.dateWithWeekday(it) } ?: "",
                onClick = { pickingDate = i }, Modifier.fillMaxWidth(),
                onClear = d.date?.let { { set(i, d.copy(date = null)) } },
            )
        }
    }
    TextButton(onClick = {
        onChange(drafts + PaymentDraft(
            currency = drafts.lastOrNull { it.currency.isNotBlank() }?.currency ?: defaultCurrency,
            item = if (drafts.isEmpty()) Payment.Item.TICKET else Payment.Item.OTHER,
        ))
    }) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Text("Add a payment", modifier = Modifier.padding(start = 6.dp))
    }
    Text(
        "The earliest payment date is when the flight was bought. A payment without a date counts at that day's exchange rate, else at the flight date's.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    pickingDate?.let { i ->
        drafts.getOrNull(i)?.let { d ->
            DateDialog(paymentPickerStart(d.date, drafts.map { it.date }, flightDate), onPicked = { set(i, d.copy(date = it)) }, onDismiss = { pickingDate = null })
        }
    }
    newMethodFor?.let { i ->
        MethodDialog(null, book, actions, currencyOpts, onDismiss = { newMethodFor = null }) { id, m ->
            drafts.getOrNull(i)?.let { d -> set(i, d.copy(method = id, adjustment = percentText(m.defaultAdjustment))) }
        }
    }
    newPayeeFor?.let { i ->
        PayeeDialog(null, book, actions, onDismiss = { newPayeeFor = null }) { id ->
            drafts.getOrNull(i)?.let { d -> set(i, d.copy(payee = id)) }
        }
    }
}

/** A field showing [selected], which opens [options] to choose from; with [onNew], a last entry [newLabel] for making one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ChoiceMenu(
    label: String,
    selected: String,
    options: List<Pair<T, String>>,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    newLabel: String? = null,
    onNew: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(text = { Text(text, maxLines = 2) }, onClick = { onPick(value); expanded = false })
            }
            if (onNew != null && newLabel != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(newLabel, color = MaterialTheme.colorScheme.primary) },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                    onClick = { expanded = false; onNew() },
                )
            }
        }
    }
}

/**
 * Adds a payment method, or edits [initial]: its name, type and usual fee or cashback; for points (a points or miles
 * program, which the name names), the unit their amounts read in and what 100 of them are worth (stored per point).
 * [onSaved] gets its id and what was saved.
 */
@Composable
internal fun MethodDialog(
    initial: PaymentMethod?,
    book: PaymentBook,
    actions: PaymentActions,
    currencyOpts: List<String>,
    onDismiss: () -> Unit,
    onSaved: (Long, PaymentMethod) -> Unit = { _, _ -> },
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember { mutableStateOf(initial?.type ?: PaymentMethod.Type.CREDIT_CARD) }
    var adjustment by remember { mutableStateOf(initial?.let { percentText(it.defaultAdjustment) }.orEmpty()) }
    var unit by remember { mutableStateOf(initial?.takeIf { it.isPoints }?.pointsUnit ?: "points") }
    var value by remember { mutableStateOf(initial?.pointValue?.let { Format.fieldAmount(BigDecimal.valueOf(it * 100).setScale(6, RoundingMode.HALF_UP).toDouble()) }.orEmpty()) }
    var currency by remember { mutableStateOf(initial?.pointCurrency.orEmpty()) }
    val taken = book.methods.any { it.id != initial?.id && it.type == type && PaymentBook.same(it.name, name) }
    val points = type == PaymentMethod.Type.POINTS
    val worth = value.takeIf { it.isNotBlank() }?.let { parseAmount(it)?.first }
    val code = currency.trim().uppercase(Locale.ROOT).takeIf { it.matches(Regex("[A-Z]{3}")) }
    val valueOk = !points || value.isBlank() || (worth != null && worth >= 0 && code != null)
    val ok = name.isNotBlank() && !taken && !adjustmentError(adjustment) && valueOk
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New payment method" else "Payment method") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true,
                    isError = taken,
                    supportingText = {
                        Text(when {
                            taken -> "There is one with this name and type already."
                            points -> "The points or miles program: Flying Blue, Avios…"
                            else -> "A nickname for it. Never a card number."
                        })
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                // One saved keeps its kind: its payments' amounts are points, or money, and stay so.
                val types = when {
                    initial == null -> PaymentMethod.Type.ALL
                    initial.isPoints -> listOf(PaymentMethod.Type.POINTS)
                    else -> PaymentMethod.Type.ALL - PaymentMethod.Type.POINTS
                }
                ChipChoice("Type", type, types) { if (it.isNotEmpty()) type = it }
                AdjustmentField(
                    adjustment, { adjustment = it }, "Fee (+) or cashback (−)",
                    "New payments with it start with this; each can have its own.", Modifier.fillMaxWidth(),
                )
                if (points) {
                    OutlinedTextField(
                        value = unit, onValueChange = { unit = it }, label = { Text("Unit") }, singleLine = true,
                        supportingText = { Text("How amounts read: miles, points, Avios…") }, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("100 ${unit.trim().ifEmpty { "points" }} are worth", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // One above the other: side by side in a dialog, the currency's label had no room beside its menu arrow.
                    OutlinedTextField(
                        value = value, onValueChange = { value = it }, label = { Text("Amount") }, singleLine = true,
                        isError = value.isNotBlank() && (worth == null || worth < 0),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AutoCompleteField("Currency", currency, { currency = it.substringBefore(" · ") }, currencyOpts, Modifier.fillMaxWidth(),
                        isError = value.isNotBlank() && code == null)
                    Text(
                        "Payments in these points count at this value in the totals. Leave it empty to keep them unconverted.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                val m = PaymentMethod(
                    initial?.id ?: 0, name.trim(), type, Payments.parsePercent(adjustment.ifBlank { "0" }) ?: 0.0,
                    unit = if (points) unit.trim().ifEmpty { "points" } else "",
                    pointValue = worth?.takeIf { points }?.div(100),
                    pointCurrency = if (points && worth != null) code.orEmpty() else "",
                )
                actions.saveMethod(m) { id -> onSaved(id, m) }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Adds a payee, or edits [initial]: its name and type. [onSaved] gets its id. */
@Composable
internal fun PayeeDialog(initial: Payee?, book: PaymentBook, actions: PaymentActions, onDismiss: () -> Unit, onSaved: (Long) -> Unit = {}) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var type by remember { mutableStateOf(initial?.type ?: Payee.Type.OTA) }
    val taken = book.payees.any { it.id != initial?.id && it.type == type && PaymentBook.same(it.name, name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New payee" else "Payee") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true,
                    isError = taken, supportingText = { Text(if (taken) "There is one with this name and type already." else "Who received the money: an online travel agency or a travel agent. For airlines, pick [Ticket airline] or [Operating airline].") },
                    modifier = Modifier.fillMaxWidth(),
                )
                ChipChoice("Type", type, Payee.Type.ALL) { if (it.isNotEmpty()) type = it }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !taken, onClick = {
                actions.savePayee(Payee(initial?.id ?: 0, name.trim(), type), onSaved)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Settings → Payments: the user's payment methods (points programs among them) and payees, to add, edit, merge and delete. */
@Composable
internal fun PaymentSettings(vm: ArcternViewModel, book: PaymentBook, currencyOpts: List<String>) {
    val actions = remember(vm) { PaymentActions.of(vm) }
    var editMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    var addMethod by remember { mutableStateOf(false) }
    var editPayee by remember { mutableStateOf<Payee?>(null) }
    var addPayee by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Removal?>(null) }

    PanelCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Payment methods", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (book.methods.isEmpty()) Hint("Cards, accounts, wallets and points or miles programs to pay with. Add them here or while editing a flight's price.")
            book.methods.forEach { m ->
                EntryLine(
                    m.name,
                    listOfNotNull(m.type, if (m.isPoints) Payments.pointsWorth(m) ?: "${m.pointsUnit}, no value set" else null,
                        m.defaultAdjustment.takeIf { it != 0.0 }?.let { Payments.percentShown(it) }).joinToString(" · "),
                    onClick = { editMethod = m }, onRemove = { removing = Removal.Method(m) },
                )
            }
            AddLine("Add a payment method") { addMethod = true }
        }
    }
    PanelCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Payees", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            // Hint("[Ticket airline] and [Operating airline] stand for each flight's own airlines.")
            book.payees.filter { !it.builtIn }.forEach { p ->
                EntryLine(p.name, p.type, onClick = { editPayee = p }, onRemove = { removing = Removal.Payee(p) })
            }
            AddLine("Add a payee") { addPayee = true }
        }
    }

    if (addMethod || editMethod != null) MethodDialog(editMethod, book, actions, currencyOpts, onDismiss = { addMethod = false; editMethod = null })
    if (addPayee || editPayee != null) PayeeDialog(editPayee, book, actions, onDismiss = { addPayee = false; editPayee = null })
    removing?.let { RemoveDialog(it, vm, book) { removing = null } }
}

/** A method or payee the user asked to remove. */
private sealed class Removal(val id: Long, val name: String, val kind: String) {
    class Method(val m: PaymentMethod) : Removal(m.id, m.name, "payment method")
    class Payee(val p: pl.u8cat.arctern.data.Payee) : Removal(p.id, p.name, "payee")
}

/**
 * Why a [kind] (a payment method or payee) that [n] payments use can't be removed while there's no other [other] (its
 * own kind, or a points program for one) to move them to, and what can be done instead.
 */
internal fun removalBlocked(n: Int, kind: String, other: String): String {
    val one = n == 1
    return "$n payment${if (one) " uses" else "s use"} this $kind, and there's no other $other to move ${if (one) "it" else "them"} to. " +
        "To remove it, add another $other first, or change ${if (one) "that payment in its flight" else "those payments in their flights"}."
}

/** Deletes an entry nothing uses; one in use can only be merged into another of its kind, which takes over its uses. */
@Composable
private fun RemoveDialog(r: Removal, vm: ArcternViewModel, book: PaymentBook, onDismiss: () -> Unit) {
    var uses by remember { mutableStateOf<Int?>(null) }
    var into by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(r) {
        uses = when (r) {
            is Removal.Method -> vm.methodUses(r.id)
            is Removal.Payee -> vm.payeeUses(r.id)
        }
    }
    val others: List<Pair<Long, String>> = when (r) {
        // Points into points, money into money: an amount means the same after the merge.
        is Removal.Method -> book.methods.filter { it.id != r.id && it.isPoints == book.method(r.id)?.isPoints }.map { it.id to methodLabel(it) }
        is Removal.Payee -> book.payees.filter { it.id != r.id }.map { it.id to payeeLabel(it, "[Ticket airline]", "[Operating airline]") }
    }
    val n = uses ?: return
    val usedBy = "payment"
    if (n > 0 && others.isEmpty()) {
        // Points go only into points, money only into money: with no other of its kind, nothing to merge into, so no
        // Merge to tap, only what can be done instead.
        val kind = if (r is Removal.Method && book.method(r.id)?.isPoints == true) "points program" else r.kind
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("${r.name} is in use") },
            text = { Text(removalBlocked(n, r.kind, kind)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove ${r.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (n == 0) Text("No $usedBy uses this ${r.kind}.")
                else {
                    Text("$n $usedBy${if (n == 1) " uses" else "s use"} this ${r.kind}. Choose another to move ${if (n == 1) "it" else "them"} to.")
                    ChoiceMenu("Move to", others.firstOrNull { it.first == into }?.second ?: "—", others, { into = it }, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(enabled = n == 0 || into != null, onClick = {
                scope.launch {
                    val target = into
                    when (r) {
                        is Removal.Method -> if (n == 0) vm.deleteMethod(r.id) else if (target != null) vm.mergeMethod(r.id, target)
                        is Removal.Payee -> if (n == 0) vm.deletePayee(r.id) else if (target != null) vm.mergePayee(r.id, target)
                    }
                    onDismiss()
                }
            }) { Text(if (n == 0) "Delete" else "Merge") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A method or payee: its name and [detail], tapped to edit; a button to remove it. */
@Composable
private fun EntryLine(title: String, detail: String, onClick: () -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // A plain clickable column, flush with the card's title: a TextButton's pill shape clipped the first letters.
        Column(Modifier.weight(1f).clickable(onClickLabel = "Edit $title", onClick = onClick).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onRemove) { Icon(Icons.Outlined.Delete, contentDescription = "Remove $title") }
    }
}

@Composable
private fun AddLine(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(text, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
