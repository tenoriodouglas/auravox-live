package com.auravox.live.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.auravox.live.R
import com.auravox.live.audio.Microphone
import com.auravox.live.data.EchoStyle
import com.auravox.live.data.LiveSettings
import com.auravox.live.data.LiveSettings.Ranges
import com.auravox.live.data.MicChoice
import com.auravox.live.data.Preset
import com.auravox.live.data.SoundProfile
import com.auravox.live.engine.Telemetry
import com.auravox.live.ui.components.ChoiceMenu
import com.auravox.live.ui.components.LabeledSlider
import com.auravox.live.ui.components.LabeledSwitch
import com.auravox.live.ui.components.SectionCard
import com.auravox.live.ui.theme.LiveColors

private typealias Update = ((LiveSettings) -> LiveSettings) -> Unit

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresetsCard(
    profiles: List<SoundProfile>,
    onPreset: (Preset) -> Unit,
    onProfile: (SoundProfile) -> Unit,
    onSave: (String) -> Unit,
    onDelete: (SoundProfile) -> Unit,
    onReset: () -> Unit
) {
    var saving by rememberSaveable { mutableStateOf(false) }
    var resetting by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    SectionCard(stringResource(R.string.section_presets)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Preset.entries.forEach { preset ->
                AssistChip(onClick = { onPreset(preset) }, label = { Text(presetLabel(preset)) })
            }
        }
        if (profiles.isNotEmpty()) {
            Text(stringResource(R.string.my_profiles), style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profiles.forEach { profile ->
                    InputChip(
                        selected = false,
                        onClick = { if (editing) onDelete(profile) else onProfile(profile) },
                        label = { Text(profile.name) },
                        trailingIcon = if (editing) {
                            { Icon(Icons.Filled.Close, stringResource(R.string.delete_profile)) }
                        } else {
                            null
                        }
                    )
                }
            }
        }
        Row {
            OutlinedButton(onClick = { saving = true }) { Text(stringResource(R.string.save_profile)) }
            if (profiles.isNotEmpty()) {
                TextButton(onClick = { editing = !editing }) {
                    Text(stringResource(if (editing) R.string.done else R.string.manage_profiles))
                }
            }
        }
        TextButton(onClick = { resetting = true }) { Text(stringResource(R.string.reset_settings)) }
    }
    if (resetting) {
        AlertDialog(
            onDismissRequest = { resetting = false },
            title = { Text(stringResource(R.string.reset_settings)) },
            text = { Text(stringResource(R.string.reset_settings_message)) },
            confirmButton = {
                TextButton(onClick = {
                    onReset()
                    resetting = false
                }) { Text(stringResource(R.string.reset)) }
            },
            dismissButton = { TextButton(onClick = { resetting = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    if (saving) {
        SaveProfileDialog(
            onSave = {
                onSave(it)
                saving = false
            },
            onDismiss = { saving = false }
        )
    }
}

@Composable
private fun SaveProfileDialog(onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_profile)) },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = {
                Text(stringResource(R.string.profile_name))
            })
        },
        confirmButton = { TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun presetLabel(p: Preset) = stringResource(
    when (p) {
        Preset.NATURAL -> R.string.preset_natural
        Preset.SPEECH -> R.string.preset_speech
        Preset.KARAOKE -> R.string.preset_karaoke
        Preset.LIVE_SINGING -> R.string.preset_live_singing
    }
)

/** Full voice and noise reduction. */
@Composable
fun VoiceCard(s: LiveSettings, update: Update) {
    SectionCard(stringResource(R.string.section_voice)) {
        LabeledSlider(stringResource(R.string.voice_body), s.voiceBody, Ranges.UNIT, percent(s.voiceBody), { v ->
            update { it.copy(voiceBody = v) }
        })
        Text(
            stringResource(R.string.voice_body_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LabeledSwitch(
            stringResource(R.string.noise_reduction),
            s.noiseReduction,
            { v -> update { it.copy(noiseReduction = v) } },
            supporting = stringResource(R.string.noise_reduction_hint)
        )
    }
}

/** Echo effect on the voice: one-tap styles plus amount, time and repeats. */
@Composable
fun EchoCard(s: LiveSettings, update: Update) {
    SectionCard(stringResource(R.string.section_echo)) {
        LabeledSwitch(
            stringResource(R.string.echo_effect),
            s.echoEnabled,
            { v -> update { it.copy(echoEnabled = v) } },
            supporting = stringResource(R.string.echo_effect_hint)
        )
        if (s.echoEnabled) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EchoStyle.entries.forEach { style ->
                    FilterChip(selected = style.matches(s), onClick = { update(style::applyTo) }, label = { Text(echoStyleLabel(style)) })
                }
            }
            LabeledSlider(stringResource(R.string.echo_amount), s.echoAmount, Ranges.UNIT, percent(s.echoAmount), { v ->
                update { it.copy(echoAmount = v) }
            })
            LabeledSlider(stringResource(R.string.echo_time), s.echoTimeMs, Ranges.ECHO_TIME, "${s.echoTimeMs.toInt()} ms", { v ->
                update { it.copy(echoTimeMs = v) }
            })
            LabeledSlider(stringResource(R.string.echo_repeats), s.echoRepeats, Ranges.ECHO_REPEATS, percent(s.echoRepeats), { v ->
                update { it.copy(echoRepeats = v) }
            })
        }
    }
}

@Composable
private fun echoStyleLabel(style: EchoStyle) = stringResource(
    when (style) {
        EchoStyle.SHORT -> R.string.echo_short
        EchoStyle.KARAOKE -> R.string.echo_karaoke
        EchoStyle.LONG -> R.string.echo_long
    }
)

/** Calibration controls, shown inside the protection card. */
@Composable
fun CalibrationSection(antiFeedback: Boolean, live: Boolean, t: Telemetry, onCalibrate: (Boolean) -> Unit, onClear: () -> Unit) {
    Text(stringResource(R.string.calibration), style = MaterialTheme.typography.bodyLarge)
    Text(
        stringResource(R.string.calibration_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (t.calibrating) {
        LinearProgressIndicator(progress = { t.calibration.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.calibration_running), style = MaterialTheme.typography.bodySmall, color = LiveColors.Warn)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { onCalibrate(!t.calibrating) }, enabled = antiFeedback && live) {
            Text(stringResource(if (t.calibrating) R.string.cancel else R.string.calibrate))
        }
        if (t.pinnedNotches > 0 && !t.calibrating) {
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onClear) { Text(stringResource(R.string.calibration_clear)) }
        }
    }
    if (t.pinnedNotches > 0) {
        Text(
            pluralStringResource(R.plurals.calibration_pinned, t.pinnedNotches, t.pinnedNotches),
            style = MaterialTheme.typography.bodySmall,
            color = LiveColors.Ok
        )
    }
}

@Composable
fun MicCard(s: LiveSettings, mics: List<Microphone>, activeId: Int, update: Update) {
    SectionCard(stringResource(R.string.section_mic)) {
        ChoiceMenu(stringResource(R.string.mic_choice), s.micChoice, MicChoice.entries, { micChoiceLabel(it) }, { v ->
            update { it.copy(micChoice = v) }
        })
        val active = mics.firstOrNull { it.id == activeId }
        val name = when (active?.kind) {
            Microphone.Kind.BUILT_IN -> stringResource(R.string.mic_built_in)
            Microphone.Kind.USB -> stringResource(R.string.mic_usb, active.name)
            Microphone.Kind.WIRED -> stringResource(R.string.mic_wired, active.name)
            null -> null
        }
        name?.let {
            Text(
                stringResource(R.string.mic_in_use, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            stringResource(R.string.mic_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun micChoiceLabel(c: MicChoice) = stringResource(
    when (c) {
        MicChoice.AUTO -> R.string.mic_auto
        MicChoice.BUILT_IN -> R.string.mic_built_in
        MicChoice.EXTERNAL -> R.string.mic_external
    }
)

private fun percent(v: Float) = "${(v * 100).toInt()}%"
