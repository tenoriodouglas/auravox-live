package com.auravox.live.session

import com.auravox.live.data.RepeatMode

/** Playlist navigation rules, kept pure for tests. */
object PlayQueue {
    /** Track that follows [current] when it ends on its own; null stops playback. */
    fun <T> next(tracks: List<T>, current: T, mode: RepeatMode): T? {
        if (tracks.isEmpty()) return null
        if (mode == RepeatMode.ONE && current in tracks) return current
        val index = tracks.indexOf(current)
        if (index < 0) return tracks.first()
        return when {
            index + 1 < tracks.size -> tracks[index + 1]
            mode == RepeatMode.OFF -> null
            else -> tracks.first()
        }
    }

    /** Track [offset] steps away when the user skips; always wraps. */
    fun <T> skip(tracks: List<T>, current: T?, offset: Int): T? {
        if (tracks.isEmpty()) return null
        val index = tracks.indexOf(current).coerceAtLeast(0)
        return tracks[Math.floorMod(index + offset, tracks.size)]
    }
}
