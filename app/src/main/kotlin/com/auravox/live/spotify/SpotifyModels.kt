package com.auravox.live.spotify

/** App-side view of Spotify, independent of the SDK types so the UI and tests never touch them. */
sealed interface SpotifyConnection {
    data object Disconnected : SpotifyConnection

    data object Connecting : SpotifyConnection

    data object Connected : SpotifyConnection

    data class Failed(val error: SpotifyError) : SpotifyConnection
}

/** Why Spotify is not connected; [NO_RESPONSE] is a connection attempt that timed out. */
enum class SpotifyError { NOT_INSTALLED, NOT_LOGGED_IN, NOT_AUTHORIZED, OFFLINE, OUTDATED, NO_RESPONSE, FAILED }

enum class SpotifyRepeat { OFF, ONE, ALL }

data class SpotifyTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val imageId: String?
)

/**
 * Player state as last reported by Spotify. Spotify only pushes changes, so the position is
 * extrapolated from [reportedAtMs] (a monotonic clock) while playing.
 */
data class SpotifyPlayback(
    val track: SpotifyTrack?,
    val paused: Boolean,
    val positionMs: Long,
    val reportedAtMs: Long,
    val speed: Float = 1f,
    val shuffle: Boolean = false,
    val repeat: SpotifyRepeat = SpotifyRepeat.OFF,
    val canSkipNext: Boolean = true,
    val canSkipPrevious: Boolean = true,
    val canSeek: Boolean = true
) {
    fun positionAt(nowMs: Long): Long {
        val duration = track?.durationMs ?: 0L
        val elapsed = if (paused) 0L else ((nowMs - reportedAtMs).coerceAtLeast(0L) * speed).toLong()
        val position = positionMs + elapsed
        return if (duration > 0) position.coerceIn(0L, duration) else position.coerceAtLeast(0L)
    }

    companion object {
        val NONE = SpotifyPlayback(track = null, paused = true, positionMs = 0, reportedAtMs = 0)
    }
}

/** Entry of Spotify's browsable library (playlists, albums, sections). */
data class SpotifyItem(
    val id: String,
    val uri: String,
    val title: String,
    val subtitle: String,
    val imageId: String?,
    val playable: Boolean,
    val hasChildren: Boolean
)
