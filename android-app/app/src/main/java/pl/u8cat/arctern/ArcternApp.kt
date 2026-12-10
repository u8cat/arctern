package pl.u8cat.arctern

import android.app.Application
import pl.u8cat.arctern.data.EditHistory
import pl.u8cat.arctern.data.ImportQueue
import pl.u8cat.arctern.ui.Appearance
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.AirlineNames
import pl.u8cat.arctern.util.CardSettings
import pl.u8cat.arctern.util.OldMapCache
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Units

class ArcternApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Units.load(this)
        Appearance.load(this)
        Online.load(this)
        CardSettings.load(this)
        EditHistory.start(java.io.File(cacheDir, "edit-history.json")) // edits of the last 30 minutes, back after a restart
        ImportQueue.start(java.io.File(filesDir, "import-conflicts.json")) // import conflicts still to settle
        Thread {
            // The icons and short airline names appear as soon as they are read.
            AirlineIcons.load(this)
            AirlineNames.load(this)
            OldMapCache.removeOnce(this) // the old 2D map's tiles, after the update to 0.1.3
        }.start()
    }
}
