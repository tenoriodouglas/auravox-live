package com.auravox.live.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A sound configuration the user saved under a name. */
data class SoundProfile(val name: String, val settings: LiveSettings)

/** User profiles, persisted as JSON. Saving an existing name replaces it. */
class ProfilesRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _profiles = MutableStateFlow(ProfilesCodec.decode(prefs.getString(KEY, null)))
    val profiles: StateFlow<List<SoundProfile>> = _profiles.asStateFlow()

    fun save(name: String, settings: LiveSettings) {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isEmpty()) return
        store(_profiles.value.filterNot { it.name.equals(clean, ignoreCase = true) } + SoundProfile(clean, settings))
    }

    fun delete(profile: SoundProfile) = store(_profiles.value - profile)

    private fun store(list: List<SoundProfile>) {
        val sorted = list.sortedBy { it.name.lowercase() }
        _profiles.value = sorted
        prefs.edit { putString(KEY, ProfilesCodec.encode(sorted)) }
    }

    private companion object {
        const val PREFS = "profiles"
        const val KEY = "profiles_v1"
        const val MAX_NAME = 40
    }
}

/** JSON codec kept separate so it is unit-testable without Android. */
internal object ProfilesCodec {
    @Serializable
    private data class Stored(val name: String, val settings: SerializableSettings)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val serializer = ListSerializer(Stored.serializer())

    fun encode(list: List<SoundProfile>): String = json.encodeToString(
        serializer,
        list.map {
            Stored(it.name, SerializableSettings.from(it.settings))
        }
    )

    fun decode(text: String?): List<SoundProfile> = text?.let {
        runCatching {
            json.decodeFromString(serializer, it).map { s -> SoundProfile(s.name, s.settings.toSettings().sanitized()) }
        }.getOrNull()
    }.orEmpty()
}
