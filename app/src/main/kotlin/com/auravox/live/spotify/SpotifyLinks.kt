package com.auravox.live.spotify

/** Turns what Spotify's "Share" produces into a playable `spotify:` URI. */
object SpotifyLinks {
    private val TYPES = setOf("track", "album", "playlist", "artist", "episode", "show")
    private val ID = Regex("[A-Za-z0-9]{22}")
    private val WEB = Regex("""https?://open\.spotify\.com/(?:intl-[a-z-]+/)?(?:user/[^/\s]+/)?([a-z]+)/([A-Za-z0-9]+)""")
    private val URI = Regex("""spotify:([a-z]+):([A-Za-z0-9]+)""")

    /** First Spotify link or URI found in [text], or null. Short `spotify.link` URLs are not resolved. */
    fun toUri(text: String): String? {
        val match = WEB.find(text) ?: URI.find(text) ?: return null
        val (type, id) = match.destructured
        return if (type in TYPES && ID.matches(id)) "spotify:$type:$id" else null
    }
}
