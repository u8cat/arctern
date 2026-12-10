package pl.u8cat.arctern.ui.map

import android.content.Context
import android.graphics.PointF
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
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
}

/**
 * A MapLibre map in Compose, following the screen's lifecycle. [style] is the style JSON ([MapStyle]); a new one
 * replaces the old. [data] fills the style's GeoJSON sources (source id to GeoJSON), again whenever it changes.
 * [placeCamera] places the camera, given the map's size in dp: once the first style has loaded and the map has its
 * size, and again whenever [cameraKey] changes. [onCamera] hears where the camera is, at each step of a move. [onClick] gets taps (screen pixels). A map that
 * isn't [interactive] doesn't move under the finger, so it can sit in a scrolling page; it draws into a texture,
 * so it can be clipped to a card's rounded corners. A [transparent] map draws into a see-through texture, so where
 * it draws nothing (the space around the globe, black otherwise) the background of [modifier] shows; a change of it
 * makes a new map, its camera placed again.
 */
@Composable
internal fun ArcternMap(
    style: String,
    data: Map<String, String>,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    transparent: Boolean = false,
    cameraKey: Any? = Unit,
    placeCamera: (map: MapLibreMap, width: Double, height: Double) -> Unit = { _, _, _ -> },
    onCamera: ((CameraPosition) -> Unit)? = null,
    onClick: ((MapLibreMap, PointF) -> Unit)? = null,
) {
    // MapLibre fixes a map's surface when the map is made.
    key(transparent) { MapHost(style, data, modifier, interactive, transparent, cameraKey, placeCamera, onCamera, onClick) }
}

@Composable
private fun MapHost(
    style: String,
    data: Map<String, String>,
    modifier: Modifier,
    interactive: Boolean,
    transparent: Boolean,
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

    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) { mapView.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> if (!resumed) { mapView.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> if (resumed) { mapView.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> if (started) { mapView.onStop(); started = false }
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }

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
            m.addOnCameraMoveListener { camera?.invoke(m.cameraPosition) }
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
        m.setStyle(Style.Builder().fromJson(style)) { s ->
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
