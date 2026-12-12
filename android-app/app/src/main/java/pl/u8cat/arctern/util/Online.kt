package pl.u8cat.arctern.util

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONObject

/**
 * The open online services Arctern can use. Each is optional and the user decides, on the welcome screen at first
 * launch and later in Settings → Online services; with all of them off Arctern works fully offline. Each service says
 * what it sends and to whom.
 */
object Online {
    enum class Service(internal val key: String, val title: String, val description: String) {
        MAP_TILES(
            "tiles", "Map detail",
            "Roads, towns and airport runways as you zoom in, from OpenFreeMap (tiles.openfreemap.org), which sees the " +
                "map area you view. What you have seen stays on the phone for later. When off, the globe and the map " +
                "show the world map that comes with the app, and places you viewed before.",
        ),
        OSM_LOOKUPS(
            "osm", "Runways and gates from OpenStreetMap",
            "Finds the runway and gate of a flight recording you attach. Only its positions near the airports are sent, " +
                "to OpenStreetMap's servers (overpass-api.de, or maps.vk.com when that one is busy).",
        ),
        EXCHANGE_RATES(
            "rates", "Exchange rates",
            "Adds the latest months' exchange rates from Frankfurter (frankfurter.dev) to the ones the app comes with, " +
                "for prices paid since. Nothing about your flights is sent.",
        ),
    }

    private const val PREFS = "online_prefs"
    private val on: Map<Service, MutableState<Boolean>> = Service.entries.associateWith { mutableStateOf(false) }

    /** False until the user has made the choice on the welcome screen. Compose state. */
    var chosen by mutableStateOf(true)
        private set

    fun isOn(service: Service): Boolean = on.getValue(service).value

    val allOff: Boolean get() = Service.entries.none(::isOn)

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        for (s in Service.entries) on.getValue(s).value = prefs.getBoolean(s.key, false)
        chosen = prefs.getBoolean("chosen", false)
    }

    fun set(context: Context, service: Service, value: Boolean) {
        on.getValue(service).value = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(service.key, value) }
    }

    /** Which services are on, for a backup. */
    fun toJson(): JSONObject = JSONObject().apply { for (s in Service.entries) put(s.key, isOn(s)) }

    /** Turns each service on or off as a backup holds it; one it doesn't mention stays as it is. */
    fun restore(context: Context, o: JSONObject) {
        for (s in Service.entries) if (o.opt(s.key) is Boolean) set(context, s, o.getBoolean(s.key))
    }

    /** The welcome screen's answer: [services] on, the rest off. */
    fun choose(context: Context, services: Set<Service>) {
        for (s in Service.entries) set(context, s, s in services)
        confirm(context)
    }

    /** The welcome screen is done, with the services as they are now (as a restored backup set them, say). */
    fun confirm(context: Context) {
        chosen = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("chosen", true) }
    }
}
