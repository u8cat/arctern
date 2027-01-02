package pl.u8cat.arctern.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.FlightTimes
import pl.u8cat.arctern.data.LandTravel
import pl.u8cat.arctern.util.Format
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A line of My Flights: a trip's card, or a land travel's row. */
internal sealed interface ListRow {
    /** When it is listed: a trip by its first flight's date, then its departure; a land travel by its date, then when it left. */
    val date: Long
    val time: Long

    /** Its key in the list: a trip's first flight's id; a land travel's id, marked as one. */
    val key: String

    data class Trip(val flights: List<Flight>) : ListRow {
        override val date: Long get() = flights.first().flightDate
        override val time: Long get() = FlightTimes.departureOrDate(flights.first())
        override val key: String get() = flights.first().id
    }

    data class Land(val travel: LandTravel) : ListRow {
        override val date: Long get() = travel.travelDate
        override val time: Long get() = travel.departureUtc
        override val key: String get() = "land-" + travel.id
    }
}

/**
 * A run of trips from one month (of their first flight's date): a month header and the cards under it, with the month's
 * land travels among them ([rows], in the list's order).
 */
internal data class MonthSection(val year: Int, val month: Int, val trips: List<List<Flight>>, val rows: List<ListRow> = trips.map { ListRow.Trip(it) }) {
    /** "March 2025"; [month] counts from 0. */
    val label: String get() = Month.of(month + 1).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " $year"

    val flights: Int get() = trips.sumOf { it.size }

    val landTravels: Int get() = rows.count { it is ListRow.Land }
}

/**
 * [trips] in their order (by date: the soonest first with [soonestFirst], else the latest), with [land] travels among
 * them by their date, then the time they left, as a trip goes by its first flight's date, then its departure; cut where
 * the month of a row's date changes.
 */
internal fun monthSections(trips: List<List<Flight>>, land: List<LandTravel> = emptyList(), soonestFirst: Boolean = false): List<MonthSection> {
    val out = mutableListOf<MonthSection>()
    var run = mutableListOf<ListRow>()
    var year = 0
    var month = -1
    fun close() {
        if (run.isNotEmpty()) out += MonthSection(year, month, run.filterIsInstance<ListRow.Trip>().map { it.flights }, run)
    }
    for (row in withLandTravels(trips, land, soonestFirst)) {
        val y = Format.year(row.date)
        val m = Format.month(row.date)
        if (y != year || m != month) {
            close()
            run = mutableListOf()
            year = y
            month = m
        }
        run += row
    }
    close()
    return out
}

/**
 * [trips], in their order by date, with [land] travels put among them in the same order ([ListRow.date], then
 * [ListRow.time]; the soonest first with [soonestFirst]): a trip stays before a land travel listed at the same moment.
 */
internal fun withLandTravels(trips: List<List<Flight>>, land: List<LandTravel>, soonestFirst: Boolean): List<ListRow> {
    val tripRows = trips.map { ListRow.Trip(it) }
    if (land.isEmpty()) return tripRows
    val order = compareBy<ListRow>({ it.date }, { it.time }).let { if (soonestFirst) it else it.reversed() }
    val landRows = land.map { ListRow.Land(it) }.sortedWith(order)
    val out = ArrayList<ListRow>(tripRows.size + landRows.size)
    var i = 0
    var j = 0
    while (i < tripRows.size || j < landRows.size) {
        val takeLand = i == tripRows.size || j < landRows.size && order.compare(landRows[j], tripRows[i]) < 0
        out += if (takeLand) landRows[j++] else tripRows[i++]
    }
    return out
}

/** A list long enough for the scrubber: [SCRUBBER_MIN_TRIPS] trips or more, over two years or more. */
internal const val SCRUBBER_MIN_TRIPS = 20

internal fun wantsScrubber(sections: List<MonthSection>): Boolean =
    sections.sumOf { it.trips.size } >= SCRUBBER_MIN_TRIPS && sections.map { it.year }.distinct().size >= 2

/** An item the list shows: its index, where its top is below the list's top, and its height, all in pixels. */
internal data class Shown(val index: Int, val offset: Int, val size: Int)

/** How far down the list is and how much of it is on screen, in items, each partly shown item counting in part. */
internal data class ListPlace(val scrolled: Float, val onScreen: Float)

/**
 * Where the list is, from its first item ([firstIndex], scrolled [firstScroll] pixels past the top), what it shows
 * ([shown]; a pinned month header comes before the first item and is left out) and where its content ends ([end]).
 * Each item takes its height plus the [spacing] after it, so both numbers change smoothly while the list scrolls,
 * however tall the items are: an item scrolling in adds to what is on screen bit by bit.
 */
internal fun listPlace(firstIndex: Int, firstScroll: Int, shown: List<Shown>, end: Int, spacing: Int): ListPlace {
    val first = shown.firstOrNull { it.index == firstIndex } ?: return ListPlace(firstIndex.toFloat(), 1f)
    fun part(top: Int, size: Int): Float {
        val slot = size + spacing
        return if (slot <= 0) 0f else (minOf(top + slot, end + spacing) - maxOf(top, 0)).coerceIn(0, slot).toFloat() / slot
    }
    val within = if (first.size + spacing <= 0) 0f else (firstScroll.toFloat() / (first.size + spacing)).coerceIn(0f, 1f)
    var onScreen = part(-firstScroll, first.size)
    for (item in shown) if (item.index > firstIndex) onScreen += part(item.offset, item.size)
    return ListPlace(firstIndex + within, onScreen)
}

/**
 * The list's items, each section being its header then its rows: how many, where each year starts, and how a place
 * on the scrubber's track maps to them. With [onScreen] items on screen, the track runs from the first item at the
 * top to the last full screen at the bottom.
 */
internal class ScrubMap(sections: List<MonthSection>) {
    val count: Int = sections.sumOf { 1 + it.rows.size }

    /** Each year with the index of its first header, in list order. */
    val years: List<Pair<Int, Int>>

    init {
        val starts = mutableListOf<Pair<Int, Int>>()
        var item = 0
        for (s in sections) {
            if (starts.none { it.first == s.year }) starts += s.year to item
            item += 1 + s.rows.size
        }
        years = starts
    }

    fun fractionOf(item: Float, onScreen: Float): Float = (item / lastFirst(onScreen)).coerceIn(0f, 1f)

    /** The year (index in [years]) whose part of the track holds [fraction]: the last one starting at or above it. */
    fun yearAt(fraction: Float, onScreen: Float): Int {
        var at = 0
        years.forEachIndexed { i, (_, item) -> if (fractionOf(item.toFloat(), onScreen) <= fraction + 1e-4f) at = i }
        return at
    }

    private fun lastFirst(onScreen: Float) = (count - onScreen).coerceAtLeast(1f)
}

/**
 * A month's header, kept at the top of the list while its rows scroll by; in a list with the [YearScrubber]
 * ([scrubbed]), its count clear of the scrubber's tab.
 */
@Composable
internal fun MonthHeader(section: MonthSection, scrubbed: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = 6.dp, bottom = 4.dp, end = if (scrubbed) TAB_CLEARANCE else 0.dp)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(section.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        // Its flights; a month of land travels alone, those.
        val (n, what) = if (section.flights == 0 && section.landTravels > 0) section.landTravels to "land travel" else section.flights to "flight"
        Text(
            if (n == 1) "1 $what" else "$n ${what}s",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val LINGER_MS = 1_500L
private val THUMB_HEIGHT = 52.dp
private val THUMB_WIDTH = 48.dp // the touch area; the tab drawn in it is narrower
private val TAB_WIDTH = 28.dp

/**
 * How far in from a list's end padding (16 dp) a month header's count keeps: clear of the scrubber's tab at the
 * screen's edge, by 4 dp.
 */
private val TAB_CLEARANCE = TAB_WIDTH - 16.dp + 4.dp

/**
 * A handle on the list's right edge, as in a photo gallery: shown while the list scrolls, where it stands on the track
 * is how far down the list is. Dragging it goes year by year: the list jumps to the top of the year the finger is
 * in, the handle stays at that year's mark until the finger passes the next one, the year shows in a bubble with
 * every year marked along the track, and each new year gives a tick of haptic feedback. It fades out [LINGER_MS]
 * after the list stops.
 */
@Composable
internal fun YearScrubber(state: LazyListState, sections: List<MonthSection>, modifier: Modifier = Modifier) {
    val map = remember(sections) { ScrubMap(sections) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) } // where the finger is on the track
    var snapped by remember { mutableIntStateOf(0) } // the year (index in map.years) the list is at while dragging
    var dragScreen by remember { mutableFloatStateOf(1f) } // items on screen when the drag began; keeps the marks still
    var shown by remember { mutableStateOf(false) }
    val moving = state.isScrollInProgress || dragging
    LaunchedEffect(moving) {
        if (moving) shown = true else {
            delay(LINGER_MS)
            shown = false
        }
    }
    val place by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            listPlace(
                firstIndex = state.firstVisibleItemIndex,
                firstScroll = state.firstVisibleItemScrollOffset,
                shown = info.visibleItemsInfo.map { Shown(it.index, it.offset, it.size) },
                end = info.viewportEndOffset - info.afterContentPadding,
                spacing = info.mainAxisItemSpacing,
            )
        }
    }
    val listFraction by remember(map) { derivedStateOf { map.fractionOf(place.scrolled, place.onScreen) } }
    if (map.years.isEmpty()) return
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val thumbPx = with(density) { THUMB_HEIGHT.toPx() }
        val trackPx = (constraints.maxHeight - thumbPx).coerceAtLeast(1f)
        // Read where the handle and the bubble are placed, not here: the list's place changes with every frame it
        // scrolls, and only their places follow it.
        fun fraction() = if (dragging) map.fractionOf(map.years[snapped].second.toFloat(), dragScreen) else listFraction
        AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                if (dragging) {
                    // Where each year starts; one too close to the one before is left out.
                    val gap = with(density) { 22.dp.toPx() }
                    val half = with(density) { 9.dp.toPx() }
                    var last = -gap
                    for ((y, item) in map.years) {
                        val at = map.fractionOf(item.toFloat(), dragScreen) * trackPx + thumbPx / 2
                        if (at - last < gap) continue
                        last = at
                        Text(
                            "$y",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = THUMB_WIDTH + 4.dp)
                                .offset { IntOffset(0, (at - half).roundToInt()) }
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        "${map.years[snapped].first}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = THUMB_WIDTH + 4.dp)
                            .offset { IntOffset(0, (fraction() * trackPx + thumbPx / 2 - 16.dp.toPx()).roundToInt()) }
                            .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(0, (fraction() * trackPx).roundToInt()) }
                        .size(width = THUMB_WIDTH, height = THUMB_HEIGHT)
                        .semantics { contentDescription = "Drag to go through the years" }
                        .pointerInput(map, trackPx) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    // The list goes to the top of the year it is in.
                                    dragScreen = place.onScreen
                                    dragFraction = listFraction
                                    snapped = map.yearAt(dragFraction, dragScreen)
                                    dragging = true
                                    scope.launch { state.scrollToItem(map.years[snapped].second) }
                                },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                            ) { change, dy ->
                                change.consume()
                                dragFraction = (dragFraction + dy / trackPx).coerceIn(0f, 1f)
                                val year = map.yearAt(dragFraction, dragScreen)
                                if (year != snapped) {
                                    snapped = year
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { state.scrollToItem(map.years[year].second) }
                                }
                            }
                        },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    // A tab on the screen's edge, with arrows up and down.
                    Box(
                        Modifier
                            .size(width = TAB_WIDTH, height = THUMB_HEIGHT)
                            .background(
                                if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                                RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.UnfoldMore,
                            contentDescription = null,
                            tint = if (dragging) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(start = 4.dp).size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
