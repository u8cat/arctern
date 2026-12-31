package pl.u8cat.arctern.util

import android.content.Context
import com.caverock.androidsvg.SVG
import org.json.JSONObject
import java.util.Locale

/**
 * Country flags: flat 4:3 drawings in assets/flags/<code>.svg (from flag-icons, MIT License), found by the country names
 * airports.json uses (assets/country-codes.json).
 */
object Flags {
    private const val TABLE = "country-codes.json"
    private const val DIR = "flags"

    /** Flag codes by country name, and by IATA code for airports whose country as named no longer exists. */
    class Codes(private val countries: Map<String, String>, private val airports: Map<String, String>) {
        private val byLowerCase by lazy { countries.mapKeys { it.key.lowercase(Locale.ROOT) } }

        /**
         * The flag code of an airport in [country]: by its [iata] code where that is listed, else by the country's name
         * (in any letter case, as a name typed by hand may be).
         */
        fun of(country: String, iata: String = ""): String? =
            airports[iata.trim().uppercase(Locale.ROOT)] ?: countries[country.trim()] ?: byLowerCase[country.trim().lowercase(Locale.ROOT)]
    }

    /** The table in [json] (the asset's format: {"countries": {name: code}, "airports": {IATA: code}}). */
    fun parse(json: String): Codes {
        val o = JSONObject(json)
        fun map(key: String): Map<String, String> = o.optJSONObject(key)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
        return Codes(map("countries"), map("airports"))
    }

    @Volatile
    private var codes: Codes? = null

    /** Drawings read so far by code; null for a code without one. */
    private val drawings = HashMap<String, SVG?>()

    private fun codes(context: Context): Codes =
        codes ?: synchronized(this) {
            codes ?: runCatching { parse(context.assets.open(TABLE).bufferedReader().use { it.readText() }) }
                .getOrElse { Codes(emptyMap(), emptyMap()) }
                .also { codes = it }
        }

    /** The flag of an airport in [country] (with IATA code [iata]) when read already, else null (reads nothing). */
    fun cached(country: String, iata: String = ""): SVG? {
        val code = codes?.of(country, iata)?.lowercase(Locale.ROOT) ?: return null
        return synchronized(drawings) { drawings[code] }
    }

    /** The flag of an airport in [country] (with IATA code [iata]), or null without one (reads assets: call off the main thread). */
    fun flag(context: Context, country: String, iata: String = ""): SVG? {
        val code = codes(context).of(country, iata)?.lowercase(Locale.ROOT) ?: return null
        synchronized(drawings) { if (code in drawings) return drawings[code] }
        val svg = runCatching { context.assets.open("$DIR/$code.svg").use { SVG.getFromInputStream(it) } }.getOrNull()
        synchronized(drawings) { drawings[code] = svg }
        return svg
    }
}
