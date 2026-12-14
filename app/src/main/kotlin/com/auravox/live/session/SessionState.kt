package com.auravox.live.session

import android.net.Uri
import com.auravox.live.data.Track

/** Lifecycle of the live session as seen by the UI. */
sealed interface SessionStatus {
    data object Idle : SessionStatus

    data object Starting : SessionStatus

    data object Live : SessionStatus

    data class Failed(val reason: Reason) : SessionStatus

    enum class Reason { AUDIO_DEVICE, PERMISSION }
}

data class NowPlaying(val track: Track?, val playing: Boolean, val positionMs: Long = 0, val durationMs: Long = 0)

/** Recording of the final mix. */
sealed interface RecordingState {
    data object Idle : RecordingState

    data class Recording(val startedAtMs: Long) : RecordingState

    data class Saved(val uri: Uri) : RecordingState

    data object Failed : RecordingState
}
