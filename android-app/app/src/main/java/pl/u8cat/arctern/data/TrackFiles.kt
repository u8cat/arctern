package pl.u8cat.arctern.data

import java.io.File
import java.security.MessageDigest

/**
 * The original GPX/KML file of each attached track, kept in app storage so a backup can include it as it was. The
 * database keeps only the positions ([FlightTrack]), which is what the map and the distance need. Blocking I/O: call
 * off the main thread.
 */
class TrackFiles(private val dir: File) {
    /** One file per flight, named by a hash of the flight's id (ids from a backup can hold any characters). */
    private fun file(flightId: String): File = File(dir, fileName(flightId))

    fun save(flightId: String, text: String) {
        dir.mkdirs()
        file(flightId).writeText(text, Charsets.UTF_8)
    }

    fun has(flightId: String): Boolean = file(flightId).isFile

    fun read(flightId: String): String? = file(flightId).takeIf { it.isFile }?.readText(Charsets.UTF_8)

    /** Copies the flight's file to [to], streamed (a track file can be 32 MB); false when it has none. */
    fun copyTo(flightId: String, to: File): Boolean {
        val from = file(flightId).takeIf { it.isFile } ?: return false
        from.copyTo(to, overwrite = true)
        return true
    }

    /** Makes a copy of [from] the flight's file, streamed. */
    fun saveFrom(flightId: String, from: File) {
        dir.mkdirs()
        from.copyTo(file(flightId), overwrite = true)
    }

    fun delete(flightId: String) {
        file(flightId).delete()
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        private val HEX = "0123456789abcdef".toCharArray()

        /** The SHA-256 of the id in lower-case hex: what `"%02x".format` gave for each byte, without a formatter per byte. */
        internal fun fileName(flightId: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(flightId.toByteArray(Charsets.UTF_8))
            val out = CharArray(hash.size * 2)
            hash.forEachIndexed { i, b ->
                out[2 * i] = HEX[(b.toInt() shr 4) and 0xF]
                out[2 * i + 1] = HEX[b.toInt() and 0xF]
            }
            return String(out)
        }
    }
}
