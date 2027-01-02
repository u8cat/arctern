package pl.u8cat.arctern.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.SeatEdits
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt

/** How many changes the editor can undo. */
private const val UNDO_STEPS = 200

/** How long why a change couldn't be made shows, in ms, unless something else is done first. */
private const val REFUSAL_SHOWN = 6000L

/** What the editor works on: seats, facilities, doors, the deck's size, the wing or the tail. */
internal enum class Tool(val label: String) {
    SEATS("Seats"), FACILITIES("Galleys, lavatories…"), DOORS("Exits"), SIZE("Size"), WING("Wing"), NOSE("Nose"), TAIL("Tail")
}

/** Where a partition or curtain runs along the cells picked: their front, back, left or right edge. */
private enum class Edge(val label: String) { FRONT("Front edge"), BACK("Back edge"), LEFT("Left edge"), RIGHT("Right edge") }

private fun Edge.of(c: SeatMap.Cells): SeatMap.Cells = when (this) {
    Edge.FRONT -> SeatMap.Cells(c.x, c.y, c.w, 0)
    Edge.BACK -> SeatMap.Cells(c.x, c.y + c.h, c.w, 0)
    Edge.LEFT -> SeatMap.Cells(c.x, c.y, 0, c.h)
    Edge.RIGHT -> SeatMap.Cells(c.x + c.w, c.y, 0, c.h)
}

/**
 * Whether [tool]'s panel for [deck] of [map] (its walls a [type]'s) has something the steps move or size: not a wing,
 * nose or tail that isn't drawn ([WingPanel], [NosePanel], [TailPanel] without their steppers).
 */
internal fun stepsMatter(tool: Tool, map: SeatMap, deck: Int, type: String): Boolean {
    val d = map.deck(deck) ?: return false
    return when (tool) {
        Tool.WING -> d.wing != null
        Tool.NOSE -> wallsOf(map, deck, type).noseEnd != null
        Tool.TAIL -> wallsOf(map, deck, type).taperTop != null
        else -> true
    }
}

/**
 * [deck] of [map] laid out for its walls only (its type's a [type]'s): they depend only on its size, its own nose and tail,
 * and whether it has seats, so with one of them and nothing else (as [SeatEdits] does).
 */
private fun wallsOf(map: SeatMap, deck: Int, type: String): SeatPlan {
    val d = map.deck(deck) ?: SeatMap.Deck()
    return SeatPlan(
        map.withDeck(deck, d.copy(seats = d.seats.take(1), facilities = emptyList(), doors = emptyList(), wing = null)),
        390f, deck = deck, typeCode = type,
    )
}

/** The editor's drawing of [deck]: the whole deck small, or zoomed in. */
private fun planFor(map: SeatMap, room: Float, close: Boolean, deck: Int, type: String): Pair<SeatPlan, Float> {
    // The fuselage is as wide as the deck ([SeatPlan.fw]), whatever the frame: only the plan drawn is laid out.
    val fw = (map.deck(deck) ?: SeatMap.Deck()).width * SeatMap.CELL
    if (close) {
        // As large as leaves room for the exit signs beside the fuselage.
        val scale = (room / (fw + 96f)).coerceIn(0.6f, 5f)
        return SeatPlan(map, room / scale, deck = deck, typeCode = type) to scale
    }
    val scale = 0.7f
    // As [SeatPlan.fx] in a frame room / scale wide.
    if ((room / scale - fw) / 2f * scale >= 36f) return SeatPlan(map, room / scale, deck = deck, typeCode = type) to scale
    val wide = SeatPlan(map, fw + 100f, deck = deck, typeCode = type)
    return wide to room / wide.width
}

/** [d]'s [row] as seat letters, a space at each aisle ("ABC DEF"); null when the deck hasn't it. */
private fun lettersOf(d: SeatMap.Deck, row: Int): String? {
    val seats = d.seats.filter { it.row == row }.sortedBy { it.x }
    if (seats.isEmpty()) return null
    return buildString {
        seats.forEachIndexed { i, s ->
            if (i > 0 && s.x > seats[i - 1].x + seats[i - 1].w) append(' ')
            append(s.letter)
        }
    }
}

/**
 * The row whose seats are beside cell [y] (front to back) on [d]: of those whose cells reach over it, the one starting
 * nearest in front of it; null when none.
 */
private fun rowAt(d: SeatMap.Deck, y: Int): Int? =
    d.seats.filter { it.y <= y && y < it.y + it.h }.maxByOrNull { it.y }?.row

/** "beside row 14", where cell [y] is; empty when no row is there. */
private fun besideRow(d: SeatMap.Deck, y: Int): String = rowAt(d, y)?.let { "beside row $it" }.orEmpty()

/** Where cell [y] is among [d]'s rows: beside one, else between two, ahead of the first or behind the last; empty without seats. */
internal fun amongRows(d: SeatMap.Deck, y: Int): String {
    if (d.seats.isEmpty()) return ""
    besideRow(d, y).let { if (it.isNotEmpty()) return it }
    val ahead = d.seats.filter { it.y + it.h <= y }.maxByOrNull { it.y + it.h }?.row
    val behind = d.seats.filter { it.y > y }.minByOrNull { it.y }?.row
    return when {
        ahead == null -> "ahead of the first row"
        behind == null -> "behind the last row"
        ahead == behind -> "beside row $ahead"
        else -> "between rows $ahead and $behind"
    }
}

/** Where cell [y] is: among [d]'s rows ([amongRows]), else, on a deck without seats, how far from its front. */
private fun whereAt(d: SeatMap.Deck, y: Int): String = amongRows(d, y).ifEmpty { "${meters(y)} from the front" }

/**
 * Where [d]'s wing is, over the cells [wing]: beside the rows whose seats are there, their window seats seeing it; else
 * from how far back to how far, and where that is among the rows.
 */
internal fun wingPlace(d: SeatMap.Deck, wing: IntRange): String {
    val rows = d.seats.filter { it.y <= wing.last && it.y + it.h > wing.first }.sortedBy { it.y }.map { it.row }.distinct()
    if (rows.isEmpty()) {
        val where = amongRows(d, wing.first)
        return "From ${meters(wing.first)} to ${meters(wing.last + 1)} back${if (where.isEmpty()) "" else ", $where"}."
    }
    return "Beside ${if (rows.size == 1) "row ${rows.first()}" else "rows ${rows.first()} to ${rows.last()}"}: the window seats there see the wing."
}

/**
 * [map] with the [picked] seats of its [deck] renumbered [by] rows ([SeatEdits.renumbered]), and those seats as they are
 * called now, to stay picked; null when refused.
 */
internal fun renumberedPicked(map: SeatMap, deck: Int, picked: Set<String>, by: Int): Pair<SeatMap, Set<String>>? {
    val d = map.deck(deck) ?: return null
    val next = SeatEdits.renumbered(map, deck, picked, by) ?: return null
    return next to d.seats.filter { it.label in picked }.map { SeatMap.seat(it.row + by, it.letter) }.toSet()
}

/**
 * The cells front to back that what is picked on [d] reaches over: the [picked] seats, the [cells] picked, the facility
 * [facility] and the [door]; null when nothing is picked.
 */
internal fun pickedSpan(d: SeatMap.Deck, picked: Set<String>, cells: SeatMap.Cells?, facility: Int?, door: SeatMap.Door?): IntRange? {
    val spans = d.seats.filter { it.label in picked }.map { it.y to it.y + it.h } +
        listOfNotNull(cells?.let { it.y to it.y + it.h }, door?.let { it.y to it.y + it.h }) +
        facility?.let { d.facilities.getOrNull(it) }?.boxes.orEmpty().map { it.y to it.y + it.h }
    if (spans.isEmpty()) return null
    return spans.minOf { it.first } until spans.maxOf { it.second }
}

/** What discarding the changes to [initial] leaves: a map that was there stays as it was; a new one isn't kept. */
internal fun discardNote(initial: SeatMap): String =
    if (initial.id == 0L) "This seat map won't be saved." else "The seat map stays as it was."

/**
 * The seat map editor's changes not yet saved, each editing's by its key ([SeatMapEditor]'s, in the state Android keeps
 * of an app it ends: the map itself can be too large for that): the map as edited and the states undo and redo go to.
 * Held in memory while the app runs, so that another tab or screen and back, or the screen made anew, finds the editor
 * as it was; gone with the app. Forgotten on Save, on Discard and when the editor is left unchanged; of editings ended
 * otherwise (their screen closed some other way), the least recently used go beyond [KEPT].
 */
internal object SeatMapDrafts {
    /** The changes to map [id] (0: a new one): the map as edited, and the states to go back to and forward to again, newest last. */
    class Draft(val id: Long, val map: SeatMap, val earlier: List<SeatMap>, val later: List<SeatMap>)

    /** How many editings' changes are held at most: more than can be open at once, one in each tab. */
    const val KEPT = 8

    // In the order last used, the least recently first.
    private val drafts = LinkedHashMap<String, Draft>(16, 0.75f, true)

    /** Editing [key]'s changes when they are to map [id]: never another map's. */
    fun get(key: String, id: Long): Draft? = drafts[key]?.takeIf { it.id == id }

    fun put(key: String, draft: Draft) {
        drafts[key] = draft
        while (drafts.size > KEPT) drafts.remove(drafts.keys.first())
    }

    fun drop(key: String) {
        drafts.remove(key)
    }
}

/**
 * What the editor's panel below the drawing shows, in kind, for [tool] on [deck] of [map] (its walls a [type]'s): how
 * many seats are [picked], whether a cell was tapped ([first]) or cells picked ([cells]), the [facility] picked, whether
 * a door is picked ([door]) or a wall tapped ([doorAt]), whether the deck has a wing, a nose and a tail of its own and
 * the map a wing shape, and for the nose or tail whether the walls come in there. When it changes, what had the focus in
 * the panel may be gone ([SeatMapEditor]).
 */
internal fun panelKind(
    map: SeatMap, deck: Int, tool: Tool, type: String, picked: Set<String>, first: Pair<Int, Int>?, cells: SeatMap.Cells?,
    facility: Int?, door: SeatMap.Door?, doorAt: Pair<Boolean, Int>?,
): List<Any?> {
    val d = map.deck(deck)
    return listOf(
        tool, deck, map.decks, picked.size, first != null, cells != null, facility, door != null, doorAt != null,
        d?.wing != null, d?.nose != null, d?.tail != null, map.wingShape != null,
        if (tool == Tool.NOSE || tool == Tool.TAIL) stepsMatter(tool, map, deck, type) else null,
    )
}

/**
 * Whether a hardware keyboard's [key] presses what has the focus: Enter, the number pad's Enter, a D-pad's center. Where
 * the focus is parked ([SeatMapEditor]'s panel, around a [NumberField]), these do nothing: let through, they would move
 * the focus on to the first button there, for the same key, let go of, to press it.
 */
internal fun pressesFocused(key: Key): Boolean = key == Key.Enter || key == Key.NumPadEnter || key == Key.DirectionCenter

/**
 * Editing [initial], [a]'s seat map, on its drawing, a deck at a time, on a grid of cells (1 cm each):
 * seats picked one by one or as many as a box from one to another holds, then moved, resized, turned, renumbered,
 * copied or taken away together, or rows of seats added; lavatories, galleys and more over boxes of cells, partitions
 * and curtains along their edges; exit doors in the walls; the deck's size; the wing; the nose; the tail. [mine] are the user's
 * seats on it; [title] is what it is called without a name ([SeatMaps.title]). It opens on [firstDeck] (the deck the map's
 * view shows), the main deck when the map hasn't that one. Save hands the map to [onSave], or says why
 * it can't ([SeatMap.problem]); back with something picked unpicks it; the cross or back leaves it as it was (asking
 * first when it changed). Until then, its changes and undo steps outlive it in memory ([SeatMapDrafts]): composed again
 * (after another tab or screen), it goes on from them. Why a change couldn't be made shows for a few seconds, away from
 * what is picked. When what has the focus in the panel below the drawing goes away with what the panel shows, the panel
 * itself takes the focus, keeping it until it is moved: Enter does nothing there.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeatMapEditor(a: Aircraft, initial: SeatMap, mine: List<MySeat>, onSave: (SeatMap) -> Unit, onClose: () -> Unit, title: String = "", firstDeck: Int = SeatMap.MAIN) {
    // This editing's key, in saved state: by it, its changes not yet saved and its undo steps are found again in memory
    // ([SeatMapDrafts]) after another tab or screen, or the screen made anew. Random, so that a key kept over the app being
    // ended is never a later editing's.
    val draftKey = rememberSaveable { UUID.randomUUID().toString() }
    // They are held as changes to the map edited as this began (its id), never found again for another.
    val mapId = remember { initial.id }
    val kept = remember { SeatMapDrafts.get(draftKey, mapId) }
    // The map as edited, with the states to go back to (undo) and forward to again (redo), newest last.
    var map by remember { mutableStateOf(kept?.map ?: initial) }
    val earlier = remember { mutableStateListOf<SeatMap>().apply { kept?.let { addAll(it.earlier) } } }
    val later = remember { mutableStateListOf<SeatMap>().apply { kept?.let { addAll(it.later) } } }
    // Each change held as this editing's until it is saved or left.
    fun keep() = SeatMapDrafts.put(draftKey, SeatMapDrafts.Draft(mapId, map, earlier.toList(), later.toList()))
    // The deck and tool (and below, the zoom and step) in saved state, as small as they are: as they were, with the changes.
    var deck by rememberSaveable { mutableIntStateOf(firstDeck.takeIf { it in initial.decks } ?: SeatMap.MAIN) }
    var tool by rememberSaveable { mutableStateOf(Tool.SEATS) }
    // Seats picked, and the one tapped first (a second tap picks all between); the first cell tapped, the cells picked
    // for something new, the facility picked; the door picked, or the wall and cell tapped for a new one.
    var picked by remember { mutableStateOf(setOf<String>()) }
    var anchor by remember { mutableStateOf<String?>(null) }
    var first by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var cells by remember { mutableStateOf<SeatMap.Cells?>(null) }
    var facility by remember { mutableStateOf<Int?>(null) }
    var door by remember { mutableStateOf<SeatMap.Door?>(null) }
    var doorAt by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
    // Why the last change couldn't be made: until the next tap or change, or for a few seconds (from each one, the same
    // again too: they are counted).
    var refusal by remember { mutableStateOf<String?>(null) }
    var refusals by remember { mutableIntStateOf(0) }
    LaunchedEffect(refusals) {
        if (refusal != null) {
            delay(REFUSAL_SHOWN)
            refusal = null
        }
    }
    // Where the focus goes when what had it in the panel below the drawing goes away with what the panel shows (a seat
    // unpicked, by Back too; another tool or deck; a button giving way to others): the panel itself ([parking]), which
    // takes it only then and keeps it until it is moved (Tab, the arrows, a tap), Enter doing nothing there. Dropped
    // instead, the focus would go on to the screen's first button (Cancel) with a hardware keyboard, for its next Enter to
    // ask whether to discard the changes.
    val parking = remember { FocusRequester() }
    var parked by remember { mutableStateOf(false) }
    var inPanel by remember { mutableStateOf(false) }
    fun park() {
        if (!inPanel) return
        parked = true
        parking.requestFocus()
    }
    fun unpick() {
        park()
        picked = emptySet()
        anchor = null
        first = null
        cells = null
        facility = null
        door = null
        doorAt = null
    }
    fun edit(next: SeatMap?, why: String = "There's no room for that: something stands there, or it would reach past the walls.") {
        if (next == null) {
            refusal = why
            refusals++
            return
        }
        refusal = null
        if (next == map) return
        earlier.add(map)
        if (earlier.size > UNDO_STEPS) earlier.removeAt(0)
        later.clear()
        map = next
        keep()
    }
    val d = map.deck(deck) ?: SeatMap.Deck()
    fun editDeck(next: SeatMap.Deck?, why: String = "There's no room for that: something stands there, or it would reach past the walls.") =
        edit(next?.let { map.withDeck(deck, it) }, why)
    fun undo() {
        val back = earlier.removeLastOrNull() ?: return
        later.add(map)
        map = back
        keep()
        unpick()
        refusal = null
    }
    fun redo() {
        val again = later.removeLastOrNull() ?: return
        earlier.add(map)
        map = again
        keep()
        unpick()
        refusal = null
    }
    if (deck !in map.decks) deck = SeatMap.MAIN
    var close by rememberSaveable { mutableStateOf(false) }
    // How far a step of the arrows and steppers goes, in cm; taps on cells snap to it.
    var step by rememberSaveable { mutableIntStateOf(10) }
    var discarding by remember { mutableStateOf(false) }
    var unsaved by remember { mutableStateOf<String?>(null) }
    // Left without saving: the changes held for this editing are forgotten.
    fun quit() {
        SeatMapDrafts.drop(draftKey)
        onClose()
    }
    fun leave() {
        if (map != initial) discarding = true else quit()
    }
    BackHandler(onBack = ::leave)
    // Back with something picked unpicks it first; the next Back leaves.
    BackHandler(enabled = picked.isNotEmpty() || first != null || cells != null || facility != null || door != null || doorAt != null) {
        unpick()
        refusal = null
    }
    val colors = MaterialTheme.colorScheme
    val palette = seatPalette()
    // Room for every label of a deck (each letter, row number and sign), so none is measured again each time it's drawn.
    val text = rememberTextMeasurer(cacheSize = 256)
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val type = map.typeCode.ifBlank { a.typeCode }
    // [change] made, the panel takes the focus from what had it there when it then shows something else ([panelKind]).
    fun keepingFocus(change: () -> Unit) {
        if (!inPanel) return change()
        fun kind() = panelKind(map, deck, tool, type, picked, first, cells, facility, door, doorAt)
        val before = kind()
        change()
        if (kind() != before) park()
    }
    val mineIds = remember(mine) { mine.map { it.id }.toSet() }
    val labels = remember(d) { d.seats.mapTo(HashSet()) { it.label } }
    picked = picked.filter { it in labels }.toSet()
    if (facility != null && facility !in d.facilities.indices) facility = null

    fun tap(plan: SeatPlan, x: Float, y: Float) {
        refusal = null
        val cell = plan.cellAt(x, y)?.let { (cx, cy) -> (cx / step * step) to (cy / step * step) }
        when (tool) {
            Tool.SEATS -> {
                val s = plan.seatAt(x, y)?.seat
                val start = anchor?.let { id -> d.seats.firstOrNull { it.label == id } }
                when {
                    s == null -> {
                        picked = emptySet()
                        anchor = null
                        first = cell
                    }
                    s.label in picked && picked.size > 1 -> {
                        picked = picked - s.label
                        anchor = null
                    }
                    s.label in picked -> {
                        picked = emptySet()
                        anchor = null
                    }
                    start != null && picked == setOf(start.label) -> {
                        picked = SeatEdits.between(d, start, s)
                        anchor = null
                    }
                    else -> {
                        picked = setOf(s.label)
                        anchor = s.label
                        first = null
                    }
                }
            }
            Tool.FACILITIES -> {
                val f = plan.facilityAt(x, y)
                val c = cell ?: return
                val from = first
                when {
                    f != null && from == null && (cells == null || facility != f) -> {
                        facility = f
                        cells = null
                    }
                    from == null -> {
                        first = c
                        cells = SeatMap.Cells(c.first, c.second, step, step).let { b -> b.copy(w = minOf(b.w, d.width - b.x), h = minOf(b.h, d.length - b.y)) }
                    }
                    else -> {
                        cells = SeatEdits.box(from, c).let { b ->
                            // To the far side of the cell tapped last, a step on.
                            b.copy(w = minOf(b.w - 1 + step, d.width - b.x), h = minOf(b.h - 1 + step, d.length - b.y))
                        }
                        first = null
                    }
                }
            }
            Tool.DOORS -> {
                val cy = floor((y - plan.nose) / SeatMap.CELL).toInt() / step * step
                if (cy !in 0 until d.length) return
                val right = x > plan.fx + plan.fw / 2f
                door = d.doors.firstOrNull { it.right == right && cy >= it.y && cy < it.y + it.h }
                doorAt = right to cy
            }
            else -> Unit
        }
    }

    Scaffold(
        topBar = {
            SeatMapTopBar(
                // The name on top, its airline first below: both stay in sight beside the buttons.
                map.name.ifBlank { title.ifBlank { "Seat map" } },
                listOfNotNull(map.airline.takeIf { it.isNotBlank() }, if (map.total > 0) "${count(map.total, "seat")} · ${map.seatsText}" else "No seats yet").joinToString(" · "),
                navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.Default.Close, contentDescription = "Cancel") } },
                actions = {
                    IconButton(onClick = ::undo, enabled = earlier.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo") }
                    IconButton(onClick = ::redo, enabled = later.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo") }
                    Button(
                        onClick = {
                            val why = map.problem()
                            if (why == null) {
                                SeatMapDrafts.drop(draftKey)
                                onSave(map.normalized())
                            } else {
                                unsaved = why
                            }
                        },
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text("Save") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (map.decks.size > 1) {
                        for (k in map.decks) FilterChip(selected = k == deck, onClick = { deck = k; unpick(); refusal = null }, label = { Text(SeatMap.DECK_NAMES.getValue(k)) })
                    }
                    for (t in Tool.entries) FilterChip(selected = tool == t, onClick = { tool = t; unpick(); refusal = null }, label = { Text(t.label) })
                    if (map.upper == null) {
                        AssistChip(
                            onClick = {
                                val width = SeatMaps.cabinWidth(type, SeatMap.UPPER) ?: map.main.width
                                // As long as its type's upper cabin, else 8 m.
                                edit(map.copy(upper = SeatMap.Deck(width = width, length = SeatMaps.cabinLength(type, SeatMap.UPPER) ?: 800)))
                                deck = SeatMap.UPPER
                                tool = Tool.SEATS
                                unpick()
                            },
                            label = { Text("Upper deck") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        )
                    }
                }
                // Zooming beside the tools, not over the drawing, where it would hide the exit signs and the cabins' names
                // at its sides.
                IconButton(onClick = { close = false; refusal = null }, enabled = close) { Icon(Icons.Default.ZoomOut, contentDescription = "Zoom out") }
                IconButton(onClick = { close = true; refusal = null }, enabled = !close) { Icon(Icons.Default.ZoomIn, contentDescription = "Zoom in") }
            }
            BoxWithConstraints(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)).background(palette.background),
            ) {
                val room = maxWidth.value
                val (plan, scale) = remember(map, room, close, deck) { planFor(map, room, close, deck, type) }
                val current by rememberUpdatedState(plan)
                val focusY by rememberUpdatedState(
                    picked.firstOrNull()?.let { id -> d.seats.firstOrNull { it.label == id }?.y } ?: cells?.y ?: door?.y,
                )
                // Zooming keeps what is picked in sight; another deck starts at its nose.
                LaunchedEffect(close, deck) {
                    val top = focusY?.let { current.y(it) }
                    scroll.scrollTo(if (top == null) 0 else ((top - 40f) * scale * density).toInt().coerceAtLeast(0))
                }
                // The same marks while they are, so the drawing isn't drawn again for nothing.
                val marks = remember(mineIds, picked, facility, tool, cells, first, close, door) {
                    SeatPlanMarks(
                        mine = mineIds, picked = picked, facility = facility.takeIf { tool == Tool.FACILITIES },
                        cells = cells ?: first?.takeIf { tool == Tool.SEATS }?.let { SeatMap.Cells(it.first, it.second, 1, 1) },
                        grid = true, fine = close, door = door,
                    )
                }
                Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    SeatPlanCanvas(
                        plan, text, "The cabin from above, nose at the top, on a grid of cells; tap seats, cells or walls to pick them",
                        Modifier.align(Alignment.TopCenter).padding(vertical = 8.dp), scale = scale,
                        marks = marks,
                        onTap = { x, y -> keepingFocus { tap(current, x, y) } },
                    )
                }
                // Over the drawing, at its foot: the controls below don't move when it comes and goes, and it shows however
                // far the panel is scrolled; at its top instead when what is picked is in the lower half of what shows of
                // it, so as not to cover that. A tap puts it away.
                refusal?.let {
                    val span = pickedSpan(
                        d, picked, cells ?: first?.takeIf { tool == Tool.SEATS }?.let { c -> SeatMap.Cells(c.first, c.second, 1, 1) },
                        facility.takeIf { tool == Tool.FACILITIES }, door,
                    )
                    val middle = span?.let { plan.y(0) + (it.first + it.last + 1) / 2f * SeatMap.CELL }
                    val view = constraints.maxHeight
                    val low by remember(middle, scale, density, view) {
                        derivedStateOf { middle != null && (8f + middle * scale) * density - scroll.value > view / 2f }
                    }
                    Text(
                        it, fontSize = 13.sp, color = colors.onErrorContainer,
                        modifier = Modifier.align(if (low) Alignment.TopStart else Alignment.BottomStart).padding(10.dp)
                            .clip(RoundedCornerShape(12.dp)).background(colors.errorContainer)
                            .clickable(onClickLabel = "Dismiss") { refusal = null }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            Surface(
                Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = colors.surface, shadowElevation = 6.dp,
            ) {
                Column(
                    Modifier
                        // [parking]: the panel as a place for the focus, taken only when what had it here goes away.
                        .focusRequester(parking)
                        .onFocusChanged {
                            inPanel = it.hasFocus
                            if (!it.isFocused) parked = false
                        }
                        .focusProperties { canFocus = parked }
                        .focusTarget()
                        // Holding the focus itself, it keeps it: Enter and the like do nothing ([pressesFocused]), down or up.
                        .onPreviewKeyEvent { parked && pressesFocused(it.key) }
                        .heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Only while there is something to step: not for a wing, nose or tail that isn't drawn.
                    if (remember(tool, map, deck, type) { stepsMatter(tool, map, deck, type) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Steps", fontSize = 13.sp, color = colors.onSurfaceVariant)
                            for (s in listOf(1, 10)) FilterChip(selected = step == s, onClick = { step = s; refusal = null }, label = { Text("$s cm") })
                        }
                    }
                    when (tool) {
                        Tool.SEATS -> if (picked.isEmpty()) {
                            Text(
                                "Tap a seat to pick it, then another to pick all the seats between the two. Tap an empty cell to add rows there.",
                                fontSize = 13.sp, color = colors.secondary,
                            )
                            AddRowsPanel(map, deck, a.typeCode, first?.second, step, onOpen = { park() }) { r, at ->
                                keepingFocus {
                                    val done = SeatEdits.addRows(map, deck, r, at, type)
                                    edit(done?.first, "Those rows can't go there: a seat number is taken, something stands where they would, or they would reach past the walls.")
                                    if (done != null) {
                                        picked = done.second
                                        first = null
                                    }
                                }
                            }
                        } else {
                            PickedSeatsPanel(
                                map, deck, type, picked, mine, palette, step,
                                onDeck = { next, why -> keepingFocus { editDeck(next, why) } },
                                onMap = { next, why -> keepingFocus { edit(next, why) } },
                                onPick = { keepingFocus { picked = it; anchor = null } },
                            )
                        }
                        Tool.FACILITIES -> FacilitiesPanel(
                            d, cells, facility, palette, step,
                            onDeck = { next, why -> keepingFocus { editDeck(next, why) } },
                            onAdded = { index -> keepingFocus { facility = index; cells = null; first = null } },
                            onClear = { unpick() },
                        )
                        Tool.DOORS -> DoorsPanel(d, door, doorAt, step) { next, picked -> keepingFocus { editDeck(next); if (next != null) door = picked } }
                        Tool.SIZE -> SizePanel(map, deck, type, step) { next, why ->
                            keepingFocus {
                                edit(next, why)
                                if (deck !in (next ?: map).decks) deck = SeatMap.MAIN
                            }
                        }
                        Tool.WING -> WingPanel(map, deck, type, step) { keepingFocus { edit(it) } }
                        Tool.NOSE -> NosePanel(map, deck, type, step) { keepingFocus { edit(it) } }
                        Tool.TAIL -> TailPanel(map, deck, type, step) { keepingFocus { edit(it) } }
                    }
                }
            }
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard the changes?") },
            text = { Text(discardNote(initial)) },
            confirmButton = { TextButton(onClick = { discarding = false; quit() }) { Text("Discard") } },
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
 * − value +; [shown] in place of the value when given. With [onEnter], the value can be typed in too ([NumberField]),
 * kept within [range]; not when that range is empty (as for a wing's edge outside its deck), with nothing to keep to.
 */
@Composable
private fun Stepper(
    label: String,
    value: Int,
    onMinus: (() -> Unit)?,
    onPlus: (() -> Unit)?,
    modifier: Modifier = Modifier,
    less: String = "$label less",
    more: String = "$label more",
    shown: String? = null,
    range: IntRange? = null,
    onEnter: ((Int) -> Unit)? = null,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp).widthIn(min = LocalStepperLabel.current))
        IconButton(onClick = { onMinus?.invoke() }, enabled = onMinus != null, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Remove, contentDescription = less, modifier = Modifier.size(18.dp))
        }
        if (onEnter != null && range != null && !range.isEmpty()) NumberField(shown ?: value.toString(), label, range, onEnter)
        else Text(shown ?: value.toString(), fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.widthIn(min = 30.dp), textAlign = TextAlign.Center)
        IconButton(onClick = { onPlus?.invoke() }, enabled = onPlus != null, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.Add, contentDescription = more, modifier = Modifier.size(18.dp))
        }
    }
}

/** How wide a [Stepper]'s label is at least: among others ([Steppers]), as the widest of theirs. */
private val LocalStepperLabel = compositionLocalOf { 0.dp }

/**
 * [Stepper]s labelled [labels], one under another (side by side where there is room), each label as wide as the widest,
 * so that their − and + line up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Steppers(vararg labels: String, content: @Composable () -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 13.sp)
    val widest = labels.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0
    CompositionLocalProvider(LocalStepperLabel provides with(LocalDensity.current) { widest.toDp() }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}

/**
 * [shown] in a field a whole number can be typed into: tapped, it empties, [shown] faint in it until something is typed;
 * the number is taken, kept within [range], when the keyboard's Enter is pressed, and the field left; leaving the field
 * otherwise, or what isn't a number, shows [shown] again.
 */
@Composable
private fun NumberField(shown: String, label: String, range: IntRange, onEnter: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Where the focus goes from the field on Enter: around it ([parking]), which takes it only then. Cleared instead, the
    // focus would go on to the screen's first button (the editor's Cancel) with a hardware keyboard, for its next Enter.
    val parking = remember { FocusRequester() }
    var parked by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val signed = range.first < 0
    fun take() {
        // An empty range has no number to keep to (coerceIn would throw).
        typed.toIntOrNull()?.takeIf { !range.isEmpty() }?.let { onEnter(it.coerceIn(range)) }
        parked = true
        parking.requestFocus()
    }
    BasicTextField(
        value = if (focused) typed else shown,
        onValueChange = { v -> if (focused) typed = v.filterIndexed { i, c -> c.isDigit() || (signed && c == '-' && i == 0) }.take(6) },
        singleLine = true,
        textStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, color = colors.onSurface),
        // Signed numbers on the phone pad, which has a minus.
        keyboardOptions = KeyboardOptions(keyboardType = if (signed) KeyboardType.Phone else KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { take() }),
        cursorBrush = SolidColor(colors.primary),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (focused && typed.isEmpty()) {
                    Text(shown, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = colors.onSurfaceVariant.copy(alpha = 0.5f), textAlign = TextAlign.Center)
                }
                inner()
            }
        },
        modifier = Modifier
            // [parking]: a focus around the field's own, taken only on Enter; keys and taps go on to the field.
            .focusRequester(parking)
            .onFocusChanged { if (!it.isFocused) parked = false }
            .focusProperties { canFocus = parked }
            .focusTarget()
            .width(60.dp)
            .background(colors.surfaceVariant, RoundedCornerShape(6.dp))
            .padding(vertical = 6.dp)
            .semantics { contentDescription = label }
            // A hardware keyboard's Enter: taken when let go of, so that it doesn't go on to whatever has the focus next;
            // around the field ([parking]), it and the like do nothing ([pressesFocused]).
            .onPreviewKeyEvent { e ->
                if (parked) pressesFocused(e.key)
                else if (e.key != Key.Enter && e.key != Key.NumPadEnter) false
                else {
                    if (e.type == KeyEventType.KeyUp) take()
                    true
                }
            }
            .onFocusChanged { f ->
                if (f.isFocused != focused) {
                    focused = f.isFocused
                    typed = ""
                }
            },
    )
}

private val CABIN_SHORT = listOf('F' to "First", 'C' to "Business", 'W' to "Premium", 'Y' to "Economy")

@Composable
private fun PanelAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 15.sp, color = tint)
    }
}

/**
 * Rows to add: their cabin, seats across (a usual layout, or the letters typed), first row number and how many (no row
 * 13 unless asked), each seat's cells and the aisles'; from the cell tapped ([at], front to back), else behind all there is.
 * [onOpen] comes first when its button opens it, giving way to all that.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddRowsPanel(map: SeatMap, deck: Int, aircraftType: String, at: Int?, step: Int, onOpen: () -> Unit, onAdd: (SeatEdits.Rows, Int?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: SeatMap.Deck()
    var open by remember { mutableStateOf(false) }
    if (!open && at == null) {
        Button(onClick = { onOpen(); open = true }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Add rows", modifier = Modifier.padding(start = 8.dp))
        }
        return
    }
    // As the cabin at the back: its fullest row's letters.
    val last = d.seats.maxByOrNull { it.y }
    val fullest = d.seats.filter { it.cabin == last?.cabin }.groupBy { it.row }.maxByOrNull { it.value.size }?.key
    var cabin by remember(deck) { mutableStateOf(last?.cabin ?: 'Y') }
    var letters by remember(deck) { mutableStateOf(fullest?.let { lettersOf(d, it) } ?: SeatMaps.usual(aircraftType).economy) }
    val next = (map.seats.maxOfOrNull { it.row } ?: 0) + 1
    var firstRow by remember(map.seats.size) { mutableIntStateOf(next) }
    var rows by remember { mutableIntStateOf(5) }
    var w by remember(cabin) { mutableIntStateOf(SeatMap.footprint(cabin).first) }
    var h by remember(cabin) { mutableIntStateOf(SeatMap.footprint(cabin).second) }
    var aisle by remember { mutableIntStateOf(SeatMap.AISLE) }
    var skip13 by remember { mutableStateOf(true) }
    Text("Add rows", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((c, label) in CABIN_SHORT) FilterChip(selected = cabin == c, onClick = { cabin = c }, label = { Text(label) })
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (l in SeatMap.LAYOUTS) {
            val layout = l.split(' ').joinToString("-") { it.length.toString() }
            FilterChip(selected = letters == l, onClick = { letters = l }, label = { Text(layout) })
        }
    }
    val problem = SeatMap.lettersProblem(letters)
    OutlinedTextField(
        value = letters, onValueChange = { letters = it.uppercase(Locale.ROOT).take(20) }, singleLine = true,
        label = { Text("Seat letters") }, isError = problem != null,
        supportingText = { Text(problem ?: "As on the boarding pass, a space for each aisle") },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth(),
    )
    Steppers("From row", "Rows", "Seat width, cm", "Row pitch, cm", "Aisle, cm") {
        Stepper("From row", firstRow, onMinus = if (firstRow > 1) ({ firstRow-- }) else null, onPlus = if (firstRow < SeatMap.MAX_ROW) ({ firstRow++ }) else null, range = 1..SeatMap.MAX_ROW, onEnter = { firstRow = it })
        Stepper("Rows", rows, onMinus = if (rows > 1) ({ rows-- }) else null, onPlus = if (rows < 99) ({ rows++ }) else null, range = 1..99, onEnter = { rows = it })
        Stepper("Seat width, cm", w, onMinus = if (w > step) ({ w -= step }) else null, onPlus = if (w + step <= SeatMap.MAX_SEAT) ({ w += step }) else null, range = 1..SeatMap.MAX_SEAT, onEnter = { w = it })
        Stepper("Row pitch, cm", h, onMinus = if (h > step) ({ h -= step }) else null, onPlus = if (h + step <= SeatMap.MAX_SEAT) ({ h += step }) else null, range = 1..SeatMap.MAX_SEAT, onEnter = { h = it })
        Stepper("Aisle, cm", aisle, onMinus = if (aisle > step) ({ aisle -= step }) else null, onPlus = if (aisle + step <= 200) ({ aisle += step }) else null, range = 1..200, onEnter = { aisle = it })
    }
    FilterChip(selected = skip13, onClick = { skip13 = !skip13 }, label = { Text("No row 13") })
    Text(
        if (at != null) "From the cell tapped${amongRows(d, at).let { if (it.isEmpty()) "" else ", $it" }}." else "Behind all there is on this deck.",
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    Button(onClick = { onAdd(SeatEdits.Rows(cabin, letters, firstRow, rows, w, h, aisle, skip13), at) }, enabled = problem == null) {
        Text("Add ${count(rows, "row")}")
    }
}

/**
 * The seats picked: what one is like, or how many and which rows; moving them a cell at a time, their cabin, cells,
 * angle, facing and marks; their row numbers (and one's letter); picking their whole rows or cabin; copying them behind;
 * taking them away. The walls they keep within are drawn as the [type]'s.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickedSeatsPanel(
    map: SeatMap,
    deck: Int,
    type: String,
    picked: Set<String>,
    mine: List<MySeat>,
    palette: SeatPalette,
    step: Int,
    onDeck: (SeatMap.Deck?, String) -> Unit,
    onMap: (SeatMap?, String) -> Unit,
    onPick: (Set<String>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: return
    val seats = d.seats.filter { it.label in picked }
    if (seats.isEmpty()) return
    val one = seats.singleOrNull()
    val noRoom = "There's no room for that: something stands there, or it would reach past the walls."
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val s = seats.first()
        val own = one?.let { o -> mine.firstOrNull { it.id == o.label } }
        val paint = if (own != null) palette.mine else palette.cabins[s.cabin] ?: palette.cabins.getValue('Y')
        Box(Modifier.size(56.dp, 40.dp).clip(RoundedCornerShape(10.dp)).background(paint.fill), contentAlignment = Alignment.Center) {
            Text(one?.label ?: "${seats.size}", fontFamily = FontFamily.Monospace, fontSize = 16.sp, color = paint.ink)
        }
        Column(Modifier.weight(1f)) {
            if (one != null) {
                Text(map.describe(one.row, one.letter) ?: one.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                own?.let { Text("My seat on " + it.flight.flightNumber.ifBlank { Format.date(it.flight.flightDate) }, fontSize = 13.sp, color = colors.onSurfaceVariant) }
            } else {
                val rows = seats.map { it.row }.distinct().sorted()
                Text(count(seats.size, "seat"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(if (rows.size == 1) "Row ${rows.single()}" else "Rows ${rows.first()}–${rows.last()}", fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
    }
    // A cell at a time.
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Move", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
        IconButton(onClick = { onDeck(SeatEdits.moved(d, picked, -step, 0, deck, type), noRoom) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Move left") }
        IconButton(onClick = { onDeck(SeatEdits.moved(d, picked, 0, -step, deck, type), noRoom) }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move forward") }
        IconButton(onClick = { onDeck(SeatEdits.moved(d, picked, 0, step, deck, type), noRoom) }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move back") }
        IconButton(onClick = { onDeck(SeatEdits.moved(d, picked, step, 0, deck, type), noRoom) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Move right") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((c, label) in CABIN_SHORT) {
            FilterChip(selected = seats.all { it.cabin == c }, onClick = { onDeck(SeatEdits.changed(d, picked) { it.copy(cabin = c) }, "") }, label = { Text(label) })
        }
    }
    val s = seats.first()
    Steppers("Width, cm", "Length, cm", "Turned, °", "Row numbers") {
        val sameW = seats.all { it.w == s.w }
        val sameH = seats.all { it.h == s.h }
        Stepper(
            "Width, cm", s.w, shown = if (sameW) null else "–",
            onMinus = if (s.w > step) ({ onDeck(SeatEdits.resized(d, picked, s.w - step, null, deck, type), noRoom) }) else null,
            onPlus = { onDeck(SeatEdits.resized(d, picked, s.w + step, null, deck, type), noRoom) },
            less = "Narrower", more = "Wider",
            range = 1..SeatMap.MAX_SEAT, onEnter = { onDeck(SeatEdits.resized(d, picked, it, null, deck, type), noRoom) },
        )
        Stepper(
            "Length, cm", s.h, shown = if (sameH) null else "–",
            onMinus = if (s.h > step) ({ onDeck(SeatEdits.resized(d, picked, null, s.h - step, deck, type), noRoom) }) else null,
            onPlus = { onDeck(SeatEdits.resized(d, picked, null, s.h + step, deck, type), noRoom) },
            less = "Shorter", more = "Longer",
            range = 1..SeatMap.MAX_SEAT, onEnter = { onDeck(SeatEdits.resized(d, picked, null, it, deck, type), noRoom) },
        )
        val sameA = seats.all { it.angle == s.angle }
        // Turned, a seat may come over another or a box, or into the walls: refused as a move would be.
        fun turn(angle: Int) = onDeck(SeatEdits.turned(d, picked, deck, type) { it.copy(angle = angle) }, noRoom)
        Stepper(
            "Turned, °", s.angle, shown = if (sameA) null else "–",
            onMinus = if (s.angle > -60) ({ turn((s.angle - 5).coerceAtLeast(-60)) }) else null,
            onPlus = if (s.angle < 60) ({ turn((s.angle + 5).coerceAtMost(60)) }) else null,
            less = "Turned less clockwise", more = "Turned more clockwise",
            range = -60..60, onEnter = { turn(it) },
        )
        val rows = seats.map { it.row }.distinct().sorted()
        // Renumbered, the seats stay picked (as what they are now), and so does this panel with the focus in it.
        fun renumber(by: Int) {
            val done = renumberedPicked(map, deck, picked, by)
            onMap(done?.first, "Those row numbers are taken by other seats.")
            if (done != null) onPick(done.second)
        }
        Stepper(
            "Row numbers", rows.first(), shown = if (rows.size == 1) null else "${rows.first()}–${rows.last()}",
            onMinus = if (rows.first() > 1) ({ renumber(-1) }) else null,
            onPlus = if (rows.last() < SeatMap.MAX_ROW) ({ renumber(1) }) else null,
            less = "Lower row numbers", more = "Higher row numbers",
            // A number typed is the first row's; the others keep their distance from it.
            range = 1..(SeatMap.MAX_ROW - (rows.last() - rows.first())),
            onEnter = { renumber(it - rows.first()) },
        )
    }
    if (one != null) {
        var letter by remember(one.label) { mutableStateOf(one.letter.toString()) }
        OutlinedTextField(
            value = letter, singleLine = true, label = { Text("Letter") }, modifier = Modifier.width(120.dp),
            onValueChange = { v ->
                letter = v.takeLast(1).uppercase(Locale.ROOT)
                letter.firstOrNull()?.takeIf { it in 'A'..'Z' && it != one.letter }?.let { l ->
                    // Relettered, the seat stays picked (as what it is now).
                    val next = SeatEdits.relettered(map, deck, one.label, l)
                    // Refused, the field shows the seat's letter again, as a number field shows its number.
                    if (next == null) letter = one.letter.toString()
                    onMap(next, "Seat ${one.row}$l is on the map already.")
                    if (next != null) onPick(setOf(SeatMap.seat(one.row, l)))
                }
            },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val back = seats.all { it.facesBack }
        // Turned round, a seat's solid part moves to the other end of its cells: checked as a turn.
        FilterChip(selected = back, onClick = { onDeck(SeatEdits.turned(d, picked, deck, type) { it.copy(facesBack = !back) }, noRoom) }, label = { Text("Faces backward") })
        for (m in SeatMap.Mark.entries) {
            val on = seats.all { m in it.marks }
            FilterChip(selected = on, onClick = { onDeck(SeatEdits.changed(d, picked) { it.copy(marks = if (on) it.marks - m else it.marks + m) }, "") }, label = { Text(m.label) })
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
    val rows = seats.map { it.row }.toSet()
    val whole = d.seats.filter { it.row in rows }.map { it.label }.toSet()
    if (whole != picked) PanelAction(Icons.Outlined.SelectAll, if (rows.size == 1) "Pick all of row ${rows.single()}" else "Pick all of their rows", colors.onSurface) { onPick(whole) }
    val cabins = seats.map { it.cabin }.toSet()
    val cabin = d.seats.filter { it.cabin in cabins }.map { it.label }.toSet()
    if (cabin != picked && cabin != whole) {
        PanelAction(Icons.Outlined.SelectAll, "Pick all of " + cabins.joinToString(" and ") { cabinWord(it) }, colors.onSurface) { onPick(cabin) }
    }
    PanelAction(Icons.Outlined.ContentCopy, "Copy behind them", colors.onSurface) {
        val done = SeatEdits.copiedBehind(map, deck, picked, type)
        onMap(done?.first, "There's no room behind them, or those row numbers are taken.")
        done?.let { onPick(it.second) }
    }
    PanelAction(Icons.Outlined.Delete, if (one != null) "Take the seat away" else "Take ${count(seats.size, "seat")} away", colors.error) {
        onDeck(SeatEdits.removed(d, picked), "")
        onPick(emptySet())
    }
}

/**
 * Lavatories, galleys and more: the [cells] picked made one of a kind (a partition or curtain along an edge of them), or
 * added to the facility picked when they join it; the facility picked ([facility]) made another kind or taken away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FacilitiesPanel(
    d: SeatMap.Deck,
    cells: SeatMap.Cells?,
    facility: Int?,
    palette: SeatPalette,
    step: Int,
    onDeck: (SeatMap.Deck?, String) -> Unit,
    onAdded: (Int) -> Unit,
    onClear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val f = facility?.let { d.facilities.getOrNull(it) }
    if (cells == null && f == null) {
        Text(
            "Tap a cell, then another, to pick the cells between them for a lavatory, galley or more. Tap what stands there to change it.",
            fontSize = 13.sp, color = colors.secondary,
        )
        return
    }
    if (f != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KindSwatch(f.kind, palette, 24.dp)
            Text(f.kind.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (cells == null) {
            Text("Pick cells next to it to make it bigger, or another kind for it:", fontSize = 13.sp, color = colors.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (k in SeatMap.Kind.entries.filter { it.thin == f.kind.thin }) {
                    FilterChip(
                        selected = k == f.kind, label = { Text(k.label) }, leadingIcon = { KindSwatch(k, palette, 18.dp) },
                        onClick = { onDeck(d.copy(facilities = d.facilities.mapIndexed { i, o -> if (i == facility) o.copy(kind = k) else o }), "") },
                    )
                }
            }
            val noRoom = "There's no room for that: something stands there, or it would reach past the walls."
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Move", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
                IconButton(onClick = { onDeck(SeatEdits.facilityMoved(d, facility, -step, 0), noRoom) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Move left") }
                IconButton(onClick = { onDeck(SeatEdits.facilityMoved(d, facility, 0, -step), noRoom) }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move forward") }
                IconButton(onClick = { onDeck(SeatEdits.facilityMoved(d, facility, 0, step), noRoom) }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move back") }
                IconButton(onClick = { onDeck(SeatEdits.facilityMoved(d, facility, step, 0), noRoom) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Move right") }
            }
            // One box: its size too, from its front left corner.
            f.boxes.singleOrNull()?.let { b ->
                Steppers("Width, cm", "Length, cm") {
                    if (b.w > 0) Stepper(
                        "Width, cm", b.w,
                        onMinus = if (b.w > step) ({ onDeck(SeatEdits.facilityResized(d, facility, b.w - step, b.h), noRoom) }) else null,
                        onPlus = { onDeck(SeatEdits.facilityResized(d, facility, b.w + step, b.h), noRoom) },
                        less = "Narrower", more = "Wider",
                        range = 1..d.width, onEnter = { onDeck(SeatEdits.facilityResized(d, facility, it, b.h), noRoom) },
                    )
                    if (b.h > 0) Stepper(
                        "Length, cm", b.h,
                        onMinus = if (b.h > step) ({ onDeck(SeatEdits.facilityResized(d, facility, b.w, b.h - step), noRoom) }) else null,
                        onPlus = { onDeck(SeatEdits.facilityResized(d, facility, b.w, b.h + step), noRoom) },
                        less = "Shorter", more = "Longer",
                        range = 1..d.length, onEnter = { onDeck(SeatEdits.facilityResized(d, facility, b.w, it), noRoom) },
                    )
                }
            }
            PanelAction(Icons.Outlined.Delete, "Take it away", colors.error) {
                onDeck(d.copy(facilities = d.facilities.filterIndexed { i, _ -> i != facility }), "")
                onClear()
            }
            return
        }
    }
    val c = cells ?: return
    var kind by remember { mutableStateOf(f?.kind ?: SeatMap.Kind.LAVATORY) }
    var edge by remember(c) { mutableStateOf(if (c.w >= c.h) Edge.FRONT else Edge.LEFT) }
    Text(
        "${c.w} × ${c.h} cm, ${whereAt(d, c.y)}", fontSize = 15.sp, fontWeight = FontWeight.Medium,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (k in SeatMap.Kind.entries) {
            FilterChip(selected = k == kind, onClick = { kind = k }, label = { Text(k.label) }, leadingIcon = { KindSwatch(k, palette, 18.dp) })
        }
    }
    if (kind.thin) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in Edge.entries) FilterChip(selected = e == edge, onClick = { edge = e }, label = { Text(e.label) })
        }
    }
    val shape = if (kind.thin) edge.of(c) else c
    val joins = f != null && f.kind == kind && SeatEdits.withBox(d, facility, shape) != null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            if (joins) {
                onDeck(SeatEdits.withBox(d, facility, shape), "Something stands there already.")
                onAdded(facility)
            } else {
                val next = SeatEdits.withFacility(d, kind, shape)
                onDeck(next, "Something stands there already: pick empty cells.")
                if (next != null) onAdded(next.facilities.lastIndex)
            }
        }) { Text(if (joins) "Add to the ${f?.kind?.label?.lowercase(Locale.ROOT)}" else "Add ${kind.noun}") }
        TextButton(onClick = onClear) { Text("Clear") }
    }
}

/** Exit doors: the one picked ([door]) made longer or shorter, moved or taken away; else one added where [at] says (its wall and cell). */
@Composable
private fun DoorsPanel(d: SeatMap.Deck, door: SeatMap.Door?, at: Pair<Boolean, Int>?, step: Int, onDeck: (SeatMap.Deck?, SeatMap.Door?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (door == null) {
        if (at == null) {
            Text("Tap beside a wall to add an exit door there, or tap one to change it.", fontSize = 13.sp, color = colors.secondary)
            return
        }
        val (right, y) = at
        val new = SeatMap.Door(right, y, 80.coerceAtMost(d.length - y))
        Text("In the ${if (right) "right" else "left"} wall, ${whereAt(d, y)}", fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onDeck(d.copy(doors = d.doors + new), new) }) { Text("Add an exit door") }
            OutlinedButtonLike("In both walls") { onDeck(d.copy(doors = d.doors + new + new.copy(right = !right)), new) }
        }
        return
    }
    fun with(next: SeatMap.Door?) = onDeck(d.copy(doors = d.doors.map { if (it == door) next else it }.filterNotNull()), next)
    Text("Exit door in the ${if (door.right) "right" else "left"} wall, ${whereAt(d, door.y)}", fontSize = 15.sp, fontWeight = FontWeight.Medium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Stepper(
            "Length, cm", door.h,
            onMinus = if (door.h > step) ({ with(door.copy(h = door.h - step)) }) else null,
            onPlus = if (door.y + door.h + step <= d.length) ({ with(door.copy(h = door.h + step)) }) else null,
            less = "Shorter", more = "Longer",
            range = 1..(d.length - door.y), onEnter = { with(door.copy(h = it)) },
        )
        IconButton(onClick = { if (door.y >= step) with(door.copy(y = door.y - step)) }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move forward") }
        IconButton(onClick = { if (door.y + door.h + step <= d.length) with(door.copy(y = door.y + step)) }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move back") }
    }
    PanelAction(Icons.Outlined.Delete, "Take the door away", colors.error) { with(null) }
}

@Composable
private fun OutlinedButtonLike(label: String, onClick: () -> Unit) = TextButton(onClick = onClick) { Text(label) }

/**
 * The deck's size: the room between its walls and what stands on it at each side (on an empty deck, to its middle, both
 * opposite sides alike), a cell at a time, the walls drawn as the [type]'s, the deck no longer than its cabin
 * ([SeatEdits.withMargin]), a change it can't make handed on with why ([sizeRefusal]); and taking an upper deck away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SizePanel(map: SeatMap, deck: Int, type: String, step: Int, onMap: (SeatMap?, String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: return
    val room = SeatEdits.margins(d)
    fun metres(cm: Int) = cm / 100f
    fun change(side: Int, by: Int) {
        val next = SeatEdits.withMargin(d, side, by, deck, type)
        onMap(next?.let { map.withDeck(deck, it) }, if (next == null) sizeRefusal(d, side, by, deck, type) else "")
    }
    Text("The cabin, ${metres(d.width)} m wide and ${metres(d.length)} m long", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(
        if (SeatEdits.bare(d)) "Nothing stands on the deck yet, so the room is to its middle, in cm; opposite sides change together:"
        else "The room between the walls and what stands on the deck, in cm:",
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    val labels = listOf("Room at the left", "Room at the right", "Room at the front", "Room at the back")
    Steppers(*labels.toTypedArray()) {
        labels.forEachIndexed { side, label ->
            Stepper(
                label, room[side],
                onMinus = if (room[side] > 0) ({ change(side, -minOf(step, room[side])) }) else null,
                onPlus = { change(side, step) },
                range = 0..(if (side < 2) SeatMap.MAX_WIDTH else SeatMap.MAX_LENGTH),
                onEnter = { n -> if (n != room[side]) change(side, n - room[side]) },
            )
        }
    }
    if (deck == SeatMap.UPPER) PanelAction(Icons.Outlined.Delete, "Take the upper deck away", colors.error) { onMap(map.copy(upper = null), "") }
}

/**
 * Why [d]'s room at [side] can't change by [by] cells ([SeatEdits.withMargin]), [d] being [deck] of a [type]: the cabin
 * it would make too narrow, too wide, too short or too long (longer than its type's when that is known), else what
 * stands on the deck (or the walls where they come in) in the way.
 */
internal fun sizeRefusal(d: SeatMap.Deck, side: Int, by: Int, deck: Int, type: String): String {
    val after = SeatEdits.grownAt(d, side, by)
    return when {
        after.width < SeatMap.MIN_SIZE -> "The cabin can't be narrower than ${SeatMap.MIN_SIZE}${Format.UNIT_SPACE}cm."
        after.width > SeatMap.MAX_WIDTH -> "The cabin can't be wider than ${meters(SeatMap.MAX_WIDTH)}."
        after.length < SeatMap.MIN_SIZE -> "The cabin can't be shorter than ${SeatMap.MIN_SIZE}${Format.UNIT_SPACE}cm."
        after.length > SeatMap.MAX_LENGTH -> "The cabin can't be longer than ${meters(SeatMap.MAX_LENGTH)}."
        after.length > SeatEdits.longest(d, deck, type) -> "That would make the cabin longer than the ${type.trim().uppercase(Locale.ROOT)}'s."
        else -> "That would cut into what stands on the deck."
    }
}

/** The cells the wing spans beside [deck], or none; and how its edges sweep, as its [type]'s or set. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WingPanel(map: SeatMap, deck: Int, type: String, step: Int, onMap: (SeatMap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: return
    val wing = d.wing
    fun set(range: IntRange?) = onMap(map.withDeck(deck, d.copy(wing = range)))
    Text(if (map.decks.size > 1) "Wing beside the ${SeatMap.DECK_NAMES.getValue(deck).lowercase(Locale.ROOT)}" else "Wing", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(
        if (wing == null) "Not drawn." else wingPlace(d, wing),
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    if (wing == null) {
        Button(onClick = { set(SeatMaps.usualWing(type, deck, d, (d.length / 3)..(d.length * 3 / 5))) }) { Text("Draw the wing") }
        return
    }
    Steppers(*WING_LABELS) {
        Stepper(
            "Front edge, cm", wing.first,
            onMinus = if (wing.first >= step) ({ set((wing.first - step)..wing.last) }) else null,
            onPlus = if (wing.first + step <= wing.last) ({ set((wing.first + step)..wing.last) }) else null,
            less = "Front edge further forward", more = "Front edge further back",
            range = 0..wing.last, onEnter = { set(it..wing.last) },
        )
        Stepper(
            "Back edge, cm", wing.last + 1,
            onMinus = if (wing.last - step >= wing.first) ({ set(wing.first..(wing.last - step)) }) else null,
            onPlus = if (wing.last + step < d.length) ({ set(wing.first..(wing.last + step)) }) else null,
            less = "Back edge further forward", more = "Back edge further back",
            range = (wing.first + 1)..d.length, onEnter = { set(wing.first..(it - 1)) },
        )
    }
    // Its edges' sweep, in whole degrees: its type's until changed.
    val usual = SeatMaps.shapeOf(type)?.wing ?: SeatMaps.USUAL_WING
    val shape = map.wingShape ?: usual
    fun shape(s: SeatMap.WingShape) = onMap(map.copy(wingShape = s.normalized()))
    Text(
        when {
            map.wingShape != null -> "Its edges as set here."
            SeatMaps.shapeOf(type) != null -> "Its edges as ${withArticle(type.uppercase(Locale.ROOT))}'s."
            else -> "Its edges as most airliners': swept back, the trailing edge square to the fuselage."
        },
        fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
    )
    Steppers(*WING_LABELS) {
        Stepper(
            "Leading edge swept back, °", shape.sweep.toInt(),
            onMinus = if (shape.sweep > -10f) ({ shape(shape.copy(sweep = shape.sweep.toInt() - 1f)) }) else null,
            onPlus = if (shape.sweep < 60f) ({ shape(shape.copy(sweep = shape.sweep.toInt() + 1f)) }) else null,
            less = "Leading edge swept back less", more = "Leading edge swept back more",
            range = -10..60, onEnter = { shape(shape.copy(sweep = it.toFloat())) },
        )
        Stepper(
            "Trailing edge swept back, °", shape.trailing.toInt(),
            onMinus = if (shape.trailing > -30f) ({ shape(shape.copy(trailing = shape.trailing.toInt() - 1f)) }) else null,
            onPlus = if (shape.trailing < 45f) ({ shape(shape.copy(trailing = shape.trailing.toInt() + 1f)) }) else null,
            less = "Trailing edge swept back less", more = "Trailing edge swept back more",
            range = -30..45, onEnter = { shape(shape.copy(trailing = it.toFloat())) },
        )
    }
    Row {
        if (map.wingShape != null) TextButton(onClick = { onMap(map.copy(wingShape = null)) }) { Text(if (SeatMaps.shapeOf(type) != null) "As its type's" else "As most airliners'") }
        TextButton(onClick = { set(null) }) { Text("Take the wing away") }
    }
}

/** The wing panel's steppers' labels: both groups of them line up together. */
private val WING_LABELS = arrayOf("Front edge, cm", "Back edge, cm", "Leading edge swept back, °", "Trailing edge swept back, °")

/**
 * How [deck]'s cabin's front is in the nose: as its [type]'s until set, from a width at the front to the full width
 * from a cell on; or straight walls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NosePanel(map: SeatMap, deck: Int, type: String, step: Int, onMap: (SeatMap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: return
    val own = d.nose
    val plan = remember(map, deck, type) { wallsOf(map, deck, type) }
    fun set(n: SeatMap.Nose?) = onMap(map.withDeck(deck, d.copy(nose = n)))
    val shape = SeatMaps.shapeOf(type).let { if (deck == SeatMap.MAIN) it else it?.upper }
    val typed = shape != null && shape.noseWidth < 1f && shape.noseLength > 0f
    Text(if (map.decks.size > 1) "Nose of the ${SeatMap.DECK_NAMES.getValue(deck).lowercase(Locale.ROOT)}" else "Nose", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    // What is drawn now: its own, else its type's.
    val end = plan.noseEnd
    val to = own?.to ?: end?.let { ((it - plan.nose) / SeatMap.CELL).roundToInt().coerceIn(1, d.length - 1) }
    val width = own?.width ?: if (end != null) 1f - 2f * plan.inset(plan.nose) / plan.fw else 1f
    val percent = (width * 100).roundToInt()
    val where = to?.let { amongRows(d, it) }?.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()
    Text(
        when {
            end == null || to == null -> "The walls run straight from the front."
            own == null -> "In the nose as ${withArticle(type.uppercase(Locale.ROOT))}'s: $percent${Format.UNIT_SPACE}% of its width at the front, the full width from ${meters(to)} back$where."
            else -> "In the nose: $percent${Format.UNIT_SPACE}% of its width at the front, the full width from ${meters(to)} back$where."
        },
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    if (end == null || to == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { set(SeatMap.Nose(minOf(300, d.length - 1), 0.8f)) }) { Text("Narrow it") }
            if (own != null && typed) TextButton(onClick = { set(null) }) { Text("As its type's") }
        }
        return
    }
    Steppers("Full width from, cm", "Width at the front, %") {
        Stepper(
            "Full width from, cm", to,
            onMinus = if (to - step >= 1) ({ set(SeatMap.Nose(to - step, width)) }) else null,
            onPlus = if (to + step < d.length) ({ set(SeatMap.Nose(to + step, width)) }) else null,
            less = "Full width further forward", more = "Full width further back",
            range = 1..(d.length - 1), onEnter = { set(SeatMap.Nose(it, width)) },
        )
        Stepper(
            "Width at the front, %", percent,
            onMinus = if (percent > 30) ({ set(SeatMap.Nose(to, (percent - 1) / 100f)) }) else null,
            onPlus = if (percent < 100) ({ set(SeatMap.Nose(to, (percent + 1) / 100f)) }) else null,
            less = "Narrower at the front", more = "Wider at the front",
            range = 30..100, onEnter = { set(SeatMap.Nose(to, it / 100f)) },
        )
    }
    Row {
        if (own != null && typed) TextButton(onClick = { set(null) }) { Text("As its type's") }
        // A type's nose is undone by a full width at the front; one of the map's own by taking it away.
        TextButton(onClick = { set(if (typed) SeatMap.Nose(1, 1f) else null) }) { Text("Straight walls") }
    }
}

/** Where [deck]'s cabin narrows into the tail: as its [type]'s until set, from a cell on to a width at the cabin's back; or straight walls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TailPanel(map: SeatMap, deck: Int, type: String, step: Int, onMap: (SeatMap) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val d = map.deck(deck) ?: return
    val own = d.tail
    val plan = remember(map, deck, type) { wallsOf(map, deck, type) }
    fun set(t: SeatMap.Taper?) = onMap(map.withDeck(deck, d.copy(tail = t)))
    val shape = SeatMaps.shapeOf(type)
    val typed = (if (deck == SeatMap.MAIN) shape else shape?.upper) != null
    Text(if (map.decks.size > 1) "Tail of the ${SeatMap.DECK_NAMES.getValue(deck).lowercase(Locale.ROOT)}" else "Tail", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    // What is drawn now: its own, else its type's.
    val top = plan.taperTop
    val from = own?.from ?: top?.let { ((it - plan.nose) / SeatMap.CELL).roundToInt().coerceIn(0, d.length - 1) }
    val width = own?.width ?: if (top != null) 1f - 2f * plan.inset(plan.cabinEnd) / plan.fw else 1f
    val where = from?.let { amongRows(d, it) }?.takeIf { it.isNotEmpty() }?.let { ", $it" }.orEmpty()
    Text(
        when {
            top == null || from == null -> "The walls run straight to the back."
            own == null -> "Narrowing as ${withArticle(type.uppercase(Locale.ROOT))}'s: from ${meters(from)} back$where, to ${(width * 100).roundToInt()}${Format.UNIT_SPACE}% of its width at the back."
            else -> "Narrowing from ${meters(from)} back$where, to ${(width * 100).roundToInt()}${Format.UNIT_SPACE}% of its width at the back."
        },
        fontSize = 13.sp, color = colors.onSurfaceVariant,
    )
    if (top == null || from == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { set(SeatMap.Taper(d.length * 4 / 5, 0.8f)) }) { Text("Narrow it") }
            if (own != null && typed) TextButton(onClick = { set(null) }) { Text("As its type's") }
        }
        return
    }
    val percent = (width * 100).roundToInt()
    Steppers("From, cm", "Width at the back, %") {
        Stepper(
            "From, cm", from,
            onMinus = if (from >= step) ({ set(SeatMap.Taper(from - step, width)) }) else null,
            onPlus = if (from + step < d.length - 1) ({ set(SeatMap.Taper(from + step, width)) }) else null,
            less = "Start further forward", more = "Start further back",
            range = 0..(d.length - 1), onEnter = { set(SeatMap.Taper(it, width)) },
        )
        Stepper(
            "Width at the back, %", percent,
            onMinus = if (percent > 30) ({ set(SeatMap.Taper(from, (percent - 1) / 100f)) }) else null,
            onPlus = if (percent < 100) ({ set(SeatMap.Taper(from, (percent + 1) / 100f)) }) else null,
            less = "Narrower at the back", more = "Wider at the back",
            range = 30..100, onEnter = { set(SeatMap.Taper(from, it / 100f)) },
        )
    }
    Row {
        if (own != null && typed) TextButton(onClick = { set(null) }) { Text("As its type's") }
        // A type's narrowing is undone by a taper to the full width; one of the map's own by taking it away.
        TextButton(onClick = { set(if (typed) SeatMap.Taper(d.length - 1, 1f) else null) }) { Text("Straight walls") }
    }
}

/** A type code with its article as the code is read out, letter by letter: "an A320", "a B738", "an MD-80". */
internal fun withArticle(code: String): String =
    (if (code.firstOrNull()?.uppercaseChar()?.let { it in "AEFHILMNORSX8" } == true) "an " else "a ") + code

/** Centimeters as meters in the user's number format, at most two decimals: "2.1 m" ("2,1 m"). */
private fun meters(cm: Int): String =
    java.text.NumberFormat.getNumberInstance(Format.numberLocale).apply { maximumFractionDigits = 2 }.format(cm / 100.0) + Format.UNIT_SPACE + "m"
