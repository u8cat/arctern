package pl.u8cat.arctern.data

import android.content.Context
import androidx.core.content.edit
import java.io.File

/**
 * The flights 0.1.8's update took out ([UtcUpgrade]: airports the app doesn't know), for the one-time message about
 * them: how many, their airports' codes the app doesn't know (", "-separated; may be empty), and their backup [file] in
 * the app's own storage.
 */
data class RemovedFlights(val count: Int, val codes: String, val file: File) {
    companion object {
        /** What the update noted ([AppDatabase.REMOVED_COUNT]); null when it took none out, or the message was closed. */
        fun read(context: Context): RemovedFlights? {
            val prefs = context.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
            val count = prefs.getInt(AppDatabase.REMOVED_COUNT, 0).takeIf { it > 0 } ?: return null
            val name = prefs.getString(AppDatabase.REMOVED_FILE, null)?.takeIf { it.isNotEmpty() && it == File(it).name } ?: return null
            val file = File(File(context.filesDir, UtcUpgrade.REMOVED_DIR), name).takeIf { it.isFile } ?: return null
            return RemovedFlights(count, prefs.getString(AppDatabase.REMOVED_CODES, null).orEmpty(), file)
        }

        /** The message is closed: not shown again. The backup stays. */
        fun close(context: Context) {
            context.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE).edit {
                remove(AppDatabase.REMOVED_COUNT)
                remove(AppDatabase.REMOVED_FILE)
                remove(AppDatabase.REMOVED_CODES)
            }
        }
    }
}
