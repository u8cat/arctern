package pl.u8cat.arctern.ui.screens

import android.content.Context
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import pl.u8cat.arctern.ui.ArcternViewModel
import pl.u8cat.arctern.ui.ScreenTopBar
import pl.u8cat.arctern.ui.isAppInDarkTheme
import pl.u8cat.arctern.ui.map.AirportCard
import pl.u8cat.arctern.ui.map.ArcternMap
import pl.u8cat.arctern.ui.map.MapAirport
import pl.u8cat.arctern.ui.map.MapCamera
import pl.u8cat.arctern.ui.map.MapFocus
import pl.u8cat.arctern.ui.map.MapData
import pl.u8cat.arctern.ui.map.MapEngine
import pl.u8cat.arctern.ui.map.MapPalette
import pl.u8cat.arctern.ui.map.MapRoute
import pl.u8cat.arctern.ui.map.MapStyle
import pl.u8cat.arctern.ui.map.RouteCard
import pl.u8cat.arctern.ui.map.SkyView
import pl.u8cat.arctern.ui.map.SpaceBackdrop
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.RouteColors

private val markerColors = listOf(
    0xFF60A5FA.toInt(), // blue
    0xFF22D3EE.toInt(), // cyan
    0xFFF59E0B.toInt(), // amber
    0xFFF472B6.toInt(), // pink
    0xFF34D399.toInt(), // green
    0xFFA78BFA.toInt(), // violet
)

internal object MapPrefs {
    private const val PREFS = "map_prefs"
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun viewId(c: Context): String = prefs(c).getString("view", "globe") ?: "globe"
    fun setViewId(c: Context, id: String) { prefs(c).edit { putString("view", id) } }
    fun markerColor(c: Context): Int = prefs(c).getInt("marker_color", 0xFF22D3EE.toInt())
    fun setMarkerColor(c: Context, color: Int) { prefs(c).edit { putInt("marker_color", color) } }

    /** These choices for a backup; colours as "#RRGGBB". */
    fun toJson(c: Context): JSONObject = JSONObject()
        .put("view", viewId(c))
        .put("markerColor", hex(markerColor(c)))

    /** Takes the choices a backup holds; one missing or unknown stays as it is. Older backups' map style is left. */
    fun restore(c: Context, o: JSONObject) {
        o.optString("view").takeIf { it == "globe" || it == "map" }?.let { setViewId(c, it) }
        color(o.optString("markerColor"))?.let { setMarkerColor(c, it) }
    }

    private fun hex(color: Int) = "#%06X".format(color and 0xFFFFFF)

    private fun color(hex: String): Int? =
        if (Regex("#[0-9A-Fa-f]{6}").matches(hex)) (0xFF000000 or hex.substring(1).toLong(16)).toInt() else null
}

@Composable
fun MapScreen(vm: ArcternViewModel = viewModel()) {
    // Cancelled flights left out; null until read, so whether they are read comes with them.
    val stored by vm.storedFlownFlights.collectAsStateWithLifecycle()
    val flights = stored.orEmpty()
    val loaded = stored != null
    val ref by vm.refData.collectAsStateWithLifecycle()
    val issues by vm.flightIssues.collectAsStateWithLifecycle()
    // The routes, their airports and their GeoJSON, worked out off the main thread (a long logbook means thousands of
    // great circles) again only when the flights, the reference data or which flights are still to come change
    // ([ArcternViewModel.mapLayers]); those of the flights before a change until it's done.
    val layers by vm.mapLayers.collectAsStateWithLifecycle()
    // Whether they are of the flights now.
    val current = layers?.takeIf { it.flights === flights && it.ref === ref } != null
    val routes = layers?.routes.orEmpty()
    // Until the airports and the flights are read, and the routes worked out: not "No flight routes yet" meanwhile.
    val loading = ref == null || !loaded || layers == null || (!current && routes.isEmpty())

    val context = LocalContext.current
    // Read each time the tab opens, so choices restored from a backup show.
    var viewId by remember { mutableStateOf(MapPrefs.viewId(context)) }
    var markerColor by remember { mutableIntStateOf(MapPrefs.markerColor(context)) }
    // Open until a tap outside it, Back or the tab being left (not kept with the tab's saved state), as a menu.
    var showSettings by remember { mutableStateOf(false) }

    // Flight opened from an airport's or a route's card; drawn over the map so the map keeps its place.
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    val detail = detailId?.let { id -> flights.firstOrNull { it.id == id } }

    val dark = isAppInDarkTheme()
    // The routes' colors are the style's, by band: a switch of theme only restyles them.
    val style = remember(dark, viewId) { MapStyle.build(if (dark) MapPalette.DARK else MapPalette.LIGHT, globe = viewId == "globe") }
    val airports = layers?.airports.orEmpty()
    val routeJson = layers?.routeJson
    val airportJson = remember(airports, markerColor) { MapData.airports(airports, markerColor) }
    var selected by remember { mutableStateOf<MapAirport?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var route by remember { mutableStateOf<MapRoute?>(null) }
    val touch = with(LocalDensity.current) { 22.dp.toPx() }
    // Where the globe faces, for the stars behind it; read only when they are drawn.
    val sky = remember { mutableStateOf<SkyView?>(null) }
    // Where the map looks (latitude, longitude, zoom, bearing): each visit to the tab makes a new map, and it
    // opens here. Kept while other tabs are open, and if Android closes the app in the background.
    var lastView by rememberSaveable { mutableStateOf<DoubleArray?>(null) }
    // The first map since the app started holds up the screen for a moment while MapLibre's engine starts: it is made
    // once the tab has come in (Navigation resumes a tab when it has faded in), so the screen shows at once, with its
    // spinner. Later maps are made with the screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val makeMap by produceState(MapLibre.hasInstance(), lifecycle) {
        if (!value) {
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            value = true
        }
    }

    // The last one enabled wins: a flight's details first, then the settings panel, then an airport's or route's card.
    BackHandler(enabled = detail == null && (selected != null || route != null)) { selected = null; route = null }
    BackHandler(enabled = showSettings) { showSettings = false }
    BackHandler(enabled = detail != null) { detailId = null }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                ScreenTopBar(
                    title = "Flight Map",
                    actions = {
                        IconButton(onClick = { showSettings = !showSettings }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Tune, contentDescription = "Map settings")
                        }
                    },
                )
            },
            contentWindowInsets = WindowInsets(0),
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                // Space around the globe, seen through the map; always see-through, so a switch between light and
                // dark only restyles the map and keeps its view.
                SpaceBackdrop(dark, { sky.value }, Modifier.fillMaxSize())
                // A view kept only once there are airports: the one before them is no view of the user's.
                val hasAirports = rememberUpdatedState(airports.isNotEmpty())
                if (makeMap) ArcternMap(
                    style = style,
                    data = listOfNotNull(MapStyle.AIRPORTS to airportJson, routeJson?.let { MapStyle.ROUTES to it }).toMap(),
                    modifier = Modifier.fillMaxSize(),
                    transparent = true,
                    // Under a flight's details, which have a map of their own, it rests: one map drawing at a time.
                    paused = detail != null,
                    // Placed again once the airports are in (the tab's flights or the reference data read late).
                    cameraKey = airports.isNotEmpty(),
                    placeCamera = { map, width, height ->
                        val v = lastView
                        if (v == null) placeCamera(map, airports, globe = viewId == "globe", width, height)
                        else map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(
                                CameraPosition.Builder().target(LatLng(v[0], v[1])).zoom(v[2]).bearing(v[3]).build(),
                            ),
                        )
                    },
                    onCamera = { c ->
                        c.target?.let {
                            sky.value = SkyView(it.latitude, it.longitude, c.bearing)
                            if (hasAirports.value) lastView = doubleArrayOf(it.latitude, it.longitude, c.zoom, c.bearing)
                        }
                    },
                    onClick = { map, at ->
                        val near = RectF(at.x - touch, at.y - touch, at.x + touch, at.y + touch)
                        val airport = map.queryRenderedFeatures(near, MapStyle.AIRPORT_LAYER)
                            .firstNotNullOfOrNull { f -> f.getNumberProperty("i")?.toInt()?.let { airports.getOrNull(it) } }
                        val line = if (airport != null) null else map.queryRenderedFeatures(
                            RectF(at.x - touch / 2, at.y - touch / 2, at.x + touch / 2, at.y + touch / 2), MapStyle.ROUTE_LAYER,
                        ).firstOrNull()
                        val tapped = line?.let { f ->
                            MapRoute(
                                f.getStringProperty("from") ?: "?",
                                f.getStringProperty("to") ?: "?",
                                RouteColors.Use(f.getNumberProperty("flown")?.toInt() ?: 0, f.getNumberProperty("upcoming")?.toInt() ?: 0),
                                f.getNumberProperty("k")?.toInt()?.let { MapData.flightsOn(routes, it) }.orEmpty(),
                            )
                        }
                        if (airport !== selected || tapped != route) expanded = false
                        selected = airport
                        route = tapped
                    },
                )

                selected?.let { a ->
                    AirportCard(
                        airport = a,
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        onFlightClick = { detailId = it.id },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    )
                }
                route?.let { r ->
                    RouteCard(
                        route = r,
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        onFlightClick = { detailId = it.id },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    )
                }

                if (showSettings) {
                    // A touch anywhere outside the panel (on the map or a card) closes it, and goes no further.
                    Box(
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false).consume()
                                do {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                                showSettings = false
                            }
                        },
                    )
                    MapSettingsPanel(
                        viewId = viewId,
                        markerColor = markerColor,
                        dark = dark,
                        onView = { viewId = it; MapPrefs.setViewId(context, it) },
                        onMarkerColor = { markerColor = it; MapPrefs.setMarkerColor(context, it) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 8.dp)
                            .width(210.dp),
                    )
                }

                when {
                    !MapEngine.supported(context) -> Unit // the map's place says why there is none
                    loading || !makeMap -> {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    routes.isEmpty() -> {
                        Text(
                            "No flight routes yet.\nFlights with airport codes show their routes here.",
                            modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        detail?.let { FlightDetailScreen(flight = it, taxi = ref?.taxiTimes, ref = ref, issues = issues[it.id].orEmpty(), onBack = { detailId = null }) }
    }
}

/** The first view: the globe turned to the airports' middle, or the flat map around all of them. */
private fun placeCamera(map: MapLibreMap, airports: List<MapAirport>, globe: Boolean, width: Double, height: Double) {
    val view = when {
        airports.isEmpty() -> MapFocus(25.0, 10.0, 1.0)
        globe -> {
            // The whole globe, turned to the airports' middle: a logbook's airports seldom fit on one side.
            val middle = MapCamera.globe(airports.map { doubleArrayOf(it.lon, it.lat) }, width, height, padding = 24.0)
            MapFocus(middle.lat.coerceIn(-35.0, 35.0), middle.lon, maxOf(middle.zoom, 1.0).coerceAtMost(4.0))
        }
        else -> MapCamera.flat(airports.map { doubleArrayOf(it.lon, it.lat) }, width, height, padding = 32.0, maxZoom = 8.0)
    }
    map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(LatLng(view.lat, view.lon)).zoom(view.zoom).build()))
}

@Composable
private fun MapSettingsPanel(
    viewId: String,
    markerColor: Int,
    dark: Boolean,
    onView: (String) -> Unit,
    onMarkerColor: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("View", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            listOf("globe" to "Globe", "map" to "Flat map").forEach { (id, name) ->
                OptionRow(name, selected = viewId == id) { onView(id) }
            }
            if (!Online.isOn(Online.Service.MAP_TILES)) {
                Text(
                    "Map detail is off: the map shows the world map that comes with the app and places viewed before. Turn on Map detail in Settings → Online services.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text("Flights on a route", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            RouteLegend(dark)

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Text("Marker color", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            ColorSwatches(selected = markerColor, onSelect = onMarkerColor)
        }
    }
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (selected) {
            Spacer(Modifier.weight(1f))
            Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ColorSwatches(selected: Int, onSelect: (Int) -> Unit) {
    // Spread over the panel's width: six at a fixed spacing were wider than the panel.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        markerColors.forEach { color ->
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .border(
                        width = if (color == selected) 2.5.dp else 0.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(color) },
                contentAlignment = Alignment.Center,
            ) {
                if (color == selected) {
                    Text("✓", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** What each route colour means: how many flights have gone between the two airports, either way. */
@Composable
private fun RouteLegend(dark: Boolean) {
    // The counts four to a row, then "Upcoming" on a line of its own.
    val counts = RouteColors.Band.entries.filter { it != RouteColors.Band.UPCOMING }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        (counts.chunked(4) + listOf(listOf(RouteColors.Band.UPCOMING))).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                row.forEach { band ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The line on a patch of map, light or dark as the map is, so it looks as it does there.
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color((if (dark) MapPalette.DARK.land else MapPalette.LIGHT.land).toColorInt()))
                                .padding(horizontal = 3.dp, vertical = 4.dp),
                        ) {
                            Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(band.color(dark))))
                        }
                        Text(
                            " ${band.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
