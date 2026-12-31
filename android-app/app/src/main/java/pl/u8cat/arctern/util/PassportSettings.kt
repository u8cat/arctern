package pl.u8cat.arctern.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Settings → Flight passport (`passport_prefs`): whether the data page shows the user's name and photo ([personal], off
 * by default), the name, and which details show with them ([shown]). The photo is a file, `filesDir/` [PHOTO]. All of it
 * stays on the phone and in backups.
 */
object PassportSettings {
    /** The details shown with the name and photo, in the data page's order. */
    enum class Detail(val label: String, val key: String) {
        PHOTO("Photo", "photo"),
        NAME("Name", "name"),
        HOME("Home airport", "home"),
        MOST_FLOWN("Most flown route", "mostFlown"),
        SINCE("Flying since", "since"),
        ISSUED("Date of issue", "issued"),
    }

    const val PREFS = "passport_prefs"
    const val PHOTO = "passport-photo.jpg"

    var personal by mutableStateOf(false)
    var surname by mutableStateOf("")
    var givenNames by mutableStateOf("")
    var shown by mutableStateOf(Detail.entries.toSet())

    /** Bumped when the photo file changes, so screens showing it read it again. */
    var photoVersion by mutableStateOf(0)

    fun photoFile(context: Context) = File(context.filesDir, PHOTO)

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        personal = p.getBoolean("personal", false)
        surname = p.getString("surname", "").orEmpty()
        givenNames = p.getString("givenNames", "").orEmpty()
        shown = p.getString("shown", null)?.let(::parseShown) ?: Detail.entries.toSet()
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putBoolean("personal", personal)
            putString("surname", surname)
            putString("givenNames", givenNames)
            putString("shown", shown.joinToString(",") { it.key })
        }
    }

    private fun parseShown(text: String): Set<Detail> =
        text.split(',').mapNotNull { k -> Detail.entries.firstOrNull { it.key == k } }.toSet()

    /** For backups: `{personal, surname, givenNames, shown: [key, …]}`. */
    fun toJson(): JSONObject = JSONObject()
        .put("personal", personal)
        .put("surname", surname)
        .put("givenNames", givenNames)
        .put("shown", JSONArray(shown.map { it.key }))

    /** Takes a backup's values; those it lacks stay. */
    fun fromJson(o: JSONObject) {
        if (o.has("personal")) personal = o.optBoolean("personal")
        if (o.has("surname")) surname = o.optString("surname")
        if (o.has("givenNames")) givenNames = o.optString("givenNames")
        o.optJSONArray("shown")?.let { a -> shown = parseShown((0 until a.length()).joinToString(",") { a.optString(it) }) }
    }

    /** Keeps [jpeg] as the photo (null removes it). */
    fun setPhoto(context: Context, jpeg: ByteArray?) {
        val file = photoFile(context)
        if (jpeg == null) file.delete() else file.writeBytes(jpeg)
        photoVersion++
    }
}
