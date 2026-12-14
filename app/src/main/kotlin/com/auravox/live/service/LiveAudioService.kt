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
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.auravox.live.LiveApplication
import com.auravox.live.MainActivity
import com.auravox.live.R
import com.auravox.live.data.Track
import com.auravox.live.session.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service holding the microphone and media playback, so the live chain keeps
 * running with the screen locked or the app in the background. Its Media3 session exposes the
 * internal player to the lock screen, the notification and the speaker's own buttons.
 */
@OptIn(UnstableApi::class)
class LiveAudioService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as LiveApplication).container
    private val live get() = container.session
    private var started = false
    private var player: SessionPlayer? = null
    private var session: MediaSession? = null
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> shutdown()
            ACTION_TOGGLE -> live.togglePause()
            ACTION_NEXT -> live.skip(1)
            ACTION_PREVIOUS -> live.skip(-1)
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
        session = createSession()
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(live.nowPlaying.value), types)
        started = true
        observeNowPlaying()
        scope.launch { if (!live.onServiceStarted()) shutdown() }
    }

    private fun shutdown() {
        if (started) live.onServiceStopped()
        started = false
        releaseSession()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (started) live.onServiceStopped()
        started = false
        releaseSession()
        scope.cancel()
        super.onDestroy()
    }

    // ---- media session ----

    private fun createSession(): MediaSession {
        val commands = object : SessionPlayer.Commands {
            override fun play(track: Track) = live.play(track)

            override fun resume() = live.resume()

            override fun pause() = live.pause()

            override fun stopLive() = live.stopLive()
        }
        val p = SessionPlayer(Looper.getMainLooper(), commands, getString(R.string.app_name))
        player = p
        return MediaSession.Builder(this, p).setId("live").build()
    }

    private fun releaseSession() {
        observer?.cancel()
        session?.release()
        player?.release()
        session = null
        player = null
    }

    /** Mirrors playlist and play state into the session; the notification follows track and play state. */
    private fun observeNowPlaying() {
        observer?.cancel()
        observer = scope.launch {
            launch {
                // Whole seconds only: the session extrapolates, so per-frame updates would just spam controllers.
                val coarse = live.nowPlaying.map { it.copy(positionMs = it.positionMs / 1000 * 1000) }.distinctUntilChanged()
                combine(container.playlist.tracks, coarse, container.settings.settings.map { it.repeat }) { tracks, now, repeat ->
                    player?.update(tracks, now, repeat)
                }.collect {}
            }
            launch {
                live.nowPlaying.map { it.track to it.playing }.distinctUntilChanged().collect {
                    if (started && canNotify()) {
                        @Suppress("MissingPermission") // checked by canNotify()
                        NotificationManagerCompat.from(
                            this@LiveAudioService
                        ).notify(NOTIFICATION_ID, buildNotification(live.nowPlaying.value))
                    }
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

    private fun buildNotification(now: NowPlaying): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(now.track?.title ?: getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_skip_previous, getString(R.string.previous), action(ACTION_PREVIOUS, 2))
            .addAction(
                if (now.playing) R.drawable.ic_pause else R.drawable.ic_play,
                getString(if (now.playing) R.string.pause else R.string.play),
                action(ACTION_TOGGLE, 3)
            )
            .addAction(R.drawable.ic_skip_next, getString(R.string.next), action(ACTION_NEXT, 4))
            .addAction(R.drawable.ic_stop, getString(R.string.action_stop_live), action(ACTION_STOP, 1))
        session?.let { builder.setStyle(MediaStyleNotificationHelper.MediaStyle(it).setShowActionsInCompactView(0, 1, 2)) }
        return builder.build()
    }

    private fun action(name: String, requestCode: Int) =
        PendingIntent.getService(this, requestCode, intent(this, name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        const val ACTION_START = "com.auravox.live.action.START"
        const val ACTION_STOP = "com.auravox.live.action.STOP"
        const val ACTION_TOGGLE = "com.auravox.live.action.TOGGLE"
        const val ACTION_NEXT = "com.auravox.live.action.NEXT"
        const val ACTION_PREVIOUS = "com.auravox.live.action.PREVIOUS"
        private const val CHANNEL_ID = "live"
        private const val NOTIFICATION_ID = 1

        fun intent(context: Context, action: String) = Intent(context, LiveAudioService::class.java).setAction(action)
    }
}
