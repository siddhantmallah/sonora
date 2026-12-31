package com.sonora.player.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class SongSort(val label: String) {
    TITLE("Title"), ARTIST("Artist"), ALBUM("Album"), DATE_ADDED("Recently added"), DURATION("Duration")
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Material You wallpaper colours instead of the Radioly palette (off by default since the redesign). */
    val dynamicColor: Boolean = false,
    val amoled: Boolean = false,
    val artworkTheme: Boolean = true,
    // Audio
    val hiResOutput: Boolean = true,
    val skipSilence: Boolean = false,
    val audioOffload: Boolean = false,
    val bitPerfectUsb: Boolean = false,
    val playbackSpeed: Float = 1f,
    val playbackPitch: Float = 1f,
    // Effects
    val eqEnabled: Boolean = false,
    val eqPreset: Int = -1,
    val eqBands: List<Int> = emptyList(),
    val bassBoost: Int = 0,
    val virtualizer: Int = 0,
    val loudnessGainMb: Int = 0,
    // Library & lyrics
    val minDurationSec: Int = 30,
    val excludedFolders: Set<String> = DEFAULT_EXCLUDED_FOLDERS,
    val songSort: SongSort = SongSort.TITLE,
    val onlineLyrics: Boolean = true,
    // YouTube Music
    /** Data saver on mobile data. */
    val ytDataSaver: Boolean = false,
    /** Data saver on Wi-Fi (off by default: best quality at home). */
    val ytDataSaverWifi: Boolean = false,
    val ytAutoplay: Boolean = true,
    /** The song's official music video plays silently in place of its cover. */
    val videoArt: Boolean = true,
    /** ...also on mobile data (it's video, so off by default). */
    val videoArtMobile: Boolean = false,
    /** Casting to a TV: the song's music video plays behind it on the TV (Radioly's own TV page only). */
    val tvVideo: Boolean = false,
    /** The app's accent flows to the colours of the song that's playing. */
    val musicTint: Boolean = true,
    /** Glass, rings and buttons move gently with the music while it plays. */
    val breathe: Boolean = true,
    /** The player's seek bar is a ruler you drag under a fixed line (its ticks rise with the bass), not the wave. */
    val rulerSeek: Boolean = false,
    /** The yearly Recap card in Home's "Right now" (it stays in Settings and Insights either way). */
    val recapOnHome: Boolean = true,
    /** The player is one flat colour from the cover (the cover a card on it), with big buttons to play and skip. */
    val songColourPlayer: Boolean = false,
    /** The record page in the player (the cover as a record you drag round to seek). */
    val recordPage: Boolean = true,
    /** Album pages: the cover and title glitch in short bursts. */
    val glitchCovers: Boolean = true,
    /** Headings in changing bright colours, with a wave through their letters now and then. */
    val liveHeadings: Boolean = true,
    /** The Home mode that's on, as "GYM@<when picked>" (see HomeMode); empty: none. */
    val homeMode: String = "",
    /** Languages for suggestions, comma-separated; empty: automatic (see Languages). */
    val musicLanguages: String = "",
    /** DJ decks: mix songs by hand (a deck in Modes, and in Settings). */
    val djMode: Boolean = false,
    /** The automatic mixer mixes the way you do on the DJ decks. */
    val djLearn: Boolean = true,
    /** Library's Albums tab shows a wall of covers in mixed sizes; off, the plain grid with names. */
    val albumWall: Boolean = true,
    /** Air gestures: wave over the top of the phone to skip, hold a hand there to pause (proximity sensor). */
    val waveControl: Boolean = true,
    // Playback extras
    val crossfadeSec: Int = 6,
    val listenBrainzToken: String = "",
    // Radioly's own audio stage (see playback/SonoraDsp.kt)
    /** 0 = off, 1 = auto (lossy sources only), 2 = always. */
    val enhanceMode: Int = 1,
    /** 0..100 */
    val enhanceAmount: Int = 50,
    /** -12..0 dB of headroom before the effects. */
    val preampDb: Int = 0,
    /** -100 (left) .. 100 (right) */
    val balance: Int = 0,
    val monoAudio: Boolean = false,
    /** Each speaker and pair of headphones keeps its own equalizer, effects and balance. */
    val soundPerOutput: Boolean = false,
    /** A notification when a week's safe amount of headphone listening is used up. */
    val hearingWarning: Boolean = true,
    /** Under each line of the lyrics: 0 nothing, 1 the line in Latin letters, 2 what it means. */
    val lyricsUnder: Int = 0,
    /** Home's own order (see HomeLayout); blank for the usual one. */
    val homeLayout: String = "",
    /** App font: "system" follows the phone's font (incl. Samsung font styles); otherwise a Google Font. */
    val fontStyle: String = "system",
    /** Android 16 Live Update: the playing song as a chip by the camera. */
    val liveUpdate: Boolean = true,
    /** Mix on the song's own outro, DJ bass swap, skip dead air, keep albums gapless. */
    val smartMix: Boolean = true,
    /** The line being sung under the title on the now-playing pill (notification, lock screen, Now Bar). */
    val cardLyrics: Boolean = true,
    /** Your own free TomTom key for live traffic in Driving mode (stays on the phone). */
    val tomtomKey: String = "",
    /** Live traffic colours on Driving mode's map. */
    val trafficOn: Boolean = true,
    /** Open Driving mode by itself when music plays and you move faster than 20 km/h. */
    val autoDrive: Boolean = true,
    /** Music for where you are (home, office, beach, gym…). */
    // Off by default in the Play build: it sends your coordinates to OpenStreetMap every few minutes while Home is open.
    val placeMixes: Boolean = !com.sonora.player.BuildConfig.PLAY,
    /** Your home and office as "lat,lon" (on the phone only), or empty. */
    val homePlace: String = "",
    val officePlace: String = "",
)

/** Folders that hold voice notes and call recordings rather than music. Matched as path fragments. */
val DEFAULT_EXCLUDED_FOLDERS = setOf("/WhatsApp", "/Recordings/Call", "/Call recordings", "/Voice Recorder", "/Telegram")

class SettingsRepository(private val context: Context, scope: CoroutineScope) {

    object Keys {
        val themeMode = stringPreferencesKey("theme_mode")
        // New key so existing installs switch to the Radioly palette after the redesign.
        val dynamicColor = booleanPreferencesKey("dynamic_color_v2")
        val amoled = booleanPreferencesKey("amoled")
        val artworkTheme = booleanPreferencesKey("artwork_theme")
        val hiResOutput = booleanPreferencesKey("hires_output")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val audioOffload = booleanPreferencesKey("audio_offload")
        val bitPerfectUsb = booleanPreferencesKey("bit_perfect_usb")
        val playbackSpeed = floatPreferencesKey("playback_speed")
        val playbackPitch = floatPreferencesKey("playback_pitch")
        val eqEnabled = booleanPreferencesKey("eq_enabled")
        val eqPreset = intPreferencesKey("eq_preset")
        val eqBands = stringPreferencesKey("eq_bands")
        val bassBoost = intPreferencesKey("bass_boost")
        val virtualizer = intPreferencesKey("virtualizer")
        val loudnessGainMb = intPreferencesKey("loudness_gain_mb")
        val minDurationSec = intPreferencesKey("min_duration_sec")
        val excludedFolders = stringSetPreferencesKey("excluded_folders")
        val songSort = stringPreferencesKey("song_sort")
        val onlineLyrics = booleanPreferencesKey("online_lyrics")
        val ytDataSaver = booleanPreferencesKey("yt_data_saver")
        val ytAutoplay = booleanPreferencesKey("yt_autoplay")
        val videoArt = booleanPreferencesKey("video_art")
        val videoArtMobile = booleanPreferencesKey("video_art_mobile")
        val tvVideo = booleanPreferencesKey("tv_video")
        val musicTint = booleanPreferencesKey("music_tint")
        val breathe = booleanPreferencesKey("breathe")
        val rulerSeek = booleanPreferencesKey("ruler_seek")
        val recapOnHome = booleanPreferencesKey("recap_on_home")
        val songColourPlayer = booleanPreferencesKey("song_colour_player")
        val recordPage = booleanPreferencesKey("record_page")
        val glitchCovers = booleanPreferencesKey("glitch_covers")
        val liveHeadings = booleanPreferencesKey("live_headings")
        val homeMode = stringPreferencesKey("home_mode")
        val musicLanguages = stringPreferencesKey("music_languages")
        val djMode = booleanPreferencesKey("dj_mode")
        val djLearn = booleanPreferencesKey("dj_learn")
        val albumWall = booleanPreferencesKey("album_wall")
        val waveControl = booleanPreferencesKey("wave_control")
        val ytDataSaverWifi = booleanPreferencesKey("yt_data_saver_wifi")
        val crossfadeSec = intPreferencesKey("crossfade_sec")
        val listenBrainzToken = stringPreferencesKey("listenbrainz_token")
        val enhanceMode = intPreferencesKey("enhance_mode")
        val enhanceAmount = intPreferencesKey("enhance_amount")
        val preampDb = intPreferencesKey("preamp_db")
        val balance = intPreferencesKey("balance")
        val monoAudio = booleanPreferencesKey("mono_audio")
        val soundPerOutput = booleanPreferencesKey("sound_per_output")
        val hearingWarning = booleanPreferencesKey("hearing_warning")
        val lyricsUnder = intPreferencesKey("lyrics_under")
        val homeLayout = stringPreferencesKey("home_layout")
        val fontStyle = stringPreferencesKey("font_style")
        val liveUpdate = booleanPreferencesKey("live_update")
        val smartMix = booleanPreferencesKey("smart_mix")
        val cardLyrics = booleanPreferencesKey("card_lyrics")
        val tomtomKey = stringPreferencesKey("tomtom_key")
        val trafficOn = booleanPreferencesKey("traffic_on")
        val autoDrive = booleanPreferencesKey("auto_drive")
        val placeMixes = booleanPreferencesKey("place_mixes")
        val homePlace = stringPreferencesKey("home_place")
        val officePlace = stringPreferencesKey("office_place")
    }

    val flow: Flow<AppSettings> = context.dataStore.data.map { p ->
        val d = AppSettings()
        AppSettings(
            themeMode = p[Keys.themeMode]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: d.themeMode,
            dynamicColor = p[Keys.dynamicColor] ?: d.dynamicColor,
            amoled = p[Keys.amoled] ?: d.amoled,
            artworkTheme = p[Keys.artworkTheme] ?: d.artworkTheme,
            hiResOutput = p[Keys.hiResOutput] ?: d.hiResOutput,
            skipSilence = p[Keys.skipSilence] ?: d.skipSilence,
            audioOffload = p[Keys.audioOffload] ?: d.audioOffload,
            bitPerfectUsb = p[Keys.bitPerfectUsb] ?: d.bitPerfectUsb,
            playbackSpeed = p[Keys.playbackSpeed] ?: d.playbackSpeed,
            playbackPitch = p[Keys.playbackPitch] ?: d.playbackPitch,
            eqEnabled = p[Keys.eqEnabled] ?: d.eqEnabled,
            eqPreset = p[Keys.eqPreset] ?: d.eqPreset,
            eqBands = p[Keys.eqBands]?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: d.eqBands,
            bassBoost = p[Keys.bassBoost] ?: d.bassBoost,
            virtualizer = p[Keys.virtualizer] ?: d.virtualizer,
            loudnessGainMb = p[Keys.loudnessGainMb] ?: d.loudnessGainMb,
            minDurationSec = p[Keys.minDurationSec] ?: d.minDurationSec,
            excludedFolders = p[Keys.excludedFolders] ?: d.excludedFolders,
            songSort = p[Keys.songSort]?.let { runCatching { SongSort.valueOf(it) }.getOrNull() } ?: d.songSort,
            onlineLyrics = p[Keys.onlineLyrics] ?: d.onlineLyrics,
            ytDataSaver = p[Keys.ytDataSaver] ?: d.ytDataSaver,
            ytAutoplay = p[Keys.ytAutoplay] ?: d.ytAutoplay,
            videoArt = p[Keys.videoArt] ?: d.videoArt,
            videoArtMobile = p[Keys.videoArtMobile] ?: d.videoArtMobile,
            tvVideo = p[Keys.tvVideo] ?: d.tvVideo,
            musicTint = p[Keys.musicTint] ?: d.musicTint,
            breathe = p[Keys.breathe] ?: d.breathe,
            rulerSeek = p[Keys.rulerSeek] ?: d.rulerSeek,
            recapOnHome = p[Keys.recapOnHome] ?: d.recapOnHome,
            songColourPlayer = p[Keys.songColourPlayer] ?: d.songColourPlayer,
            recordPage = p[Keys.recordPage] ?: d.recordPage,
            glitchCovers = p[Keys.glitchCovers] ?: d.glitchCovers,
            liveHeadings = p[Keys.liveHeadings] ?: d.liveHeadings,
            homeMode = p[Keys.homeMode] ?: d.homeMode,
            musicLanguages = p[Keys.musicLanguages] ?: d.musicLanguages,
            djMode = p[Keys.djMode] ?: d.djMode,
            djLearn = p[Keys.djLearn] ?: d.djLearn,
            albumWall = p[Keys.albumWall] ?: d.albumWall,
            waveControl = p[Keys.waveControl] ?: d.waveControl,
            ytDataSaverWifi = p[Keys.ytDataSaverWifi] ?: d.ytDataSaverWifi,
            crossfadeSec = p[Keys.crossfadeSec] ?: d.crossfadeSec,
            listenBrainzToken = p[Keys.listenBrainzToken] ?: d.listenBrainzToken,
            enhanceMode = p[Keys.enhanceMode] ?: d.enhanceMode,
            enhanceAmount = p[Keys.enhanceAmount] ?: d.enhanceAmount,
            preampDb = p[Keys.preampDb] ?: d.preampDb,
            balance = p[Keys.balance] ?: d.balance,
            monoAudio = p[Keys.monoAudio] ?: d.monoAudio,
            soundPerOutput = p[Keys.soundPerOutput] ?: d.soundPerOutput,
            hearingWarning = p[Keys.hearingWarning] ?: d.hearingWarning,
            lyricsUnder = p[Keys.lyricsUnder] ?: d.lyricsUnder,
            homeLayout = p[Keys.homeLayout] ?: d.homeLayout,
            fontStyle = p[Keys.fontStyle] ?: d.fontStyle,
            liveUpdate = p[Keys.liveUpdate] ?: d.liveUpdate,
            smartMix = p[Keys.smartMix] ?: d.smartMix,
            cardLyrics = p[Keys.cardLyrics] ?: d.cardLyrics,
            tomtomKey = p[Keys.tomtomKey] ?: d.tomtomKey,
            trafficOn = p[Keys.trafficOn] ?: d.trafficOn,
            autoDrive = p[Keys.autoDrive] ?: d.autoDrive,
            placeMixes = p[Keys.placeMixes] ?: d.placeMixes,
            homePlace = p[Keys.homePlace] ?: d.homePlace,
            officePlace = p[Keys.officePlace] ?: d.officePlace,
        )
    }

    val state: StateFlow<AppSettings> = flow.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    private val writeScope = scope

    suspend fun current(): AppSettings = flow.first()

    fun <T> set(key: Preferences.Key<T>, value: T) {
        // A failed write (storage full) must not crash the app: the setting just doesn't stick.
        writeScope.launch { runCatching { context.dataStore.edit { it[key] = value } }.onFailure { android.util.Log.w("SonoraSettings", "couldn't save", it) } }
    }

    /** Several settings in one go, so nothing sees them half changed. */
    fun edit(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        writeScope.launch { runCatching { context.dataStore.edit { change(it) } }.onFailure { android.util.Log.w("SonoraSettings", "couldn't save", it) } }
    }

    fun setEqBands(levels: List<Int>) = set(Keys.eqBands, levels.joinToString(","))

    fun excludeFolder(fragment: String, exclude: Boolean) {
        val clean = fragment.trim().trimEnd('/')
        if (clean.isEmpty()) return
        writeScope.launch {
            runCatching {
                context.dataStore.edit { p ->
                    val cur = p[Keys.excludedFolders] ?: DEFAULT_EXCLUDED_FOLDERS
                    p[Keys.excludedFolders] = if (exclude) cur + clean else cur - clean
                }
            }.onFailure { android.util.Log.w("SonoraSettings", "couldn't save", it) }
        }
    }
}

// A damaged settings file (cut off by a crash or a bad restore) falls back to the defaults instead of crashing every
// launch: the playback service reads settings in onCreate.
private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler {
        androidx.datastore.preferences.core.emptyPreferences()
    },
)
