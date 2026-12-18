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
    enum class Service(internal val key: String, val title: String, val description: String, val needsKey: Boolean = false) {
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
        AIRCRAFT_PHOTOS(
            "photos", "Aircraft photos",
            "Shows a photo of an aircraft you flew on, from Planespotters.net (api.planespotters.net), when you open its " +
                "page and haven't added your own. Its registration is sent. The photos are shown, not saved.",
        ),
        ADSBDB(
            "adsbdb", "Aircraft details from adsbdb",
            "Fills in an aircraft's model, type code, Mode S, airline and country when you look it up, from adsbdb.com. " +
                "Its registration is sent.",
        ),
        FLIGHTERA(
            "flightera", "Flight and aircraft data from Flightera",
            "Updates a flight's times, gates, terminals and aircraft when you ask, and fills in an aircraft's details " +
                "when you look it up, from Flightera (flightera.net) with your own API key. The flight number and date, " +
                "or the registration, are sent with your key.",
            needsKey = true,
        ),
    }

    /** How the services that call web APIs name themselves: some servers want a way to reach the app's makers. */
    const val USER_AGENT = "Arctern (+https://github.com/u8cat/arctern)"

    /** Services that do the same job (looking up an aircraft): turning one on turns the others off. */
    private val lookupProviders = setOf(Service.ADSBDB, Service.FLIGHTERA)

    /** The services turning [service] on turns off. */
    fun rivals(service: Service): Set<Service> = if (service in lookupProviders) lookupProviders - service else emptySet()

    /** Where aircraft are looked up, if anywhere. */
    val aircraftLookup: Service? get() = lookupProviders.firstOrNull(::isOn)

    /** The user's Flightera API key, "" when none; kept with these settings, so backups hold it too. Compose state. */
    var flighteraKey by mutableStateOf("")
        private set
    private const val FLIGHTERA_KEY = "flighteraKey"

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
        flighteraKey = prefs.getString(FLIGHTERA_KEY, null).orEmpty()
    }

    /** Turns [service] on or off; on turns its [rivals] off. */
    fun set(context: Context, service: Service, value: Boolean) {
        if (value) for (other in rivals(service)) store(context, other, false)
        store(context, service, value)
    }

    private fun store(context: Context, service: Service, value: Boolean) {
        on.getValue(service).value = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(service.key, value) }
    }

    /** Keeps [key] as the user's Flightera API key, trimmed; a blank one removes it. */
    fun setFlighteraKey(context: Context, key: String) {
        val trimmed = key.trim()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            if (trimmed.isEmpty()) remove(FLIGHTERA_KEY) else putString(FLIGHTERA_KEY, trimmed)
        }
        flighteraKey = trimmed
    }

    /** Which services are on, and the Flightera key when there is one, for a backup. */
    fun toJson(): JSONObject = JSONObject().apply {
        for (s in Service.entries) put(s.key, isOn(s))
        if (flighteraKey.isNotEmpty()) put(FLIGHTERA_KEY, flighteraKey)
    }

    /** Turns each service on or off as a backup holds it, and takes its Flightera key; what it doesn't mention stays. */
    fun restore(context: Context, o: JSONObject) {
        for (s in Service.entries) if (o.opt(s.key) is Boolean) set(context, s, o.getBoolean(s.key))
        (o.opt(FLIGHTERA_KEY) as? String)?.takeIf { it.isNotBlank() }?.let { setFlighteraKey(context, it) }
    }

    /** The welcome screen's answer: [services] on, the rest off. */
    fun choose(context: Context, services: Set<Service>) {
        for (s in Service.entries) if (s !in services) store(context, s, false)
        for (s in Service.entries) if (s in services) set(context, s, true)
        confirm(context)
    }

    /** The welcome screen is done, with the services as they are now (as a restored backup set them, say). */
    fun confirm(context: Context) {
        chosen = true
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean("chosen", true) }
    }
}
