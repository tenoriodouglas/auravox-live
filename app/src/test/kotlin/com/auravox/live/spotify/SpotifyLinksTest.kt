package com.auravox.live.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyLinksTest {
    private val id = "4uLU6hMCjMI75M1A2tKUQC"

    @Test
    fun sharedLinksBecomeUris() {
        assertEquals("spotify:track:$id", SpotifyLinks.toUri("https://open.spotify.com/track/$id?si=abc123"))
        assertEquals("spotify:playlist:$id", SpotifyLinks.toUri("Ouça isto https://open.spotify.com/intl-pt/playlist/$id"))
        assertEquals("spotify:album:$id", SpotifyLinks.toUri("spotify:album:$id"))
        assertEquals("spotify:playlist:$id", SpotifyLinks.toUri("http://open.spotify.com/user/someone/playlist/$id"))
    }

    @Test
    fun unsupportedTextIsRejected() {
        assertNull(SpotifyLinks.toUri("https://spotify.link/AbCdEf"))
        assertNull(SpotifyLinks.toUri("https://open.spotify.com/genre/$id"))
        assertNull(SpotifyLinks.toUri("https://open.spotify.com/track/short"))
        assertNull(SpotifyLinks.toUri("nada aqui"))
    }
}
