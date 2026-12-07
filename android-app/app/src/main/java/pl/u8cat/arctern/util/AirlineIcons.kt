package pl.u8cat.arctern.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.scale
import pl.u8cat.arctern.data.Flight
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Airline icons: the ones bundled with the app (assets/airline-icons.json, public-domain logos only; where each comes
 * from is in android-app/airline-icons/SOURCES.md) and the user's own, one per airline, kept as small PNGs in the
 * app's files and in backups. An airline is known by its ICAO code, else its IATA code ([key]); the user's icon wins.
 */
object AirlineIcons {
    private const val DIR = "airline-icons"
    private const val ASSET = "airline-icons.json"

    /** Side of a user icon as kept, in pixels: sharp at 44 dp on any screen. */
    const val SIZE_PX = 192

    /** Largest image file read for an icon, against damaged or hostile files. */
    private const val MAX_FILE_BYTES = 20L shl 20

    /** One shape of a bundled icon: SVG path data in the icon's viewport, filled and/or stroked (ARGB colours). */
    class Shape(val path: String, val fill: Long?, val stroke: Long?, val strokeWidth: Float, val evenOdd: Boolean)

    class Bundled(val icao: String, val iata: String, val name: String, val width: Float, val height: Float, val shapes: List<Shape>)

    /** The user's icons by [key]; Compose state, so cards change as soon as one is set. */
    private val user = mutableStateMapOf<String, Bitmap>()

    private var bundledByIcao by mutableStateOf<Map<String, Bundled>>(emptyMap())
    private var bundledByIata by mutableStateOf<Map<String, Bundled>>(emptyMap())

    @Volatile
    private var loaded = false

    /** The code an airline's icon is kept under: its ICAO code, else its IATA code; null without either. */
    fun key(icao: String, iata: String): String? =
        icao.trim().uppercase(Locale.ROOT).ifEmpty { iata.trim().uppercase(Locale.ROOT) }.ifEmpty { null }

    fun key(f: Flight): String? = key(f.airlineIcao, f.airlineIata)

    fun user(key: String?): Bitmap? = key?.let { user[it] }

    /** The bundled icon of [f]'s airline: by its ICAO code, or by its IATA code when it has no ICAO code. */
    fun bundled(f: Flight): Bundled? {
        val icao = f.airlineIcao.trim().uppercase(Locale.ROOT)
        return if (icao.isNotEmpty()) bundledByIcao[icao] else bundledByIata[f.airlineIata.trim().uppercase(Locale.ROOT)]
    }

    /** Reads the bundled icons and the user's (blocking: call off the main thread). */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val bundled = try {
            context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
        } catch (e: java.io.FileNotFoundException) {
            emptyList()
        }
        bundledByIcao = bundled.filter { it.icao.isNotEmpty() }.associateBy { it.icao }
        bundledByIata = bundled.filter { it.iata.isNotEmpty() }.associateBy { it.iata }
        dir(context).listFiles()?.forEach { file ->
            val key = file.nameWithoutExtension
            if (file.extension == "png") BitmapFactory.decodeFile(file.path)?.let { user[key] = it }
        }
    }

    /** The bundled icons in [json] (the asset's format: {"icons":[{icao, iata, name, w, h, paths:[{d, fill…}]}]}). */
    fun parse(json: String): List<Bundled> {
        val icons = JSONObject(json).optJSONArray("icons") ?: return emptyList()
        return (0 until icons.length()).map { i ->
            val o = icons.getJSONObject(i)
            val paths = o.getJSONArray("paths")
            Bundled(
                icao = o.optString("icao").uppercase(Locale.ROOT),
                iata = o.optString("iata").uppercase(Locale.ROOT),
                name = o.optString("name"),
                width = o.getDouble("w").toFloat(),
                height = o.getDouble("h").toFloat(),
                shapes = (0 until paths.length()).map { j ->
                    val p = paths.getJSONObject(j)
                    Shape(
                        path = p.getString("d"),
                        fill = p.optString("fill").takeIf { it.isNotEmpty() }?.let(::color),
                        stroke = p.optString("stroke").takeIf { it.isNotEmpty() }?.let(::color),
                        strokeWidth = p.optDouble("strokeWidth", 0.0).toFloat(),
                        evenOdd = p.optBoolean("evenOdd", false),
                    )
                },
            )
        }
    }

    /** "#RRGGBB" or "#AARRGGBB" as ARGB. */
    private fun color(hex: String): Long {
        val digits = hex.removePrefix("#")
        val value = digits.toLong(16)
        return if (digits.length == 6) 0xFF000000L or value else value
    }

    private fun dir(context: Context) = File(context.filesDir, DIR)

    private fun file(context: Context, key: String) = File(dir(context), "$key.png")

    /** Makes the image at [uri] the icon of the airline with [key]. False when it can't be read as an image. */
    fun set(context: Context, key: String, uri: Uri): Boolean {
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (size > MAX_FILE_BYTES) return false
        val bitmap = decode(context, uri) ?: return false
        return save(context, key, square(bitmap))
    }

    /** Removes the user's icon of the airline with [key] (its bundled icon, if any, shows again). */
    fun remove(context: Context, key: String) {
        file(context, key).delete()
        user.remove(key)
    }

    /** The user's icons as PNG files, for a backup. */
    fun files(context: Context): List<Pair<String, File>> =
        user.keys.sorted().map { it to file(context, it) }.filter { it.second.isFile }

    /**
     * Restores an icon from a backup ([png]: its file). Unless [overwrite], an icon the user already has for that
     * airline stays. False when the file isn't an image.
     */
    fun restore(context: Context, key: String, png: ByteArray, overwrite: Boolean): Boolean {
        val k = key.trim().uppercase(Locale.ROOT)
        if (!validKey(k) || (!overwrite && k in user)) return false
        val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return false
        return save(context, k, square(bitmap))
    }

    /** Removes all the user's icons (before a backup replaces the logbook). */
    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
        user.clear()
    }

    /** A key as found in a backup: letters and digits only, so it can't name a file elsewhere. */
    fun validKey(key: String) = key.length in 2..4 && key.all { it in 'A'..'Z' || it in '0'..'9' }

    private fun save(context: Context, key: String, bitmap: Bitmap): Boolean {
        if (!validKey(key)) return false
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        dir(context).mkdirs()
        val target = file(context, key)
        val temp = File(target.path + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            temp.delete()
            return false
        }
        user[key] = bitmap
        return true
    }

    /** Decodes a picked image, already reduced near [SIZE_PX] (and turned upright, on Android 9+). */
    private fun decode(context: Context, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val side = min(info.size.width, info.size.height)
                if (side > SIZE_PX * 2) decoder.setTargetSampleSize(side / (SIZE_PX * 2))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val side = min(bounds.outWidth, bounds.outHeight)
            val options = BitmapFactory.Options().apply { inSampleSize = max(1, side / (SIZE_PX * 2)) }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }
    } catch (e: Exception) {
        null
    }

    /** The middle square of [bitmap], scaled to [SIZE_PX]. */
    private fun square(bitmap: Bitmap): Bitmap {
        val side = min(bitmap.width, bitmap.height)
        val cropped = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        return if (side == SIZE_PX) cropped else cropped.scale(SIZE_PX, SIZE_PX)
    }
}
