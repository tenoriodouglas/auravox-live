package com.auravox.live.spotify

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.auravox.live.BuildConfig
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.ContentApi
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.android.appremote.api.error.AuthenticationFailedException
import com.spotify.android.appremote.api.error.CouldNotFindSpotifyApp
import com.spotify.android.appremote.api.error.NotLoggedInException
import com.spotify.android.appremote.api.error.OfflineModeException
import com.spotify.android.appremote.api.error.UnsupportedFeatureVersionException
import com.spotify.android.appremote.api.error.UserNotAuthorizedException
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.ListItem
import com.spotify.protocol.types.PlayerState
import com.spotify.protocol.types.Repeat
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Remote control of the Spotify app through the App Remote SDK. Spotify plays the audio itself;
 * this only issues commands and mirrors its state. The connection is shared: every user calls
 * [retain] / [release] and it stays open while anyone needs it. Main thread only.
 */
class SpotifyRemote(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val images = LruCache<String, Bitmap>(IMAGE_CACHE_ENTRIES)
    private var remote: SpotifyAppRemote? = null
    private var playerSubscription: Subscription<PlayerState>? = null
    private var retryJob: Job? = null
    private var retryDelayMs = RETRY_MIN_MS
    private var users = 0
    private var idleJob: Job? = null
    private var timeoutJob: Job? = null

    // Bumped on every connect/disconnect so late callbacks of an abandoned attempt are ignored.
    private var attempt = 0

    private val _connection = MutableStateFlow<SpotifyConnection>(SpotifyConnection.Disconnected)
    val connection: StateFlow<SpotifyConnection> = _connection.asStateFlow()

    private val _playback = MutableStateFlow(SpotifyPlayback.NONE)
    val playback: StateFlow<SpotifyPlayback> = _playback.asStateFlow()

    private val _cover = MutableStateFlow<Bitmap?>(null)

    /** Artwork of the current track. */
    val cover: StateFlow<Bitmap?> = _cover.asStateFlow()

    val isInstalled: Boolean get() = SpotifyAppRemote.isSpotifyInstalled(context)

    fun retain() {
        idleJob?.cancel()
        if (++users == 1) connect()
    }

    /** Disconnects shortly after the last user leaves, so a screen rotation does not reconnect. */
    fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) {
            idleJob?.cancel()
            idleJob = scope.launch {
                delay(IDLE_DISCONNECT_MS)
                if (users == 0) disconnect()
            }
        }
    }

    /** Connects now (e.g. after the user installed or logged into Spotify). */
    fun connect() {
        val state = _connection.value
        if (state == SpotifyConnection.Connected || state == SpotifyConnection.Connecting) return
        retryJob?.cancel()
        val id = ++attempt
        _connection.value = SpotifyConnection.Connecting
        val params = ConnectionParams.Builder(BuildConfig.SPOTIFY_CLIENT_ID)
            .setRedirectUri(BuildConfig.SPOTIFY_REDIRECT_URI)
            .showAuthView(false) // consent comes from SpotifyAuth; Spotify's own screen can hang
            .build()
        SpotifyAppRemote.connect(
            context,
            params,
            object : Connector.ConnectionListener {
                override fun onConnected(appRemote: SpotifyAppRemote) {
                    if (id == attempt) onRemoteConnected(appRemote) else SpotifyAppRemote.disconnect(appRemote)
                }

                // Also called when an open connection drops later.
                override fun onFailure(error: Throwable) {
                    if (id == attempt) onRemoteFailed(error)
                }
            }
        )
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (id == attempt && _connection.value == SpotifyConnection.Connecting) {
                attempt++
                _connection.value = SpotifyConnection.Failed(SpotifyError.NO_RESPONSE)
            }
        }
    }

    /** Result of [SpotifyAuth]: connect on success, otherwise report the refusal. */
    fun onAuthorization(error: String?) {
        if (error == null) {
            if (_connection.value is SpotifyConnection.Failed) _connection.value = SpotifyConnection.Disconnected
            connect()
        } else {
            Log.w(TAG, "authorization failed: $error")
            _connection.value = SpotifyConnection.Failed(SpotifyError.NOT_AUTHORIZED)
        }
    }

    private fun onRemoteConnected(appRemote: SpotifyAppRemote) {
        timeoutJob?.cancel()
        remote = appRemote
        if (users == 0) return disconnect()
        retryDelayMs = RETRY_MIN_MS
        _connection.value = SpotifyConnection.Connected
        playerSubscription = appRemote.playerApi.subscribeToPlayerState().setEventCallback(::onPlayerState).also {
            it.setErrorCallback { e -> Log.w(TAG, "player state subscription failed", e) }
        }
    }

    private fun onRemoteFailed(error: Throwable) {
        Log.w(TAG, "connection failed", error)
        timeoutJob?.cancel()
        clearRemote()
        val reason = errorOf(error)
        _connection.value = SpotifyConnection.Failed(reason)
        // Transient problems retry by themselves; the others need the user (install, log in, allow).
        if (users > 0 && (reason == SpotifyError.FAILED || reason == SpotifyError.OFFLINE)) {
            retryJob = scope.launch {
                delay(retryDelayMs)
                retryDelayMs = (retryDelayMs * 2).coerceAtMost(RETRY_MAX_MS)
                connect()
            }
        }
    }

    private fun disconnect() {
        attempt++
        retryJob?.cancel()
        timeoutJob?.cancel()
        remote?.let(SpotifyAppRemote::disconnect)
        clearRemote()
        _connection.value = SpotifyConnection.Disconnected
    }

    private fun clearRemote() {
        playerSubscription?.cancel()
        playerSubscription = null
        remote = null
        _playback.value = SpotifyPlayback.NONE
        _cover.value = null
    }

    private fun onPlayerState(state: PlayerState) {
        val previous = _playback.value.track?.imageId
        val playback = state.toPlayback(SystemClock.elapsedRealtime())
        _playback.value = playback
        val imageId = playback.track?.imageId
        if (imageId != previous) {
            _cover.value = null
            if (imageId != null) {
                scope.launch {
                    val bitmap = image(imageId, thumbnail = false)
                    if (_playback.value.track?.imageId == imageId) _cover.value = bitmap
                }
            }
        }
    }

    // ---- commands (ignored while disconnected) ----

    fun play(uri: String) = command { playerApi.play(uri) }

    fun play(item: SpotifyItem) = command { contentApi.playContentItem(item.toListItem()) }

    fun togglePause() = command { if (_playback.value.paused) playerApi.resume() else playerApi.pause() }

    fun pause() = command { playerApi.pause() }

    fun next() = command { playerApi.skipNext() }

    fun previous() = command { playerApi.skipPrevious() }

    fun toggleShuffle() = command { playerApi.toggleShuffle() }

    fun cycleRepeat() = command { playerApi.toggleRepeat() }

    fun seekTo(positionMs: Long) = command { playerApi.seekTo(positionMs) }

    private inline fun command(block: SpotifyAppRemote.() -> CallResult<*>) {
        val r = remote ?: return
        r.block().setErrorCallback { e -> Log.w(TAG, "command failed", e) }
    }

    // ---- library ----

    /** Top-level sections when [parent] is null, otherwise its children. Empty on failure. */
    suspend fun library(parent: SpotifyItem?): List<SpotifyItem> {
        val r = remote ?: return emptyList()
        val call = if (parent == null) {
            r.contentApi.getRecommendedContentItems(ContentApi.ContentType.DEFAULT)
        } else {
            r.contentApi.getChildrenOfItem(parent.toListItem(), PAGE_SIZE, 0)
        }
        return call.awaitResult()?.items?.map { it.toItem() }.orEmpty()
    }

    /** Artwork by Spotify image id; cached. */
    suspend fun image(id: String, thumbnail: Boolean = true): Bitmap? {
        val key = "$id@$thumbnail"
        images.get(key)?.let { return it }
        val r = remote ?: return null
        val dimension = if (thumbnail) Image.Dimension.THUMBNAIL else Image.Dimension.MEDIUM
        return r.imagesApi.getImage(ImageUri(id), dimension).awaitResult()?.also { images.put(key, it) }
    }

    private suspend fun <T> CallResult<T>.awaitResult(): T? = suspendCancellableCoroutine { cont ->
        setResultCallback { if (cont.isActive) cont.resume(it) }
        setErrorCallback { e ->
            Log.w(TAG, "call failed", e)
            if (cont.isActive) cont.resume(null)
        }
        cont.invokeOnCancellation { cancel() }
    }

    private companion object {
        const val TAG = "SpotifyRemote"
        const val PAGE_SIZE = 50
        const val IMAGE_CACHE_ENTRIES = 80
        const val RETRY_MIN_MS = 3_000L
        const val RETRY_MAX_MS = 30_000L
        const val IDLE_DISCONNECT_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 15_000L

        fun errorOf(e: Throwable): SpotifyError = when (e) {
            is CouldNotFindSpotifyApp -> SpotifyError.NOT_INSTALLED
            is NotLoggedInException -> SpotifyError.NOT_LOGGED_IN
            is UserNotAuthorizedException, is AuthenticationFailedException -> SpotifyError.NOT_AUTHORIZED
            is OfflineModeException -> SpotifyError.OFFLINE
            is UnsupportedFeatureVersionException -> SpotifyError.OUTDATED
            else -> SpotifyError.FAILED
        }

        fun PlayerState.toPlayback(nowMs: Long) = SpotifyPlayback(
            track = track?.let {
                SpotifyTrack(
                    uri = it.uri.orEmpty(),
                    title = it.name.orEmpty(),
                    artist = it.artist?.name.orEmpty(),
                    album = it.album?.name.orEmpty(),
                    durationMs = it.duration,
                    imageId = it.imageUri?.raw
                )
            },
            paused = isPaused,
            positionMs = playbackPosition,
            reportedAtMs = nowMs,
            speed = playbackSpeed.takeIf { it > 0f } ?: 1f,
            shuffle = playbackOptions?.isShuffling ?: false,
            repeat = when (playbackOptions?.repeatMode) {
                Repeat.ONE -> SpotifyRepeat.ONE
                Repeat.ALL -> SpotifyRepeat.ALL
                else -> SpotifyRepeat.OFF
            },
            canSkipNext = playbackRestrictions?.canSkipNext ?: true,
            canSkipPrevious = playbackRestrictions?.canSkipPrev ?: true,
            canSeek = playbackRestrictions?.canSeek ?: true
        )

        fun ListItem.toItem() = SpotifyItem(
            id = id.orEmpty(),
            uri = uri.orEmpty(),
            title = title.orEmpty(),
            subtitle = subtitle.orEmpty(),
            imageId = imageUri?.raw,
            playable = playable,
            hasChildren = hasChildren
        )

        fun SpotifyItem.toListItem() = ListItem(id, uri, imageId?.let(::ImageUri), title, subtitle, playable, hasChildren)
    }
}
