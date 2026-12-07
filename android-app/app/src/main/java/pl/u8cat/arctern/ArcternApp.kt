package pl.u8cat.arctern

import android.app.Application
import pl.u8cat.arctern.util.Online
import pl.u8cat.arctern.util.Units

class ArcternApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Units.load(this)
        Online.load(this)
    }
}
