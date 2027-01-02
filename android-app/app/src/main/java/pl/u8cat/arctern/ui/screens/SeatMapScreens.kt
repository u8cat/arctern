package pl.u8cat.arctern.ui.screens

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.graphics.Bitmap
import android.os.Build
import android.service.chooser.ChooserAction
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.AirlineSeatReclineNormal
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import pl.u8cat.arctern.R
import pl.u8cat.arctern.SaveCopyActivity
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.ReferenceData
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMapSummary
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.util.Backup
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.SeatMaps
import pl.u8cat.arctern.util.SeatPlan
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.ceil

/** A seat the user sat in on an aircraft: on [flight], [row] and [letter]. */
internal class MySeat(val flight: Flight, val row: Int, val letter: Char) {
    val id: String get() = SeatMap.seat(row, letter)
}

/** The seats the user sat in on aircraft [aircraftId], newest flight first; flights without a seat number left out. */
internal fun mySeats(flights: List<Flight>, aircraftId: Long): List<MySeat> =
    flights.filter { it.aircraftId == aircraftId }.sortedByDescending { it.flightDate }
        .mapNotNull { f -> SeatMap.parseSeat(f.seatNumber)?.let { (r, l) -> MySeat(f, r, l) } }

/** No deck picked yet: a seat map's view ([SeatMapViewScreen]) shows the deck it opens on ([deckShown]). */
internal const val NO_DECK = -1

/**
 * The deck a seat map's view shows: the one [picked] on it while the map has it; else (none picked yet: [NO_DECK]) a
 * double-decker opens on the deck of the user's latest seat on it ([yours], newest first), else on the main deck.
 */
internal fun deckShown(map: SeatMap, picked: Int, yours: List<MySeat>): Int =
    picked.takeIf { it in map.decks } ?: yours.firstOrNull()?.let { map.find(it.row, it.letter)?.first } ?: map.decks.firstOrNull() ?: SeatMap.MAIN

/** "N123AB · Example Air · Airbus A320-214"; without the airline when it is [named] (case aside). */
internal fun aircraftLine(a: Aircraft, named: String = ""): String =
    listOf(a.registration, a.airline.ifBlank { a.airlineCode }.takeUnless { it.trim().equals(named.trim(), ignoreCase = true) }.orEmpty(), a.model.ifBlank { a.typeCode })
        .filter { it.isNotBlank() }.joinToString(" · ")

/** "Example Air A320", or the registration when neither is known. */
private fun aircraftKind(a: Aircraft): String =
    listOf(a.airline.ifBlank { a.airlineCode }, a.typeCode.ifBlank { a.model }).filter { it.isNotBlank() }.joinToString(" ").ifBlank { a.registration }

/** The seat map's top bar: [title] over [subtitle]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeatMapTopBar(title: String, subtitle: String, navigationIcon: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            // A map's name can be long ("Air China Inner Mongolia 73H-2"): as large as it fits on its line, else on two
            // small ones. What is below it ("Singapore Airlines · 9V-SMQ · A359") goes on to a second line. Only then (or
            // with no room left below) are they cut with an ellipsis.
            BoxWithConstraints {
                val measurer = rememberTextMeasurer()
                val room = Constraints(maxWidth = constraints.maxWidth)
                val sizes = with(MaterialTheme.typography) { listOf(titleLarge, titleMedium, titleSmall) }.map { it.copy(fontWeight = FontWeight.Bold) }
                val style = sizes.firstOrNull { !measurer.measure(title, it, maxLines = 1, constraints = room).hasVisualOverflow } ?: sizes.last()
                Column {
                    Text(title, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        navigationIcon = navigationIcon,
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

/**
 * A plan fitted to the width it gets: drawn at its own size when there is room for the signs beside it, else smaller.
 * Built by [planOf] for a width in dp, again when [key] changes.
 */
@Composable
internal fun FittedSeatPlan(
    key: Any,
    planOf: (Float) -> SeatPlan,
    text: TextMeasurer,
    description: String,
    marks: SeatPlanMarks = SeatPlanMarks(),
    onTap: ((SeatPlan, Float, Float) -> Unit)? = null,
) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val room = maxWidth.value
        val plan = remember(key, room) {
            val first = planOf(room)
            if (first.fx >= 50f) first else planOf(first.fw + 100f)
        }
        val scale = room / plan.width
        SeatPlanCanvas(plan, text, description, scale = scale, marks = marks, onTap = onTap?.let { tap -> { x, y -> tap(plan, x, y) } })
    }
}

/**
 * [map] drawn whole from above, nose at the top (each deck, the main one first), to look at before it's chosen:
 * [title] with its seats above, [note] (what choosing it does) below. [onConfirm] chooses it, under [confirm].
 */
@Composable
internal fun SeatMapPreviewDialog(
    map: SeatMap,
    title: String,
    typeCode: String,
    note: String?,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Room for every label of a deck, so none is measured again each time it's drawn.
    val text = rememberTextMeasurer(cacheSize = 256)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (map.total > 0) "${count(map.total, "seat")} · ${map.seatsText}" else "No seats yet",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).clip(RoundedCornerShape(16.dp)).background(seatPalette().background)
                        .verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (deck in map.decks) {
                        val deckName = SeatMap.DECK_NAMES.getValue(deck)
                        if (map.decks.size > 1) {
                            Text(deckName, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                        }
                        FittedSeatPlan(
                            map to deck, { w -> SeatPlan(map, w, deck = deck, typeCode = typeCode) }, text,
                            "Seat map $title" + (if (map.decks.size > 1) ", " + deckName.lowercase(Locale.ROOT) else "") + ", drawn from above, nose at the top",
                        )
                    }
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Back") } },
    )
}

/** On the aircraft page: its seat map small, with what it holds, to open; or what a seat map is, to make one. */
@Composable
internal fun SeatMapCard(a: Aircraft, map: SeatMap?, mine: List<MySeat>, onOpen: () -> Unit, onStart: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (map == null) {
        PanelCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Seat map", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Draw ${a.registration}'s cabin: its rows and seats, exits, galleys, lavatories and the wing, with the seats from its flights.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
                Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.AirlineSeatReclineNormal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Make a seat map")
                }
            }
        }
        return
    }
    val yours = mine.map { it.id }.filter { s -> SeatMap.parseSeat(s)?.let { (r, l) -> map.hasSeat(r, l) } == true }.toSet()
    PanelCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Seat map", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(seatPalette().background).padding(horizontal = 8.dp)) {
            SeatMapThumbnail(map, "Seat map of ${a.registration}", mine = yours)
        }
        Spacer(Modifier.height(8.dp))
        val seats = "${count(map.total, "seat")} · ${map.seatsText}"
        Text(
            if (yours.isEmpty()) seats else "$seats · ${yours.size} of mine", style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * Every seat map in Settings, by name ([SeatMaps.title]), each small with its seats and the user's seats on it (on the
 * aircraft of [all] using it, from [flights]); more than [LIST_ALL] (a seat map package's) under a search field, which
 * shows the maps with each word typed in their title, airline, name, type or its model, or an aircraft using them (the
 * [SHOWN_MATCHES] it finds best, [SeatMaps.relevance]); with nothing typed, the maps aircraft use, then every map under its airline, each airline's shown
 * when it is tapped ([query] and the airlines [opened], kept by the caller while a map shows). [onOpen] opens one (by its id). A new one gets its airline, type and name first
 * ([SeatMapNameDialog]) for [onAdd] to draw; one from a seat map file goes to [onImport] as the file has it (without a
 * name, named as a new map), unless one of the airline's maps has its name: when the two are the same ([SeatMaps.sameAsShared]), the user is told
 * so and can open it; else the user keeps that one (nothing added), has the file's replace it (with its id, airline and
 * name), or renames the file's ([NameClashDialog]). A lazy list ([state]: where it is scrolled to, the caller's to keep
 * while a map shows): the maps are listed by their summaries ([SeatMapSummary]), each read in full only to be drawn.
 */
@Composable
internal fun SeatMapList(
    vm: ArcternViewModel,
    all: List<Aircraft>,
    flights: List<Flight>,
    ref: ReferenceData?,
    query: String,
    onQuery: (String) -> Unit,
    opened: List<String>,
    onOpened: (List<String>) -> Unit,
    onOpen: (Long) -> Unit,
    onAdd: (SeatMap) -> Unit,
    onImport: (SeatMap) -> Unit,
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    // The maps by their names, types and seats per cabin, null until read; how many there are, known sooner.
    val summaries by vm.seatMapSummaries.collectAsStateWithLifecycle()
    val counted by vm.seatMapCount.collectAsStateWithLifecycle()
    val maps = remember(summaries) { summaries.orEmpty().map { it.asMap() } } // their names and types, for names to be checked
    var adding by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // A file's map, and the user's map with its name.
    var clash by remember { mutableStateOf<Pair<SeatMap, SeatMap>?>(null) }
    // The user's map a file's is the same as.
    var had by remember { mutableStateOf<SeatMap?>(null) }
    fun imported(m: SeatMap) {
        val named = m.copy(id = 0, name = m.name.ifBlank { SeatMaps.defaultName(m.typeCode, "", m.airline, maps) })
        scope.launch {
            // The user's map with its name, read in full to be compared. A map of the user's without an airline comes
            // back from its file with an aircraft's airline: that one too.
            val same = SeatMaps.withName(named.airline, named.name, maps)?.let { vm.loadSeatMap(it.id) }
                ?: SeatMaps.withName("", named.name, maps)?.let { vm.loadSeatMap(it.id) }
                    ?.takeIf { SeatMaps.sameAsShared(it, named, all.filter { a -> a.seatMapId == it.id }, flights, ref) }
            when {
                same == null -> onImport(named)
                // One shared from it has the type of an aircraft using it when it has none.
                SeatMaps.sameAsShared(same, named, all.filter { it.seatMapId == same.id }, flights, ref) -> had = same
                else -> clash = named to same
            }
        }
    }
    val open = rememberSeatMapFile(onRead = ::imported, onProblem = { problem = it })
    val users = remember(all) { all.filter { it.seatMapId != null }.groupBy { it.seatMapId } }
    // The flights by aircraft, for each map's seats of the user's.
    val byAircraft = remember(flights) { flights.groupBy { it.aircraftId } }
    val listed = remember(summaries, users, flights, ref) { listedMaps(summaries.orEmpty(), users, flights, ref) }
    val q = query.trim()
    // Each word somewhere in what the map is called or of (its type's model too: "A350"), or an aircraft using it
    // ("LATAM 77W"); the best found first, alphabetically among equals (a stable sort of the list).
    val found = remember(listed, q) {
        if (q.isEmpty()) emptyList() else SeatMaps.words(q).let { typed ->
            listed.map { it to SeatMaps.relevance(typed, it.searched) }.filter { it.second > 0.0 }.sortedByDescending { it.second }.map { it.first }
        }
    }
    // One group per airline: by its code where the app knows the name (an earlier name too), headed by the app's name.
    val groups = remember(listed, ref) { SeatMaps.airlineGroups(listed, ref) { it.map.airline } }
    @Composable
    fun Entry(e: ListedMap) = SeatMapEntry(e, byAircraft, vm)
    LazyColumn(modifier, state = state, contentPadding = PaddingValues(16.dp)) {
        item(key = "about", contentType = "text") {
            // Nothing until the maps are counted or read: not "No seat maps yet" meanwhile.
            val known = summaries?.size ?: counted
            if (known != null) {
                Text(
                    if (known == 0) "No seat maps yet. Draw one of an airline's aircraft type, or open a seat map file someone shared."
                    else "Every seat map drawn or opened here. Aircraft use them from their pages. Backups keep them all.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                )
            }
        }
        item(key = "add", contentType = "button") {
            Spaced {
                Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Add a seat map")
                }
            }
        }
        item(key = "open", contentType = "button") {
            Spaced {
                OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open a seat map file")
                }
            }
        }
        if (listed.size <= LIST_ALL) {
            items(listed, key = { "map-" + it.map.id }, contentType = { "map" }) { e -> Spaced { PanelCard(onClick = { onOpen(e.map.id) }) { Entry(e) } } }
        } else {
            // Many maps (a seat map package's): a search, else the aircraft's maps, then every map under its airline.
            item(key = "search", contentType = "search") {
                Spaced {
                    OutlinedTextField(
                        value = query, onValueChange = onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Search ${listed.size} seat maps") },
                        placeholder = { Text("Airline, name, type or registration") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, contentDescription = "Clear the search") }
                        },
                    )
                }
            }
            if (q.isNotEmpty()) {
                if (found.isEmpty()) {
                    item(key = "none", contentType = "text") {
                        Spaced { Text("No seat map matches “$q”.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
                    }
                }
                items(found.take(SHOWN_MATCHES), key = { "map-" + it.map.id }, contentType = { "map" }) { e ->
                    Spaced { PanelCard(onClick = { onOpen(e.map.id) }) { Entry(e) } }
                }
                if (found.size > SHOWN_MATCHES) {
                    item(key = "more", contentType = "text") {
                        Spaced {
                            Text(
                                "${found.size - SHOWN_MATCHES} more match. Type more of a name to narrow the list.",
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                val used = listed.filter { it.planes.isNotEmpty() }
                if (used.isNotEmpty()) {
                    item(key = "mine", contentType = "label") { Spaced { ListLabel("My aircraft") } }
                    items(used, key = { "map-" + it.map.id }, contentType = { "map" }) { e -> Spaced { PanelCard(onClick = { onOpen(e.map.id) }) { Entry(e) } } }
                }
                item(key = "airlines", contentType = "label") { Spaced { ListLabel("By airline") } }
                // One card, drawn part by part ([CardPart]): each airline's line, and its maps while it is open.
                groups.forEachIndexed { i, group ->
                    val key = group.key
                    val inGroup = group.items
                    val isOpen = key in opened
                    val lastGroup = i == groups.lastIndex
                    item(key = "airline:$key", contentType = "airline") {
                        Spaced(flush = i > 0) {
                            CardPart(first = i == 0, last = lastGroup && !isOpen) {
                                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                                val airline = group.title.ifEmpty { "No airline" }
                                Row(
                                    Modifier.fillMaxWidth().clickable(onClickLabel = if (isOpen) "Close $airline" else "Open $airline") {
                                        onOpened(if (isOpen) opened - key else opened + key)
                                    }.padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(airline, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                    Text(count(inGroup.size, "map"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    if (isOpen) {
                        itemsIndexed(inGroup, key = { _, e -> "in-airline-" + e.map.id }, contentType = { _, _ -> "airline map" }) { j, e ->
                            CardPart(first = false, last = lastGroup && j == inGroup.lastIndex) {
                                Column(Modifier.fillMaxWidth().clickable { onOpen(e.map.id) }.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp)) {
                                    Entry(e)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) {
        SeatMapNameDialog(
            "New seat map", "", "", "Continue",
            onDone = { air, name, type -> adding = false; onAdd(SeatMap(airline = air, name = name, typeCode = type)) },
            onDismiss = { adding = false },
            typeCode = "", ref = ref, suggest = { air, type -> SeatMaps.defaultName(type, "", air, maps) },
            taken = { air, name -> SeatMaps.withName(air, name, maps) != null },
        )
    }
    clash?.let { (m, mine) ->
        NameClashDialog(
            m.label, users[mine.id].orEmpty(), SeatMaps.freeName(m.airline, m.name, maps),
            taken = { name -> SeatMaps.withName(m.airline, name, maps) != null },
            onKeep = { clash = null },
            onReplace = { clash = null; onImport(m.copy(id = mine.id, airline = mine.airline, name = mine.name, typeCode = m.typeCode.ifBlank { mine.typeCode })) },
            onRename = { name -> clash = null; onImport(m.copy(name = name)) },
        )
    }
    had?.let { mine ->
        AlertDialog(
            onDismissRequest = { had = null },
            title = { Text("Already saved") },
            text = { Text("The seat map in the file is the same as the saved ${mine.label}.") },
            confirmButton = { TextButton(onClick = { had = null; onOpen(mine.id) }) { Text("Show it") } },
            dismissButton = { TextButton(onClick = { had = null }) { Text("OK") } },
        )
    }
    problem?.let { CantOpenDialog(it) { problem = null } }
}

/**
 * A map in Settings' list: its summary, the aircraft using it ([planes], by registration), its [title] ([SeatMaps.title]
 * with the first of them), and what a search looks in ([SeatMaps.Searched]), made when first searched.
 */
internal class ListedMap(val map: SeatMapSummary, val planes: List<Aircraft>, val title: String, model: () -> String) {
    val searched: SeatMaps.Searched by lazy { SeatMaps.Searched(title, listOf(map.airline, map.name) + planes.map { it.registration }, map.typeCode, model()) }
}

/**
 * Settings' list of [maps] (their aircraft from [users], by map): by title, case aside, each title worked out once; the
 * sort is stable, so maps of one title stay as [maps] come.
 */
internal fun listedMaps(maps: List<SeatMapSummary>, users: Map<Long?, List<Aircraft>>, flights: List<Flight>, ref: ReferenceData?): List<ListedMap> =
    maps.map { m ->
        val planes = users[m.id].orEmpty().sortedBy { it.registration }
        ListedMap(m, planes, SeatMaps.title(m.asMap(), planes.firstOrNull(), flights, ref)) { ref?.plane(m.typeCode)?.name.orEmpty() }
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

/** Up to this many maps, Settings lists them all; more get a search and go by airline. */
private const val LIST_ALL = 12

/** How many of the maps a search finds are shown. */
private const val SHOWN_MATCHES = 30

/**
 * Between the parts of Settings' list of seat maps, as between a page's parts: [content] with the room above it, none
 * when [flush] (a card's later parts, [CardPart]).
 */
@Composable
private fun Spaced(flush: Boolean = false, content: @Composable () -> Unit) {
    Box(Modifier.padding(top = if (flush) 0.dp else 12.dp)) { content() }
}

/** The corners and the border of a card ([PanelCard]) in Settings' list of seat maps. */
private val CARD_CORNER = 16.dp
private val CARD_BORDER = 1.dp

/**
 * A card's outline that goes on past a part of it ([CardPart]) at its open ends: rounded only where the card's [first]
 * part starts and its [last] part ends, as one card's.
 */
private class CardPartShape(private val first: Boolean, private val last: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { CARD_CORNER.toPx() }
        val beyond = radius + with(density) { ceil(CARD_BORDER.toPx()) }
        return Outline.Rounded(
            RoundRect(0f, if (first) 0f else -beyond, size.width, if (last) size.height else size.height + beyond, CornerRadius(radius)),
        )
    }
}

/**
 * One part of a card ([PanelCard], not clickable, 4 dp in at its top and bottom) that a lazy list shows part by part:
 * its background, border and corners drawn as the whole card's would be where the part is, the [first] part with the
 * card's top, the [last] with its bottom, the parts between joining them.
 */
@Composable
private fun CardPart(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = remember(first, last) { CardPartShape(first, last) }
    val fill = colors.surface
    val line = colors.outline
    Column(
        Modifier
            .fillMaxWidth()
            .drawWithContent {
                // As a card's background and then its border ([Modifier.border]: a whole pixel wide, inside its outline).
                val radius = CARD_CORNER.toPx()
                val stroke = ceil(CARD_BORDER.toPx())
                val half = stroke / 2
                val beyond = radius + stroke
                val top = if (first) 0f else -beyond
                val bottom = if (last) size.height else size.height + beyond
                clipRect {
                    drawRoundRect(fill, topLeft = Offset(0f, top), size = Size(size.width, bottom - top), cornerRadius = CornerRadius(radius))
                }
                drawContent()
                clipRect {
                    drawRoundRect(
                        line, topLeft = Offset(half, top + half), size = Size(size.width - stroke, bottom - top - stroke),
                        cornerRadius = CornerRadius(radius - half), style = Stroke(stroke),
                    )
                }
            }
            .clip(shape)
            .padding(top = if (first) 4.dp else 0.dp, bottom = if (last) 4.dp else 0.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) { content() }
    }
}

/** A heading in Settings' list of seat maps. */
@Composable
private fun ListLabel(text: String) {
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

/** The maps Settings' list drew lately, by id (the last 48): one coming back into view shows at once while it is read again. */
private object ShownMaps {
    private val maps = object : LinkedHashMap<Long, SeatMap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, SeatMap>?): Boolean = size > 48
    }

    @Synchronized
    fun get(id: Long): SeatMap? = maps[id]

    @Synchronized
    fun put(map: SeatMap) {
        maps[map.id] = map
    }
}

/**
 * One map in Settings' list ([ListedMap]): its title, the map small with the user's seats on it (on its aircraft, from
 * their flights [byAircraft]), and its seats. The map is read in full on its own while in view, the room for its
 * drawing and its seats kept meanwhile.
 */
@Composable
private fun SeatMapEntry(e: ListedMap, byAircraft: Map<Long?, List<Flight>>, vm: ArcternViewModel) {
    val colors = MaterialTheme.colorScheme
    val id = e.map.id
    val read by remember(id) { vm.seatMap(id).onEach { m -> m?.let(ShownMaps::put) } }.collectAsStateWithLifecycle(ShownMaps.get(id))
    val map = read?.takeIf { it.id == id }
    val title = e.title
    val yours = remember(map, e.planes, byAircraft) {
        if (map == null) emptySet()
        else e.planes.flatMap { mySeats(byAircraft[it.id].orEmpty(), it.id) }.map { it.id }
            .filter { s -> SeatMap.parseSeat(s)?.let { (r, l) -> map.hasSeat(r, l) } == true }.toSet()
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Its airline and name; one from before names goes by its airline and type.
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(seatPalette().background).padding(horizontal = 8.dp)) {
        if (map != null) SeatMapThumbnail(map, "Seat map $title", mine = yours)
        else Spacer(Modifier.fillMaxWidth().height(if (e.map.hasUpper) 124.dp else 84.dp)) // as tall as its drawing
    }
    Spacer(Modifier.height(8.dp))
    val seats = if (map != null) "${count(map.total, "seat")} · ${map.seatsText}" else "${count(e.map.total, "seat")} · ${e.map.seatsText}"
    Text(
        if (yours.isEmpty()) seats else "$seats · ${yours.size} of mine", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
        modifier = Modifier.alpha(if (map != null) 1f else 0f),
    )
}

/**
 * A seat map file's map named [label], the name of one of the user's maps (used by [users]): keep the user's (the
 * file's isn't added), replace it with the file's, or give the file's another name, [suggested] to start with, that
 * isn't [taken].
 */
@Composable
private fun NameClashDialog(
    label: String,
    users: List<Aircraft>,
    suggested: String,
    taken: (String) -> Boolean,
    onKeep: () -> Unit,
    onReplace: () -> Unit,
    onRename: (String) -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(suggested) }
    val clashes = name.isNotBlank() && taken(name)
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(if (renaming) "Rename the file's seat map" else "$label exists already") },
        text = {
            if (!renaming) {
                Column {
                    Text("The seat map in the file has the same name as a saved one.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    StartItem(Icons.Outlined.Block, "Keep mine", "The file's seat map isn't added", onKeep)
                    StartItem(
                        Icons.Outlined.SwapHoriz, "Replace mine",
                        if (users.isEmpty()) "With the file's seat map" else "With the file's seat map, for " + users.joinToString { it.registration } + " too",
                        onReplace,
                    )
                    StartItem(Icons.Outlined.DriveFileRenameOutline, "Rename the file's", "Add it under another name") { renaming = true }
                }
            } else {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(SeatMaps.MAX_NAME) }, label = { Text("Name") }, singleLine = true,
                    isError = clashes, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(if (clashes) "One of the airline's seat maps has this name" else "Its type and a letter, or the airline's own name for the cabin") },
                )
            }
        },
        confirmButton = {
            if (renaming) TextButton(onClick = { onRename(name.trim()) }, enabled = name.isNotBlank() && !clashes) { Text("Add") }
        },
        dismissButton = {
            if (renaming) TextButton(onClick = { renaming = false }) { Text("Back") }
        },
    )
}

/**
 * Opening a seat map file someone shared: gives what opens the file picker; [onRead] gets the file's map
 * ([SeatMaps.readFile]; an old one without a type of [type], the type it will be drawn with), [onProblem] why it can't
 * be used.
 */
@Composable
internal fun rememberSeatMapFile(onRead: (SeatMap) -> Unit, onProblem: (String) -> Unit, type: String = ""): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val read by rememberUpdatedState(onRead)
    val problem by rememberUpdatedState(onProblem)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readNBytesCompat(SeatMaps.MAX_FILE_BYTES.toInt() + 1)
                        when {
                            // A seat map package (or a backup) picked here by mistake.
                            Backup.isZip(bytes) -> SeatMaps.Read.Failed(
                                "This is a ZIP file, such as a seat map package or a backup. Add it in Settings → Backup & Restore → Import CSV or ZIP.",
                            )
                            bytes.size > SeatMaps.MAX_FILE_BYTES -> SeatMaps.Read.Failed("This file is too large to be a seat map.")
                            else -> SeatMaps.readFile(bytes.toString(Charsets.UTF_8), type)
                        }
                    }
                }.getOrNull() ?: SeatMaps.Read.Failed("This file can't be read.")
            }
            when (r) {
                is SeatMaps.Read.Ok -> read(r.map)
                is SeatMaps.Read.Failed -> problem(r.message)
            }
        }
    }
    return { picker.launch("*/*") }
}

/** Why a seat map file can't be opened, [message]. */
@Composable
private fun CantOpenDialog(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Can't open it") },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

/** An aircraft standing in for a map of no aircraft in particular, where screens take its airline and type from one. */
internal fun standIn(map: SeatMap): Aircraft = Aircraft(registration = "", airline = map.airline, typeCode = map.typeCode)

private enum class PageScreen { VIEW, START, EDIT }

/**
 * A seat map from Settings, of no aircraft in particular: map [mapId]'s view ([SeatMapViewScreen]) with its editor, or a
 * new map, [new] (its airline, name and type, no seats yet), from the start screen ([SeatMapStartScreen]) to the editor
 * and, once saved, its view. Back from the view, or from a new map's start screen, is [onBack].
 */
@Composable
internal fun SeatMapPage(mapId: Long?, new: SeatMap?, onBack: () -> Unit, vm: ArcternViewModel = viewModel()) {
    val all by vm.aircraft.collectAsStateWithLifecycle()
    val flights by vm.flights.collectAsStateWithLifecycle()
    val ref by vm.refData.collectAsStateWithLifecycle()
    var id by rememberSaveable { mutableStateOf(mapId) }
    var screen by rememberSaveable { mutableStateOf(if (mapId == null) PageScreen.START else PageScreen.VIEW) }
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    // The map as saved, until the list of maps has it; whether the map was there once (an id from before the list is
    // read, as from a file just added or after the app was gone, waits for it; a deleted one leaves).
    var saved by remember { mutableStateOf<SeatMap?>(null) }
    var seen by remember { mutableStateOf(false) }
    // The map alone, read again after each change: not every map (there can be hundreds).
    val byId by remember(id) { id?.let { vm.seatMap(it) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val stored = id?.let { i -> byId?.takeIf { it.id == i } ?: saved?.takeIf { it.id == i } }
    val users = all.filter { it.seatMapId != null && it.seatMapId == stored?.id }
    // Of the type of an aircraft using it when it has none (maps from before types): kept so once saved.
    val map = stored?.let { it.copy(typeCode = SeatMaps.typeOf(it, users, flights, ref)) }
    LaunchedEffect(stored != null) { if (stored != null) seen = true }
    val mine = users.flatMap { mySeats(flights, it.id) }.sortedByDescending { it.flight.flightDate }
    // A seat of the user's tapped: its flight, over the map.
    var flightShown by remember { mutableStateOf<Flight?>(null) }
    // Where the map's view is scrolled to and the deck it shows, kept together while its editor (opening on that deck) or a
    // seat's flight shows instead, or another tab.
    val viewScroll = rememberScrollState()
    val viewDeck = rememberSaveable { mutableIntStateOf(NO_DECK) }
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    val milestones by vm.milestones.collectAsStateWithLifecycle()
    flightShown?.let { shown ->
        val f = flights.firstOrNull { it.id == shown.id } ?: shown
        BackHandler { flightShown = null }
        FlightDetailScreen(
            flight = f, onBack = { flightShown = null }, taxi = ref?.taxiTimes, ref = ref, issues = issues[f.id].orEmpty(),
            milestones = milestones.filter { it.flight.id == f.id }.map { it.text },
        )
        return
    }
    when (screen) {
        PageScreen.VIEW -> if (map != null) {
            // The other maps by their names only, for a new name to be checked against.
            val summaries by vm.seatMapSummaries.collectAsStateWithLifecycle()
            val named = remember(summaries) { summaries.orEmpty().map { it.asMap() } }
            SeatMapViewScreen(
                null, map, SeatMaps.title(map, users.firstOrNull(), flights, ref), mine, all, named, ref,
                typeOf = { SeatMaps.typeCode(it, flights, ref) },
                airlineOf = { SeatMaps.defaultAirline(it, flights) },
                onBack = onBack,
                onEdit = { draft = null; screen = PageScreen.EDIT },
                onUse = { ids -> vm.useSeatMap(ids, map.id) },
                onRemove = { vm.deleteSeatMap(map.id); onBack() },
                onRename = { air, name, type -> map.copy(airline = air, name = name, typeCode = type).let { m -> vm.saveSeatMap(null, m); saved = m } },
                onFlight = { flightShown = it },
                scroll = viewScroll,
                shownDeck = viewDeck,
            )
        } else if (id != null && seen) {
            LaunchedEffect(Unit) { onBack() }
        } else {
            // Being saved (its id comes), or not read yet.
            BackHandler(onBack = onBack)
        }
        PageScreen.START -> if (new != null) {
            // Every map in full: the start screen draws some of its airline's.
            val maps by vm.seatMaps.collectAsStateWithLifecycle()
            SeatMapStartScreen(
                standIn(new), all, maps, new.airline,
                onBack = onBack,
                onDraft = { m -> draft = SeatMaps.toJson(m).toString(); screen = PageScreen.EDIT },
                onUse = null, preset = new,
            )
        } else {
            LaunchedEffect(Unit) { onBack() }
        }
        PageScreen.EDIT -> {
            val start = draft?.let { runCatching { SeatMaps.fromJson(JSONObject(it), map?.id ?: 0) }.getOrNull() } ?: map
            if (start != null) {
                SeatMapEditor(
                    standIn(start), start, mine, title = SeatMaps.title(start, users.firstOrNull(), flights, ref), firstDeck = viewDeck.intValue,
                    onSave = { m ->
                        saved = m
                        vm.saveSeatMap(null, m) { newId -> saved = m.copy(id = newId); id = newId }
                        draft = null
                        screen = PageScreen.VIEW
                    },
                    onClose = { draft = null; screen = if (map != null) PageScreen.VIEW else PageScreen.START },
                )
            }
        }
    }
}

/**
 * The seat map of [a] (none: one from Settings, its seats those of every aircraft using it), drawn as the aircraft with
 * the user's seats marked ([mine]: tapping one opens its flight), what it holds, and the user's seats on it as a list.
 * The pencil opens the editor, on the deck shown (then kept in [shownDeck]); share sends it as a file or a picture, or has
 * another aircraft use it. Of an aircraft, it can be removed from it (the map stays); else deleted. Where it is scrolled
 * to ([scroll]) and the deck picked ([shownDeck], a [SeatMap] deck or [NO_DECK]) are the caller's, to keep while the
 * editor shows instead; another deck picked starts at its top.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeatMapViewScreen(
    a: Aircraft?,
    map: SeatMap,
    title: String,
    mine: List<MySeat>,
    all: List<Aircraft>,
    maps: List<SeatMap>,
    ref: ReferenceData?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onUse: (List<Long>) -> Unit,
    onRemove: () -> Unit,
    onRename: (airline: String, name: String, typeCode: String) -> Unit,
    onFlight: ((Flight) -> Unit)?,
    typeOf: (Aircraft) -> String = { it.typeCode },
    airlineOf: (Aircraft) -> String = { it.airline },
    scroll: ScrollState = rememberScrollState(),
    shownDeck: MutableIntState = remember(map.id) { mutableIntStateOf(NO_DECK) },
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    val palette = seatPalette()
    // Room for every label of a deck, so none is measured again each time it's drawn.
    val text = rememberTextMeasurer(cacheSize = 256)
    var sharing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var usingFor by remember { mutableStateOf(false) }
    val yours = mine.filter { map.hasSeat(it.row, it.letter) }
    val scope = rememberCoroutineScope()
    val deck = deckShown(map, shownDeck.intValue, yours)
    // The seat tapped, to read about it in the bar below.
    var picked by remember(map.id, deck) { mutableStateOf<String?>(null) }
    // Back puts the seat tapped away first, as the bar's close button does; then it leaves the map.
    BackHandler(enabled = picked != null) { picked = null }
    val shared = all.filter { it.id != a?.id && it.seatMapId == map.id }
    val type = map.typeCode.ifBlank { a?.typeCode.orEmpty() }
    val of = a?.registration ?: title
    Scaffold(
        topBar = {
            SeatMapTopBar(
                // The name on top, its airline first below (a map without a name: its title, over the aircraft).
                map.name.ifBlank { title },
                listOfNotNull(
                    map.airline.takeIf { map.name.isNotBlank() && it.isNotBlank() },
                    // Its airline once: left out of the aircraft's line when the map's airline, before it, is the same.
                    if (a != null) aircraftLine(a, map.airline.takeIf { map.name.isNotBlank() }.orEmpty()) else type.takeIf { map.name.isNotBlank() && it.isNotBlank() },
                ).joinToString(" · "),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = { sharing = true }) { Icon(Icons.Outlined.Share, contentDescription = "Share the seat map") }
                    // The deck shown kept, for the editor to open on and this view to show again after it.
                    IconButton(onClick = { shownDeck.intValue = deck; onEdit() }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit the seat map") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (otherAircraft(a, map, all, typeOf, airlineOf).isNotEmpty()) {
                                DropdownMenuItem(text = { Text("Use for another aircraft") }, onClick = { menu = false; usingFor = true })
                            }
                            DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true })
                            DropdownMenuItem(text = { Text(if (a != null) "Remove the seat map" else "Delete the seat map") }, onClick = { menu = false; removing = true })
                        }
                    }
                },
            )
        },
        bottomBar = {
            picked?.let { id -> PickedSeatBar(map, id, palette, yours.filter { it.id == id }, onFlight, onClose = { picked = null }) }
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("${count(map.total, "seat")}", colors.inverseSurface, colors.inverseOnSurface)
                for ((cabin, n) in map.counts) {
                    val paint = palette.cabins[cabin] ?: palette.cabins.getValue('Y')
                    Pill("${SeatMap.CABIN_NAMES[cabin]} $n", paint.fill, paint.ink)
                }
                if (yours.isNotEmpty()) Pill("Mine ${yours.map { it.id }.toSet().size}", palette.mine.fill, palette.mine.ink)
            }
            when {
                a != null && shared.isNotEmpty() -> "Also the seat map of " + shared.joinToString { it.registration } + ": changes show on every one."
                a != null -> null
                shared.isNotEmpty() -> "The seat map of " + shared.joinToString { it.registration } + "."
                else -> "No aircraft uses it yet: pick it on an aircraft's page."
            }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            // Another deck starts at its top, as the map opens.
            if (map.decks.size > 1) DeckChoice(map, deck, yours.map { it.id }.toSet()) {
                if (it != deck) scope.launch { scroll.scrollTo(0) }
                shownDeck.intValue = it
            }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(palette.background).padding(vertical = 12.dp)) {
                val ids = yours.map { it.id }.toSet()
                // The same marks while they are, so the drawing isn't drawn again for nothing.
                val marks = remember(ids, picked) { SeatPlanMarks(mine = ids, seat = picked) }
                FittedSeatPlan(
                    map to deck, { w -> SeatPlan(map, w, deck = deck, typeCode = type) }, text,
                    "Seat map of $of" + (if (map.decks.size > 1) ", " + SeatMap.DECK_NAMES.getValue(deck).lowercase(Locale.ROOT) else "") +
                        " drawn as the aircraft from above, nose at the top" + if (ids.isEmpty()) "" else ", my seats marked",
                    marks = marks,
                    // A tap on a seat picks it to read about (again, or beside the seats: none).
                    onTap = { plan, x, y -> picked = plan.seatAt(x, y)?.id?.takeIf { it != picked } },
                )
            }
            Legend(palette, map.facilities.map { it.kind }.toSet(), map.hasExits)
            PanelCard(contentPadding = PaddingValues(start = 8.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
                Text(
                    "My seats on it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                )
                if (mine.isEmpty()) {
                    Text(
                        when {
                            a != null -> "No flight on ${a.registration} has a seat number."
                            shared.isEmpty() -> "No aircraft uses it."
                            else -> "No flight on them has a seat number."
                        },
                        color = colors.onSurfaceVariant, modifier = Modifier.padding(8.dp),
                    )
                }
                for (s in mine) MySeatRow(s, map, palette, onFlight)
            }
        }
    }
    if (sharing) SeatMapShareSheet(a, map, title, yours.map { it.id }.toSet(), onDismiss = { sharing = false })
    if (usingFor) UseForAircraftSheet(a, map, title, all, onUse, onDismiss = { usingFor = false }, typeOf, airlineOf)
    if (renaming) {
        SeatMapNameDialog(
            "Rename the seat map", map.airline, map.name, "Rename",
            onDone = { air, name, typeCode -> renaming = false; onRename(air, name, typeCode) },
            onDismiss = { renaming = false },
            typeCode = type, ref = ref,
            taken = { air, name -> SeatMaps.withName(air, name, maps, except = map.id) != null },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(if (a != null) "Remove the seat map?" else "Delete the seat map?") },
            text = {
                Text(
                    when {
                        a != null -> "${a.registration} won't use this seat map anymore; its seat counts stay. The map stays in Settings, under Seat maps."
                        shared.isEmpty() -> "$title will be deleted."
                        else -> "$title will be deleted. " + shared.joinToString { it.registration } + if (shared.size == 1) " keeps its seat counts." else " keep their seat counts."
                    }
                )
            },
            confirmButton = { TextButton(onClick = { removing = false; onRemove() }) { Text(if (a != null) "Remove" else "Delete") } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Below the map, the seat [id] tapped on it: its number, cabin and what it is like ([SeatMap.describe]), and the user's
 * flights in it ([mine]), each opening its flight ([onFlight]); [onClose] to put it away.
 */
@Composable
private fun PickedSeatBar(map: SeatMap, id: String, p: SeatPalette, mine: List<MySeat>, onFlight: ((Flight) -> Unit)?, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (row, letter) = SeatMap.parseSeat(id) ?: return
    val seat = map.find(row, letter)?.second ?: return
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val paint = if (mine.isNotEmpty()) p.mine else p.cabins[seat.cabin] ?: p.cabins.getValue('Y')
            Box(Modifier.size(56.dp, 40.dp).clip(RoundedCornerShape(10.dp)).background(paint.fill), contentAlignment = Alignment.Center) {
                Text(id, fontFamily = FontFamily.Monospace, fontSize = 16.sp, color = paint.ink)
            }
            Column(Modifier.weight(1f)) {
                Text(SeatMap.CABIN_NAMES[seat.cabin].orEmpty(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                map.describe(row, letter, cabin = false)?.let { Text(it, fontSize = 13.sp, color = colors.onSurfaceVariant) }
            }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close") }
        }
        for (s in mine) {
            val f = s.flight
            val route = "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
            val open = onFlight?.let { Modifier.clickable(onClickLabel = "Open the flight") { it(f) } } ?: Modifier
            Text(
                "My seat on " + listOf(Format.date(f.flightDate), route, f.flightNumber).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = 13.sp, color = if (onFlight != null) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).then(open).padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Pill(label: String, background: Color, ink: Color) {
    Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(background).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** The decks to show, one at a time, each with how many of the user's seats ([mine]) it has. */
@Composable
internal fun DeckChoice(map: SeatMap, deck: Int, mine: Set<String>, onDeck: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (d in map.decks) {
            val yours = mine.count { id -> SeatMap.parseSeat(id)?.let { map.find(it.first, it.second)?.first } == d }
            FilterChip(
                selected = d == deck, onClick = { onDeck(d) },
                label = { Text(SeatMap.deckLabel(d, yours)) },
            )
        }
    }
}

/** What the drawing's colours and pictograms are: the user's seats, the [kinds] the map has, and exits if [exits]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(p: SeatPalette, kinds: Set<SeatMap.Kind>, exits: Boolean) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    @Composable
    fun item(label: String, swatch: @Composable () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            swatch()
            Text(label, fontSize = 12.sp, color = ink)
        }
    }
    FlowRow(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("My seat") { Box(Modifier.size(16.dp).clip(RoundedCornerShape(5.dp, 5.dp, 3.dp, 3.dp)).background(p.mine.fill)) }
        for (kind in SeatMap.Kind.entries.filter { it in kinds }) item(kind.label) { KindSwatch(kind, p) }
        if (exits) item("Exit") {
            Box(Modifier.height(16.dp).clip(RoundedCornerShape(4.dp)).background(p.exit).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text("EXIT", color = p.onExit, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** A kind's pictogram in its colours, as on the drawing. */
@Composable
internal fun KindSwatch(kind: SeatMap.Kind, p: SeatPalette, size: androidx.compose.ui.unit.Dp = 18.dp) {
    val (fill, ink) = kindColors(kind, p)
    val edge = when (kind) {
        SeatMap.Kind.LAVATORY, SeatMap.Kind.ACCESSIBLE, SeatMap.Kind.SHOWER -> p.lavatory.edge
        SeatMap.Kind.STAIRS -> p.outline
        else -> fill
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(fill).border(1.dp, edge, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        kindIcon(kind)?.let { Icon(it, contentDescription = null, tint = ink, modifier = Modifier.size(size * 0.75f)) }
    }
}

/** One of the user's seats: its number, what it is like on [map], and its flight ([onFlight] opens it). */
@Composable
private fun MySeatRow(s: MySeat, map: SeatMap, p: SeatPalette, onFlight: ((Flight) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val f = s.flight
    val open = onFlight?.let { Modifier.clickable(onClickLabel = "Open the flight") { it(f) } } ?: Modifier
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(open).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val on = map.hasSeat(s.row, s.letter)
        Box(
            Modifier.size(48.dp, 32.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.mine.fill else colors.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(s.id, color = if (on) p.mine.ink else colors.onSurfaceVariant, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(map.describe(s.row, s.letter) ?: "Not on this seat map", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            val route = "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
            Text(
                listOf(Format.date(f.flightDate), route, f.flightNumber).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = 13.sp, color = colors.onSurfaceVariant,
            )
        }
    }
}

/** Offers [file] to other apps. */
internal fun shareFile(context: Context, file: File, mime: String, title: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        // The share sheet shows a preview of the file from its clip.
        clipData = android.content.ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // "Save to device" with the apps: a button of the share sheet from Android 14, else the first of its list.
    val chooser = Intent.createChooser(send, title)
    val save = SaveCopyActivity.intent(context, file, mime)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pending = PendingIntent.getActivity(context, 0, save, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val icon = android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_save_to_device)
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(ChooserAction.Builder(icon, "Save to device", pending).build()))
    } else {
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(LabeledIntent(save, context.packageName, "Save to device", R.drawable.ic_save_to_device)))
    }
    context.startActivity(chooser)
}

/** The folder files are shared from; an [IOException] saying why when the phone's storage for them can't be had. */
internal fun exportsDir(context: Context): File {
    val dir = File(context.getExternalFilesDir(null) ?: throw IOException("the phone's storage isn't available"), "exports")
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("the phone's storage isn't available")
    return dir
}

/**
 * [name] cut short before its [ext] (which it ends with), at a whole character, to the 255 bytes (UTF-8) a file's name
 * may have: a map's long airline or name would make one that can't be written.
 */
internal fun fittedFileName(name: String, ext: String): String {
    val base = name.removeSuffix(ext)
    val room = 255 - ext.toByteArray(Charsets.UTF_8).size
    var bytes = 0
    var end = 0
    while (end < base.length) {
        // A character outside the Basic Multilingual Plane is two chars: never cut between them.
        val next = if (Character.isHighSurrogate(base[end]) && end + 1 < base.length && Character.isLowSurrogate(base[end + 1])) end + 2 else end + 1
        bytes += base.substring(end, next).toByteArray(Charsets.UTF_8).size
        if (bytes > room) break
        end = next
    }
    return base.substring(0, end).trimEnd() + ext
}

/**
 * [name] (ending in [ext], cut short to fit: [fittedFileName]) in the exports folder, written by [write] whole or not at
 * all: a file begun is removed when writing it fails.
 */
private suspend fun exported(context: Context, name: String, ext: String, write: (File) -> Unit): File = withContext(Dispatchers.IO) {
    File(exportsDir(context), fittedFileName(name, ext)).also { f ->
        try {
            write(f)
        } catch (e: Throwable) {
            f.delete()
            throw e
        }
    }
}

/**
 * [map] (of type [type]) as a picture under [title] ([seatMapPicture]): each deck 390 dp wide, wider for a cabin that
 * leaves less than 50 dp beside it, with [mine] marked.
 */
private fun pictureOf(map: SeatMap, type: String, title: String, p: SeatPalette, text: TextMeasurer, mine: Set<String>): ImageBitmap =
    seatMapPicture(
        map.decks.map { d -> SeatPlan(map, 390f, deck = d, typeCode = type).let { if (it.fx >= 50f) it else SeatPlan(map, it.fw + 100f, deck = d, typeCode = type) } },
        title, p, text, SeatPlanMarks(mine = mine),
    )

/**
 * Sending [map]: as a seat map file (opened in Arctern on any phone) or as a picture (the user's seats, [mine], marked or
 * not), to an app or, from the share sheet, saved to the device. The file or picture is made off the main thread, one at
 * a time; one that can't be made says why in the sheet, which stays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeatMapShareSheet(
    a: Aircraft?,
    map: SeatMap,
    title: String,
    mine: Set<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = seatPalette()
    val colors = MaterialTheme.colorScheme
    var marked by remember { mutableStateOf(mine.isNotEmpty()) }
    val kinds = map.facilities.map { it.kind }.toSet()
    val type = map.typeCode.ifBlank { a?.typeCode.orEmpty() }
    // The picture's text is measured off the main thread, by a measurer of its own rather than the screen's.
    val fonts = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    // What is being made ("Making the picture…"), or why the last one couldn't be ([failed]).
    var note by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // [what] ("picture") made by [make] and offered to other apps; the sheet closes when it is.
    fun send(what: String, mime: String, make: suspend () -> File) {
        if (busy) return
        busy = true
        failed = false
        note = "Making the $what…"
        scope.launch {
            val why = try {
                shareFile(context, make(), mime, "Share the seat map")
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message?.takeIf { it.isNotBlank() } ?: "it couldn't be written"
            } catch (e: OutOfMemoryError) {
                "there wasn't enough memory. Close Arctern and try again"
            } finally {
                busy = false
            }
            if (why == null) {
                note = null
                onDismiss()
            } else {
                note = "Couldn't share the $what: $why"
                failed = true
            }
        }
    }
    // Open all the way, no half-open step: one Back closes it (a half-open step would take a Back of its own).
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.background).padding(14.dp)) {
                SeatMapThumbnail(map, "Seat map of ${a?.registration ?: title}", mine = if (marked) mine else emptySet())
                Spacer(Modifier.height(8.dp))
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                val has = listOfNotNull(
                    "two decks".takeIf { map.decks.size > 1 },
                    "exits".takeIf { map.hasExits },
                    "galleys".takeIf { SeatMap.Kind.GALLEY in kinds },
                    "lavatories".takeIf { SeatMap.Kind.LAVATORY in kinds || SeatMap.Kind.ACCESSIBLE in kinds },
                    "showers".takeIf { SeatMap.Kind.SHOWER in kinds },
                    "bassinets".takeIf { SeatMap.Kind.BASSINET in kinds },
                    "the wing".takeIf { map.decks.any { map.deck(it)?.wing != null } },
                )
                val what = when (has.size) {
                    0 -> ""
                    1 -> " · " + has.single()
                    else -> " · " + has.dropLast(1).joinToString(", ") + " and " + has.last()
                }
                Text("${count(map.total, "seat")} · ${map.seatsText}$what", fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            SheetItem(Icons.AutoMirrored.Outlined.InsertDriveFile, "Seat map file", "Opens in Arctern on any phone, ready to use") {
                send("seat map file", "application/json") {
                    val content = withContext(Dispatchers.Default) { SeatMaps.fileText(map, a) }
                    exported(context, SeatMaps.fileName(map, a), ".json") { it.writeText(content) }
                }
            }
            SheetItem(Icons.Outlined.Image, "Picture", if (marked) "The drawing, with my seats marked" else "The drawing") {
                val shown = if (marked) mine else emptySet()
                send("picture", "image/png") {
                    val image = withContext(Dispatchers.Default) {
                        pictureOf(map, type, title, palette, TextMeasurer(fonts, density, direction, 0), shown)
                    }
                    exported(context, SeatMaps.fileName(map, a).removeSuffix(".json") + ".png", ".png") { f ->
                        val done = f.outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                        if (!done) throw IOException("the picture couldn't be written")
                    }
                }
            }
            if (mine.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().clickable { marked = !marked }.padding(start = 62.dp, end = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = marked, onCheckedChange = { marked = it })
                    Text("Mark my seats", fontSize = 14.sp)
                }
            }
            note?.let {
                Text(
                    it, fontSize = 13.sp, color = if (failed) colors.error else colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * The user's other aircraft of [map]'s type, its airline's first, as their details or else their flights give them: the
 * map's type and airline, else those of [a] (or, from Settings, of an aircraft using it).
 */
private fun otherAircraft(a: Aircraft?, map: SeatMap, all: List<Aircraft>, typeOf: (Aircraft) -> String, airlineOf: (Aircraft) -> String): List<Aircraft> {
    val user = a ?: all.firstOrNull { it.seatMapId == map.id }
    val type = map.typeCode.ifBlank { user?.let(typeOf).orEmpty() }
    val airline = map.airline.ifBlank { user?.let(airlineOf).orEmpty() }
    // The same airline under a longer name too: "Emirates" and "Emirates Airline".
    fun same(name: String) = airline.isNotBlank() && (name.equals(airline, ignoreCase = true) ||
        name.startsWith("$airline ", ignoreCase = true) || airline.startsWith("$name ", ignoreCase = true))
    return all.filter { it.id != a?.id && it.seatMapId != map.id && type.isNotBlank() && typeOf(it).equals(type, ignoreCase = true) }
        .sortedWith(compareBy({ !same(airlineOf(it)) }, { it.registration }))
}

/**
 * [map] for another of the user's aircraft of its type to use ([onUse]): too, when [a] or another aircraft uses it, so
 * that later changes show on both; the one picked stops using its own map, which stays.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UseForAircraftSheet(
    a: Aircraft?,
    map: SeatMap,
    title: String,
    all: List<Aircraft>,
    onUse: (List<Long>) -> Unit,
    onDismiss: () -> Unit,
    typeOf: (Aircraft) -> String,
    airlineOf: (Aircraft) -> String,
) {
    val others = otherAircraft(a, map, all, typeOf, airlineOf)
    // Shared with another aircraft only when one uses it already.
    val used = a != null || all.any { it.seatMapId == map.id }
    // Open all the way, no half-open step: one Back closes it.
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)) {
                Text("Use for another aircraft", style = MaterialTheme.typography.titleLarge)
                Text(map.name.ifBlank { title }, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (o in others) {
                val note = when {
                    !used -> if (o.seatMapId != null) "Instead of the one it uses" else ""
                    o.seatMapId != null -> "Instead of the one it uses; later changes show on both"
                    else -> "Later changes show on both"
                }
                val kind = listOf(airlineOf(o), typeOf(o).ifBlank { o.model }).filter { it.isNotBlank() }.joinToString(" ")
                SheetItem(Icons.Outlined.FlightTakeoff, "Use it for ${o.registration}${if (used) " too" else ""}", listOf(kind, note).filter { it.isNotEmpty() }.joinToString(" · ")) {
                    onUse(listOf(o.id))
                    onDismiss()
                }
            }
        }
    }
}

@Composable
internal fun SheetItem(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (detail.isNotEmpty()) Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Starting [a]'s seat map: from one of its type's usual cabins ([SeatMaps.templates], shown small), from another seat map
 * of [airline] ([onUse]: the same map, shared; without [onUse], as a copy), from a seat map file, or empty. The map picked is named
 * (its airline and name, or those of [preset], a map of no aircraft named before) and of [a]'s type unless it has one,
 * then opens in the editor ([onDraft]); nothing is kept until it is saved there. [a] is [standIn] for a map of none.
 */
@Composable
internal fun SeatMapStartScreen(
    a: Aircraft,
    all: List<Aircraft>,
    maps: List<SeatMap>,
    airline: String,
    onBack: () -> Unit,
    onDraft: (SeatMap) -> Unit,
    onUse: ((Long) -> Unit)?,
    preset: SeatMap? = null,
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    var problem by remember { mutableStateOf<String?>(null) }
    // The map picked, being named before it opens in the editor.
    var naming by remember { mutableStateOf<SeatMap?>(null) }
    // Another map picked to use, shown first to confirm.
    var previewing by remember { mutableStateOf<SeatMap?>(null) }
    fun draft(m: SeatMap) = onDraft(m.copy(typeCode = m.typeCode.ifBlank { a.typeCode }))
    fun pick(m: SeatMap) {
        if (preset == null) naming = m
        else draft(m.copy(id = 0, airline = preset.airline, name = preset.name, typeCode = preset.typeCode.ifBlank { m.typeCode }))
    }
    val open = rememberSeatMapFile(onRead = ::pick, onProblem = { problem = it }, type = a.typeCode)
    val templates = remember(a) { SeatMaps.templates(a) }
    // Ten rows of economy, or as many as its type's cabin holds.
    val empty = remember(a) { SeatMaps.empty(a) }
    val emptyRows = empty.main.rows.size
    // Other maps of its airline (case aside): all of its type (one without a type by an aircraft using it), else three,
    // of its type first.
    val users = all.filter { it.seatMapId != null }.groupBy { it.seatMapId }
    fun typeOf(m: SeatMap) = m.typeCode.ifBlank { users[m.id]?.firstOrNull { it.typeCode.isNotBlank() }?.typeCode.orEmpty() }
    // Its label; one from before names by the airline and type of the first aircraft using it.
    fun nameOf(m: SeatMap) = m.label.ifBlank { users[m.id]?.firstOrNull()?.let(::aircraftKind) ?: "Seat map" }
    val sameType = { m: SeatMap -> a.typeCode.isNotBlank() && typeOf(m).equals(a.typeCode, ignoreCase = true) }
    val sorted = maps.filter { a.seatMapId != it.id && it.airline.trim().equals(airline.trim(), ignoreCase = true) }
        .sortedWith(compareBy({ !sameType(it) }, { nameOf(it).lowercase(Locale.ROOT) }))
    val others = sorted.filter(sameType).let { same -> if (same.size >= 3) same else sorted.take(3) }
    Scaffold(
        topBar = {
            SeatMapTopBar(
                "New seat map", aircraftLine(a),
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val type = a.typeCode.ifBlank { a.model }
            Text(
                if (type.isBlank()) "Start from a usual cabin" else "Start from a usual $type cabin",
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )
            for (t in templates) {
                PanelCard(onClick = { pick(t.map) }) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(seatPalette().background).padding(horizontal = 8.dp)) {
                        SeatMapThumbnail(t.map, "${t.title}, ${t.note}")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(t.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(t.split, fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                    Text(t.note, fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
            }
            Text(
                if (a.registration.isNotBlank() && a.seats.isBlank()) "Add its seats in the aircraft's details (like C30 Y150) to also start from a cabin with those seats." else "Exits over the wing, and galleys between cabins, are added in the editor.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text("Or", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            PanelCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                for (m in others) {
                    val planes = users[m.id].orEmpty()
                    val name = nameOf(m)
                    if (onUse != null) {
                        val note = if (planes.isEmpty()) "changes show wherever it's used" else "shared with ${planes.joinToString { it.registration }}: changes show on all"
                        StartItem(Icons.Outlined.FlightTakeoff, name, "${count(m.total, "seat")} · $note") { previewing = m }
                    } else {
                        StartItem(Icons.Outlined.ContentCopy, name, "${count(m.total, "seat")} · a copy of it to change") { pick(m) }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                }
                StartItem(Icons.Outlined.FileOpen, "Open a seat map file", "One someone shared from Arctern") { open() }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                StartItem(Icons.Outlined.AddBox, "Start empty", (if (emptyRows == 10) "Ten rows" else count(emptyRows, "row")) + " of economy to shape") { pick(empty) }
            }
        }
    }
    naming?.let { m ->
        val named = m.airline.ifBlank { airline }
        SeatMapNameDialog(
            "Name the seat map", named, m.name.ifBlank { SeatMaps.defaultName(a.typeCode, a.model, named, maps) }, "Continue",
            onDone = { air, name, _ -> naming = null; draft(m.copy(id = 0, airline = air, name = name)) },
            onDismiss = { naming = null },
            taken = { air, name -> SeatMaps.withName(air, name, maps) != null },
        )
    }
    problem?.let { CantOpenDialog(it) { problem = null } }
    previewing?.let { m ->
        SeatMapPreviewDialog(
            m, nameOf(m), typeOf(m).ifBlank { a.typeCode }, SeatMaps.seatsNote(a.seats, m), "Use this map",
            onConfirm = { previewing = null; onUse?.invoke(m.id) },
            onDismiss = { previewing = null },
        )
    }
}

/**
 * Asks for a seat map's [airline] and [name] (filled in) under [title], and its aircraft type when [typeCode] isn't null:
 * a map being made, or one renamed. Airlines and types are suggested from [ref] (an airline picked as its name, a type
 * as its ICAO code; [typeSuggestions]); [suggest] gives the name for an airline and type until the name is typed in.
 * [onDone] takes them trimmed (the type as given when not asked); a name is needed, one that is not [taken] for the
 * airline.
 */
@Composable
internal fun SeatMapNameDialog(
    title: String,
    airline: String,
    name: String,
    confirm: String,
    onDone: (airline: String, name: String, typeCode: String) -> Unit,
    onDismiss: () -> Unit,
    typeCode: String? = null,
    ref: ReferenceData? = null,
    suggest: ((airline: String, typeCode: String) -> String)? = null,
    taken: (airline: String, name: String) -> Boolean = { _, _ -> false },
) {
    var air by remember { mutableStateOf(airline) }
    var type by remember { mutableStateOf(typeCode.orEmpty()) }
    var named by remember { mutableStateOf(name.ifBlank { suggest?.invoke(airline, typeCode.orEmpty()).orEmpty() }) }
    var typed by remember { mutableStateOf(name.isNotBlank()) }
    val airlines = suggestionsOf(Suggest.AIRLINES, ref) // made off the main thread, once per reference data
    val planes = suggestionsOf(Suggest.TYPES, ref)
    fun suggested() {
        if (!typed && suggest != null) named = suggest(air.trim(), type.trim().uppercase(Locale.ROOT))
    }
    val clashes = named.isNotBlank() && taken(air.trim(), named.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("It goes by its airline and name, telling it from the airline's other cabins.", style = MaterialTheme.typography.bodyMedium)
                AutoCompleteField(
                    "Airline", air,
                    { v -> air = (if (" · " in v && v in airlines) v.substringAfter(" · ") else v).take(SeatMaps.MAX_NAME); suggested() },
                    airlines, Modifier.fillMaxWidth(),
                )
                if (typeCode != null) {
                    AutoCompleteField(
                        "Aircraft type", type,
                        { v -> type = (if (" · " in v && v in planes) v.substringBefore(" · ") else v).take(SeatMaps.MAX_TYPE); suggested() },
                        planes, Modifier.fillMaxWidth(),
                        supportingText = ref?.plane(type.trim())?.name ?: "Its ICAO code, like A388 or B77W",
                    )
                }
                OutlinedTextField(
                    value = named, onValueChange = { named = it.take(SeatMaps.MAX_NAME); typed = true }, label = { Text("Name") }, singleLine = true,
                    isError = clashes, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(if (clashes) "One of the airline's seat maps has this name" else "Its type and a letter, or the airline's own name for the cabin") },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(air.trim(), named.trim(), type.trim().uppercase(Locale.ROOT)) }, enabled = named.isNotBlank() && !clashes) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Aircraft types to suggest ("A320 · Airbus A320", [planeSuggestions]): the airliners whose cabins the app
 * knows ([SeatMaps.cabinLength]) first, those offered before anything is typed; each part by its code.
 */
internal fun typeSuggestions(planes: List<String>): List<String> =
    planes.sortedWith(compareBy({ SeatMaps.cabinLength(it.substringBefore(" · "), SeatMap.MAIN) == null }, { it }))

@Composable
private fun StartItem(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Up to [max] bytes of the stream (InputStream.readNBytes needs Android 13). */
private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** The seat map's name in lower case words for sentences ("business"). */
internal fun cabinWord(cabin: Char): String = SeatMap.CABIN_NAMES[cabin].orEmpty().lowercase(Locale.ROOT)
