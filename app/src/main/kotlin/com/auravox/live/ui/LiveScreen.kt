package com.auravox.live.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.auravox.live.data.Track
import com.auravox.live.engine.EchoBackend
import com.auravox.live.engine.Telemetry
import com.auravox.live.session.NowPlaying
import com.auravox.live.session.SessionStatus
import com.auravox.live.ui.components.LabeledSlider
import com.auravox.live.ui.components.LabeledSwitch
import com.auravox.live.ui.components.LevelMeter
import com.auravox.live.ui.components.formatDb
import com.auravox.live.ui.theme.LiveColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveScreen(viewModel: LiveViewModel, requestPermissions: (() -> Unit) -> Unit) {
    val status by viewModel.status.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val route by viewModel.route.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val playlist by viewModel.playlist.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    val alertHz by viewModel.feedbackAlert.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.addTracks(uris)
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
                    onToggleLive = { requestPermissions { viewModel.toggleLive() } },
                    onToggleMute = { viewModel.update { it.copy(micMuted = !it.micMuted) } }
                )
            }
            item { FeedbackAlert(alertHz) }
            if (route.feedbackRisk && status == SessionStatus.Live) item { SpeakerWarning() }
            item { MetersCard(telemetry, settings) }
            item {
                PlayerCard(
                    nowPlaying = nowPlaying,
                    telemetry = telemetry,
                    onAdd = { picker.launch(arrayOf("audio/*")) },
                    onTogglePause = { requestPermissions { viewModel.togglePause() } },
                    onNext = viewModel::next,
                    onPrevious = viewModel::previous
                )
            }
            items(playlist, key = { it.uri.toString() }) { track ->
                TrackRow(
                    track = track,
                    current = track == nowPlaying.track,
                    onPlay = { requestPermissions { viewModel.play(track) } },
                    onRemove = { viewModel.removeTrack(track) }
                )
            }
            item { MixCard(settings, viewModel::update) }
            item { ProtectionCard(settings, telemetry, viewModel::update) }
            item { ToneCard(settings, viewModel::update) }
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
private fun LiveControls(status: SessionStatus, muted: Boolean, onToggleLive: () -> Unit, onToggleMute: () -> Unit) {
    val live = status == SessionStatus.Live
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
        }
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

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun MetersCard(t: Telemetry, settings: LiveSettings) {
    SectionCard(stringResource(R.string.section_meters)) {
        Text(stringResource(R.string.meter_mic), style = MaterialTheme.typography.labelMedium)
        val micDesc = stringResource(R.string.meter_mic)
        LevelMeter(rmsDb = t.micRmsDb, peakDb = t.micPeakDb, description = micDesc)
        Text(stringResource(R.string.meter_output), style = MaterialTheme.typography.labelMedium)
        val outDesc = stringResource(R.string.meter_output)
        LevelMeter(rmsDb = t.outputPeakDb - 6f, peakDb = t.outputPeakDb, description = outDesc)

        Spacer(Modifier.height(4.dp))
        val measured = if (t.echoDelayMs >= 0f) stringResource(R.string.latency_measured, t.echoDelayMs.toInt()) else ""
        Text(
            stringResource(R.string.latency_estimated, t.estimatedLatencyMs.toInt()) + measured,
            style = MaterialTheme.typography.bodyMedium
        )

        val aec = when {
            !settings.echoCancel -> stringResource(R.string.aec_off)
            t.echoBackend == EchoBackend.NONE -> stringResource(R.string.aec_unavailable)
            t.echoErleDb >= 0f -> stringResource(R.string.aec_on_erle, t.echoErleDb.toInt())
            else -> stringResource(R.string.aec_on)
        }
        Text(aec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val notches = if (settings.antiFeedback) {
            stringResource(
                R.string.notches_active,
                t.feedbackNotches
            )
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
        if (t.voiceActive) {
            Text(
                stringResource(R.string.ducking_active, formatDb(t.duckGainDb)),
                style = MaterialTheme.typography.bodySmall,
                color = LiveColors.Ok
            )
        }
        if (t.xruns > 0) Text(stringResource(R.string.xruns, t.xruns), style = MaterialTheme.typography.bodySmall, color = LiveColors.Warn)
    }
}

@Composable
private fun PlayerCard(
    nowPlaying: NowPlaying,
    telemetry: Telemetry,
    onAdd: () -> Unit,
    onTogglePause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit
) {
    SectionCard(stringResource(R.string.section_player)) {
        Text(
            nowPlaying.track?.title ?: stringResource(R.string.nothing_playing),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (nowPlaying.track != null && telemetry.musicDurationMs > 0) {
            LinearProgressIndicator(
                progress = { (telemetry.musicPositionMs.toFloat() / telemetry.musicDurationMs).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "${formatTime(telemetry.musicPositionMs)} / ${formatTime(telemetry.musicDurationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = onPrevious) { Icon(Icons.Filled.SkipPrevious, stringResource(R.string.previous)) }
            FilledIconButton(onClick = onTogglePause) {
                Icon(
                    if (nowPlaying.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (nowPlaying.playing) R.string.pause else R.string.play)
                )
            }
            IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, stringResource(R.string.next)) }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onAdd) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.add_songs))
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, current: Boolean, onPlay: () -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = onPlay, modifier = Modifier.weight(1f)) {
            Text(
                track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
            )
        }
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, stringResource(R.string.remove_song)) }
    }
}

@Composable
private fun MixCard(s: LiveSettings, update: ((LiveSettings) -> LiveSettings) -> Unit) {
    var advanced by rememberSaveable { mutableStateOf(false) }
    SectionCard(stringResource(R.string.section_mix)) {
        LabeledSlider(stringResource(R.string.voice_volume), s.voiceGainDb, Ranges.VOICE_GAIN, formatDb(s.voiceGainDb), { v ->
            update { it.copy(voiceGainDb = v) }
        })
        LabeledSlider(stringResource(R.string.music_volume), s.musicGainDb, Ranges.MUSIC_GAIN, formatDb(s.musicGainDb), { v ->
            update { it.copy(musicGainDb = v) }
        })
        LabeledSlider(stringResource(R.string.ducking), s.duckDepthDb, Ranges.DUCK_DEPTH, formatDb(-s.duckDepthDb), { v ->
            update { it.copy(duckDepthDb = v) }
        })
        TextButton(onClick = { advanced = !advanced }) { Text(stringResource(if (advanced) R.string.less else R.string.more)) }
        if (advanced) {
            LabeledSlider(stringResource(R.string.duck_attack), s.duckAttackMs, Ranges.DUCK_ATTACK, "${s.duckAttackMs.toInt()} ms", { v ->
                update { it.copy(duckAttackMs = v) }
            })
            LabeledSlider(
                stringResource(
                    R.string.duck_release
                ),
                s.duckReleaseMs,
                Ranges.DUCK_RELEASE,
                "${s.duckReleaseMs.toInt()} ms",
                { v ->
                    update { it.copy(duckReleaseMs = v) }
                }
            )
            LabeledSlider(stringResource(R.string.gate_threshold), s.gateThresholdDb, Ranges.GATE, formatDb(s.gateThresholdDb), { v ->
                update { it.copy(gateThresholdDb = v) }
            })
        }
    }
}

@Composable
private fun ProtectionCard(s: LiveSettings, t: Telemetry, update: ((LiveSettings) -> LiveSettings) -> Unit) {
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
            supporting = stringResource(if (t.echoBackend == EchoBackend.NONE) R.string.aec_unavailable else R.string.echo_cancel_hint)
        )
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

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
