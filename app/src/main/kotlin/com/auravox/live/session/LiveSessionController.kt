package com.auravox.live.session

import android.content.Context
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.auravox.live.audio.AudioRoute
import com.auravox.live.audio.AudioRouteMonitor
import com.auravox.live.audio.Microphone
import com.auravox.live.audio.MixRecorder
import com.auravox.live.audio.MusicDucker
import com.auravox.live.data.LiveSettings
import com.auravox.live.data.SettingsRepository
import com.auravox.live.engine.LiveEngine
import com.auravox.live.engine.Telemetry
import com.auravox.live.service.LiveAudioService
import com.auravox.live.spotify.SpotifyRemote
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
 * Single owner of the live session: engine lifecycle, parameters, recorder, Spotify ducking
 * and device handling. The foreground service drives start/stop; the UI observes the flows.
 * Music comes from Spotify, which plays on its own; the session only ducks and pauses it.
 */
class LiveSessionController(private val context: Context, private val settings: SettingsRepository, private val spotify: SpotifyRemote) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ducker = MusicDucker(context)
    private val recorder = MixRecorder(context)
    private val routeMonitor = AudioRouteMonitor(context)
    private var telemetryJob: Job? = null
    private var pinnedMicId = 0
    private var recordingRate = 0

    private val _status = MutableStateFlow<SessionStatus>(SessionStatus.Idle)
    val status: StateFlow<SessionStatus> = _status.asStateFlow()

    private val _telemetry = MutableStateFlow(Telemetry())
    val telemetry: StateFlow<Telemetry> = _telemetry.asStateFlow()

    private val _musicDucked = MutableStateFlow(false)

    /** Whether other apps' music is currently lowered for the voice. */
    val musicDucked: StateFlow<Boolean> = _musicDucked.asStateFlow()

    private val _recording = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val recording: StateFlow<RecordingState> = _recording.asStateFlow()

    val route: StateFlow<AudioRoute> = routeMonitor.route
    val microphones: StateFlow<List<Microphone>> = routeMonitor.microphones

    init {
        recorder.onFinished = { uri -> scope.launch { _recording.value = uri?.let(RecordingState::Saved) ?: RecordingState.Failed } }
        // Every settings change reaches the engine immediately (lock-free on the native side).
        scope.launch {
            var previous = settings.settings.value
            settings.settings.drop(1).distinctUntilChanged().collect { next ->
                applySettings(next)
                if (next.micChoice != previous.micChoice) onDevicesChanged()
                previous = next
            }
        }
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

    fun refreshRoute() = routeMonitor.refresh()

    /** Room ring-out before the show; see the engine's calibration. Spotify is paused so the room is quiet. */
    fun calibrate(start: Boolean) {
        if (start) spotify.pause()
        LiveEngine.calibrate(start)
    }

    fun clearCalibration() = LiveEngine.clearCalibration()

    fun toggleRecording() {
        if (recorder.isRecording) {
            recorder.stop()
            return
        }
        if (_status.value != SessionStatus.Live) return
        val rate = _telemetry.value.sampleRate
        if (recorder.start(rate)) {
            recordingRate = rate
            _recording.value = RecordingState.Recording(SystemClock.elapsedRealtime())
        } else {
            _recording.value = RecordingState.Failed
        }
    }

    // ---- service callbacks ----

    /** Called by the service once it is in the foreground. Returns false if audio could not start. */
    suspend fun onServiceStarted(): Boolean {
        applySettings(settings.settings.value)
        routeMonitor.refresh()
        spotify.retain() // keeps the connection while the screen is off
        pinnedMicId = selectedMicId()
        val ok = withContext(Dispatchers.Default) { LiveEngine.start(pinnedMicId) }
        if (!ok) {
            spotify.release()
            _status.value = SessionStatus.Failed(SessionStatus.Reason.AUDIO_DEVICE)
            return false
        }
        routeMonitor.start(::onDevicesChanged)
        _status.value = SessionStatus.Live
        startTelemetry()
        return true
    }

    fun onPermissionMissing() {
        _status.value = SessionStatus.Failed(SessionStatus.Reason.PERMISSION)
    }

    /** Called by the service when it stops; releases everything. */
    fun onServiceStopped() {
        val wasRunning = telemetryJob != null
        telemetryJob?.cancel()
        telemetryJob = null
        routeMonitor.stop()
        recorder.stop()
        ducker.release()
        _musicDucked.value = false
        LiveEngine.stop()
        if (wasRunning) spotify.release()
        _telemetry.value = Telemetry()
        if (_status.value !is SessionStatus.Failed) _status.value = SessionStatus.Idle
    }

    private fun selectedMicId(): Int = Microphone.pick(routeMonitor.microphones.value, settings.settings.value.micChoice)?.id ?: 0

    /** Speaker or microphone set changed: reopen the streams on the right devices. */
    private fun onDevicesChanged() {
        if (_status.value != SessionStatus.Live) return
        val mic = selectedMicId()
        val micChanged = mic != pinnedMicId
        pinnedMicId = mic
        scope.launch(Dispatchers.Default) {
            if (micChanged) {
                LiveEngine.stop()
                LiveEngine.start(mic)
            } else {
                // Oboe usually reports the disconnect itself; this also covers devices that
                // silently reroute (e.g. a speaker that connects while the phone speaker plays).
                LiveEngine.restart()
            }
        }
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
                updateDucking(t)
                // A file cannot change rate midway: a new output rate ends the recording.
                if (recorder.isRecording && t.sampleRate != recordingRate) recorder.stop()
                delay(TELEMETRY_PERIOD_MS)
            }
        }
    }

    private fun updateDucking(t: Telemetry) {
        val s = settings.settings.value
        // Never duck for the calibration's own howls or while muted.
        val voice = t.voiceActive && !t.calibrating && !s.micMuted
        _musicDucked.value = ducker.update(voice, s.duckMusic, s.duckReleaseMs.toLong(), SystemClock.elapsedRealtime())
    }

    private companion object {
        const val TELEMETRY_PERIOD_MS = 66L // ~15 Hz is smooth enough for meters
    }
}
