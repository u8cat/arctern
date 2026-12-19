package pl.u8cat.arctern.util

import org.json.JSONArray
import org.json.JSONObject
import pl.u8cat.arctern.data.Aircraft
import pl.u8cat.arctern.util.Flightera.text
import java.net.URLEncoder
import java.util.Locale

/** An aircraft's details by its registration, from adsbdb.com or Flightera, as Settings → Online services says. */
object AircraftLookup {
    /** What a lookup found, "" for what it didn't give. [airlineCode] is the code as the source gave it. */
    data class Found(
        val model: String = "",
        val typeCode: String = "",
        val serialNumber: String = "",
        val built: String = "",
        val modeS: String = "",
        val airline: String = "",
        val airlineCode: String = "",
        val country: String = "",
        val seats: String = "",
    )

    sealed interface Result {
        class Ok(val found: Found, val source: String) : Result
        class Failed(val message: String) : Result
    }

    /** A model in full from its maker and type: "Airbus", "A380 841" → "Airbus A380-841". */
    fun modelName(manufacturer: String, type: String): String {
        val t = Regex("""^([A-Z]*\d+[A-Z]*) (\d\w*)$""").replace(type.trim()) { "${it.groupValues[1]}-${it.groupValues[2]}" }
        val maker = manufacturer.trim()
        return when {
            t.isEmpty() -> ""
            maker.isEmpty() || t.startsWith(maker, ignoreCase = true) -> t
            else -> "$maker $t"
        }
    }

    /** adsbdb's /aircraft answer: the registered owner stands for the airline, its country for the country. */
    fun parseAdsbdb(json: String): Found? {
        val a = JSONObject(json).optJSONObject("response")?.optJSONObject("aircraft") ?: return null
        return Found(
            model = modelName(a.text("manufacturer"), a.text("type")),
            typeCode = a.text("icao_type").uppercase(Locale.ROOT),
            modeS = a.text("mode_s").uppercase(Locale.ROOT),
            airline = a.text("registered_owner"),
            airlineCode = a.text("registered_owner_operator_flag_code").uppercase(Locale.ROOT),
            country = a.text("registered_owner_country_name"),
        )
    }

    /** Flightera's /aircraft/info answer: its first flight stands for when it was built; seats by cabin. */
    fun parseFlightera(json: String): Found? {
        val t = json.trim()
        val a = (if (t.startsWith("[")) JSONArray(t).optJSONObject(0) else JSONObject(t).let { it.optJSONObject("aircraft") ?: it }) ?: return null
        if (a.text("reg").isEmpty() && a.text("model").isEmpty()) return null
        return Found(
            model = modelName(a.text("manufacturer"), a.text("model_spec")),
            typeCode = a.text("model").uppercase(Locale.ROOT),
            serialNumber = a.text("msn"),
            built = Aircraft.parseBuilt(a.text("first_flight").take(10)).orEmpty(),
            modeS = a.text("hex").uppercase(Locale.ROOT),
            airlineCode = a.text("airline").uppercase(Locale.ROOT),
            seats = seats(a.optJSONObject("seat_config")),
        )
    }

    /** Flightera's seat counts by cabin letter ({"C":78,"Y":371}) as [Aircraft.seats] keeps them; "" for none. */
    private fun seats(config: JSONObject?): String {
        if (config == null) return ""
        val text = config.keys().asSequence().joinToString(" ") { "$it${config.optInt(it)}" }
        return Aircraft.parseSeats(text).orEmpty()
    }

    /** Looks [registration] up with [provider], Flightera with [flighteraKey]. Blocking: call off the main thread. */
    fun lookUp(registration: String, provider: Online.Service?, flighteraKey: String): Result {
        val reg = Aircraft.key(registration)
        val path = URLEncoder.encode(reg, "UTF-8")
        return when (provider) {
            Online.Service.ADSBDB -> {
                val answer = WebApi.get("https://api.adsbdb.com/v0/aircraft/$path")
                    ?: return Result.Failed("Couldn't reach adsbdb.com. Check the internet connection and try again.")
                val found = if (answer.status == 200) runCatching { parseAdsbdb(answer.body) }.getOrNull() else null
                when {
                    found != null -> Result.Ok(found, "adsbdb.com")
                    answer.status == 200 || answer.status == 404 -> Result.Failed("adsbdb.com doesn't know $reg.")
                    answer.status == 429 -> Result.Failed("adsbdb.com is busy. Try again in a minute.")
                    else -> Result.Failed("adsbdb.com couldn't answer. Try again later.")
                }
            }
            Online.Service.FLIGHTERA -> {
                val notFound = "Flightera doesn't know $reg. It lists only aircraft in service."
                when (val answer = Flightera.get("/aircraft/info", mapOf("reg" to reg), flighteraKey, notFound)) {
                    is Flightera.Answer.Ok -> runCatching { parseFlightera(answer.json) }.getOrNull()
                        ?.let { Result.Ok(it, "Flightera") } ?: Result.Failed(notFound)
                    is Flightera.Answer.Failed -> Result.Failed(answer.message)
                }
            }
            else -> Result.Failed("Turn on aircraft details from adsbdb or Flightera in Settings → Online services.")
        }
    }
}
