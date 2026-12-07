package pl.u8cat.arctern

import android.app.Application
import pl.u8cat.arctern.ui.Appearance
import pl.u8cat.arctern.util.AirlineIcons
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Units

class ArcternApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Units.load(this)
        Appearance.load(this)
        Online.load(this)
        Thread { AirlineIcons.load(this) }.start() // the icons appear as soon as they are read
    }
}
