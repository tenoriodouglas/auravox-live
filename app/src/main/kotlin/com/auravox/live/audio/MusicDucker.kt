package com.auravox.live.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Lowers other apps' music (Spotify) while the voice is active. Their audio never passes through
 * the engine, so this asks Android for transient "may duck" focus: the system fades the other
 * player down and restores it when the focus is abandoned.
 */
class MusicDucker(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setWillPauseWhenDucked(false)
        .build()
    private val hold = DuckHold()

    var ducked = false
        private set

    /** Feeds the voice detector; returns whether other apps are ducked now. */
    fun update(voiceActive: Boolean, enabled: Boolean, holdMs: Long, nowMs: Long): Boolean {
        hold.holdMs = holdMs
        val want = enabled && hold.update(voiceActive, nowMs)
        if (want != ducked) {
            ducked = if (want) {
                audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                audio.abandonAudioFocusRequest(request)
                false
            }
        }
        return ducked
    }

    fun release() {
        hold.reset()
        if (ducked) audio.abandonAudioFocusRequest(request)
        ducked = false
    }
}

/** Keeps the duck on until the voice has been silent for [holdMs], so pauses between words don't pump. */
class DuckHold(var holdMs: Long = 1_000) {
    private var lastVoiceMs = 0L
    private var active = false

    fun update(voiceActive: Boolean, nowMs: Long): Boolean {
        if (voiceActive) {
            lastVoiceMs = nowMs
            active = true
        } else if (active && nowMs - lastVoiceMs >= holdMs) {
            active = false
        }
        return active
    }

    fun reset() {
        active = false
    }
}
