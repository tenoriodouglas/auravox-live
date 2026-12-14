package com.auravox.live

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.auravox.live.spotify.SpotifyAuth
import com.auravox.live.ui.LiveScreen
import com.auravox.live.ui.LiveViewModel
import com.auravox.live.ui.theme.AuravoxLiveTheme
import com.auravox.live.update.UpdateGate
import com.auravox.live.update.UpdateViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container get() = (application as LiveApplication).container
    private lateinit var viewModel: LiveViewModel
    private var afterPermissions: (() -> Unit)? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Only the microphone is mandatory; Bluetooth names and notifications are best effort.
        if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) afterPermissions?.invoke()
        afterPermissions = null
    }

    private val spotifyConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        viewModel.onSpotifyAuthorization(SpotifyAuth.error(result.resultCode, result.data))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel = LiveViewModel.provide(this, container)
        setContent {
            AuravoxLiveTheme {
                LiveScreen(
                    viewModel = viewModel,
                    requestPermissions = ::withPermissions
                )
                UpdateGate(UpdateViewModel.provide(this, container.updater))
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.spotifyAuthRequests.collect { spotifyConsent.launch(SpotifyAuth.intent(this@MainActivity)) }
            }
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    // Spotify stays connected while the screen is visible; the live service holds it otherwise.
    override fun onStart() {
        super.onStart()
        container.spotify.retain()
    }

    override fun onStop() {
        container.spotify.release()
        super.onStop()
    }

    /** "Share" from Spotify lands here: play the shared song, album or playlist. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        if (!viewModel.playLink(text)) Toast.makeText(this, R.string.spotify_link_invalid, Toast.LENGTH_LONG).show()
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun withPermissions(action: () -> Unit) {
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            action()
        } else {
            afterPermissions = action
            permissions.launch(missing.toTypedArray())
        }
    }
}
