package com.sonora.player.playback

import android.content.Context
import com.sonora.player.data.AppSettings
import com.sonora.player.data.SettingsRepository
import com.sonora.player.data.SettingsRepository.Keys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Everything that shapes the sound, as it's kept for one speaker or pair of headphones. */
data class SoundProfile(
    val eq: Boolean = false, val preset: Int = -1, val bands: List<Int> = emptyList(),
    val bass: Int = 0, val virtualizer: Int = 0, val loudness: Int = 0,
    val preamp: Int = 0, val balance: Int = 0, val mono: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("eq", eq).put("preset", preset).put("bands", JSONArray(bands)).put("bass", bass)
        .put("virt", virtualizer).put("loud", loudness).put("pre", preamp).put("bal", balance).put("mono", mono)

    companion object {
        fun of(s: AppSettings) = SoundProfile(
            s.eqEnabled, s.eqPreset, s.eqBands, s.bassBoost, s.virtualizer, s.loudnessGainMb, s.preampDb, s.balance, s.monoAudio,
        )

        fun fromJson(o: JSONObject) = SoundProfile(
            o.optBoolean("eq"), o.optInt("preset", -1), o.optJSONArray("bands")?.let { a -> List(a.length()) { a.optInt(it) } }.orEmpty(),
            o.optInt("bass"), o.optInt("virt"), o.optInt("loud"), o.optInt("pre"), o.optInt("bal"), o.optBoolean("mono"),
        )
    }
}

/**
 * The rules, apart from Android: which profile to switch to when the output changes, and when a change you make is
 * saved to the output you're listening on.
 */
class ProfileSwitch(saved: Map<String, SoundProfile>) {
    val profiles = LinkedHashMap(saved)
    private var output: String? = null
    /** A profile just handed out: the settings still hold the old output's sound until it arrives. */
    private var waiting: SoundProfile? = null

    /** The sound is [now] on [out]. Returns the profile to put on instead, or null to leave it. */
    fun update(out: String, now: SoundProfile): SoundProfile? {
        if (out != output) {
            output = out
            val own = profiles[out]
            if (own != null && own != now) { waiting = own; return own }
            waiting = null
            profiles[out] = now
            return null
        }
        val w = waiting
        if (w != null) {
            if (now == w) waiting = null
            return null
        }
        profiles[out] = now
        return null
    }

    fun forget(out: String) { profiles.remove(out); if (out == output) output = null }
}

/** Remembers the equalizer, effects and balance for each output, and puts them back when it's plugged in again. */
class SoundProfiles(context: Context, private val settings: SettingsRepository, output: AudioOutputMonitor, scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("sound_profiles", Context.MODE_PRIVATE)
    private val switch = ProfileSwitch(load())
    private val _saved = MutableStateFlow(switch.profiles.keys.toList())
    /** The outputs that have a sound of their own, by name. */
    val saved: StateFlow<List<String>> = _saved.asStateFlow()

    init {
        scope.launch {
            // The settings as stored, not the state's first moment, which is still the defaults.
            combine(settings.flow, output.state.map(::nameOf).distinctUntilChanged()) { s, out -> s to out }.collect { (s, out) ->
                if (!s.soundPerOutput) return@collect
                val put = synchronized(switch) { switch.update(out, SoundProfile.of(s)) }
                if (put != null) put(put)
                store()
            }
        }
    }

    fun forget(name: String) {
        synchronized(switch) { switch.forget(name) }
        store()
    }

    private fun put(p: SoundProfile) = settings.edit {
        it[Keys.eqEnabled] = p.eq; it[Keys.eqPreset] = p.preset; it[Keys.eqBands] = p.bands.joinToString(",")
        it[Keys.bassBoost] = p.bass; it[Keys.virtualizer] = p.virtualizer; it[Keys.loudnessGainMb] = p.loudness
        it[Keys.preampDb] = p.preamp; it[Keys.balance] = p.balance; it[Keys.monoAudio] = p.mono
    }

    private fun store() {
        val o = JSONObject()
        synchronized(switch) { switch.profiles.forEach { (k, v) -> o.put(k, v.toJson()) }; _saved.value = switch.profiles.keys.toList() }
        val text = o.toString()
        if (text != prefs.getString(KEY, null)) prefs.edit().putString(KEY, text).apply()
    }

    private fun load(): Map<String, SoundProfile> = runCatching {
        val o = JSONObject(prefs.getString(KEY, null) ?: return emptyMap())
        o.keys().asSequence().associateWith { SoundProfile.fromJson(o.getJSONObject(it)) }
    }.getOrDefault(emptyMap())

    companion object {
        private const val KEY = "profiles"
        fun nameOf(o: OutputInfo): String =
            if (o.type == OutputType.SPEAKER) OutputType.SPEAKER.label else o.deviceName?.trim()?.ifEmpty { null } ?: o.type.label
    }
}
