package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.util.Locale

/** What the editor's panel is about: a section's rows, one seat (zoomed in), the wing, or a place before a row. */
/** How many changes the editor can undo. */
private const val UNDO_STEPS = 200

/** What each tap on a seat puts in its place, zoomed in: no seat ([kind] null), or a [kind] standing there. */
private data class Brush(val kind: SeatMap.Kind?)

private sealed interface Pick {
    data class Rows(val index: Int) : Pick
    data class Seat(val row: Int, val letter: Char) : Pick
    data object Wing : Pick
    data class Place(val before: Int) : Pick
}

/** The editor's drawing of [deck]: the whole cabin small, or zoomed in for single seats (with skipped rows shown). */
private fun planFor(map: SeatMap, room: Float, close: Boolean, deck: Int, type: String): Pair<SeatPlan, Float> {
    if (close) {
        // As large as leaves room for the exit signs beside the fuselage.
        val probe = SeatPlan(map, room, rowGaps = true, deck = deck, typeCode = type)
        val scale = (room / (probe.fw + 96f)).coerceIn(0.6f, 2.2f)
        return SeatPlan(map, room / scale, rowGaps = true, deck = deck, typeCode = type) to scale
    }
    val scale = 0.7f
    val plan = SeatPlan(map, room / scale, deck = deck, typeCode = type)
    if (plan.fx * scale >= 36f) return plan to scale
    val wide = SeatPlan(map, plan.fw + 100f, deck = deck, typeCode = type)
    return wide to room / wide.width
}

/** The cells of the place [pb] at [x], [y]: an item's, or one unit of a line. */
private fun cellsAt(pb: SeatPlan.PlaceBox, x: Float, y: Float): Cells? {
    val i = pb.lines.indexOfFirst { y >= it.y && y <= it.y + it.h }.takeIf { it >= 0 } ?: return null
    pb.lines[i].items.firstOrNull { it.box.contains(x, y) }?.let { return Cells(i, it.from, it.to) }
    val u = pb.units.indexOfFirst { x >= it.left && x <= it.right }.takeIf { it >= 0 } ?: return null
    return Cells(i, u, u)
}

/**
 * Editing [initial], [a]'s seat map, on its drawing, a deck at a time: tap a run of rows to change its cabin, seats
 * across, rows and deck; add rows at the back, in front of a run or behind it, or an upper deck; tap what stands between rows, or pick a place there,
 * to set its lines of lavatories, galleys and more, and its exit doors; set the rows the wing spans; zoom in to mark
 * single seats. [mine] are the user's seats on it. Save hands the map to [onSave], or says why it can't ([SeatMap.problem]);
 * the cross or back leaves it as it was (asking first when it changed).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeatMapEditor(a: Aircraft, initial: SeatMap, mine: List<MySeat>, onSave: (SeatMap) -> Unit, onClose: () -> Unit) {
    // The map as edited, with the states to go back to (undo) and forward to again (redo), newest last.
    var map by remember { mutableStateOf(initial) }
    val earlier = remember { mutableStateListOf<SeatMap>() }
    val later = remember { mutableStateListOf<SeatMap>() }
    var deck by remember { mutableIntStateOf(initial.decks.firstOrNull() ?: SeatMap.MAIN) }
    var pick by remember { mutableStateOf<Pick>(Pick.Rows(initial.sections.indexOfFirst { it.deck == deck }.coerceAtLeast(0))) }
    var spots by remember { mutableStateOf(false) }
    var cells by remember { mutableStateOf<Cells?>(null) }
    fun edit(next: SeatMap) {
        if (next == map) return
        earlier.add(map)
        if (earlier.size > UNDO_STEPS) earlier.removeAt(0)
        later.clear()
        map = next
    }
    // After undo or redo, the deck and the run of rows picked are ones the map has.
    fun keepPick() {
        if (deck !in map.decks) deck = map.decks.firstOrNull() ?: SeatMap.MAIN
        val p = pick
        if (p is Pick.Rows && map.sections.getOrNull(p.index)?.deck != deck) {
            pick = Pick.Rows(map.sections.indexOfFirst { it.deck == deck }.coerceAtLeast(0))
        }
    }
    fun undo() {
        val back = earlier.removeLastOrNull() ?: return
        later.add(map)
        map = back
        cells = null
        keepPick()
    }
    fun redo() {
        val again = later.removeLastOrNull() ?: return
        earlier.add(map)
        map = again
        cells = null
        keepPick()
    }
    var close by remember { mutableStateOf(false) }
    // Zoomed in: what each tap on a seat puts there (a seat again when it has that already), for many seats in a row.
    var brush by remember { mutableStateOf<Brush?>(null) }
    var discarding by remember { mutableStateOf(false) }
    var toEnd by remember { mutableStateOf(false) }
    // Why Save couldn't keep the map, until dismissed.
    var unsaved by remember { mutableStateOf<String?>(null) }
    // Fields showing what they can't take (letters, a row number), by field: Save says so rather than drop it.
    val refused = remember { mutableStateMapOf<String, String>() }
    fun leave() {
        if (map != initial) discarding = true else onClose()
    }
    BackHandler(onBack = ::leave)
    val colors = MaterialTheme.colorScheme
    val palette = seatPalette()
    val text = rememberTextMeasurer()
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val focus = LocalFocusManager.current
    if (deck !in map.decks && map.decks.isNotEmpty()) deck = map.decks.first()
    val rowsPicked = (pick as? Pick.Rows)?.index?.takeIf { it in map.sections.indices && map.sections[it].deck == deck }
    val mineIds = mine.map { it.id }.toSet()

    fun showDeck(d: Int, index: Int? = null) {
        deck = d
        pick = Pick.Rows(index ?: map.sections.indexOfFirst { it.deck == d }.coerceAtLeast(0))
        cells = null
    }

    fun addRows() {
        val last = map.sectionsOf(deck).maxByOrNull { it.first }
        val taken = map.rows.toSet()
        var first = (last?.last ?: 0) + 1
        if (first in taken || first + 1 in taken) first = (taken.maxOrNull() ?: 0) + 1
        if (first + 1 > SeatMap.MAX_ROW) return
        val s = SeatMap.Section(last?.cabin ?: 'Y', first, first + 1, last?.letters ?: SeatMaps.usual(a.typeCode).economy, deck)
        edit(map.copy(sections = map.sections + s))
        pick = Pick.Rows(map.sections.lastIndex)
        close = false
        toEnd = true
    }

    fun addUpperDeck() {
        val first = (map.rows.maxOrNull() ?: 0) + 1
        if (first + 2 > SeatMap.MAX_ROW) return
        edit(map.copy(sections = map.sections + SeatMap.Section('C', first, first + 2, SeatMaps.usual(a.typeCode).business, SeatMap.UPPER)))
        showDeck(SeatMap.UPPER, map.sections.lastIndex)
        close = false
    }

    fun tap(plan: SeatPlan, x: Float, y: Float) {
        if (spots) {
            plan.spotAt(x, y)?.let { pick = Pick.Place(it.before); cells = null }
            return
        }
        if (close) plan.seatAt(x, y)?.let {
            brush?.let { b ->
                val id = SeatMap.seat(it.row, it.letter)
                edit(
                    when (val k = b.kind) {
                        null -> map.withMark(id, SeatMap.Mark.MISSING, SeatMap.Mark.MISSING !in map.marksOf(id))
                        else -> map.withTaken(id, if (map.taken[id] == k) null else k)
                    }
                )
            }
            pick = Pick.Seat(it.row, it.letter)
            return
        }
        plan.placedAt(x, y)?.let { pb ->
            pick = Pick.Place(pb.before)
            cells = cellsAt(pb, x, y)
            return
        }
        plan.sectionAt(x, y)?.let { pick = Pick.Rows(it) }
    }

    Scaffold(
        topBar = {
            SeatMapTopBar(
                // The name on top, its airline first below: both stay in sight beside the buttons.
                map.name.ifBlank { "Seat map" },
                listOfNotNull(map.airline.takeIf { it.isNotBlank() }, if (map.total > 0) "${count(map.total, "seat")} · ${map.seatsText}" else "No seats yet").joinToString(" · "),
                navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.Default.Close, contentDescription = "Cancel") } },
                actions = {
                    IconButton(onClick = ::undo, enabled = earlier.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo") }
                    IconButton(onClick = ::redo, enabled = later.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo") }
                    Button(
                        onClick = {
                            focus.clearFocus() // a row number still being typed applies first
                            val why = refused.values.firstOrNull() ?: map.problem()
                                ?: "An upper deck needs a main deck below it: move some rows back to the main deck.".takeIf { SeatMap.MAIN !in map.decks }
                            if (why == null) onSave(map.normalized()) else unsaved = why
                        },
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text("Save") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (map.decks.size > 1) {
                    for (d in map.decks) FilterChip(selected = d == deck, onClick = { showDeck(d) }, label = { Text(SeatMap.DECK_NAMES.getValue(d)) })
                }
                AssistChip(
                    onClick = ::addRows, label = { Text("Rows at the back") },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                )
                FilterChip(
                    selected = spots, label = { Text("Galleys, lavatories, exits") },
                    onClick = { spots = !spots },
                )
                FilterChip(
                    selected = pick == Pick.Wing, label = { Text("Wing") },
                    onClick = { pick = if (pick == Pick.Wing) Pick.Rows(map.sections.indexOfFirst { it.deck == deck }.coerceAtLeast(0)) else Pick.Wing },
                )
                if (map.decks.size == 1 && map.decks.single() == SeatMap.MAIN) {
                    AssistChip(
                        onClick = ::addUpperDeck, label = { Text("Upper deck") },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    )
                }
            }
            BoxWithConstraints(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)).background(palette.background),
            ) {
                val room = maxWidth.value
                val (plan, scale) = remember(map, room, close, deck) { planFor(map, room, close, deck, a.typeCode) }
                val current by rememberUpdatedState(plan)
                val currentPick by rememberUpdatedState(pick)
                // Zooming keeps what is picked in sight; another deck starts at its nose.
                LaunchedEffect(close, deck) {
                    val p = currentPick
                    val row = when (p) {
                        is Pick.Rows -> map.sections.getOrNull(p.index)?.first
                        is Pick.Seat -> p.row
                        Pick.Wing -> map.wingOf(deck)?.first
                        is Pick.Place -> p.before.takeIf { it != SeatMap.FRONT && it != SeatMap.BACK }
                    }
                    val top = row?.let { current.rowTop(it) }
                    scroll.scrollTo(if (top == null) 0 else ((top - 40f) * scale * density).toInt().coerceAtLeast(0))
                }
                LaunchedEffect(toEnd, scroll.maxValue) {
                    if (toEnd) {
                        scroll.animateScrollTo(scroll.maxValue)
                        toEnd = false
                    }
                }
                Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    val place = (pick as? Pick.Place)?.before
                    SeatPlanCanvas(
                        plan, text, "The cabin from above, nose at the top; tap a run of rows, or what stands between them, to change it",
                        Modifier.align(Alignment.TopCenter).padding(vertical = 8.dp), scale = scale,
                        marks = SeatPlanMarks(
                            mine = mineIds, section = rowsPicked, seat = (pick as? Pick.Seat)?.let { SeatMap.seat(it.row, it.letter) },
                            spots = spots, place = place, cells = cells.takeIf { place != null }, missing = true,
                        ),
                        onTap = { x, y -> tap(current, x, y) },
                    )
                }
                Column(Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(RoundedCornerShape(12.dp)).background(colors.surface)) {
                    IconButton(onClick = { close = true }, enabled = !close) { Icon(Icons.Default.Add, contentDescription = "Zoom in to single seats") }
                    HorizontalDivider(Modifier.width(40.dp), color = colors.outlineVariant)
                    IconButton(onClick = { close = false }, enabled = close) { Icon(Icons.Default.Remove, contentDescription = "Zoom out") }
                }
            }
            Surface(
                Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = colors.surface, shadowElevation = 6.dp,
            ) {
                Column(
                    Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val hint = when {
                        spots && pick !is Pick.Place -> "Tap between two rows, or at the front or back, for what stands there: lavatories, galleys, exit doors and more."
                        close && brush == null && pick !is Pick.Seat && pick !is Pick.Place -> "Tap a seat to mark it, or to take it away."
                        else -> null
                    }
                    hint?.let { Text(it, fontSize = 13.sp, color = colors.secondary) }
                    if (close && !spots) {
                        Text("Each tap on a seat puts there", fontSize = 13.sp, color = colors.onSurfaceVariant)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (b in listOf(Brush(null)) + SeatMap.Kind.entries.filter { it.monument }.map { Brush(it) }) {
                                FilterChip(
                                    selected = brush == b, onClick = { brush = if (brush == b) null else b },
                                    label = { Text(b.kind?.label ?: "No seat") },
                                    leadingIcon = b.kind?.let { k -> { KindSwatch(k, palette, 18.dp) } },
                                )
                            }
                        }
                    }
                    when (val p = pick) {
                        is Pick.Rows -> if (rowsPicked != null) {
                            RowsPanel(
                                map, rowsPicked, spots,
                                onMap = ::edit,
                                onRefused = { field, why -> if (why == null) refused.remove(field) else refused[field] = why },
                                onRemoved = { next, d ->
                                    val gone = map.sections[rowsPicked].first
                                    edit(next)
                                    // The rows before those removed, on their deck.
                                    showDeck(d, next.sections.withIndex().filter { it.value.deck == d && it.value.first < gone }.maxByOrNull { it.value.first }?.index)
                                },
                                onAdd = { added ->
                                    edit(map.copy(sections = map.sections + added))
                                    pick = Pick.Rows(map.sections.lastIndex)
                                },
                                onDeck = { d -> deck = d },
                                onSpots = { spots = it },
                            )
                        } else {
                            Text("No rows on this deck: add some at the back.", color = colors.onSurfaceVariant)
                        }
                        is Pick.Seat -> SeatPanel(map, p.row, p.letter, mine, palette, onMap = ::edit) { index ->
                            pick = Pick.Rows(index)
                            close = false
                        }
                        Pick.Wing -> WingPanel(map, deck, ::edit)
                        is Pick.Place -> PlacePanel(map, deck, p.before, cells, palette, onCells = { cells = it }, onMap = ::edit)
                    }
                }
            }
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard the changes?") },
            text = { Text("The seat map stays as it was.") },
            confirmButton = { TextButton(onClick = { discarding = false; onClose() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep editing") } },
        )
    }
    unsaved?.let { why ->
        AlertDialog(
            onDismissRequest = { unsaved = null },
            title = { Text("Can't save yet") },
            text = { Text(why) },
            confirmButton = { TextButton(onClick = { unsaved = null }) { Text("Keep editing") } },
        )
    }
}

/**
 * − value +; with [onType], the value can also be typed, applying on Done or when the field loses focus (not with each
 * digit, which would pass through other numbers): a number [onType] refuses (false) shows as an error until changed,
 * and goes to [onRefused] (null once changed or gone).
 */
@Composable
private fun Stepper(
    label: String,
    value: Int,
    onMinus: (() -> Unit)?,
    onPlus: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onType: ((Int) -> Boolean)? = null,
    onRefused: (Int?) -> Unit = {},
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp))
        IconButton(onClick = { onMinus?.invoke() }, enabled = onMinus != null, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Remove, contentDescription = "$label earlier", modifier = Modifier.size(18.dp))
        }
        if (onType == null) {
            Text(value.toString(), fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(30.dp), textAlign = TextAlign.Center)
        } else {
            val colors = MaterialTheme.colorScheme
            val keyboard = LocalSoftwareKeyboardController.current
            var text by remember(value) { mutableStateOf(value.toString()) }
            var wrong by remember(value) { mutableStateOf(false) }
            var focused by remember { mutableStateOf(false) }
            LaunchedEffect(wrong) { if (!wrong) onRefused(null) }
            fun apply() {
                val n = text.toIntOrNull()
                if (n == null || n == value) text = value.toString() else if (!onType(n)) { wrong = true; onRefused(n) }
            }
            BasicTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() }.take(3); wrong = false; onRefused(null) },
                singleLine = true,
                textStyle = TextStyle(
                    fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                    color = if (wrong) colors.error else colors.onSurface,
                ),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                // Done keeps the focus here: cleared, it would go (with a hardware keyboard's Enter) to the first button.
                keyboardActions = KeyboardActions(onDone = { apply(); keyboard?.hide() }),
                modifier = Modifier.width(40.dp).semantics { contentDescription = label }
                    .onFocusChanged { f ->
                        if (focused && !f.isFocused) apply()
                        focused = f.isFocused
                    }
                    .drawBehind {
                        val y = size.height
                        drawLine(if (wrong) colors.error else colors.outline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                    },
            )
        }
        IconButton(onClick = { onPlus?.invoke() }, enabled = onPlus != null, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Add, contentDescription = "$label later", modifier = Modifier.size(18.dp))
        }
    }
}

private val CABIN_SHORT = listOf('F' to "First", 'C' to "Business", 'W' to "Premium", 'Y' to "Economy")

/**
 * A section's rows: its cabin, seats across (a usual layout, or the letters typed), first and last row (stepped or
 * typed; another section's rows are only refused when saving), rows to add in front or behind, its deck on a
 * double-decker, and the exits before them. Letters or a row number it can't take go to [onRefused] with why (null once
 * changed or gone), for Save to refuse.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RowsPanel(
    map: SeatMap,
    index: Int,
    spots: Boolean,
    onMap: (SeatMap) -> Unit,
    onRefused: (field: String, why: String?) -> Unit,
    onRemoved: (SeatMap, Int) -> Unit,
    onAdd: (SeatMap.Section) -> Unit,
    onDeck: (Int) -> Unit,
    onSpots: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val s = map.sections[index]
    val rows = if (s.first == s.last) "row ${s.first}" else "rows ${s.first}–${s.last}"
    // Nothing refused stays behind once the panel goes (another pick, the section removed).
    DisposableEffect(Unit) { onDispose { listOf("letters", "first", "last").forEach { onRefused(it, null) } } }
    fun put(next: SeatMap.Section) = onMap(map.copy(sections = map.sections.toMutableList().also { it[index] = next }))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(if (s.first == s.last) "Row ${s.first}" else "Rows ${s.first}–${s.last}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            val seats = (s.first..s.last).sumOf { r -> s.letters.count { it != ' ' && map.hasSeat(r, it) } }
            Text(
                "${SeatMap.CABIN_NAMES[s.cabin]} · ${s.rowCount} row${if (s.rowCount == 1) "" else "s"} · $seats seat${if (seats == 1) "" else "s"}",
                fontSize = 13.sp, color = colors.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = {
                val next = map.copy(sections = map.sections.filterIndexed { i, _ -> i != index })
                onRemoved(next, if (next.sections.any { it.deck == s.deck }) s.deck else next.decks.firstOrNull() ?: SeatMap.MAIN)
            },
            enabled = map.sections.size > 1,
        ) { Icon(Icons.Outlined.Delete, contentDescription = "Remove these rows", tint = if (map.sections.size > 1) colors.error else colors.outline) }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((cabin, label) in CABIN_SHORT) FilterChip(selected = s.cabin == cabin, onClick = { put(s.copy(cabin = cabin)) }, label = { Text(label) })
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (letters in SeatMap.LAYOUTS) {
            val probe = SeatMap.Section(s.cabin, 1, 1, letters)
            LayoutChoice(probe.layout, probe.blocks.map { it.length }, on = s.layout == probe.layout) { put(s.copy(letters = letters)) }
        }
    }
    var typed by remember(index, s.letters) { mutableStateOf(s.letters) }
    val problem = SeatMap.lettersProblem(typed)
    LaunchedEffect(index, problem) { onRefused("letters", problem?.let { "The seat letters of $rows can't be used. $it." }) }
    OutlinedTextField(
        value = typed,
        onValueChange = { v ->
            typed = v
            val letters = SeatMap.parseLetters(v)
            onRefused("letters", SeatMap.lettersProblem(v)?.let { "The seat letters of $rows can't be used. $it." })
            if (letters != null && letters != s.letters) put(s.copy(letters = letters))
        },
        label = { Text("Seat letters") }, singleLine = true, isError = problem != null, modifier = Modifier.fillMaxWidth(),
        supportingText = { Text(problem ?: "As on the boarding pass, a space for each aisle") },
    )
    // Rows may run into another section's while editing; saving says so. A row typed past the other end moves the run
    // there, keeping its length.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Stepper(
            "From row", s.first,
            onMinus = if (s.first > 1) ({ put(s.copy(first = s.first - 1)) }) else null,
            onPlus = if (s.first < s.last) ({ put(s.copy(first = s.first + 1)) }) else null,
            onRefused = { n -> onRefused("first", n?.let { "Row $it can't start $rows: rows are numbered from 1 to ${SeatMap.MAX_ROW}." }) },
            onType = { f ->
                when {
                    f !in 1..SeatMap.MAX_ROW -> false
                    f <= s.last -> { put(s.copy(first = f)); true }
                    else -> { put(s.copy(first = f, last = minOf(SeatMap.MAX_ROW, f + s.rowCount - 1))); true }
                }
            },
        )
        Stepper(
            "to", s.last,
            onMinus = if (s.last > s.first) ({ put(s.copy(last = s.last - 1)) }) else null,
            onPlus = if (s.last < SeatMap.MAX_ROW) ({ put(s.copy(last = s.last + 1)) }) else null,
            onRefused = { n -> onRefused("last", n?.let { "Row $it can't end $rows: rows are numbered from 1 to ${SeatMap.MAX_ROW}." }) },
            onType = { l ->
                when {
                    l !in 1..SeatMap.MAX_ROW -> false
                    l >= s.first -> { put(s.copy(last = l)); true }
                    else -> { put(s.copy(first = maxOf(1, l - s.rowCount + 1), last = l)); true }
                }
            },
        )
    }
    // Blocks half a row back, as the middle pair of staggered suites.
    if (s.blocks.size > 1) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Half a row back", fontSize = 13.sp, color = colors.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                s.blocks.forEachIndexed { i, block ->
                    FilterChip(
                        selected = i in s.halfBack, label = { Text(block) },
                        onClick = { put(s.copy(halfBack = if (i in s.halfBack) s.halfBack - i else s.halfBack + i)) },
                    )
                }
            }
        }
    }
    // Two more rows like these, just in front of them or just behind (numbered on from theirs).
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { onAdd(s.copy(first = maxOf(1, s.first - 2), last = maxOf(1, s.first - 2) + 1)) }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Rows in front")
        }
        OutlinedButton(onClick = { onAdd(s.copy(first = minOf(SeatMap.MAX_ROW - 1, s.last + 1), last = minOf(SeatMap.MAX_ROW - 1, s.last + 1) + 1)) }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Rows behind")
        }
    }
    // Rows on the upper deck can always go back down, the deck's only rows too.
    if (map.decks.size > 1 || s.deck == SeatMap.UPPER) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("On the", fontSize = 13.sp, color = colors.onSurfaceVariant)
            for (d in listOf(SeatMap.MAIN, SeatMap.UPPER)) {
                FilterChip(
                    selected = s.deck == d, label = { Text(SeatMap.DECK_NAMES.getValue(d).lowercase(Locale.ROOT)) },
                    // What stands before its rows goes with them.
                    onClick = {
                        if (s.deck != d) {
                            onMap(
                                map.copy(
                                    sections = map.sections.toMutableList().also { it[index] = s.copy(deck = d) },
                                    places = map.places.map { p -> if (p.deck == s.deck && p.before in s.first..s.last) p.copy(deck = d) else p },
                                )
                            )
                            onDeck(d)
                        }
                    },
                )
            }
        }
    }
    val exits = (s.first..s.last).filter { map.exitBefore(it) }
    val beside = (s.first..s.last).filter { map.exitBeside(it) }
    fun rows(where: String, list: List<Int>) = when (list.size) {
        0 -> null
        1 -> "$where row ${list.single()}"
        else -> "$where rows " + list.dropLast(1).joinToString(", ") + " and ${list.last()}"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Exits", fontSize = 15.sp)
            Text(
                listOfNotNull(rows("Before", exits), rows(if (exits.isEmpty()) "Beside" else "beside", beside)).joinToString("; ")
                    .ifEmpty { "None before or beside these rows" },
                fontSize = 12.sp, color = colors.onSurfaceVariant,
            )
        }
        OutlinedButton(onClick = { onSpots(!spots) }) { Text(if (spots) "Done" else "Between rows") }
    }
}

/** One of the usual layouts, its seats as dots: picked when the rows have it ([on]). */
@Composable
private fun LayoutChoice(label: String, blocks: List<Int>, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = if (on) colors.primary else colors.onSurfaceVariant
    Column(
        Modifier.width(74.dp).clip(RoundedCornerShape(12.dp))
            .background(if (on) colors.primaryContainer else colors.surface)
            .border(if (on) 2.dp else 1.dp, if (on) colors.primary else colors.outline, RoundedCornerShape(12.dp))
            .clickable(onClickLabel = "$label seats across", onClick = onClick).padding(top = 8.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (n in blocks) {
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    repeat(n) { Box(Modifier.size(5.dp, 9.dp).clip(RoundedCornerShape(2.dp)).background(ink)) }
                }
            }
        }
        Spacer(Modifier.size(5.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (on) colors.onPrimaryContainer else colors.onSurface)
    }
}

/** One seat, zoomed in: what it is like (or what stands in its place), its marks, taking it away or back, and its rows ([onRows]). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeatPanel(map: SeatMap, row: Int, letter: Char, mine: List<MySeat>, palette: SeatPalette, onMap: (SeatMap) -> Unit, onRows: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val id = SeatMap.seat(row, letter)
    val index = map.sections.indexOfFirst { row in it }
    val s = map.sections.getOrNull(index) ?: return
    val position = map.position(row, letter) ?: return
    val marks = map.marksOf(id)
    val standing = map.taken[id]
    val missing = SeatMap.Mark.MISSING in marks || standing != null
    val own = mine.firstOrNull { it.id == id }
    val window = position == SeatMap.Position.WINDOW || position == SeatMap.Position.WINDOW_AISLE
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val paint = if (own != null) palette.mine else palette.cabins[s.cabin] ?: palette.cabins.getValue('Y')
        Box(Modifier.size(52.dp, 40.dp).clip(RoundedCornerShape(10.dp)).background(if (missing) colors.surfaceVariant else paint.fill), contentAlignment = Alignment.Center) {
            Text(id, fontFamily = FontFamily.Monospace, fontSize = 16.sp, color = if (missing) colors.onSurfaceVariant else paint.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(standing?.label ?: if (missing) "No seat here" else map.positionText(position, marks), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            // What a seat there would be like: nothing to say where something else stands.
            val why = if (standing != null) emptyList() else listOfNotNull("exit row".takeIf { map.exitBeside(row) }) + map.aheadText(row, letter) +
                listOfNotNull("beside the wing".takeIf { window && map.besideWing(row) })
            val detail = listOfNotNull(
                SeatMap.CABIN_NAMES[s.cabin], "upper deck".takeIf { s.deck == SeatMap.UPPER }, why.joinToString(", ").takeIf { it.isNotEmpty() },
                own?.let { "your seat on " + it.flight.flightNumber.ifBlank { pl.u8cat.arctern.util.Format.date(it.flight.flightDate) } },
            )
            Text(detail.joinToString(" · "), fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
    }
    // An exit beside a seat's place at a wall, whether a seat is there or not.
    val choices = if (missing) listOfNotNull(SeatMap.Mark.EXIT.takeIf { map.atWall(row, letter) })
    else listOfNotNull(SeatMap.Mark.NO_WINDOW.takeIf { window }, SeatMap.Mark.NO_RECLINE, SeatMap.Mark.BLOCKED, SeatMap.Mark.EXIT.takeIf { map.atWall(row, letter) })
    if (choices.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in choices) FilterChip(selected = m in marks, onClick = { onMap(map.withMark(id, m, m !in marks)) }, label = { Text(m.label) })
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
    PanelAction(
        if (missing) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.Delete, if (missing) "Put the seat back" else "No seat here",
        if (missing) colors.onSurface else colors.error,
    ) { onMap(if (standing != null) map.withTaken(id, null) else map.withMark(id, SeatMap.Mark.MISSING, !missing)) }
    PanelAction(Icons.AutoMirrored.Filled.List, if (s.first == s.last) "Edit row ${s.first}" else "Edit all of rows ${s.first}–${s.last}", colors.onSurface) { onRows(index) }
}

@Composable
private fun PanelAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 15.sp, color = tint)
    }
}

/** The rows the wing spans on [deck], or none. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WingPanel(map: SeatMap, deck: Int, onMap: (SeatMap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val rows = map.rowsOf(deck)
    val wing = map.wingOf(deck)
    fun set(range: IntRange?) = onMap(if (deck == SeatMap.MAIN) map.copy(wing = range) else map.copy(upperWing = range))
    Text(if (map.decks.size > 1) "Wing beside the ${SeatMap.DECK_NAMES.getValue(deck).lowercase(Locale.ROOT)}" else "Wing", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(
        if (wing == null) "Not drawn. The window seats beside it see the wing." else (if (wing.first == wing.last) "Over row ${wing.first}" else "Over rows ${wing.first}–${wing.last}") + ": the window seats there see the wing.",
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    if (rows.isEmpty()) return
    if (wing == null) {
        Button(onClick = { set(rows[rows.size / 3]..rows[(rows.size * 3 / 5).coerceAtMost(rows.lastIndex)]) }) { Text("Draw the wing") }
        return
    }
    val i = rows.indexOf(wing.first).takeIf { it >= 0 } ?: 0
    val j = rows.indexOf(wing.last).takeIf { it >= 0 } ?: rows.lastIndex
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Stepper(
            "From row", wing.first,
            onMinus = if (i > 0) ({ set(rows[i - 1]..wing.last) }) else null,
            onPlus = if (i < j) ({ set(rows[i + 1]..wing.last) }) else null,
        )
        Stepper(
            "to", wing.last,
            onMinus = if (j > i) ({ set(wing.first..rows[j - 1]) }) else null,
            onPlus = if (j < rows.lastIndex) ({ set(wing.first..rows[j + 1]) }) else null,
        )
    }
    TextButton(onClick = { set(null) }) { Text("Take the wing away") }
}

/** [units]' blocks of seats, each from its first unit to its last. */
private fun blocksOf(units: List<Char?>): List<IntRange> {
    val out = mutableListOf<IntRange>()
    var start = -1
    units.forEachIndexed { i, u ->
        if (u != null && start < 0) start = i
        if (u == null && start >= 0) { out += start until i; start = -1 }
    }
    if (start >= 0) out += start until units.size
    return out
}

/**
 * What stands [before] a row of [deck] (or at its front or back): its lines across the cabin, front to back, as a grid
 * over the seats of the row behind, with a door at either end. Squares picked ([cells]) take a kind, or are cleared.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlacePanel(map: SeatMap, deck: Int, before: Int, cells: Cells?, palette: SeatPalette, onCells: (Cells?) -> Unit, onMap: (SeatMap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val lines = map.place(deck, before)?.lines.orEmpty()
    val units = map.unitsFor(deck, before)
    val picked = cells?.takeIf { it.line in lines.indices && it.to < units.size }
    fun put(next: List<SeatMap.Line>) = onMap(map.withPlace(deck, before, next))
    fun replace(i: Int, line: SeatMap.Line) = put(lines.toMutableList().also { it[i] = line })
    val where = when (before) {
        SeatMap.FRONT -> "At the front"
        SeatMap.BACK -> "At the back"
        else -> "Before row $before"
    } + if (map.decks.size > 1 && deck == SeatMap.UPPER) " of the upper deck" else ""
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(where, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(
                when (lines.size) {
                    0 -> "Nothing stands here."
                    1 -> "One line across the cabin"
                    else -> "${lines.size} lines across the cabin, front to back"
                },
                fontSize = 13.sp, color = colors.onSurfaceVariant,
            )
        }
        if (lines.isNotEmpty()) {
            IconButton(onClick = { put(emptyList()); onCells(null) }) { Icon(Icons.Outlined.Delete, contentDescription = "Take everything here away", tint = colors.error) }
        }
    }
    if (units.isEmpty()) return
    if (lines.isEmpty()) {
        val blocks = blocksOf(units)
        val lavatories = buildList {
            add(SeatMap.Item(SeatMap.Kind.LAVATORY, blocks.first().first, blocks.first().last))
            if (blocks.size > 2) add(SeatMap.Item(SeatMap.Kind.GALLEY, blocks.first().last + 1, blocks.last().first - 1))
            if (blocks.size > 1) add(SeatMap.Item(if (blocks.size > 2) SeatMap.Kind.LAVATORY else SeatMap.Kind.GALLEY, blocks.last().first, blocks.last().last))
        }
        Text("Start with", fontSize = 13.sp, color = colors.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { put(listOf(SeatMap.Line(doorLeft = true, doorRight = true))) }, label = { Text("Exit doors") })
            AssistChip(onClick = { put(listOf(SeatMap.Line(lavatories))) }, label = { Text("Lavatory and galley") })
            AssistChip(onClick = { put(listOf(SeatMap.Line())); onCells(null) }, label = { Text("An empty line") })
        }
        return
    }
    PlaceGrid(lines, units, picked, palette, onCells, ::replace)
    Text(
        if (picked == null) "Tap squares in a line to pick them, a second tap in the line taking all between; then what stands there. Tap a door at either end for an exit in that wall."
        else "Line ${picked.line + 1}, " + (if (picked.from == picked.to) unitName(units, picked.from) else unitName(units, picked.from) + "–" + unitName(units, picked.to)) + ": what stands there?",
        fontSize = 12.sp, color = colors.onSurfaceVariant,
    )
    val current = picked?.let { c -> lines[c.line].items.firstOrNull { it.from == c.from && it.to == c.to }?.kind }
    val covered = picked?.let { c -> lines[c.line].items.any { it.from <= c.to && it.to >= c.from } } == true
    fun assign(kind: SeatMap.Kind?) {
        val c = picked ?: return
        val line = lines[c.line]
        val kept = line.items.filterNot { it.from <= c.to && it.to >= c.from }
        replace(c.line, line.copy(items = (kept + listOfNotNull(kind?.let { SeatMap.Item(it, c.from, c.to) })).sortedBy { it.from }))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (kind in SeatMap.Kind.entries.filter { it.inLines }) {
            FilterChip(
                selected = current == kind, enabled = picked != null, onClick = { assign(kind) }, label = { Text(kind.label) },
                leadingIcon = { KindSwatch(kind, palette, 18.dp) },
            )
        }
        AssistChip(onClick = { assign(null) }, enabled = covered, label = { Text("Clear") })
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val more = lines.size < SeatMap.MAX_LINES
        TextButton(onClick = { put(listOf(SeatMap.Line()) + lines); picked?.let { onCells(it.copy(line = it.line + 1)) } }, enabled = more) { Text("Line in front") }
        TextButton(onClick = { put(lines + SeatMap.Line()) }, enabled = more) { Text("Line behind") }
        TextButton(
            onClick = { picked?.let { c -> put(lines.filterIndexed { i, _ -> i != c.line }); onCells(null) } }, enabled = picked != null,
        ) { Text(if (picked == null) "Remove a line" else "Remove line ${picked.line + 1}", color = if (picked != null) colors.error else colors.outline) }
    }
}

/** A unit's name: its seat letter, or "aisle". */
private fun unitName(units: List<Char?>, u: Int): String = units.getOrNull(u)?.toString() ?: "aisle"

private val DOOR = 30.dp

/** The place's lines as rows of squares under the seat letters, an item one wide square, doors at both ends. */
@Composable
private fun PlaceGrid(
    lines: List<SeatMap.Line>,
    units: List<Char?>,
    cells: Cells?,
    p: SeatPalette,
    onCells: (Cells?) -> Unit,
    onLine: (Int, SeatMap.Line) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val weights = units.map { if (it == null) 0.5f else 1f }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(DOOR))
            units.forEachIndexed { u, l ->
                Text(l?.toString() ?: "", Modifier.weight(weights[u]), textAlign = TextAlign.Center, fontSize = 12.sp, color = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(DOOR))
        }
        lines.forEachIndexed { i, line ->
            Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                DoorToggle(line.doorLeft, "Line ${i + 1}: exit door in the left wall", p) { onLine(i, line.copy(doorLeft = !line.doorLeft)) }
                var u = 0
                while (u < units.size) {
                    val item = line.at(u)
                    if (item != null) {
                        val to = minOf(item.to, units.lastIndex)
                        val on = cells?.line == i && cells.from <= to && cells.to >= u
                        Square(item.kind, on, weights.subList(u, to + 1).sum(), aisle = false, "Line ${i + 1}: ${item.kind.label.lowercase(Locale.ROOT)}", p) {
                            onCells(Cells(i, item.from, to))
                        }
                        u = to + 1
                    } else {
                        val at = u
                        val on = cells?.line == i && at in cells.from..cells.to
                        Square(null, on, weights[at], aisle = units[at] == null, "Line ${i + 1}, ${unitName(units, at)}: empty", p) {
                            val c = cells
                            // A pick grows while nothing stands over it; one over what was just placed starts anew.
                            val growing = c != null && c.line == i && line.items.none { it.from <= c.to && it.to >= c.from }
                            onCells(
                                when {
                                    c != null && c.line == i && c.from == at && c.to == at -> null
                                    growing -> Cells(i, minOf(c!!.from, at), maxOf(c.to, at))
                                    else -> Cells(i, at, at)
                                }
                            )
                        }
                        u++
                    }
                }
                DoorToggle(line.doorRight, "Line ${i + 1}: exit door in the right wall", p) { onLine(i, line.copy(doorRight = !line.doorRight)) }
            }
        }
    }
}

@Composable
private fun RowScope.Square(kind: SeatMap.Kind?, on: Boolean, weight: Float, aisle: Boolean, label: String, p: SeatPalette, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    val (fill, ink) = kind?.let { kindColors(it, p) } ?: (Color.Transparent to colors.onSurfaceVariant)
    val background = when {
        kind == SeatMap.Kind.BASSINET || (kind == null && !aisle) -> colors.surfaceVariant
        else -> fill
    }
    Box(
        Modifier.weight(weight).fillMaxHeight().padding(1.dp).clip(shape).background(background)
            .border(if (on) 2.dp else 1.dp, if (on) colors.primary else colors.outlineVariant, shape)
            .clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (kind != null) Icon(kindIcon(kind), contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun DoorToggle(on: Boolean, label: String, p: SeatPalette, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier.width(DOOR).fillMaxHeight().padding(horizontal = 3.dp, vertical = 1.dp).clip(shape).background(if (on) p.exit else Color.Transparent)
            .border(1.dp, if (on) p.exit else colors.outline, shape)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() }).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.DoorFront, contentDescription = null, tint = if (on) p.onExit else colors.outline, modifier = Modifier.size(16.dp))
    }
}
