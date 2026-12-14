package com.auravox.live.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Playlist of files picked through the system document picker. URIs keep a persistable read
 * grant, so no storage permission is needed and the list survives restarts.
 */
class PlaylistRepository(context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _tracks = MutableStateFlow(load())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    fun add(uris: List<Uri>) {
        val known = _tracks.value.map { it.uri }.toSet()
        val added = uris.filterNot { it in known }.map { uri ->
            runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            Track(uri, displayName(uri))
        }
        if (added.isNotEmpty()) save(_tracks.value + added)
    }

    fun remove(track: Track) {
        runCatching { resolver.releasePersistableUriPermission(track.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        save(_tracks.value - track)
    }

    private fun save(list: List<Track>) {
        _tracks.value = list
        prefs.edit { putString(KEY, list.joinToString(SEPARATOR) { "${it.uri}$FIELD${it.title}" }) }
    }

    private fun load(): List<Track> {
        val raw = prefs.getString(KEY, null).orEmpty()
        if (raw.isEmpty()) return emptyList()
        val granted = resolver.persistedUriPermissions.map { it.uri }.toSet()
        return raw.split(SEPARATOR).mapNotNull { entry ->
            val parts = entry.split(FIELD, limit = 2)
            val uri = parts[0].toUri()
            if (uri in granted) Track(uri, parts.getOrElse(1) { uri.lastPathSegment.orEmpty() }) else null
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.substringBeforeLast('.') ?: uri.lastPathSegment.orEmpty()

    private companion object {
        const val PREFS = "playlist"
        const val KEY = "tracks_v1"
        const val SEPARATOR = "\n"
        const val FIELD = "\t"
    }
}
