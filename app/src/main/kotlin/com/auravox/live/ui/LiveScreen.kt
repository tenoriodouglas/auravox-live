package com.auravox.live.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.auravox.live.R
import com.auravox.live.audio.AudioRoute
import com.auravox.live.data.LiveSettings
import com.auravox.live.data.LiveSettings.Ranges
import com.auravox.live.engine.EchoBackend
import com.auravox.live.engine.EchoState
import com.auravox.live.engine.Telemetry
import com.auravox.live.session.RecordingState
import com.auravox.live.session.SessionStatus
import com.auravox.live.ui.components.LabeledSlider
import com.auravox.live.ui.components.LabeledSwitch
import com.auravox.live.ui.components.LevelMeter
import com.auravox.live.ui.components.SectionCard
import com.auravox.live.ui.components.formatDb
import com.auravox.live.ui.theme.LiveColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(viewModel: LiveViewModel, requestPermissions: (() -> Unit) -> Unit) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val musicDucked by viewModel.musicDucked.collectAsStateWithLifecycle()
    val spotifyConnection by viewModel.spotifyConnection.collectAsStateWithLifecycle()
    val spotifyPlayback by viewModel.spotifyPlayback.collectAsStateWithLifecycle()
    val spotifyCover by viewModel.spotifyCover.collectAsStateWithLifecycle()
    val library by viewModel.library.collectAsStateWithLifecycle()
    val alertHz by viewModel.feedbackAlert.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val microphones by viewModel.microphones.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val live = status == SessionStatus.Live
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    library?.let { state ->
        LibraryDialog(state, viewModel::image, viewModel::openLibraryItem, viewModel::libraryBack, viewModel::closeLibrary)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { RouteChip(route) }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                LiveControls(
                    status = status,
                    muted = settings.micMuted,
                    recording = recording,
                    onToggleLive = { requestPermissions { viewModel.toggleLive() } },
                    onToggleMute = { viewModel.update { it.copy(micMuted = !it.micMuted) } },
                    onToggleRecording = viewModel::toggleRecording
                )
            }
            item { FeedbackAlert(alertHz) }
            if (route.feedbackRisk && status == SessionStatus.Live) item { SpeakerWarning() }
            item { MetersCard(telemetry, settings, musicDucked) }
            item { EchoCard(settings, viewModel::update) }
            item { SpotifyCard(spotifyConnection, spotifyPlayback, spotifyCover, viewModel) }
            item {
                PresetsCard(
                    profiles,
                    viewModel::applyPreset,
                    viewModel::applyProfile,
                    viewModel::saveProfile,
                    viewModel::deleteProfile,
                    viewModel::resetSettings
                )
            }
            item { VoiceCard(settings, viewModel::update) }
            item { MixCard(settings, viewModel::update) }
            item {
                ProtectionCard(settings, telemetry, viewModel::update) {
                    CalibrationSection(settings.antiFeedback, live, telemetry, viewModel::calibrate, viewModel::clearCalibration)
                }
            }
            item { ToneCard(settings, viewModel::update) }
            item { MicCard(settings, microphones, if (live) telemetry.inputDeviceId else 0, viewModel::update) }
        }
    }
}

@Composable
private fun RouteChip(route: AudioRoute) {
    val icon = when (route.kind) {
        AudioRoute.Kind.BLUETOOTH -> Icons.Filled.Bluetooth
        AudioRoute.Kind.WIRED -> Icons.Filled.Headphones
        AudioRoute.Kind.USB -> Icons.Filled.Usb
        AudioRoute.Kind.SPEAKER -> Icons.Filled.Speaker
    }
    val label = when (route.kind) {
        AudioRoute.Kind.SPEAKER -> stringResource(R.string.route_speaker)
        else -> route.name.ifBlank { stringResource(R.string.route_external) }
    }
    Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (route.kind == AudioRoute.Kind.BLUETOOTH) LiveColors.Accent else LiveColors.Muted)
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(120.dp)
        )
    }
}

@Composable
private fun LiveControls(
    status: SessionStatus,
    muted: Boolean,
    recording: RecordingState,
    onToggleLive: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleRecording: () -> Unit
) {
    val live = status == SessionStatus.Live
    val isRecording = recording is RecordingState.Recording
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = onToggleLive,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = if (live) LiveColors.Live else LiveColors.Accent),
                modifier = Modifier.size(width = 220.dp, height = 64.dp)
            ) {
                Text(
                    stringResource(
                        when (status) {
                            SessionStatus.Live -> R.string.stop_live
                            SessionStatus.Starting -> R.string.starting_live
                            else -> R.string.start_live
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            FilledIconButton(onClick = onToggleMute, enabled = live, modifier = Modifier.size(56.dp)) {
                Icon(
                    if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription = stringResource(if (muted) R.string.unmute else R.string.mute)
                )
            }
            FilledIconButton(
                onClick = onToggleRecording,
                enabled = live || isRecording,
                colors = if (isRecording) {
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = LiveColors.Live
                    )
                } else {
                    IconButtonDefaults.filledIconButtonColors()
                },
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    if (isRecording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord,
                    contentDescription = stringResource(if (isRecording) R.string.record_stop else R.string.record_start)
                )
            }
        }
        RecordingStatus(recording)
        if (status is SessionStatus.Failed) {
            Text(
                stringResource(
                    if (status.reason == SessionStatus.Reason.PERMISSION) R.string.error_permission else R.string.error_audio
                ),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun RecordingStatus(recording: RecordingState) {
    val text = when (recording) {
        is RecordingState.Recording -> {
            var elapsed by remember { mutableLongStateOf(0L) }
            LaunchedEffect(recording.startedAtMs) {
                while (true) {
                    elapsed = SystemClock.elapsedRealtime() - recording.startedAtMs
                    delay(500)
                }
            }
            stringResource(R.string.recording_now, formatTime(elapsed))
        }

        is RecordingState.Saved -> stringResource(R.string.recording_saved)

        RecordingState.Failed -> stringResource(R.string.recording_failed)

        RecordingState.Idle -> null
    }
    text?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = if (recording is RecordingState.Failed) MaterialTheme.colorScheme.error else LiveColors.Live,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun FeedbackAlert(hz: Float?) {
    AnimatedVisibility(visible = hz != null) {
        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = LiveColors.Live)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.feedback_alert, formatHz(hz ?: 0f)), color = LiveColors.Live)
            }
        }
    }
}

@Composable
private fun SpeakerWarning() {
    Card(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.speaker_warning), color = LiveColors.Warn, modifier = Modifier.padding(12.dp))
    }
}

/** Peaks this close to full scale are already distorted by the microphone itself. */
private const val MIC_CLIP_DB = -0.2f

@Composable
private fun MetersCard(t: Telemetry, settings: LiveSettings, musicDucked: Boolean) {
    SectionCard(stringResource(R.string.section_meters)) {
        Text(stringResource(R.string.meter_mic), style = MaterialTheme.typography.labelMedium)
        val micDesc = stringResource(R.string.meter_mic)
        LevelMeter(rmsDb = t.micRmsDb, peakDb = t.micPeakDb, description = micDesc)
        if (t.micPeakDb > MIC_CLIP_DB) {
            Text(stringResource(R.string.mic_clipping), style = MaterialTheme.typography.bodySmall, color = LiveColors.Warn)
        }
        Text(stringResource(R.string.meter_output), style = MaterialTheme.typography.labelMedium)
        val outDesc = stringResource(R.string.meter_output)
        LevelMeter(rmsDb = t.outputPeakDb - 6f, peakDb = t.outputPeakDb, description = outDesc)

        Spacer(Modifier.height(4.dp))
        val measured = if (t.echoDelayMs >= 0f) stringResource(R.string.latency_measured, t.echoDelayMs.toInt()) else ""
        Text(
            stringResource(R.string.latency_estimated, t.estimatedLatencyMs.toInt()) + measured,
            style = MaterialTheme.typography.bodyMedium
        )

        val aec = if (!settings.echoCancel) {
            stringResource(R.string.aec_off)
        } else if (!t.running) {
            // Telemetry is empty until the engine runs; don't report the backend as missing.
            stringResource(R.string.aec_idle)
        } else {
            when (t.echoState) {
                EchoState.UNAVAILABLE -> stringResource(R.string.aec_unavailable)
                EchoState.MEASURING -> stringResource(R.string.aec_measuring)
                EchoState.CONVERGING -> stringResource(R.string.aec_converging, t.echoDelayMs.toInt())
                EchoState.ACTIVE -> stringResource(R.string.aec_active, t.echoErleDb.toInt(), t.echoDelayMs.toInt())
            }
        }
        val aecColor = when {
            !settings.echoCancel || !t.running -> MaterialTheme.colorScheme.onSurfaceVariant
            t.echoState == EchoState.ACTIVE -> LiveColors.Ok
            t.echoState == EchoState.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> LiveColors.Warn
        }
        Text(aec, style = MaterialTheme.typography.bodySmall, color = aecColor)
        val notches = if (settings.antiFeedback) {
            pluralStringResource(R.plurals.notches_active, t.feedbackNotches, t.feedbackNotches)
        } else {
            stringResource(R.string.feedback_off)
        }
        Text(
            notches,
            style = MaterialTheme.typography.bodySmall,
            color = if (t.feedbackNotches >
                0
            ) {
                LiveColors.Warn
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        if (musicDucked) {
            Text(
                stringResource(R.string.music_ducked),
                style = MaterialTheme.typography.bodySmall,
                color = LiveColors.Ok
            )
        }
        if (t.xruns > 0) {
            Text(
                pluralStringResource(R.plurals.xruns, t.xruns, t.xruns),
                style = MaterialTheme.typography.bodySmall,
                color = LiveColors.Warn
            )
        }
    }
}

@Composable
private fun MixCard(s: LiveSettings, update: ((LiveSettings) -> LiveSettings) -> Unit) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    SectionCard(stringResource(R.string.section_mix)) {
        LabeledSlider(stringResource(R.string.voice_volume), s.voiceGainDb, Ranges.VOICE_GAIN, formatDb(s.voiceGainDb), { v ->
            update { it.copy(voiceGainDb = v) }
        })
        LabeledSwitch(
            stringResource(R.string.duck_music),
            s.duckMusic,
            { v -> update { it.copy(duckMusic = v) } },
            supporting = stringResource(R.string.duck_music_hint)
        )
        LabeledSlider(
            stringResource(R.string.duck_release),
            s.duckReleaseMs,
            Ranges.DUCK_RELEASE,
            "%.1f s".format(s.duckReleaseMs / 1000f),
            { v -> update { it.copy(duckReleaseMs = v) } },
            enabled = s.duckMusic
        )
        TextButton(onClick = { advanced = !advanced }) { Text(stringResource(if (advanced) R.string.less else R.string.more)) }
        if (advanced) {
            LabeledSlider(stringResource(R.string.gate_threshold), s.gateThresholdDb, Ranges.GATE, formatDb(s.gateThresholdDb), { v ->
                update { it.copy(gateThresholdDb = v) }
            })
            LabeledSlider(
                stringResource(
                    R.string.comp_threshold
                ),
                s.compThresholdDb,
                Ranges.COMP_THRESHOLD,
                formatDb(s.compThresholdDb),
                { v ->
                    update { it.copy(compThresholdDb = v) }
                }
            )
            LabeledSlider(stringResource(R.string.comp_ratio), s.compRatio, Ranges.COMP_RATIO, "%.1f:1".format(s.compRatio), { v ->
                update { it.copy(compRatio = v) }
            })
        }
    }
}

@Composable
private fun ProtectionCard(
    s: LiveSettings,
    t: Telemetry,
    update: ((LiveSettings) -> LiveSettings) -> Unit,
    calibration: @Composable () -> Unit
) {
    SectionCard(stringResource(R.string.section_protection)) {
        LabeledSwitch(stringResource(R.string.anti_feedback), s.antiFeedback, { v ->
            update { it.copy(antiFeedback = v) }
        }, supporting = stringResource(R.string.anti_feedback_hint))
        LabeledSlider(
            stringResource(R.string.sensitivity),
            s.feedbackSensitivity,
            Ranges.SENSITIVITY,
            "${(s.feedbackSensitivity * 100).toInt()}%",
            { v -> update { it.copy(feedbackSensitivity = v) } },
            enabled = s.antiFeedback
        )
        LabeledSwitch(
            stringResource(R.string.echo_cancel),
            s.echoCancel,
            { v -> update { it.copy(echoCancel = v) } },
            supporting = stringResource(
                if (t.running &&
                    t.echoBackend == EchoBackend.NONE
                ) {
                    R.string.aec_unavailable
                } else {
                    R.string.echo_cancel_hint
                }
            )
        )
        calibration()
    }
}

@Composable
private fun ToneCard(s: LiveSettings, update: ((LiveSettings) -> LiveSettings) -> Unit) {
    SectionCard(stringResource(R.string.section_tone)) {
        LabeledSlider(stringResource(R.string.eq_low), s.eqLowDb, Ranges.EQ, formatDb(s.eqLowDb), { v -> update { it.copy(eqLowDb = v) } })
        LabeledSlider(stringResource(R.string.eq_mid), s.eqMidDb, Ranges.EQ, formatDb(s.eqMidDb), { v -> update { it.copy(eqMidDb = v) } })
        LabeledSlider(stringResource(R.string.eq_high), s.eqHighDb, Ranges.EQ, formatDb(s.eqHighDb), { v ->
            update { it.copy(eqHighDb = v) }
        })
        LabeledSwitch(stringResource(R.string.reverb), s.reverbEnabled, { v -> update { it.copy(reverbEnabled = v) } })
        if (s.reverbEnabled) {
            LabeledSlider(
                stringResource(
                    R.string.reverb_amount
                ),
                s.reverbAmount,
                Ranges.REVERB,
                "${(s.reverbAmount * 100).toInt()}%",
                { v ->
                    update { it.copy(reverbAmount = v) }
                }
            )
        }
    }
}

private fun formatHz(hz: Float) = if (hz >= 1000f) "%.1f kHz".format(hz / 1000f) else "${hz.toInt()} Hz"
