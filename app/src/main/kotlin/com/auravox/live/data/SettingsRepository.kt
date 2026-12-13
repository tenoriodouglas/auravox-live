package com.auravox.live.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Persists [LiveSettings] as JSON in SharedPreferences; the latest value is always in [settings]. */
class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<LiveSettings> = _settings.asStateFlow()

    fun update(transform: (LiveSettings) -> LiveSettings) {
        val next = transform(_settings.value).sanitized()
        _settings.value = next
        prefs.edit { putString(KEY, SettingsCodec.encode(next)) }
    }

    private fun load(): LiveSettings = prefs.getString(KEY, null)?.let(SettingsCodec::decode) ?: LiveSettings()

    private companion object {
        const val PREFS = "live_settings"
        const val KEY = "settings_v1"
    }
}

/** JSON codec kept separate so it is unit-testable without Android. */
internal object SettingsCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(settings: LiveSettings): String = json.encodeToString(SerializableSettings.serializer(), SerializableSettings.from(settings))

    /** Null when the stored value is unreadable; callers fall back to defaults. */
    fun decode(text: String): LiveSettings? = runCatching {
        json.decodeFromString(SerializableSettings.serializer(), text).toSettings().sanitized()
    }.getOrNull()
}
