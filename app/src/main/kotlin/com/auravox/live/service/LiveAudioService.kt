package com.auravox.live.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.auravox.live.LiveApplication
import com.auravox.live.MainActivity
import com.auravox.live.R
import com.auravox.live.spotify.SpotifyTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service holding the microphone, so the live chain keeps running with the screen
 * locked or the app in the background. Music controls on the lock screen and the speaker's
 * buttons belong to Spotify's own media session; this notification only shows the song and stops the show.
 */
class LiveAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as LiveApplication).container
    private val live get() = container.session
    private var started = false
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdown()
            else -> if (!started) begin()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            live.onPermissionMissing()
            stopSelf()
            return
        }
        ensureChannel()
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(null), types)
        started = true
        observeTrack()
        scope.launch { if (!live.onServiceStarted()) shutdown() }
    }

    private fun shutdown() {
        if (started) live.onServiceStopped()
        started = false
        observer?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (started) live.onServiceStopped()
        started = false
        scope.cancel()
        super.onDestroy()
    }

    /** Keeps the notification's title on the current Spotify song. */
    private fun observeTrack() {
        observer?.cancel()
        observer = scope.launch {
            container.spotify.playback.map { it.track }.distinctUntilChanged().collect { track ->
                if (started && canNotify()) {
                    @Suppress("MissingPermission") // checked by canNotify()
                    NotificationManagerCompat.from(this@LiveAudioService).notify(NOTIFICATION_ID, buildNotification(track))
                }
            }
        }
    }

    // ---- notification ----

    private fun canNotify() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(track: SpotifyTrack?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this,
            1,
            intent(this, ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(track?.let { "${it.title} · ${it.artist}" } ?: getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_stop, getString(R.string.action_stop_live), stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.auravox.live.action.START"
        const val ACTION_STOP = "com.auravox.live.action.STOP"
        private const val CHANNEL_ID = "live"
        private const val NOTIFICATION_ID = 1

        fun intent(context: Context, action: String) = Intent(context, LiveAudioService::class.java).setAction(action)
    }
}
