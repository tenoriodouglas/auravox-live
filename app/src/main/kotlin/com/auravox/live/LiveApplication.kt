package com.auravox.live

import android.app.Application
import com.auravox.live.data.ProfilesRepository
import com.auravox.live.data.SettingsRepository
import com.auravox.live.session.LiveSessionController
import com.auravox.live.spotify.SpotifyRemote
import com.auravox.live.update.AppUpdater

class LiveApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual dependency graph; the app is small enough not to need a DI framework. */
class AppContainer(app: Application) {
    val settings = SettingsRepository(app)
    val profiles = ProfilesRepository(app)
    val spotify = SpotifyRemote(app)
    val session = LiveSessionController(app, settings, spotify)
    val updater = AppUpdater(app)
}
