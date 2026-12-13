package com.auravox.live.session

import com.auravox.live.data.Track

/** Lifecycle of the live session as seen by the UI. */
sealed interface SessionStatus {
    data object Idle : SessionStatus

    data object Starting : SessionStatus

    data object Live : SessionStatus

    data class Failed(val reason: Reason) : SessionStatus

    enum class Reason { AUDIO_DEVICE, PERMISSION }
}

data class NowPlaying(val track: Track?, val playing: Boolean)
