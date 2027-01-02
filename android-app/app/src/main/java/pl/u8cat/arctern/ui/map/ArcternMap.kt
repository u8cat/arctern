package pl.u8cat.arctern.ui.map

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.util.DisplayMetrics
import android.view.Gravity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import pl.u8cat.arctern.util.Online

/** MapLibre, set up for the app: started once, online only while Settings → Online services allows Map detail. */
internal object MapEngine {
    fun start(context: Context) {
        MapLibre.getInstance(context.applicationContext)
        // Offline, the map draws the bundled world map and the tiles it keeps from earlier visits.
        MapLibre.setConnected(Online.isOn(Online.Service.MAP_TILES))
    }

    /** Whether this phone can draw maps: MapLibre needs OpenGL ES 3.0, and without it a map would crash the app. */
    fun supported(context: Context): Boolean = known ?: run {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        // Unknown counts as able, as before this check.
        (am?.deviceConfigurationInfo?.reqGlEsVersion?.let { drawsMaps(it) } ?: true).also { known = it }
    }

    /** [supported], once asked. */
    private var known: Boolean? = null

    /** Whether a phone with OpenGL ES [glEsVersion] (major in the upper 16 bits, minor in the lower) can draw maps. */
    fun drawsMaps(glEsVersion: Int): Boolean = glEsVersion >= 0x30000

    /** What shows in place of a map on a phone that can't draw one. */
    const val UNSUPPORTED = "This phone can't draw maps: they need OpenGL ES 3.0."
}

/**
 * A MapLibre map in Compose, following the screen's lifecycle. [style] is the style JSON ([MapStyle]); a new one
 * replaces the old. [data] fills the style's GeoJSON sources (source id to GeoJSON), again whenever it changes.
 * [placeCamera] places the camera, given the map's size in dp: once the first style has loaded and the map has its
 * size, and again whenever [cameraKey] changes. [onCamera] hears where the camera is, at each step of a move, from
 * the first placement on. [onClick] gets taps (screen pixels). A map that
 * isn't [interactive] doesn't move under the finger, so it can sit in a scrolling page; it draws into a texture,
 * so it can be clipped to a card's rounded corners. A [transparent] map draws into a see-through texture, so where
 * it draws nothing (the space around the globe, black otherwise) the background of [modifier] shows; a change of it
 * makes a new map, its camera placed again. A [paused] map is paused as if its screen were (while something covers it),
 * drawing nothing new, and goes on as its screen does once it no longer is.
 */
@Composable
internal fun ArcternMap(
    style: String,
    data: Map<String, String>,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    transparent: Boolean = false,
    paused: Boolean = false,
    cameraKey: Any? = Unit,
    placeCamera: (map: MapLibreMap, width: Double, height: Double) -> Unit = { _, _, _ -> },
    onCamera: ((CameraPosition) -> Unit)? = null,
    onClick: ((MapLibreMap, PointF) -> Unit)? = null,
) {
    if (!MapEngine.supported(LocalContext.current)) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(
                MapEngine.UNSUPPORTED, Modifier.padding(24.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    // MapLibre fixes a map's surface when the map is made.
    key(transparent) { MapHost(style, data, modifier, interactive, transparent, paused, cameraKey, placeCamera, onCamera, onClick) }
}

@Composable
private fun MapHost(
    style: String,
    data: Map<String, String>,
    modifier: Modifier,
    interactive: Boolean,
    transparent: Boolean,
    paused: Boolean,
    cameraKey: Any?,
    placeCamera: (map: MapLibreMap, width: Double, height: Double) -> Unit,
    onCamera: ((CameraPosition) -> Unit)?,
    onClick: ((MapLibreMap, PointF) -> Unit)?,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapEngine.start(context)
        val options = MapLibreMapOptions.createFromAttributes(context).localIdeographFontFamily("sans-serif")
            .textureMode(!interactive || transparent).translucentTextureSurface(transparent)
        MapView(context, options).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Style?>(null) }
    var styled by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf<IntSize?>(null) }
    var placedFor by remember { mutableStateOf<Any?>(NotPlaced) }
    val click by rememberUpdatedState(onClick)
    val camera by rememberUpdatedState(onCamera)
    val place by rememberUpdatedState(placeCamera)

    // The map ends only when it leaves the screen. The lifecycle it follows can change under it: a tab shown again
    // gets a new one from Navigation, while its old screen may still be on show. Then it follows the new one.
    val life = remember { MapLife(mapView::onStart, mapView::onResume, mapView::onPause, mapView::onStop, mapView::onDestroy) }
    DisposableEffect(mapView) { onDispose { life.end() } }
    DisposableEffect(lifecycle) {
        val leave = life.follow(lifecycle)
        onDispose { leave() }
    }
    LaunchedEffect(paused) { life.hold(paused) }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.apply {
                isLogoEnabled = false
                isTiltGesturesEnabled = false
                attributionGravity = Gravity.BOTTOM or Gravity.START
                compassGravity = Gravity.BOTTOM or Gravity.END
                if (!interactive) setAllGesturesEnabled(false)
                val dp = context.resources.displayMetrics.density
                setAttributionMargins((6 * dp).toInt(), 0, 0, (6 * dp).toInt())
                setCompassMargins(0, 0, (12 * dp).toInt(), (12 * dp).toInt())
            }
            // Heard once the camera was first placed: until then, a new map stands where its style puts it.
            m.addOnCameraMoveListener { if (placedFor !== NotPlaced) camera?.invoke(m.cameraPosition) }
            m.addOnMapClickListener { latLng ->
                val handler = click ?: return@addOnMapClickListener false
                handler(m, m.projection.toScreenLocation(latLng))
                true
            }
            map = m
        }
    }

    LaunchedEffect(map, style) {
        val m = map ?: return@LaunchedEffect
        loaded = null
        m.setStyle(Style.Builder().fromJson(style).withImage(MapStyle.DOT_ROOM_IMAGE, dotRoomImage())) { s ->
            loaded = s
            styled = true
        }
    }

    LaunchedEffect(map, styled, size, cameraKey) {
        val m = map ?: return@LaunchedEffect
        val s = size?.takeIf { it.width > 0 && it.height > 0 } ?: return@LaunchedEffect
        if (!styled || placedFor == cameraKey) return@LaunchedEffect
        val density = context.resources.displayMetrics.density
        place(m, s.width / density.toDouble(), s.height / density.toDouble())
        placedFor = cameraKey
        camera?.invoke(m.cameraPosition)
    }

    LaunchedEffect(loaded, data) {
        val s = loaded ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        for ((id, json) in data) s.getSourceAs<GeoJsonSource>(id)?.setGeoJson(json)
    }

    AndroidView(factory = { mapView }, modifier = modifier.onSizeChanged { size = it })
}

/** Before the camera was placed for any key. */
private object NotPlaced

/**
 * [MapStyle.DOT_ROOM_IMAGE]: see-through, [MapStyle.DOT_ROOM_IMAGE_SIZE] dp square. MapLibre sizes an image by its
 * density, one pixel per dp at 160 dpi.
 */
private fun dotRoomImage(): Bitmap =
    createBitmap(MapStyle.DOT_ROOM_IMAGE_SIZE, MapStyle.DOT_ROOM_IMAGE_SIZE).apply {
        eraseColor(Color.TRANSPARENT)
        density = DisplayMetrics.DENSITY_DEFAULT
    }

/**
 * Takes a map through its lifecycle, each step once and in order: started from [Lifecycle.State.STARTED] on, also
 * resumed at [Lifecycle.State.RESUMED] (unless [hold] holds it paused), paused and stopped again below them. After
 * [end], nothing more.
 */
internal class MapLife(
    private val start: () -> Unit,
    private val resume: () -> Unit,
    private val pause: () -> Unit,
    private val stop: () -> Unit,
    private val destroy: () -> Unit,
) {
    private var started = false
    private var resumed = false
    private var ended = false

    /** The state last gone to ([to]), and whether the map is held paused in it ([hold]). */
    private var state = Lifecycle.State.INITIALIZED
    private var held = false

    /** Held ([on]), the map is paused while its lifecycle is resumed, as while something covers it; let go, it is as that is again. */
    fun hold(on: Boolean) {
        held = on
        to(state)
    }

    /**
     * Follows [lifecycle], going straight to where it is now: not through the steps up from the start that a new
     * observer is sent first, which would stop a running map and start it again. The returned function stops following.
     */
    fun follow(lifecycle: Lifecycle): () -> Unit {
        var joined = false
        val observer = LifecycleEventObserver { _, event -> if (joined) to(event.targetState) }
        lifecycle.addObserver(observer)
        joined = true
        to(lifecycle.currentState)
        return { lifecycle.removeObserver(observer) }
    }

    fun to(state: Lifecycle.State) {
        if (ended) return
        this.state = state
        val beStarted = state.isAtLeast(Lifecycle.State.STARTED)
        val beResumed = state.isAtLeast(Lifecycle.State.RESUMED) && !held
        if (beStarted && !started) { start(); started = true }
        if (beResumed && !resumed) { resume(); resumed = true }
        if (!beResumed && resumed) { pause(); resumed = false }
        if (!beStarted && started) { stop(); started = false }
    }

    /** Paused and stopped if need be, then destroyed. */
    fun end() {
        if (ended) return
        to(Lifecycle.State.CREATED)
        ended = true
        destroy()
    }
}
