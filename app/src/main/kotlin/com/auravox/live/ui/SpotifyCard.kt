package com.auravox.live.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.auravox.live.R
import com.auravox.live.spotify.SpotifyConnection
import com.auravox.live.spotify.SpotifyError
import com.auravox.live.spotify.SpotifyItem
import com.auravox.live.spotify.SpotifyPlayback
import com.auravox.live.spotify.SpotifyRepeat
import com.auravox.live.ui.components.SectionCard
import com.auravox.live.ui.theme.LiveColors
import kotlinx.coroutines.delay

private const val SPOTIFY_PACKAGE = "com.spotify.music"

/** Commands the Spotify card sends; implemented by the view model. */
interface SpotifyActions {
    fun connect()

    /** Opens Spotify's consent screen, then connects. */
    fun authorize()

    fun openLibrary()

    fun togglePause()

    fun next()

    fun previous()

    fun toggleShuffle()

    fun cycleRepeat()

    fun seekTo(positionMs: Long)
}

@Composable
fun SpotifyCard(connection: SpotifyConnection, playback: SpotifyPlayback, cover: Bitmap?, actions: SpotifyActions) {
    SectionCard(stringResource(R.string.section_player)) {
        when (connection) {
            SpotifyConnection.Connected -> SpotifyPlayer(playback, cover, actions)

            is SpotifyConnection.Failed -> SpotifyProblem(connection.error, actions)

            SpotifyConnection.Connecting, SpotifyConnection.Disconnected -> {
                Text(stringResource(R.string.spotify_connecting), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        Text(
            stringResource(R.string.spotify_echo_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SpotifyPlayer(playback: SpotifyPlayback, cover: Bitmap?, actions: SpotifyActions) {
    val context = LocalContext.current
    val track = playback.track
    if (track == null) {
        Text(stringResource(R.string.spotify_nothing_playing), style = MaterialTheme.typography.bodyMedium)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(cover, 64.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    track.artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        SeekBar(playback, actions::seekTo)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        IconButton(onClick = actions::toggleShuffle) {
            Icon(
                Icons.Filled.Shuffle,
                stringResource(R.string.shuffle),
                tint = if (playback.shuffle) MaterialTheme.colorScheme.primary else LiveColors.Muted
            )
        }
        IconButton(onClick = actions::previous, enabled = playback.canSkipPrevious) {
            Icon(Icons.Filled.SkipPrevious, stringResource(R.string.previous))
        }
        FilledIconButton(onClick = actions::togglePause, modifier = Modifier.size(56.dp)) {
            Icon(
                if (playback.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                stringResource(if (playback.paused) R.string.play else R.string.pause)
            )
        }
        IconButton(onClick = actions::next, enabled = playback.canSkipNext) {
            Icon(Icons.Filled.SkipNext, stringResource(R.string.next))
        }
        RepeatButton(playback.repeat, actions::cycleRepeat)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = actions::openLibrary) {
            Icon(Icons.Filled.LibraryMusic, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.spotify_library))
        }
        TextButton(onClick = { openSpotify(context) }) { Text(stringResource(R.string.spotify_open)) }
    }
    Text(
        stringResource(R.string.spotify_share_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** Position bar; Spotify only reports changes, so it ticks locally while playing. */
@Composable
private fun SeekBar(playback: SpotifyPlayback, onSeek: (Long) -> Unit) {
    val duration = playback.track?.durationMs ?: 0L
    if (duration <= 0L) return
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(playback) {
        now = SystemClock.elapsedRealtime()
        while (!playback.paused) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val position = dragging?.let { (it * duration).toLong() } ?: playback.positionAt(now)
    Slider(
        value = (position.toFloat() / duration).coerceIn(0f, 1f),
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { onSeek((it * duration).toLong()) }
            dragging = null
        },
        enabled = playback.canSeek
    )
    Text(
        "${formatTime(position)} / ${formatTime(duration)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun RepeatButton(mode: SpotifyRepeat, onClick: () -> Unit) {
    val label = stringResource(
        when (mode) {
            SpotifyRepeat.OFF -> R.string.repeat_off
            SpotifyRepeat.ALL -> R.string.repeat_all
            SpotifyRepeat.ONE -> R.string.repeat_one
        }
    )
    IconButton(onClick = onClick) {
        Icon(
            if (mode == SpotifyRepeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            contentDescription = label,
            tint = if (mode == SpotifyRepeat.OFF) LiveColors.Muted else MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SpotifyProblem(error: SpotifyError, actions: SpotifyActions) {
    val context = LocalContext.current
    val message = when (error) {
        SpotifyError.NOT_INSTALLED -> R.string.spotify_not_installed
        SpotifyError.NOT_LOGGED_IN -> R.string.spotify_not_logged_in
        SpotifyError.NOT_AUTHORIZED -> R.string.spotify_not_authorized
        SpotifyError.OFFLINE -> R.string.spotify_offline
        SpotifyError.OUTDATED -> R.string.spotify_outdated
        SpotifyError.NO_RESPONSE -> R.string.spotify_no_response
        SpotifyError.FAILED -> R.string.spotify_failed
    }
    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium, color = LiveColors.Warn)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (error) {
            SpotifyError.NOT_INSTALLED, SpotifyError.OUTDATED ->
                OutlinedButton(onClick = { openStore(context) }) { Text(stringResource(R.string.spotify_install)) }

            SpotifyError.NOT_LOGGED_IN, SpotifyError.NO_RESPONSE ->
                OutlinedButton(onClick = { openSpotify(context) }) { Text(stringResource(R.string.spotify_open)) }

            else -> Unit
        }
        when (error) {
            SpotifyError.NOT_INSTALLED -> Unit

            SpotifyError.NOT_AUTHORIZED, SpotifyError.NO_RESPONSE ->
                TextButton(onClick = actions::authorize) { Text(stringResource(R.string.spotify_authorize)) }

            else -> TextButton(onClick = actions::connect) { Text(stringResource(R.string.spotify_connect)) }
        }
    }
}

/** Spotify's own browsable library: sections, playlists, albums and songs. */
@Composable
fun LibraryDialog(
    state: LibraryState,
    loadImage: suspend (String) -> Bitmap?,
    onItem: (SpotifyItem) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.path.isNotEmpty()) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                }
                Text(
                    state.title ?: stringResource(R.string.spotify_library_title),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Box(Modifier.heightIn(min = 120.dp, max = 480.dp)) {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                    state.items.isEmpty() -> Text(stringResource(R.string.spotify_library_empty))

                    else -> LazyColumn {
                        items(state.items, key = { it.id.ifEmpty { it.uri } }) { item ->
                            LibraryRow(item, loadImage, onItem)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } }
    )
}

@Composable
private fun LibraryRow(item: SpotifyItem, loadImage: suspend (String) -> Bitmap?, onItem: (SpotifyItem) -> Unit) {
    val image by produceState<Bitmap?>(null, item.imageId) { value = item.imageId?.let { loadImage(it) } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.playable || item.hasChildren) { onItem(item) }
            .padding(vertical = 6.dp)
    ) {
        Artwork(image, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.subtitle.isNotBlank()) {
                Text(
                    item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        when {
            item.hasChildren -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            item.playable -> Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.play))
        }
    }
}

@Composable
private fun Artwork(bitmap: Bitmap?, size: Dp) {
    val shape = RoundedCornerShape(6.dp)
    if (bitmap != null) {
        Image(
            bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(shape)
        )
    } else {
        Box(
            Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = LiveColors.Muted)
        }
    }
}

private fun openSpotify(context: Context) {
    context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)?.let(context::startActivity) ?: openStore(context)
}

private fun openStore(context: Context) {
    val market = Intent(Intent.ACTION_VIEW, "market://details?id=$SPOTIFY_PACKAGE".toUri())
    try {
        context.startActivity(market)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$SPOTIFY_PACKAGE".toUri()))
    }
}

internal fun formatTime(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
