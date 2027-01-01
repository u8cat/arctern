package pl.u8cat.arctern.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import pl.u8cat.arctern.data.Aircraft
import java.net.URLEncoder

/**
 * Aircraft photos from Planespotters.net's photo API, the [Online.Service.AIRCRAFT_PHOTOS] service. Its terms: the
 * photographer is named next to the photo, the photo links to its page by the link given, images are loaded from
 * Planespotters (never saved or hosted elsewhere) and answers kept for at most a day. Here they are kept in memory only.
 */
object Planespotters {
    /** A photo: the image's address and size, its page on Planespotters.net, and who took it. */
    data class Photo(val src: String, val width: Int, val height: Int, val link: String, val photographer: String)

    private const val DAY = 24 * 3_600_000L
    private const val MAX_IMAGE_BYTES = 4 shl 20

    private class Kept<T>(val value: T, val at: Long)

    /** Answers by registration and images by address, the most recently used kept, for a day at most. */
    private val answers = object : LinkedHashMap<String, Kept<Photo?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept<Photo?>>) = size > 100
    }
    private val images = object : LinkedHashMap<String, Kept<Bitmap>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept<Bitmap>>) = size > 6
    }

    /** The first photo in an answer, at the larger thumbnail size when there is one. */
    fun parse(json: String): Photo? {
        val p = JSONObject(json).optJSONArray("photos")?.optJSONObject(0) ?: return null
        val thumb = p.optJSONObject("thumbnail_large") ?: p.optJSONObject("thumbnail") ?: return null
        val src = thumb.optString("src")
        val link = p.optString("link")
        if (src.isEmpty() || link.isEmpty()) return null
        val size = thumb.optJSONObject("size")
        return Photo(src, size?.optInt("width") ?: 0, size?.optInt("height") ?: 0, link, p.optString("photographer").trim())
    }

    /** The photo of [registration]; null when there is none or Planespotters can't be reached. Blocking. */
    fun photo(registration: String, now: Long = System.currentTimeMillis()): Photo? {
        val reg = Aircraft.key(registration)
        synchronized(answers) { answers[reg]?.takeIf { now - it.at < DAY }?.let { return it.value } }
        val answer = WebApi.get("https://api.planespotters.net/pub/photos/reg/" + URLEncoder.encode(reg, "UTF-8")) ?: return null
        if (answer.status != 200) return null // not kept: asked again next time
        // An answer that can't be read isn't kept either: only one saying there is no photo is.
        val photo = try {
            parse(answer.body)
        } catch (e: Exception) {
            return null
        }
        synchronized(answers) { answers[reg] = Kept(photo, now) }
        return photo
    }

    /** The [photo]'s image, decoded; null when it can't be loaded. Blocking. */
    fun image(photo: Photo, now: Long = System.currentTimeMillis()): Bitmap? {
        synchronized(images) { images[photo.src]?.takeIf { now - it.at < DAY }?.let { return it.value } }
        val bytes = WebApi.bytes(photo.src, MAX_IMAGE_BYTES) ?: return null
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
        synchronized(images) { images[photo.src] = Kept(bitmap, now) }
        return bitmap
    }
}
