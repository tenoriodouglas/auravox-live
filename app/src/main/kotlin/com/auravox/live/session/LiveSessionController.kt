package com.auravox.live.session

import android.content.Context
import androidx.core.content.ContextCompat
import com.auravox.live.audio.AudioRoute
import com.auravox.live.audio.AudioRouteMonitor
import com.auravox.live.audio.MusicPlayer
import com.auravox.live.data.LiveSettings
import com.auravox.live.data.PlaylistRepository
import com.auravox.live.data.SettingsRepository
import com.auravox.live.data.Track
import com.auravox.live.engine.LiveEngine
import com.auravox.live.engine.Telemetry
import com.auravox.live.service.LiveAudioService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single owner of the live session: engine lifecycle, parameters, internal player and route
 * handling. The foreground service drives start/stop; the UI observes the state flows.
 */
class LiveSessionController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val playlist: PlaylistRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val player = MusicPlayer(context)
    private val routeMonitor = AudioRouteMonitor(context)
    private var telemetryJob: Job? = null

    private val _status = MutableStateFlow<SessionStatus>(SessionStatus.Idle)
    val status: StateFlow<SessionStatus> = _status.asStateFlow()

    private val _telemetry = MutableStateFlow(Telemetry())
    val telemetry: StateFlow<Telemetry> = _telemetry.asStateFlow()

    private val _nowPlaying = MutableStateFlow(NowPlaying(null, false))
    val nowPlaying: StateFlow<NowPlaying> = _nowPlaying.asStateFlow()

    val route: StateFlow<AudioRoute> = routeMonitor.route

    init {
        // Every settings change reaches the engine immediately (lock-free on the native side).
        scope.launch { settings.settings.drop(1).distinctUntilChanged().collect(::applySettings) }
    }

    // ---- UI entry points ----

    fun startLive() {
        if (_status.value == SessionStatus.Live || _status.value == SessionStatus.Starting) return
        _status.value = SessionStatus.Starting
        ContextCompat.startForegroundService(context, LiveAudioService.intent(context, LiveAudioService.ACTION_START))
    }

    fun stopLive() {
        context.startService(LiveAudioService.intent(context, LiveAudioService.ACTION_STOP))
    }

    fun play(track: Track) {
        if (_status.value != SessionStatus.Live) {
            pendingTrack = track
            startLive()
            return
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) { player.play(track) }
            _nowPlaying.value = NowPlaying(if (ok) track else null, ok)
        }
    }

    fun togglePause() {
        val now = _nowPlaying.value
        val track = now.track ?: playlist.tracks.value.firstOrNull() ?: return
        when {
            now.track == null -> play(track)

            now.playing -> {
                player.pause()
                _nowPlaying.value = now.copy(playing = false)
            }

            else -> {
                player.resume()
                _nowPlaying.value = now.copy(playing = true)
            }
        }
    }

    fun skip(offset: Int) {
        val tracks = playlist.tracks.value
        if (tracks.isEmpty()) return
        val index = tracks.indexOf(_nowPlaying.value.track).coerceAtLeast(0)
        play(tracks[Math.floorMod(index + offset, tracks.size)])
    }

    fun refreshRoute() = routeMonitor.refresh()

    // ---- service callbacks ----

    private var pendingTrack: Track? = null

    /** Called by the service once it is in the foreground. Returns false if audio could not start. */
    suspend fun onServiceStarted(): Boolean {
        applySettings(settings.settings.value)
        val ok = withContext(Dispatchers.Default) { LiveEngine.start() }
        if (!ok) {
            _status.value = SessionStatus.Failed(SessionStatus.Reason.AUDIO_DEVICE)
            return false
        }
        routeMonitor.start(::onRouteChanged)
        _status.value = SessionStatus.Live
        startTelemetry()
        pendingTrack?.let {
            pendingTrack = null
            play(it)
        }
        return true
    }

    fun onPermissionMissing() {
        _status.value = SessionStatus.Failed(SessionStatus.Reason.PERMISSION)
    }

    /** Called by the service when it stops; releases everything. */
    fun onServiceStopped() {
        telemetryJob?.cancel()
        routeMonitor.stop()
        player.stop()
        LiveEngine.stop()
        _nowPlaying.value = NowPlaying(null, false)
        _telemetry.value = Telemetry()
        if (_status.value !is SessionStatus.Failed) _status.value = SessionStatus.Idle
    }

    private fun onRouteChanged(route: AudioRoute) {
        // Oboe usually reports the disconnect itself; this also covers devices that silently
        // reroute (e.g. a speaker that connects while the phone speaker is playing).
        scope.launch(Dispatchers.Default) { LiveEngine.restart() }
    }

    private fun applySettings(s: LiveSettings) {
        s.toEngineParams().forEach { (id, value) -> LiveEngine.setParam(id, value) }
    }

    private fun startTelemetry() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            while (isActive) {
                val t = withContext(Dispatchers.Default) { LiveEngine.telemetry() }
                _telemetry.value = t
                if (t.musicFinished && _nowPlaying.value.playing) skip(1)
                delay(TELEMETRY_PERIOD_MS)
            }
        }
    }

    private companion object {
        const val TELEMETRY_PERIOD_MS = 66L // ~15 Hz is smooth enough for meters
    }
}
