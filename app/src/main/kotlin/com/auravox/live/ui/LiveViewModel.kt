package com.auravox.live.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.auravox.live.AppContainer
import com.auravox.live.audio.AudioRoute
import com.auravox.live.audio.Microphone
import com.auravox.live.data.LiveSettings
import com.auravox.live.data.Preset
import com.auravox.live.data.ProfilesRepository
import com.auravox.live.data.SettingsRepository
import com.auravox.live.data.SoundProfile
import com.auravox.live.engine.Telemetry
import com.auravox.live.session.LiveSessionController
import com.auravox.live.session.RecordingState
import com.auravox.live.session.SessionStatus
import com.auravox.live.spotify.SpotifyConnection
import com.auravox.live.spotify.SpotifyError
import com.auravox.live.spotify.SpotifyItem
import com.auravox.live.spotify.SpotifyLinks
import com.auravox.live.spotify.SpotifyPlayback
import com.auravox.live.spotify.SpotifyRemote
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class LiveViewModel(
    private val session: LiveSessionController,
    private val settingsRepository: SettingsRepository,
    private val profilesRepository: ProfilesRepository,
    private val spotify: SpotifyRemote
) : ViewModel(),
    SpotifyActions {
    val status: StateFlow<SessionStatus> = session.status
    val telemetry: StateFlow<Telemetry> = session.telemetry
    val route: StateFlow<AudioRoute> = session.route
    val settings: StateFlow<LiveSettings> = settingsRepository.settings
    val profiles: StateFlow<List<SoundProfile>> = profilesRepository.profiles
    val microphones: StateFlow<List<Microphone>> = session.microphones
    val recording: StateFlow<RecordingState> = session.recording
    val musicDucked: StateFlow<Boolean> = session.musicDucked
    val spotifyConnection: StateFlow<SpotifyConnection> = spotify.connection
    val spotifyPlayback: StateFlow<SpotifyPlayback> = spotify.playback
    val spotifyCover: StateFlow<Bitmap?> = spotify.cover

    private val _library = MutableStateFlow<LibraryState?>(null)

    /** Open library browser, or null when closed. */
    val library: StateFlow<LibraryState?> = _library.asStateFlow()
    private var libraryJob: Job? = null
    private var pendingLink: Job? = null
    private var autoAuthorized = false

    private val authRequests = Channel<Unit>(Channel.CONFLATED)

    /** Requests for the activity to open Spotify's consent screen ([SpotifyAuth]). */
    val spotifyAuthRequests: Flow<Unit> = authRequests.receiveAsFlow()

    private val _feedbackAlert = MutableStateFlow<Float?>(null)

    /** Frequency of the howl just contained, shown for a few seconds after each trigger. */
    val feedbackAlert: StateFlow<Float?> = _feedbackAlert.asStateFlow()

    init {
        // Not authorized yet (or the connection hangs): ask for consent once by ourselves.
        viewModelScope.launch {
            spotifyConnection.collect { c ->
                val needsConsent = c is SpotifyConnection.Failed &&
                    (c.error == SpotifyError.NOT_AUTHORIZED || c.error == SpotifyError.NO_RESPONSE)
                if (needsConsent && !autoAuthorized) {
                    autoAuthorized = true
                    authorize()
                }
            }
        }
        viewModelScope.launch {
            var lastEvents = 0
            telemetry.collect { t ->
                if (t.feedbackEvents > lastEvents && t.running) {
                    _feedbackAlert.value = t.feedbackLastHz
                    launch {
                        delay(ALERT_MS)
                        if (_feedbackAlert.value == t.feedbackLastHz) _feedbackAlert.value = null
                    }
                }
                lastEvents = t.feedbackEvents
            }
        }
    }

    fun toggleLive() = when (status.value) {
        SessionStatus.Live, SessionStatus.Starting -> session.stopLive()
        else -> session.startLive()
    }

    fun update(transform: (LiveSettings) -> LiveSettings) = settingsRepository.update(transform)

    // ---- Spotify ----

    override fun connect() = spotify.connect()

    override fun authorize() {
        authRequests.trySend(Unit)
    }

    fun onSpotifyAuthorization(error: String?) = spotify.onAuthorization(error)

    override fun togglePause() = spotify.togglePause()

    override fun next() = spotify.next()

    override fun previous() = spotify.previous()

    override fun toggleShuffle() = spotify.toggleShuffle()

    override fun cycleRepeat() = spotify.cycleRepeat()

    override fun seekTo(positionMs: Long) = spotify.seekTo(positionMs)

    suspend fun image(id: String): Bitmap? = spotify.image(id)

    /**
     * Plays a link shared from Spotify. Waits for the connection if it is still opening.
     * Returns false when the text holds no playable Spotify link.
     */
    fun playLink(text: String): Boolean {
        val uri = SpotifyLinks.toUri(text) ?: return false
        pendingLink?.cancel()
        pendingLink = viewModelScope.launch {
            spotify.connect()
            spotifyConnection.first { it == SpotifyConnection.Connected }
            spotify.play(uri)
        }
        return true
    }

    override fun openLibrary() = load(emptyList())

    fun openLibraryItem(item: SpotifyItem) {
        val current = _library.value ?: return
        if (item.hasChildren) {
            load(current.path + item)
        } else if (item.playable) {
            spotify.play(item)
            closeLibrary()
        }
    }

    fun libraryBack() {
        val current = _library.value ?: return
        if (current.path.isEmpty()) closeLibrary() else load(current.path.dropLast(1))
    }

    fun closeLibrary() {
        libraryJob?.cancel()
        _library.value = null
    }

    private fun load(path: List<SpotifyItem>) {
        libraryJob?.cancel()
        _library.value = LibraryState(path, emptyList(), loading = true)
        libraryJob = viewModelScope.launch {
            val items = spotify.library(path.lastOrNull())
            _library.value = LibraryState(path, items, loading = false)
        }
    }

    fun onResume() = session.refreshRoute()

    fun resetSettings() = update(LiveSettings::resetToDefaults)

    fun applyPreset(preset: Preset) = update(preset::applyTo)

    fun applyProfile(profile: SoundProfile) = update { it.withSoundOf(profile.settings) }

    fun saveProfile(name: String) = profilesRepository.save(name, settings.value)

    fun deleteProfile(profile: SoundProfile) = profilesRepository.delete(profile)

    fun calibrate(start: Boolean) = session.calibrate(start)

    fun clearCalibration() = session.clearCalibration()

    fun toggleRecording() = session.toggleRecording()

    companion object {
        private const val ALERT_MS = 2500L

        fun provide(activity: ComponentActivity, c: AppContainer): LiveViewModel = ViewModelProvider(
            activity,
            viewModelFactory { initializer { LiveViewModel(c.session, c.settings, c.profiles, c.spotify) } }
        )[LiveViewModel::class.java]
    }
}

/** Library browser: [path] from the top-level sections down to the open folder. */
data class LibraryState(val path: List<SpotifyItem>, val items: List<SpotifyItem>, val loading: Boolean) {
    val title: String? get() = path.lastOrNull()?.title
}
