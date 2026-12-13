package com.auravox.live.data

import android.net.Uri

/** A local song the user added to the playlist (opened through its persisted content URI). */
data class Track(val uri: Uri, val title: String)
