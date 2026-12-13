package com.auravox.live

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.auravox.live.ui.LiveScreen
import com.auravox.live.ui.LiveViewModel
import com.auravox.live.ui.theme.AuravoxLiveTheme
import com.auravox.live.update.UpdateGate
import com.auravox.live.update.UpdateViewModel

class MainActivity : ComponentActivity() {
    private var afterPermissions: (() -> Unit)? = null

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Only the microphone is mandatory; Bluetooth names and notifications are best effort.
        if (result[Manifest.permission.RECORD_AUDIO] == true || hasMic()) afterPermissions?.invoke()
        afterPermissions = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as LiveApplication).container
        setContent {
            AuravoxLiveTheme {
                LiveScreen(
                    viewModel = LiveViewModel.provide(this, container),
                    requestPermissions = ::withPermissions
                )
                UpdateGate(UpdateViewModel.provide(this, container.updater))
            }
        }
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
