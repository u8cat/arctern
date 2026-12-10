package pl.u8cat.arctern.util

import android.content.Context
import androidx.core.content.edit
import pl.u8cat.arctern.data.AppDatabase
import java.io.File

/**
 * What the 2D map used before app 0.1.3 (osmdroid) left on the phone: its tile cache and its settings file. Removed
 * once, after an update; only folders inside the app's own storage are touched.
 */
internal object OldMapCache {
    private const val REMOVED = "osmdroidRemoved"

    fun removeOnce(context: Context) {
        val updates = context.getSharedPreferences(AppDatabase.DATA_UPDATES, Context.MODE_PRIVATE)
        if (updates.getBoolean(REMOVED, false)) return
        val name = "${context.packageName}_preferences" // osmdroid's settings, and nothing else of the app's
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val own = listOfNotNull(
            context.filesDir, context.cacheDir, context.noBackupFilesDir, context.getExternalFilesDir(null), context.externalCacheDir,
        ).map { it.canonicalFile }
        val recorded = listOfNotNull(prefs.getString("osmdroid.basePath", null), prefs.getString("osmdroid.cachePath", null)).map(::File)
        for (dir in (recorded + own.map { File(it, "osmdroid") }).map { it.canonicalFile }.distinct()) {
            if (dir.isDirectory && own.any { dir.path.startsWith(it.path + File.separator) }) dir.deleteRecursively()
        }
        context.deleteSharedPreferences(name)
        updates.edit { putBoolean(REMOVED, true) }
    }
}
