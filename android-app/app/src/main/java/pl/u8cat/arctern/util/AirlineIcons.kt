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
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.caverock.androidsvg.SVG
import pl.u8cat.arctern.data.Flight
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Airline icons: the ones bundled with the app (assets/airline-icons.json, public-domain logos only; where each comes
 * from is in android-app/airline-icons/SOURCES.md) and the user's own, one per airline, kept in the app's files and in
 * backups: a picture (PNG), a vector in the bundled icons' format (from an icon pack) or an SVG drawing. An airline is
 * known by its ICAO code, else its IATA code ([key]); the user's icon wins.
 */
object AirlineIcons {
    private const val DIR = "airline-icons"
    private const val ASSET = "airline-icons.json"

    /**
     * Height of a user's picture icon as kept, at most, in pixels: sharp at 44 dp (the largest it's shown) even on a
     * 4x screen (176 px). Smaller pictures keep their own size: never enlarged.
     */
    const val SIZE_PX = 192

    /** Largest image file read for an icon, against damaged or hostile files. */
    private const val MAX_FILE_BYTES = 20L shl 20

    /** Largest SVG file read for an icon. */
    private const val MAX_SVG_BYTES = 2L shl 20

    /** One shape of a bundled icon: SVG path data in the icon's viewport, filled and/or stroked (ARGB colours). */
    class Shape(val path: String, val fill: Long?, val stroke: Long?, val strokeWidth: Float, val evenOdd: Boolean)

    /** How a bundled icon is drawn on a dark card: as it is, on a light disc, or in the text colour. */
    enum class OnDark { PLAIN, DISC, INK }

    /**
     * A bundled icon. [lettering]: the airline's name written out (a wordmark, its only logo), wider than tall.
     * [onDark]: chosen by eye for this icon, or null to let the app judge by its colours. [from] (inclusive) and [to]
     * (exclusive), UTC-midnight millis: the period the codes were this airline's, for an airline whose codes another
     * airline uses now or used before; null: the icon serves the codes on any date.
     */
    class Bundled(
        val icao: String,
        val iata: String,
        val name: String,
        val width: Float,
        val height: Float,
        val shapes: List<Shape>,
        val lettering: Boolean = false,
        val onDark: OnDark? = null,
        val from: Long? = null,
        val to: Long? = null,
    ) {
        val dated: Boolean get() = from != null || to != null

        fun servesOn(date: Long): Boolean = (from == null || date >= from) && (to == null || date < to)
    }

    /**
     * The bundled icons by code. An icon dated for the flight's date comes first; an undated one serves any other date,
     * so an airline that no longer flies shows on its own old flights only, not on those of the airline that has its
     * codes now.
     */
    class Index(icons: List<Bundled>) {
        private val byIcao = icons.filter { it.icao.isNotEmpty() }.groupBy { it.icao }
        private val byIata = icons.filter { it.iata.isNotEmpty() }.groupBy { it.iata }

        /** By the ICAO code, or by the IATA code when there is no ICAO code. */
        fun find(icao: String, iata: String, date: Long): Bundled? {
            val code = icao.trim().uppercase(Locale.ROOT)
            val icons = if (code.isNotEmpty()) byIcao[code] else byIata[iata.trim().uppercase(Locale.ROOT)]
            return icons?.firstOrNull { it.dated && it.servesOn(date) } ?: icons?.firstOrNull { !it.dated }
        }
    }

    /** Widest an icon of the user's is kept (width / height); a wider image is cut at both ends. */
    private const val MAX_ASPECT = 4f

    /** The user's own icon for an airline, by kind; its file is `<key>.<ext>`. */
    sealed class Own(val ext: String) {
        class Picture(val bitmap: Bitmap, val tones: Tones) : Own("png")
        class Vector(val icon: Bundled) : Own("json")
        /** An SVG drawing, [width] by [height] in its own units. */
        class Svg(val svg: SVG, val width: Float, val height: Float, val tones: Tones) : Own("svg")
    }

    /**
     * How a picture or an SVG looks, read from its pixels, so it can be drawn like a bundled icon on light and dark
     * cards: the relative luminance of a sample of its visible pixels, its average colour, and whether it is all one
     * colour (a logo in a single colour, give or take the soft edges).
     */
    class Tones(val luminances: FloatArray, val average: Int, val oneColour: Boolean)

    /** [bitmap]'s [Tones], from its visible (mostly opaque) pixels. */
    fun tones(bitmap: Bitmap): Tones =
        tones(IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) })

    /**
     * The [Tones] of ARGB [pixels]: a sample of the visible ones (alpha 200 or more), every step-th of them so that about
     * 1,024 are taken. Worked out on the numbers themselves, none of them boxed: an icon pack's hundreds of pictures are
     * read at start.
     */
    fun tones(pixels: IntArray): Tones {
        var visible = 0
        for (p in pixels) if ((p ushr 24) >= 200) visible++
        if (visible == 0) return Tones(FloatArray(0), 0, oneColour = false)
        val step = max(1, visible / 1024)
        val sample = IntArray((visible + step - 1) / step)
        var seen = 0
        var taken = 0
        for (p in pixels) {
            if ((p ushr 24) < 200) continue
            if (seen % step == 0) sample[taken++] = p
            seen++
        }
        var rs = 0
        var gs = 0
        var bs = 0
        for (p in sample) {
            rs += (p shr 16) and 0xFF
            gs += (p shr 8) and 0xFF
            bs += p and 0xFF
        }
        val r = rs / sample.size
        val g = gs / sample.size
        val b = bs / sample.size
        // One colour: nine in ten of the pixels within a small distance of the average (edges and gradients aside).
        val distances = IntArray(sample.size) { i ->
            val p = sample[i]
            maxOf(abs(((p shr 16) and 0xFF) - r), abs(((p shr 8) and 0xFF) - g), abs((p and 0xFF) - b))
        }
        distances.sort()
        val oneColour = distances[(distances.size * 9) / 10 - if (distances.size >= 10) 1 else 0] <= 32
        return Tones(FloatArray(sample.size) { luminance(sample[it]) }, (0xFF shl 24) or (r shl 16) or (g shl 8) or b, oneColour)
    }

    /** WCAG relative luminance of an ARGB colour. */
    fun luminance(argb: Int): Float {
        fun linear(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return (0.2126 * linear((argb shr 16) and 0xFF) + 0.7152 * linear((argb shr 8) and 0xFF) + 0.0722 * linear(argb and 0xFF)).toFloat()
    }

    private val ownExts = listOf("png", "json", "svg")

    /** The user's icons by [key]; Compose state, so cards change as soon as one is set. */
    private val own = mutableStateMapOf<String, Own>()

    private var bundled by mutableStateOf(Index(emptyList()))

    @Volatile
    private var loaded = false

    /** The code an airline's icon is kept under: its ICAO code, else its IATA code; null without either. */
    fun key(icao: String, iata: String): String? =
        icao.trim().uppercase(Locale.ROOT).ifEmpty { iata.trim().uppercase(Locale.ROOT) }.ifEmpty { null }

    fun key(f: Flight): String? = key(f.airlineIcao, f.airlineIata)

    /** The user's own icon for the airline with [key], if any. */
    fun own(key: String?): Own? = key?.let { own[it] }

    /** Whether the user has an icon of their own for the airline with [key]. */
    fun hasOwn(key: String?): Boolean = key != null && key in own

    /** The bundled icon of [f]'s airline on its date: by its ICAO code, or by its IATA code when it has no ICAO code. */
    fun bundled(f: Flight): Bundled? = bundled.find(f.airlineIcao, f.airlineIata, f.flightDate)

    /** Reads the bundled icons and the user's (blocking: call off the main thread). */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        bundled = Index(
            try {
                context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) }
            } catch (e: java.io.FileNotFoundException) {
                emptyList()
            }
        )
        dir(context).listFiles()?.forEach { file ->
            read(file.extension, file.readBytes())?.let { own[file.nameWithoutExtension] = kept(it) }
        }
    }

    /**
     * An icon read at start as kept to be shown: from Android 9 on, a picture's pixels go to the graphics memory
     * (a hardware bitmap, drawn as it is, its tones read already), not the app's; before, hardware bitmaps take a file
     * descriptor each, of which Android 8 allows few, and can't be drawn into a picture of a passport page.
     */
    private fun kept(icon: Own): Own {
        if (icon !is Own.Picture || Build.VERSION.SDK_INT < 28) return icon
        val hardware = runCatching { icon.bitmap.copy(Bitmap.Config.HARDWARE, false) }.getOrNull() ?: return icon
        icon.bitmap.recycle() // read for this alone: its pixels go now, not at the next collection
        return Own.Picture(hardware, icon.tones)
    }

    /** The bundled icons in [json] (the asset's format: {"icons":[{icao, iata, name, w, h, paths:[{d, fill…}]}]}). */
    fun parse(json: String): List<Bundled> {
        val icons = JSONObject(json).optJSONArray("icons") ?: return emptyList()
        return (0 until icons.length()).map { i -> icon(icons.getJSONObject(i)) }
    }

    /**
     * One vector icon in the asset's format, as an icon pack's `<key>.json` holds it; throws if it isn't one, a path
     * that can't be drawn included.
     */
    fun parseIcon(json: String): Bundled = icon(JSONObject(json)).also {
        require(it.width > 0 && it.height > 0 && it.shapes.isNotEmpty() && it.shapes.all { s -> s.fill != null || s.stroke != null })
        it.shapes.forEach { s -> androidx.compose.ui.graphics.vector.addPathNodes(s.path) }
    }

    private fun icon(o: JSONObject): Bundled {
        val paths = o.getJSONArray("paths")
        return Bundled(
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
            lettering = o.optBoolean("lettering", false),
            onDark = OnDark.entries.find { it.name.equals(o.optString("dark"), ignoreCase = true) },
            from = o.day("from"),
            to = o.day("to"),
        )
    }

    /** An ISO date field ("2017-10-28") as UTC-midnight millis; null when missing. */
    private fun JSONObject.day(key: String): Long? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
            ?.let { java.time.LocalDate.parse(it).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() }

    /** "#RRGGBB" or "#AARRGGBB" as ARGB. */
    private fun color(hex: String): Long {
        val digits = hex.removePrefix("#")
        val value = digits.toLong(16)
        return if (digits.length == 6) 0xFF000000L or value else value
    }

    private fun dir(context: Context) = File(context.filesDir, DIR)

    private fun file(context: Context, key: String, ext: String) = File(dir(context), "$key.$ext")

    /** An icon file's contents as an icon of its kind (by [ext]), or null when it isn't one. */
    private fun read(ext: String, bytes: ByteArray): Own? = when (ext.lowercase(Locale.ROOT)) {
        "png" -> decodeSmall(bytes)?.let { Own.Picture(it, tones(it)) }
        "json" -> runCatching { Own.Vector(parseIcon(bytes.toString(Charsets.UTF_8))) }.getOrNull()
        "svg" -> parseSvg(bytes.toString(Charsets.UTF_8))
        else -> null
    }

    /** A picture's bytes decoded no larger than twice an icon's size: a huge one in a pack or backup needn't fit memory. */
    private fun decodeSmall(bytes: ByteArray): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val side = min(bounds.outWidth, bounds.outHeight)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = max(1, side / (SIZE_PX * 2)) })
    } catch (e: Exception) {
        null
    }

    /** An SVG drawing with a size: its view box, else its width and height (which then become its view box). */
    private fun parseSvg(text: String): Own.Svg? = try {
        val svg = SVG.getFromString(text)
        val box = svg.documentViewBox
        val width = box?.width() ?: svg.documentWidth
        val height = box?.height() ?: svg.documentHeight
        if (width > 0 && height > 0) {
            if (box == null) svg.setDocumentViewBox(0f, 0f, width, height)
            // Its tones from a small drawing of it, as for a picture.
            val sampleHeight = 64
            val sampleWidth = (sampleHeight * width / height).toInt().coerceIn(1, sampleHeight * 8)
            val drawing = createBitmap(sampleWidth, sampleHeight)
            svg.renderToCanvas(android.graphics.Canvas(drawing), android.graphics.RectF(0f, 0f, sampleWidth.toFloat(), sampleHeight.toFloat()))
            Own.Svg(svg, width, height, tones(drawing).also { drawing.recycle() })
        } else null
    } catch (e: Exception) {
        null
    }

    /**
     * Makes the file at [uri] the icon of the airline with [key]: an SVG drawing is kept as one, any other image as a
     * picture. False when it can't be read as either.
     */
    fun set(context: Context, key: String, uri: Uri): Boolean = try {
        setOrThrow(context, key, uri)
    } catch (e: Exception) {
        false // a file gone, a permission withdrawn, a full disk: it can't be read
    }

    private fun setOrThrow(context: Context, key: String, uri: Uri): Boolean {
        val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        val svg = context.contentResolver.getType(uri) == "image/svg+xml" || uri.lastPathSegment.orEmpty().endsWith(".svg", ignoreCase = true)
        if (svg) {
            if (size > MAX_SVG_BYTES) return false
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
            return keep(context, key, "svg", bytes, read("svg", bytes) ?: return false)
        }
        if (size > MAX_FILE_BYTES) return false
        val bitmap = decode(context, uri) ?: return false
        return save(context, key, shaped(bitmap))
    }

    /** Removes the user's icon of the airline with [key] (its bundled icon, if any, shows again). */
    fun remove(context: Context, key: String) {
        ownExts.forEach { file(context, key, it).delete() }
        own.remove(key)
    }

    /** The user's icons as files, for a backup. */
    fun files(context: Context): List<Pair<String, File>> =
        own.entries.map { (key, icon) -> key to file(context, key, icon.ext) }.sortedBy { it.first }.filter { it.second.isFile }

    /**
     * Restores an icon from a backup or an icon pack ([bytes]: its file, of the kind its extension [ext] says: "png",
     * "json" for the bundled icons' vector format, or "svg"). Unless [overwrite], an icon the user already has for that
     * airline stays. False when the file isn't a usable icon.
     */
    fun restore(context: Context, key: String, bytes: ByteArray, overwrite: Boolean, ext: String = "png"): Boolean {
        val k = key.trim().uppercase(Locale.ROOT)
        if (!validKey(k) || (!overwrite && hasOwn(k))) return false
        return try {
            when (val icon = read(ext, bytes)) {
                null -> false
                is Own.Picture -> save(context, k, shaped(icon.bitmap))
                else -> keep(context, k, icon.ext, bytes, icon)
            }
        } catch (e: Exception) {
            false // storage full, say: the restore goes on with the other icons
        } catch (e: OutOfMemoryError) {
            false
        }
    }

    /** Removes all the user's icons (before a backup or an icon pack replaces them). */
    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
        own.clear()
    }

    /** Keeps [bytes] as the user's icon of the airline with [key] (replacing one of another kind) and shows [icon]. */
    private fun keep(context: Context, key: String, ext: String, bytes: ByteArray, icon: Own): Boolean {
        if (!validKey(key)) return false
        dir(context).mkdirs()
        if (!write(file(context, key, ext), bytes)) return false
        ownExts.filter { it != ext }.forEach { file(context, key, it).delete() }
        own[key] = icon
        return true
    }

    /** Writes [bytes] to [target] whole or not at all. */
    private fun write(target: File, bytes: ByteArray): Boolean {
        val temp = File(target.path + ".tmp")
        try {
            temp.writeBytes(bytes)
            if (temp.renameTo(target)) return true
        } catch (e: java.io.IOException) {
            // storage full, say: nothing written
        }
        temp.delete()
        return false
    }

    /** A key as found in a backup: letters and digits only, so it can't name a file elsewhere. */
    fun validKey(key: String) = key.length in 2..4 && key.all { it in 'A'..'Z' || it in '0'..'9' }

    private fun save(context: Context, key: String, bitmap: Bitmap): Boolean {
        val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return keep(context, key, "png", bytes, Own.Picture(bitmap, tones(bitmap)))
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

    /**
     * [bitmap] as kept: a wide image (a wordmark) keeps its shape, at most [MAX_ASPECT] times as wide as tall (cut at
     * both ends beyond that); anything else is cut to its middle square. Either is scaled down to [SIZE_PX] tall if
     * taller, never up.
     */
    private fun shaped(bitmap: Bitmap): Bitmap {
        if (bitmap.width < bitmap.height * 1.25f) return square(bitmap)
        val width = min(bitmap.width, (bitmap.height * MAX_ASPECT).toInt())
        val cropped = if (width == bitmap.width) bitmap else Bitmap.createBitmap(bitmap, (bitmap.width - width) / 2, 0, width, bitmap.height)
        if (cropped.height <= SIZE_PX) return cropped
        val scaledWidth = (SIZE_PX * cropped.width.toFloat() / cropped.height).toInt().coerceAtLeast(1)
        return cropped.scale(scaledWidth, SIZE_PX)
    }

    /** The middle square of [bitmap], scaled down to [SIZE_PX] if larger, never up. */
    private fun square(bitmap: Bitmap): Bitmap {
        val side = min(bitmap.width, bitmap.height)
        val cropped = if (bitmap.width == bitmap.height) bitmap
        else Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        return if (side <= SIZE_PX) cropped else cropped.scale(SIZE_PX, SIZE_PX)
    }
}
