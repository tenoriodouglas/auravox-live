package com.auravox.live.session

import android.net.Uri

/** Lifecycle of the live session as seen by the UI. */
sealed interface SessionStatus {
    data object Idle : SessionStatus

    data object Starting : SessionStatus

    data object Live : SessionStatus

    data class Failed(val reason: Reason) : SessionStatus

    enum class Reason { AUDIO_DEVICE, PERMISSION }
}

/** Recording of the final mix. */
sealed interface RecordingState {
    data object Idle : RecordingState

    data class Recording(val startedAtMs: Long) : RecordingState

    data class Saved(val uri: Uri) : RecordingState

    data object Failed : RecordingState
}
