package pl.u8cat.arctern.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

    /** The longest surname or given names kept, in characters: what the data page has room for. */
    const val MAX_NAME = 40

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
        surname = p.getString("surname", "").orEmpty().take(MAX_NAME)
        givenNames = p.getString("givenNames", "").orEmpty().take(MAX_NAME)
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
        if (o.has("surname")) surname = o.optString("surname").take(MAX_NAME)
        if (o.has("givenNames")) givenNames = o.optString("givenNames").take(MAX_NAME)
        o.optJSONArray("shown")?.let { a -> shown = parseShown((0 until a.length()).joinToString(",") { a.optString(it) }) }
    }

    /**
     * The photo, read scaled down (by [sampleSize]) rather than whole, as one from a backup may be of any size. Null when
     * there is none, or it can't be read or doesn't fit in memory.
     */
    fun readPhoto(context: Context, maxPx: Int): Bitmap? {
        val path = photoFile(context).takeIf { it.exists() }?.path ?: return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleSize(maxOf(bounds.outWidth, bounds.outHeight), maxPx) })
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /**
     * The largest power of two to divide a picture [longer] pixels on its longer side by that leaves it at least
     * [maxPx] long (1 for one no longer than that: read whole).
     */
    internal fun sampleSize(longer: Int, maxPx: Int): Int {
        val target = maxPx.coerceAtLeast(1)
        var sample = 1
        while (longer / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Keeps [jpeg] as the photo (null removes it). */
    fun setPhoto(context: Context, jpeg: ByteArray?) {
        val file = photoFile(context)
        if (jpeg == null) file.delete() else file.writeBytes(jpeg)
        photoVersion++
    }
}
