package pl.u8cat.arctern.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import pl.u8cat.arctern.data.Flight
import org.json.JSONObject

/** Which airline a codeshare flight shows where there is room for only one: the one it was bought from, or the one that flew it. */
enum class Codeshare(override val label: String, override val short: String) : UnitChoice {
    TICKET("Ticket airline", "Ticket airline"),
    OPERATING("Operating airline", "Operating airline"),
}

/**
 * Settings → Flight card: what My Flights' cards show at the bottom besides the trip time (the price, in the currency it
 * was bought in, and the confirmation code; both off at first), and which airline codeshare flights show ([shown]).
 * Compose state, so the cards follow a change at once.
 */
object CardSettings {
    private const val PREFS = "card_prefs"

    var showPrice by mutableStateOf(false)
    var showConfirmation by mutableStateOf(false)
    var codeshare by mutableStateOf(Codeshare.TICKET)

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        showPrice = prefs.getBoolean("price", false)
        showConfirmation = prefs.getBoolean("confirmation", false)
        codeshare = Codeshare.entries.find { it.name == prefs.getString("codeshare", null) } ?: Codeshare.TICKET
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putBoolean("price", showPrice)
            putBoolean("confirmation", showConfirmation)
            putString("codeshare", codeshare.name)
        }
    }

    /** These settings for a backup. */
    fun toJson(): JSONObject = JSONObject()
        .put("price", showPrice)
        .put("confirmation", showConfirmation)
        .put("codeshare", codeshare.name)

    /** Takes the settings a backup holds; one missing or unknown stays as it is. Not saved: see [save]. */
    fun fromJson(o: JSONObject) {
        if (o.opt("price") is Boolean) showPrice = o.getBoolean("price")
        if (o.opt("confirmation") is Boolean) showConfirmation = o.getBoolean("confirmation")
        Codeshare.entries.find { it.name == o.optString("codeshare") }?.let { codeshare = it }
    }

    /** Whether [f] was flown by another airline than the one it was bought from. */
    fun isCodeshare(f: Flight): Boolean = f.operatingAirlineCode.isNotBlank() || f.operatingAirlineName.isNotBlank()

    /** The airline [f] counts under in statistics (top airlines, delays by airline, milestones), as [shown] picks it. */
    fun airline(f: Flight, mode: Codeshare = codeshare): String =
        shown(f, mode).let { it.airlineName.ifEmpty { it.airlineIata }.ifEmpty { it.airlineIcao } }

    /**
     * [f] as places with room for one airline show it (a card, a list row, the details' title): as bought, or with
     * [mode] OPERATING, as the airline that flew it, with that airline's name, code and flight number.
     */
    fun shown(f: Flight, mode: Codeshare = codeshare): Flight {
        if (mode == Codeshare.TICKET || !isCodeshare(f)) return f
        val code = f.operatingAirlineCode.trim().uppercase()
        return f.copy(
            airlineIata = if (code.length == 2) code else "",
            airlineIcao = if (code.length == 3) code else "",
            airlineName = f.operatingAirlineName.ifEmpty { code },
            flightNumber = f.operatingFlightNumber,
        )
    }
}
