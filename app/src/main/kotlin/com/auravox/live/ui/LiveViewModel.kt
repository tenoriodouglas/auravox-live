package com.auravox.live.ui

import android.net.Uri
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
import com.auravox.live.data.PlaylistRepository
import com.auravox.live.data.Preset
import com.auravox.live.data.ProfilesRepository
import com.auravox.live.data.SettingsRepository
import com.auravox.live.data.SoundProfile
import com.auravox.live.data.Track
import com.auravox.live.engine.Telemetry
import com.auravox.live.session.LiveSessionController
import com.auravox.live.session.NowPlaying
import com.auravox.live.session.RecordingState
import com.auravox.live.session.SessionStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LiveViewModel(
    private val session: LiveSessionController,
    private val settingsRepository: SettingsRepository,
    private val playlistRepository: PlaylistRepository,
    private val profilesRepository: ProfilesRepository
) : ViewModel() {
    val status: StateFlow<SessionStatus> = session.status
    val telemetry: StateFlow<Telemetry> = session.telemetry
    val route: StateFlow<AudioRoute> = session.route
    val nowPlaying: StateFlow<NowPlaying> = session.nowPlaying
    val settings: StateFlow<LiveSettings> = settingsRepository.settings
    val playlist: StateFlow<List<Track>> = playlistRepository.tracks
    val profiles: StateFlow<List<SoundProfile>> = profilesRepository.profiles
    val microphones: StateFlow<List<Microphone>> = session.microphones
    val recording: StateFlow<RecordingState> = session.recording

    private val _feedbackAlert = MutableStateFlow<Float?>(null)

    /** Frequency of the howl just contained, shown for a few seconds after each trigger. */
    val feedbackAlert: StateFlow<Float?> = _feedbackAlert.asStateFlow()

    init {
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

    fun addTracks(uris: List<Uri>) = playlistRepository.add(uris)

    fun removeTrack(track: Track) = playlistRepository.remove(track)

    fun play(track: Track) = session.play(track)

    fun togglePause() = session.togglePause()

    fun next() = session.skip(1)

    fun previous() = session.skip(-1)

    fun onResume() = session.refreshRoute()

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
            viewModelFactory { initializer { LiveViewModel(c.session, c.settings, c.playlist, c.profiles) } }
        )[LiveViewModel::class.java]
    }
}
