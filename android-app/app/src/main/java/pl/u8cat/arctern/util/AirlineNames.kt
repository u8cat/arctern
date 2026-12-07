package pl.u8cat.arctern.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Short airline names for the flight cards: "China Southern" for "China Southern Airlines", "Delta" for "Delta Air
 * Lines", but "Shenzhen Airlines" stays whole. Each one was chosen by hand (assets/airline-short-names.json, keyed by
 * the full name as in airlines.json); any other name is shown as it is.
 */
object AirlineNames {
    private const val ASSET = "airline-short-names.json"

    /** Compose state, so the cards change once the names are read. */
    private var shortNames by mutableStateOf<Map<String, String>>(emptyMap())

    @Volatile
    private var loaded = false

    /** Reads the short names (blocking: call off the main thread). */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        shortNames = try {
            context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
        } catch (e: java.io.FileNotFoundException) {
            emptyMap()
        }
    }

    /** The asset's {"names": {full name: short name}}. */
    fun parse(json: String): Map<String, String> {
        val names = JSONObject(json).optJSONObject("names") ?: return emptyMap()
        return names.keys().asSequence().associateWith { names.getString(it) }
    }

    /** The short name of an airline, else [name] itself. */
    fun short(name: String): String = shortNames[name.trim()] ?: name
}
