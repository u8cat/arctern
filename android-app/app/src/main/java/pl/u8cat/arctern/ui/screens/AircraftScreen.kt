package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.AirlineSeatReclineNormal
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.scale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOf
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.data.Flight
import pl.u8cat.arctern.data.SeatMap
import pl.u8cat.arctern.data.SeatMapSummary
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.PanelCard
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.util.AircraftLookup
import pl.u8cat.arctern.util.Format
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Planespotters
import pl.u8cat.arctern.util.SeatMaps
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate
import java.time.Month
import java.time.Period
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Longest side of a saved aircraft photo, in pixels. */
private const val PHOTO_MAX_PX = 2048

/** Which of the seat map's screens the aircraft page shows instead of itself. */
private enum class SeatScreen { NONE, VIEW, START, EDIT }

/**
 * An aircraft, by the [registration] a flight was flown under: its photo across the top (with its credit), what the
 * user looked up about it as tiles (model, age, airline, operator, the country with its flag, serial number, Mode S),
 * the flights flown on it in numbers, its seat map, and every flight on it, newest first ([onFlight] opens one). The
 * pencil opens the details' editor, [AircraftEditScreen]; the seat map has its own screens ([SeatMapViewScreen],
 * [SeatMapStartScreen], [SeatMapEditor]).
 */
@Composable
internal fun AircraftScreen(
    registration: String,
    onBack: () -> Unit,
    onFlight: ((Flight) -> Unit)? = null,
    vm: ArcternViewModel = viewModel(),
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var seatScreen by rememberSaveable { mutableStateOf(SeatScreen.NONE) }
    // A new map being made (from a usual cabin, a file or empty), as JSON so it outlives a configuration change.
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    // The map just saved, shown until the database's copy arrives.
    var saved by remember { mutableStateOf<SeatMap?>(null) }
    val all by vm.aircraft.collectAsStateWithLifecycle()
    val storedFlights by vm.storedFlights.collectAsStateWithLifecycle() // null until read
    val flights = storedFlights.orEmpty()
    val flightsLoaded = storedFlights != null
    val flown by vm.pastFlights.collectAsStateWithLifecycle()
    val ref by vm.refData.collectAsStateWithLifecycle()
    val key = Aircraft.key(registration)
    val aircraft = all.firstOrNull { it.registration == key }
    // Its seat map alone, read again after each change: not every map (there can be hundreds).
    val mapId = aircraft?.seatMapId
    val byId by remember(mapId) { mapId?.let { vm.seatMap(it) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val storedMap = byId?.takeIf { mapId != null && it.id == mapId }
    // The map just saved stands in only until the database has the aircraft's map; after that it's never shown
    // again, so one taken away (here or in the details) stays away.
    LaunchedEffect(mapId, storedMap) {
        if (saved != null && mapId != null && storedMap != null) saved = null
    }
    // Where the page is scrolled to, kept while the details' editor or a seat map screen shows instead.
    val scroll = rememberScrollState()
    if (editing && aircraft != null) {
        AircraftEditScreen(aircraft, vm, onClose = { editing = false }, seatMapShown = storedMap)
        return
    }
    val seatMap = storedMap ?: saved?.takeIf { aircraft?.seatMapId == null || it.id == aircraft.seatMapId }
    // The deck its seat map's view shows and where the view is scrolled to, kept together while the map's editor (opening
    // on that deck) or a seat's flight shows instead, or another tab; opened again, the view starts afresh, at its top.
    val mapDeck = rememberSaveable(seatMap?.id, seatScreen == SeatScreen.NONE) { mutableIntStateOf(NO_DECK) }
    val mapScroll = rememberSaveable(seatMap?.id, seatScreen == SeatScreen.NONE, saver = ScrollState.Saver) { ScrollState(0) }
    if (aircraft != null && seatScreen != SeatScreen.NONE) {
        val mine = mySeats(flights, aircraft.id)
        // Its flights' type when its details have none, for the usual cabins and the drawing's width.
        val typed = aircraft.copy(typeCode = SeatMaps.typeCode(aircraft, flights, ref))
        when (seatScreen) {
            SeatScreen.VIEW -> if (seatMap != null) {
                // A map without a type of its own goes by the aircraft's, as in the editor: its seats are described
                // (window, exit row…) as on that type.
                val shown = remember(seatMap, typed.typeCode) {
                    if (seatMap.typeCode.isBlank()) seatMap.copy(typeCode = typed.typeCode) else seatMap
                }
                // The other maps by their names only, for a new name to be checked against.
                val summaries by vm.seatMapSummaries.collectAsStateWithLifecycle()
                val named = remember(summaries) { summaries.orEmpty().map { it.asMap() } }
                SeatMapViewScreen(
                    typed, shown, SeatMaps.title(seatMap, aircraft, flights, ref), mine, all, named, ref,
                    typeOf = { SeatMaps.typeCode(it, flights, ref) },
                    airlineOf = { SeatMaps.defaultAirline(it, flights) },
                    onBack = { seatScreen = SeatScreen.NONE },
                    onEdit = { draft = null; seatScreen = SeatScreen.EDIT },
                    onUse = { ids -> if (seatMap.id != 0L) vm.useSeatMap(ids, seatMap.id) },
                    onRemove = { vm.removeSeatMap(aircraft.id); saved = null; seatScreen = SeatScreen.NONE },
                    onRename = { air, name, type -> seatMap.copy(airline = air, name = name, typeCode = type).let { m -> vm.saveSeatMap(aircraft.id, m); saved = m } },
                    onFlight = onFlight,
                    scroll = mapScroll,
                    shownDeck = mapDeck,
                )
                return
            }
            SeatScreen.START -> {
                // Every map in full: the start screen draws some of its airline's.
                val maps by vm.seatMaps.collectAsStateWithLifecycle()
                SeatMapStartScreen(
                    typed, all, maps, SeatMaps.defaultAirline(aircraft, flights),
                    onBack = { seatScreen = SeatScreen.NONE },
                    onDraft = { m -> draft = SeatMaps.toJson(m).toString(); seatScreen = SeatScreen.EDIT },
                    onUse = { id -> vm.useSeatMap(listOf(aircraft.id), id); saved = maps.firstOrNull { it.id == id }; seatScreen = SeatScreen.VIEW },
                )
                return
            }
            SeatScreen.EDIT -> {
                val start = draft?.let { runCatching { SeatMaps.fromJson(JSONObject(it), seatMap?.id ?: 0) }.getOrNull() } ?: seatMap
                if (start != null) {
                    SeatMapEditor(
                        typed.copy(typeCode = start.typeCode.ifBlank { typed.typeCode }), start, mine, title = SeatMaps.title(start, aircraft, flights, ref),
                        firstDeck = mapDeck.intValue,
                        onSave = { m -> vm.saveSeatMap(aircraft.id, m); saved = m; draft = null; seatScreen = SeatScreen.VIEW },
                        onClose = { draft = null; seatScreen = if (seatMap != null) SeatScreen.VIEW else SeatScreen.START },
                    )
                    return
                }
            }
            SeatScreen.NONE -> {}
        }
    }
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = aircraft?.id
        if (uri != null && id != null) scope.launch {
            val jpeg = withContext(Dispatchers.IO) { runCatching { preparePhoto(context, uri) }.getOrNull() }
            if (jpeg != null) vm.setAircraftPhoto(id, jpeg)
        }
    }
    val edit: (@Composable () -> Unit)? = if (aircraft == null) null else {
        { IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit the details") } }
    }
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = key,
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = edit,
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(scroll)) {
            if (aircraft == null) {
                // Nothing while the database hasn't answered: the flights aren't read yet, or one linked to the
                // aircraft says it is there.
                val loading = !flightsLoaded || flights.any { it.aircraftId != null && Aircraft.key(it.registration) == key }
                if (!loading) {
                    Text(
                        "This aircraft isn't saved yet: save the flight first.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                return@Column
            }
            PhotoHero(aircraft, vm, onPick = { picker.launch("image/*") })
            JetPhotosLink(key)
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val facts = factTiles(aircraft)
                if (facts.isEmpty()) NoDetailsCard(key, onAdd = { editing = true })
                val taken = flown.filter { it.aircraftId == aircraft.id }.sortedBy { it.flightDate }
                TileRows(facts + flightTiles(taken))
                SeatMapCard(
                    aircraft, seatMap, mySeats(flights, aircraft.id),
                    onOpen = { seatScreen = SeatScreen.VIEW }, onStart = { seatScreen = SeatScreen.START },
                )
                FlightsCard(flights.filter { it.aircraftId == aircraft.id }.sortedByDescending { it.flightDate }, onFlight)
            }
        }
    }
}

/**
 * The photo across the page, its credit on it; without one, Planespotters' photo when that service is on, else a place
 * to add one.
 */
@Composable
private fun PhotoHero(a: Aircraft, vm: ArcternViewModel, onPick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (a.photo.isEmpty()) {
        val online = Online.isOn(Online.Service.AIRCRAFT_PHOTOS)
        val found by produceState<Pair<Planespotters.Photo, ImageBitmap>?>(null, a.registration, online) {
            value = if (!online) null else withContext(Dispatchers.IO) {
                Planespotters.photo(a.registration)?.let { p -> Planespotters.image(p)?.let { p to it.asImageBitmap() } }
            }
        }
        found?.let { (photo, image) ->
            OnlinePhoto(a.registration, photo, image)
            return
        }
        Box(Modifier.fillMaxWidth().height(180.dp).background(colors.surfaceVariant), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.AddAPhoto, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(32.dp))
                TextButton(onClick = onPick) { Text("Add a photo") }
            }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(16f / 10f).background(colors.surfaceVariant)) {
        // Decoded no larger than it covers here ([AircraftPhotos]); at once when shown lately.
        val file = vm.photoFile(a.photo)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val image by produceState(remember(a.photo, w, h) { AircraftPhotos.cached(file, w, h) }, a.photo, w, h) {
            value = AircraftPhotos.cached(file, w, h) ?: withContext(Dispatchers.IO) { runCatching { AircraftPhotos.decode(file, w, h) }.getOrNull() }
        }
        image?.let {
            Image(it, contentDescription = "Photo of ${a.registration}", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (a.photoCredit.isNotBlank()) {
            Text(
                "© " + a.photoCredit.removePrefix("©").trim(), color = Color.White, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * A photo from Planespotters.net, as its terms ask: whole, the photographer named on it, and a tap opening its page there.
 */
@Composable
private fun OnlinePhoto(registration: String, photo: Planespotters.Photo, image: ImageBitmap) {
    val context = LocalContext.current
    val ratio = if (photo.width > 0 && photo.height > 0) photo.width.toFloat() / photo.height else 16f / 9f
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "Open the photo on Planespotters.net") { openLink(context, photo.link) },
    ) {
        Image(image, contentDescription = "Photo of $registration", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        Text(
            (if (photo.photographer.isNotEmpty()) "© ${photo.photographer} · " else "") + "Planespotters.net",
            color = Color.White, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** JetPhotos' search for [registration]: where to find more photos of it. */
internal fun jetPhotosUrl(registration: String): String =
    "https://www.jetphotos.com/registration/" + URLEncoder.encode(Aircraft.key(registration), "UTF-8")

/** A link to more photos of the aircraft on JetPhotos, opened only when tapped. */
@Composable
private fun JetPhotosLink(registration: String) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open JetPhotos") { openLink(context, jetPhotosUrl(registration)) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
        Text("Find more photos of $registration on JetPhotos", color = colors.primary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

/** What the user knows about [a], as tiles; none for what isn't known. */
private fun factTiles(a: Aircraft): List<Tile> = buildList {
    val model = a.model.ifBlank { a.typeCode }
    if (model.isNotBlank()) add(Tile(Icons.Filled.Flight, "Model", model, if (a.model.isBlank()) "" else a.typeCode))
    if (a.built.isNotBlank()) {
        val old = age(a.built)?.removeSuffix(" old")
        add(Tile(Icons.Outlined.CalendarMonth, "Age", old ?: builtText(a.built), if (old != null) "Built " + builtText(a.built) else "Built"))
    }
    val seats = Aircraft.seatCounts(a.seats)
    if (seats.isNotEmpty()) {
        add(Tile(Icons.Outlined.AirlineSeatReclineNormal, "Seats", "%,d".format(Format.numberLocale, seats.values.sum()), a.seats))
    }
    val airline = a.airline.ifBlank { a.airlineCode }
    if (airline.isNotBlank()) add(Tile(Icons.Outlined.Business, "Airline", airline, if (a.airline.isBlank()) "" else a.airlineCode))
    val operator = a.operator.ifBlank { a.operatorCode }
    if (operator.isNotBlank()) add(Tile(Icons.Outlined.Badge, "Operator", operator, if (a.operator.isBlank()) "" else a.operatorCode))
    if (a.country.isNotBlank()) {
        add(Tile(Icons.Outlined.Public, "Registered in", a.country, "", leading = {
            CountryFlag(a.country, "", Modifier.padding(end = 8.dp), height = 15.dp)
        }))
    }
    if (a.serialNumber.isNotBlank()) add(Tile(Icons.Outlined.Tag, "Serial number", a.serialNumber, "MSN", mono = true))
    if (a.modeS.isNotBlank()) add(Tile(Icons.Outlined.Sensors, "Mode S", a.modeS, "ICAO address", mono = true))
}

/** The flights flown on it ([taken], oldest first) in numbers: how many and how far, and the last and first. */
private fun flightTiles(taken: List<Flight>): List<Tile> {
    if (taken.isEmpty()) return emptyList()
    val count = "${taken.size} flight${if (taken.size == 1) "" else "s"}"
    return listOf(
        Tile(Icons.Outlined.Leaderboard, "My flights", count, "${Format.distance(taken.sumOf { it.distance })} on it"),
        Tile(Icons.Outlined.History, "Last flown", Format.date(taken.last().flightDate),
            if (taken.size > 1) "First " + Format.date(taken.first().flightDate) else ""),
    )
}

/** Before anything is known about it: what to add, and where to find it. */
@Composable
private fun NoDetailsCard(registration: String, onAdd: () -> Unit) {
    PanelCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nothing about $registration yet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Add its model, serial number, build date and airline. A flight tracker's page for $registration lists them.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add details")
            }
        }
    }
}

/** Every flight on it, newest first: the date, then the route and flight number; [onFlight] opens one. */
@Composable
private fun FlightsCard(flights: List<Flight>, onFlight: ((Flight) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    PanelCard(contentPadding = PaddingValues(start = 8.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
        Text(
            "My flights on it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
        )
        if (flights.isEmpty()) Text("None yet.", color = colors.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        flights.forEach { f ->
            val route = "${Format.code(f.departureIata, f.departureIcao)} → ${Format.code(f.arrivalIata, f.arrivalIcao)}"
            val open = onFlight?.let { Modifier.clickable(onClickLabel = "Open the flight") { it(f) } } ?: Modifier
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(open).padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(Format.date(f.flightDate), fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.width(88.dp))
                Column(Modifier.weight(1f)) {
                    Text(route, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    if (f.flightNumber.isNotBlank()) Text(f.flightNumber, fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
                if (onFlight != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * The aircraft's details, full screen: its photo (picked here, kept only with Save) and credit; model, type code,
 * serial number, when it was built (with the age) and Mode S; the seat map it uses (another one, its seats per cabin
 * with it, or none: the maps themselves stay as they are); airline, operator and country. Save keeps them; the cross
 * or back leaves everything as it was.
 */
@Composable
private fun AircraftEditScreen(a: Aircraft, vm: ArcternViewModel, onClose: () -> Unit, seatMapShown: SeatMap? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // What is typed is kept in saved state, so that a tab switch, a configuration change or the app being ended in the
    // background leaves the editor as it was.
    var model by rememberSaveable(a.id) { mutableStateOf(a.model) }
    var typeCode by rememberSaveable(a.id) { mutableStateOf(a.typeCode) }
    var serial by rememberSaveable(a.id) { mutableStateOf(a.serialNumber) }
    var built by rememberSaveable(a.id) { mutableStateOf(a.built) }
    var modeS by rememberSaveable(a.id) { mutableStateOf(a.modeS) }
    var seats by rememberSaveable(a.id) { mutableStateOf(a.seats) }
    var airline by rememberSaveable(a.id) { mutableStateOf(a.airline) }
    var airlineCode by rememberSaveable(a.id) { mutableStateOf(a.airlineCode) }
    var operator by rememberSaveable(a.id) { mutableStateOf(a.operator) }
    var operatorCode by rememberSaveable(a.id) { mutableStateOf(a.operatorCode) }
    var country by rememberSaveable(a.id) { mutableStateOf(a.country) }
    var credit by rememberSaveable(a.id) { mutableStateOf(a.photoCredit) }
    var seatMapId by rememberSaveable(a.id) { mutableStateOf(a.seatMapId) }
    // Whether the airline's and operator's codes came with an entry picked from the list: the name typed over, such a
    // code goes too, as it was the picked airline's. One typed or looked up stays.
    var airlineCodePicked by rememberSaveable(a.id) { mutableStateOf(false) }
    var operatorCodePicked by rememberSaveable(a.id) { mutableStateOf(false) }
    var choosingMap by remember(a.id) { mutableStateOf(false) }
    var mapQuery by remember(a.id) { mutableStateOf("") } // the search in the map choice
    var leaving by remember(a.id) { mutableStateOf(false) } // asking before changes are lost
    // A map picked from the list, shown first to confirm.
    var previewing by remember(a.id) { mutableStateOf<SeatMap?>(null) }
    // A photo picked here, or the one there was taken away; both kept only with Save. The picked one, too big for saved
    // state, waits in a file of the app's cache ([pickedPhotoFile]) while the editor is open, read back from there when
    // the editor comes back.
    var newPhoto by remember(a.id) { mutableStateOf<ByteArray?>(null) }
    var photoPicked by rememberSaveable(a.id) { mutableStateOf(false) }
    var photoRemoved by rememberSaveable(a.id) { mutableStateOf(false) }
    LaunchedEffect(a.id, photoPicked) {
        if (photoPicked && newPhoto == null) {
            newPhoto = withContext(Dispatchers.IO) { runCatching { pickedPhotoFile(context, a.id).readBytes() }.getOrNull() }
            if (newPhoto == null) photoPicked = false
        }
    }
    fun close() {
        pickedPhotoFile(context, a.id).delete()
        onClose()
    }
    val hasPhoto = newPhoto != null || (a.photo.isNotEmpty() && !photoRemoved)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { preparePhoto(context, uri) }.getOrNull()?.also { jpeg ->
                    val file = pickedPhotoFile(context, a.id)
                    file.delete() // never an earlier one's, should this one not be written
                    runCatching { file.writeBytes(jpeg) }
                }
            }?.let { newPhoto = it; photoPicked = true; photoRemoved = false }
        }
    }
    // The aircraft types, airlines and countries the app knows, to pick from ("A320 · Airbus A320"): a type picked
    // fills the model and type code, an airline its name and code.
    val ref by vm.refData.collectAsStateWithLifecycle()
    val planeOpts = suggestionsOf(Suggest.TYPES, ref)
    val airlineOpts = suggestionsOf(Suggest.AIRLINES, ref)
    val countryOpts = remember(ref) { ref?.countries.orEmpty() }
    // The seat maps by their names, types and seats, not their seats (there can be hundreds): what the choice lists. The
    // one chosen, and one previewed, are read in full.
    val summaries by vm.seatMapSummaries.collectAsStateWithLifecycle()
    val maps = summaries.orEmpty()
    val all by vm.aircraft.collectAsStateWithLifecycle()
    val flights by vm.flights.collectAsStateWithLifecycle()
    fun titleOf(m: SeatMap) = SeatMaps.title(m, all.firstOrNull { it.seatMapId == m.id } ?: a, flights, ref)
    // The map chosen: the aircraft page's at first, the one confirmed from the choice once picked, until read again here.
    var pickedMap by remember(a.id) { mutableStateOf(seatMapShown) }
    val chosenById by remember(seatMapId) { seatMapId?.let { vm.seatMap(it) } ?: flowOf(null) }
        .collectAsStateWithLifecycle(pickedMap?.takeIf { it.id == seatMapId })
    /** The code and name of a suggestion picked from [options]; null for text typed. */
    fun picked(text: String, options: List<String>): Pair<String, String>? =
        text.takeIf { " · " in it && it in options }?.let { it.substringBefore(" · ") to it.substringAfter(" · ") }
    val builtOk = built.isBlank() || Aircraft.parseBuilt(built) != null
    val seatsOk = Aircraft.parseSeats(seats) != null
    val edited = a.copy(
        model = model.trim(), typeCode = typeCode.trim().uppercase(), serialNumber = serial.trim(),
        built = if (built.isBlank()) "" else Aircraft.parseBuilt(built) ?: a.built, modeS = modeS.trim().uppercase(),
        airline = airline.trim(), airlineCode = airlineCode.trim().uppercase(), operator = operator.trim(),
        operatorCode = operatorCode.trim().uppercase(), country = country.trim(), photoCredit = if (hasPhoto) credit.trim() else "",
        seats = Aircraft.parseSeats(seats) ?: a.seats, seatMapId = seatMapId,
    )
    val changed = edited != a || newPhoto != null || (photoRemoved && a.photo.isNotEmpty())
    // Anything typed or picked, read or not ("20" in Built, which Save waits on): Back or the cross asks before it is
    // lost, as the flight form does. Read when leaving, not captured: Back's handler can be one from an earlier
    // composition.
    val touched = rememberUpdatedState(
        changed || listOf(model, typeCode, serial, built, modeS, seats, airline, airlineCode, operator, operatorCode, country, credit) !=
            listOf(a.model, a.typeCode, a.serialNumber, a.built, a.modeS, a.seats, a.airline, a.airlineCode, a.operator, a.operatorCode, a.country, a.photoCredit),
    )
    fun leave() {
        if (touched.value) leaving = true else close()
    }
    BackHandler(onBack = ::leave)
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Discard the changes?") },
            text = { Text("The aircraft stays as it was.") },
            confirmButton = { TextButton(onClick = { leaving = false; close() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Keep editing") } },
        )
    }

    // Looking it up online (adsbdb or Flightera): empty fields are filled in; values that differ from the user's are
    // offered in a dialog. Nothing is kept until Save.
    val provider = Online.aircraftLookup
    var lookingUp by remember(a.id) { mutableStateOf(false) }
    var lookupNote by remember(a.id) { mutableStateOf<String?>(null) }
    var differing by remember(a.id) { mutableStateOf<List<LookupValue>>(emptyList()) }
    var differingSource by remember(a.id) { mutableStateOf("") }
    fun lookUp() {
        lookingUp = true
        lookupNote = null
        scope.launch {
            val result = vm.lookUpAircraft(a.registration)
            lookingUp = false
            when (result) {
                is AircraftLookup.Result.Failed -> lookupNote = result.message
                is AircraftLookup.Result.Ok -> {
                    val f = result.found
                    val values = listOf(
                        LookupValue("Model", model, f.model) { model = it },
                        LookupValue("Type code", typeCode, f.typeCode) { typeCode = it },
                        LookupValue("Serial number", serial, f.serialNumber) { serial = it },
                        LookupValue("Built", built, f.built) { built = it },
                        LookupValue("Mode S", modeS, f.modeS) { modeS = it },
                        LookupValue("Seats", seats, f.seats) { seats = it },
                        LookupValue("Airline", airline, f.airline) { airline = it },
                        LookupValue("Airline code", airlineCode, f.airlineCode) { airlineCode = it; airlineCodePicked = false },
                        LookupValue("Country", country, f.country) { country = it },
                    ).filter { it.found.isNotBlank() }
                    val filled = values.filter { it.current.isBlank() }
                    filled.forEach { it.set(it.found) }
                    differing = values.filter { it.current.isNotBlank() && !it.current.trim().equals(it.found, ignoreCase = true) }
                    differingSource = result.source
                    // A source without the country (Flightera never gives it): the registration's nationality mark
                    // gives it, for an empty field only.
                    val markCountry = if (f.country.isBlank() && country.isBlank()) ref?.registrationCountry(a.registration) else null
                    markCountry?.let { country = it }
                    val parts = listOfNotNull(
                        filled.takeIf { it.isNotEmpty() }?.let { it.joinToString { v -> v.phrase } + " from ${result.source}" },
                        markCountry?.let { "the country from the registration" },
                    )
                    lookupNote = when {
                        parts.isNotEmpty() -> "Filled in " + parts.joinToString(", and ") + ". Check them, then save."
                        differing.isEmpty() -> "Nothing new from ${result.source}."
                        else -> null
                    }
                }
            }
        }
    }
    if (differing.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { differing = emptyList() },
            title = { Text("Different on $differingSource") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    differing.forEach { v ->
                        Text("${v.label}: ${v.found}", style = MaterialTheme.typography.bodyMedium)
                        Text("Mine: ${v.current}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    differing.forEach { it.set(it.found) }
                    lookupNote = "Took " + differing.joinToString { it.phrase } + " from $differingSource. Check them, then save."
                    differing = emptyList()
                }) { Text("Use these") }
            },
            dismissButton = { TextButton(onClick = { differing = emptyList() }) { Text("Keep mine") } },
        )
    }
    if (choosingMap) {
        // Its type's maps first (as typed here, else its flights'), then its airline's, then the rest by name: each map's
        // place worked out once ([mapChoiceOrder]), not at each comparison.
        val type = typeCode.trim().ifBlank { SeatMaps.typeCode(a.copy(typeCode = ""), flights, ref) }
        val sorted = remember(maps, all, flights, ref, type, airline) { mapChoiceOrder(maps, all, flights, ref, a, type, airline) }
        // Searched as in Settings: each word typed in a map's title, airline, name, type or its model, or an aircraft
        // using it.
        val q = mapQuery.trim()
        val shown = remember(sorted, seatMapId, q) {
            val typed = SeatMaps.words(q)
            mapChoicesBy(sorted, seatMapId, q, { it.map.id }) { SeatMaps.relevance(typed, it.searched) }
        }
        AlertDialog(
            onDismissRequest = { choosingMap = false },
            title = { Text("Seat map of ${a.registration}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mapQuery, onValueChange = { mapQuery = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Airline, name, type or registration") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        trailingIcon = {
                            if (mapQuery.isNotEmpty()) IconButton(onClick = { mapQuery = "" }) { Icon(Icons.Filled.Close, contentDescription = "Clear the search") }
                        },
                    )
                    if (q.isNotEmpty() && shown.none { it.map.id != seatMapId }) {
                        Text("No seat map matches “$q”.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // Lazily: there may be hundreds (a seat map package's).
                    LazyColumn {
                        items(shown, key = { it.map.id }) { c ->
                            val m = c.map
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    // Read in full to be shown.
                                    .clickable { scope.launch { vm.loadSeatMap(m.id)?.let { previewing = it } } }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = m.id == seatMapId, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(c.title, style = MaterialTheme.typography.bodyLarge)
                                    Text("${count(m.total, "seat")} · ${m.seatsText}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingMap = false }) { Text("Cancel") } },
        )
    }
    previewing?.let { m ->
        SeatMapPreviewDialog(
            m, titleOf(m), SeatMaps.typeOf(m, all.filter { it.seatMapId == m.id }, flights, ref).ifBlank { typeCode.trim().uppercase() },
            SeatMaps.seatsNote(seats, m), "Use this map",
            onConfirm = { pickedMap = m; seatMapId = m.id; seats = SeatMaps.seatsWith(seats, m); previewing = null; choosingMap = false },
            onDismiss = { previewing = null },
        )
    }
    Scaffold(
        topBar = {
            ScreenTopBar(
                title = "Edit ${a.registration}",
                navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.Filled.Close, contentDescription = "Cancel") } },
                actions = {
                    Button(
                        onClick = {
                            vm.saveAircraft(edited, newPhoto, removePhoto = newPhoto == null && photoRemoved)
                            close()
                        },
                        enabled = builtOk && seatsOk && changed, modifier = Modifier.padding(end = 8.dp),
                    ) { Text("Save") }
                },
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(
            // Above the keyboard, so the field being typed in scrolls into view.
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (provider != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = ::lookUp, enabled = !lookingUp, modifier = Modifier.fillMaxWidth()) {
                        if (lookingUp) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Outlined.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Look up ${a.registration} on " + if (provider == Online.Service.FLIGHTERA) "Flightera" else "adsbdb.com")
                    }
                    lookupNote?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                }
            }
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PhotoThumbnail(a, newPhoto, photoRemoved, vm)
                        Column {
                            TextButton(onClick = { picker.launch("image/*") }) { Text(if (hasPhoto) "Replace the photo" else "Add a photo") }
                            if (hasPhoto) TextButton(onClick = { newPhoto = null; photoPicked = false; photoRemoved = true; credit = "" }) { Text("Remove") }
                        }
                    }
                    if (hasPhoto) Field("Photo credit", credit, { credit = it }, "Who took the photo", Modifier.fillMaxWidth())
                }
            }
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Aircraft", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    AutoCompleteField(
                        "Model", model,
                        { t -> picked(t, planeOpts)?.let { (code, name) -> model = name; typeCode = code } ?: run { model = t } },
                        planeOpts, Modifier.fillMaxWidth(), supportingText = "As named in full: Airbus A320-214",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AutoCompleteField(
                            "Type code", typeCode,
                            { t -> picked(t, planeOpts)?.let { (code, name) -> typeCode = code; if (model.isBlank()) model = name } ?: run { typeCode = t } },
                            planeOpts, Modifier.weight(1f), supportingText = "ICAO: A320",
                        )
                        Field("Serial number", serial, { serial = it }, "MSN", Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = built, onValueChange = { built = it }, label = { Text("Built") }, singleLine = true,
                            isError = !builtOk, modifier = Modifier.weight(1f),
                            supportingText = { Text(if (!builtOk) "2007, 2007-11 or 2007-11-15" else Aircraft.parseBuilt(built)?.let(::age) ?: "2007-11") },
                        )
                        Field("Mode S", modeS, { modeS = it }, "Hex: A1B2C3", Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        value = seats, onValueChange = { seats = it }, label = { Text("Seats") }, singleLine = true,
                        isError = !seatsOk, modifier = Modifier.fillMaxWidth(),
                        supportingText = {
                            Text(if (seatsOk) "By cabin: F first, C business, W premium economy, Y economy: C30 Y150" else "Like C30 Y150: a cabin letter and its seats")
                        },
                    )
                }
            }
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Seat map", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val chosen = seatMapId?.let { id -> chosenById?.takeIf { it.id == id } ?: pickedMap?.takeIf { it.id == id } }
                    if (chosen != null) {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(seatPalette().background).padding(horizontal = 8.dp)) {
                            SeatMapThumbnail(chosen, "Seat map ${titleOf(chosen)}")
                        }
                        Column {
                            Text(titleOf(chosen), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text("${count(chosen.total, "seat")} · ${chosen.seatsText}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text("None", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { mapQuery = ""; choosingMap = true }, enabled = maps.isNotEmpty()) { Text(if (chosen != null) "Choose another" else "Choose one") }
                        if (chosen != null) TextButton(onClick = { seatMapId = null }) { Text("Clear") }
                    }
                    Text(
                        if (maps.isEmpty()) "No seat maps yet: add one in Settings, under Seat maps, or on ${a.registration}'s page."
                        else "Choosing another or clearing it leaves the seat map as it is, in Settings under Seat maps.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PanelCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Who flies it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AutoCompleteField(
                            "Airline", airline,
                            { t ->
                                picked(t, airlineOpts)?.let { (code, name) -> airline = name; airlineCode = code; airlineCodePicked = true } ?: run {
                                    airline = t
                                    if (airlineCodePicked) { airlineCode = ""; airlineCodePicked = false }
                                }
                            },
                            airlineOpts, Modifier.weight(2f),
                        )
                        Field("Code", airlineCode, { airlineCode = it; airlineCodePicked = false }, null, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AutoCompleteField(
                            "Operator", operator,
                            { t ->
                                picked(t, airlineOpts)?.let { (code, name) -> operator = name; operatorCode = code; operatorCodePicked = true } ?: run {
                                    operator = t
                                    if (operatorCodePicked) { operatorCode = ""; operatorCodePicked = false }
                                }
                            },
                            airlineOpts, Modifier.weight(2f), supportingText = "When not the airline",
                        )
                        Field("Code", operatorCode, { operatorCode = it; operatorCodePicked = false }, null, Modifier.weight(1f))
                    }
                    AutoCompleteField("Country of registration", country, { country = it }, countryOpts, Modifier.fillMaxWidth())
                }
            }
            Text(
                "A flight tracker's page for ${a.registration} lists all of these.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * The seat maps the aircraft editor's choice lists: with a [query], those [score] finds (above 0), the best first, else
 * all of [sorted] as they are; the map [chosen] always first, found or not, so the current choice stays in sight.
 */
internal fun mapChoices(sorted: List<SeatMap>, chosen: Long?, query: String, score: (SeatMap) -> Double): List<SeatMap> =
    mapChoicesBy(sorted, chosen, query, { it.id }, score)

/** [mapChoices] of anything that stands for a map with the [id] it gives. */
internal fun <T> mapChoicesBy(sorted: List<T>, chosen: Long?, query: String, id: (T) -> Long, score: (T) -> Double): List<T> {
    val others = sorted.filter { id(it) != chosen }
    val found = if (query.isBlank()) others
    else others.map { it to score(it) }.filter { it.second > 0.0 }.sortedByDescending { it.second }.map { it.first }
    return listOfNotNull(sorted.firstOrNull { id(it) == chosen }) + found
}

/**
 * A map in the aircraft editor's choice ([mapChoiceOrder]): its summary, its title, and what a search looks in
 * ([SeatMaps.Searched]), made when first searched.
 */
internal class MapChoice(val map: SeatMapSummary, val title: String, named: List<String>, model: () -> String) {
    val searched: SeatMaps.Searched by lazy { SeatMaps.Searched(title, named, map.typeCode, model()) }
}

/**
 * [maps] as the aircraft editor's choice lists them for aircraft [a]: of [type] first (its own, else an aircraft's using
 * it, [SeatMaps.typeOf]; none when [type] is blank), then of [airline], then the rest, each by title (case aside; its
 * title as [SeatMaps.title] gives it with the first aircraft of [all] using it, else [a]). Each map's place is worked out
 * once, then sorted (stable, as [maps] come).
 */
internal fun mapChoiceOrder(
    maps: List<SeatMapSummary>, all: List<Aircraft>, flights: List<Flight>, ref: pl.u8cat.arctern.data.ReferenceData?, a: Aircraft,
    type: String, airline: String,
): List<MapChoice> {
    val usersByMap = all.filter { it.seatMapId != null }.groupBy { it.seatMapId }
    class Placed(val choice: MapChoice, val otherType: Boolean, val otherAirline: Boolean, val title: String)
    return maps.map { m ->
        val users = usersByMap[m.id].orEmpty()
        val stub = m.asMap()
        val title = SeatMaps.title(stub, users.firstOrNull() ?: a, flights, ref)
        Placed(
            MapChoice(m, title, listOf(m.airline, m.name) + users.map { it.registration }) { ref?.plane(m.typeCode)?.name.orEmpty() },
            otherType = type.isBlank() || !SeatMaps.typeOf(stub, users, flights, ref).equals(type, ignoreCase = true),
            otherAirline = airline.isBlank() || !m.airline.equals(airline.trim(), ignoreCase = true),
            title = title.lowercase(),
        )
    }.sortedWith(compareBy({ it.otherType }, { it.otherAirline }, { it.title })).map { it.choice }
}

/**
 * Aircraft photos as shown: each decoded reduced by the largest power of two that leaves it at least as large as the
 * [width] × [height] pixels it covers (cropped to fill them), so it is drawn no less sharp; the last few kept by file name
 * and size (24 MB of them).
 */
internal object AircraftPhotos {
    private val photos = object : LruCache<String, ImageBitmap>(24 shl 20) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** A photo's file has a name of its own (its aircraft and when it was set), never used for another photo. */
    private fun key(file: File, width: Int, height: Int) = "${file.name}:${width}x$height"

    /** The photo in [file] decoded for [width] × [height] lately, else null. */
    fun cached(file: File, width: Int, height: Int): ImageBitmap? = photos.get(key(file, width, height))

    /** The photo in [file] for [width] × [height] pixels ([decode]), kept for the next time; null when it can't be read. */
    fun decode(file: File, width: Int, height: Int): ImageBitmap? {
        val key = key(file, width, height)
        photos.get(key)?.let { return it }
        val bitmap = decode(width, height) { options -> BitmapFactory.decodeFile(file.path, options) } ?: return null
        return bitmap.asImageBitmap().also { photos.put(key, it) }
    }

    /**
     * An image [read] with the options given (bounds only first, then the pixels), reduced by the largest power of two
     * ([sampleSize]) that keeps it at least [width] × [height]; null when it can't be read.
     */
    fun decode(width: Int, height: Int, read: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        read(bounds)
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, width, height)
        return read(BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** The largest power of two that divides an image of [imageWidth] × [imageHeight] into one still [width] × [height] or more. */
    fun sampleSize(imageWidth: Int, imageHeight: Int, width: Int, height: Int): Int {
        if (imageWidth <= 0 || imageHeight <= 0 || width <= 0 || height <= 0) return 1
        var sample = 1
        while (imageWidth / (sample * 2) >= width && imageHeight / (sample * 2) >= height) sample *= 2
        return sample
    }
}

/** Where a photo picked in aircraft [id]'s editor waits until that editor closes: one per aircraft, as two tabs can each have one open. */
private fun pickedPhotoFile(context: Context, id: Long): File = File(context.cacheDir, "picked-aircraft-photo-$id.jpg")

/** The photo the editor would save: one just picked, else the aircraft's (unless removed), else an empty frame. */
@Composable
private fun PhotoThumbnail(a: Aircraft, picked: ByteArray?, removed: Boolean, vm: ArcternViewModel) {
    // Decoded no larger than the frame it covers ([AircraftPhotos]).
    val density = LocalDensity.current
    val w = with(density) { 112.dp.roundToPx() }
    val h = with(density) { 70.dp.roundToPx() }
    val image by produceState<ImageBitmap?>(null, a.photo, picked, removed) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    picked != null -> AircraftPhotos.decode(w, h) { options -> BitmapFactory.decodeByteArray(picked, 0, picked.size, options) }?.asImageBitmap()
                    a.photo.isNotEmpty() && !removed -> AircraftPhotos.decode(vm.photoFile(a.photo), w, h)
                    else -> null
                }
            }.getOrNull()
        }
    }
    val frame = Modifier.width(112.dp).height(70.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
    Box(frame, contentAlignment = Alignment.Center) {
        val shown = image
        if (shown != null) Image(shown, contentDescription = "Photo of ${a.registration}", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Outlined.AddAPhoto, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A value a lookup found ([found]) next to the editor's ([current]), and how to put it in the editor. */
private class LookupValue(val label: String, val current: String, val found: String, val set: (String) -> Unit) {
    /** How a note names it: "Mode S" as it is, "the build date" for Built, else the label in lower case. */
    val phrase: String get() = when (label) {
        "Mode S" -> "Mode S"
        "Built" -> "the build date"
        else -> label.lowercase()
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, hint: String?, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier,
        supportingText = hint?.let { { Text(it) } },
    )
}

/** When an aircraft was built ([Aircraft.built]), in words: "2007", "November 2007", or the day as dates are shown. */
internal fun builtText(built: String): String {
    val parts = built.split('-').mapNotNull { it.toIntOrNull() }
    return runCatching {
        when (parts.size) {
            1 -> "${parts[0]}"
            2 -> Month.of(parts[1]).getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " ${parts[0]}"
            3 -> Format.date(LocalDate.of(parts[0], parts[1], parts[2]).toEpochDay() * 86_400_000L)
            else -> built
        }
    }.getOrDefault(built)
}

/** How old an aircraft built on [built] ("2007", "2007-11", "2007-11-15") is today: "19 years old". */
internal fun age(built: String, today: LocalDate = LocalDate.now(ZoneOffset.UTC)): String? {
    val parts = built.split('-').mapNotNull { it.toIntOrNull() }
    val date = runCatching { LocalDate.of(parts[0], parts.getOrElse(1) { 7 }, parts.getOrElse(2) { 1 }) }.getOrNull() ?: return null
    if (date.isAfter(today)) return null
    val years = Period.between(date, today).years
    return if (years == 0) "Under a year old" else "$years year${if (years == 1) "" else "s"} old"
}

/** A picked image, turned upright, at most [PHOTO_MAX_PX] on its longer side, as JPEG; null if it can't be read. */
internal fun preparePhoto(context: Context, uri: Uri): ByteArray? {
    val bitmap: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
        // ImageDecoder applies the camera's EXIF orientation.
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val scale = min(1.0, PHOTO_MAX_PX.toDouble() / max(w, h))
            if (scale < 1) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_MAX_PX) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val scale = min(1.0, PHOTO_MAX_PX.toDouble() / max(decoded.width, decoded.height))
        if (scale < 1) decoded.scale((decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt()) else decoded
    }
    return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}
