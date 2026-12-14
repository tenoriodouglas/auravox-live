package com.auravox.live.service

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.auravox.live.data.RepeatMode
import com.auravox.live.data.Track
import com.auravox.live.session.NowPlaying
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Media3 view of the internal player. Audio never flows through it: it only mirrors the
 * playlist and play state for the media session and turns session commands (lock screen,
 * notification, speaker buttons) into calls on the live session.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(looper: Looper, private val commands: Commands, private val artist: String) : SimpleBasePlayer(looper) {
    /** What the session can ask the live session to do. */
    interface Commands {
        fun play(track: Track)

        fun resume()

        fun pause()

        fun stopLive()
    }

    private var tracks: List<Track> = emptyList()
    private var now = NowPlaying(null, false)
    private var repeat = RepeatMode.ALL

    fun update(tracks: List<Track>, now: NowPlaying, repeat: RepeatMode) {
        this.tracks = tracks
        this.now = now
        this.repeat = repeat
        invalidateState()
    }

    override fun getState(): State {
        val available = Player.Commands.Builder()
            .addAll(
                COMMAND_PLAY_PAUSE, COMMAND_STOP, COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE,
                COMMAND_GET_METADATA
            )
            .build()
        val builder = State.Builder()
            .setAvailableCommands(available)
            .setPlayWhenReady(now.playing, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setRepeatMode(
                when (repeat) {
                    RepeatMode.OFF -> REPEAT_MODE_OFF
                    RepeatMode.ALL -> REPEAT_MODE_ALL
                    RepeatMode.ONE -> REPEAT_MODE_ONE
                }
            )
        val index = tracks.indexOf(now.track)
        if (index < 0) return builder.setPlaybackState(STATE_IDLE).build()

        val items = tracks.map { track ->
            MediaItemData.Builder(track.uri.toString())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(artist).build())
                .apply { if (track == now.track && now.durationMs > 0) setDurationUs(now.durationMs * 1000) }
                .build()
        }
        return builder
            .setPlaylist(items)
            .setCurrentMediaItemIndex(index)
            // Updated about once a second; extrapolated by Media3 in between.
            .setContentPositionMs(PositionSupplier.getExtrapolating(now.positionMs, if (now.playing) 1f else 0f))
            .setPlaybackState(STATE_READY)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) commands.resume() else commands.pause()
        return Futures.immediateVoidFuture()
    }

    /** Next/previous and item taps all arrive as seeks; the live player always starts a track from the top. */
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        tracks.getOrNull(mediaItemIndex)?.let(commands::play)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        commands.stopLive()
        return Futures.immediateVoidFuture()
    }
}
