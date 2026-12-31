package com.sonora.player.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.sonora.player.youtube.InnerTube
import com.sonora.player.youtube.ResolvedStream
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.online
import com.sonora.player.youtube.toMediaItem
import java.io.IOException
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.sonora.player.R
import com.sonora.player.container
import com.sonora.player.data.Song
import com.sonora.player.ui.MainActivity
import com.sonora.player.widget.WidgetBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Background playback: ExoPlayer + a Media3 library session. The session powers the media
 * notification, lock screen, Bluetooth/headset buttons, Android Auto, Wear OS and our own UI.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    // Casting: Google Cast via Media3's CastPlayer (wraps the ExoPlayer), DLNA via the hub.
    private var castPlayer: Player? = null
    private lateinit var castHub: com.sonora.player.cast.CastHub
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val c by lazy { container }

    private var playCountJob: Job? = null
    private var sleepJob: Job? = null
    /** The music alarm fading in. */
    private var wakeJob: Job? = null
    private var saveSoon: Job? = null
    private var sleepEndsAt = 0L
    private var sleepEndOfTrack = false
    private var extras = Bundle()
    private var source: SourceFormat? = null
    private var currentFavorite = false
    private lateinit var nowInfo: NowPlayingInfo

    private val sleepCommand = SessionCommand(Commands.SLEEP_TIMER, Bundle.EMPTY)
    private val favoriteCommand = SessionCommand(Commands.TOGGLE_FAVORITE, Bundle.EMPTY)

    /** Android Auto's browse tree and search (see AutoLibrary.kt). */
    private val auto by lazy { AutoLibrary(this, ::resolve) { parent -> if (::session.isInitialized) session.notifyChildrenChanged(parent, Int.MAX_VALUE, null) } }
    /** Search results by browser and query, kept for the paging calls that follow a search. */
    private val searchResults = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, List<MediaItem>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MediaItem>>?) = size > 8
    })

    override fun onCreate() {
        super.onCreate()
        val settings = runBlocking { c.settings.current() }

        val tap = c.audioTap
        c.dsp.apply(settings)
        scope.launch { c.settings.state.collect { c.dsp.apply(it) } }
        // Bit-perfect only switches Radioly's processing off while a USB DAC is actually the output.
        scope.launch {
            c.output.state.collect {
                c.dsp.usbOutput = it.type == OutputType.USB
                c.dsp.apply(c.settings.state.value)
            }
        }
        // Radioly's audio stage first (Enhance, pre-amp, balance, mono; a plain copy when all off), then the tap that
        // feeds the visualizer (so it shows what you actually hear), then the mixer's bass knob.
        val renderers = renderers(settings.hiResOutput) { arrayOf(DspProcessor(c.dsp), TapProcessor(tap), MixEqProcessor(mainMix)) }

        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setMediaSourceFactory(mediaSourceFactory())
            .build()
        // The visualizer reads the position straight from the player: the controller's copy is an estimate that can
        // run a little ahead or behind for a few seconds after a play or seek.
        val exo = player
        tap.clock = object : PlayClock {
            override val positionMs: Long get() = exo.currentPosition
            override val mediaId: String? get() = exo.currentMediaItem?.mediaId
        }

        player.skipSilenceEnabled = settings.skipSilence
        player.playbackParameters = PlaybackParameters(settings.playbackSpeed, settings.playbackPitch)
        applyOffload(settings.audioOffload)

        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
                c.effects.attach(audioSessionId)
            }

            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                extras.putString(Extras.OUT_ENCODING, encodingName(audioTrackConfig.encoding))
                extras.putInt(Extras.OUT_SAMPLE_RATE, audioTrackConfig.sampleRate)
                extras.putBoolean(Extras.OFFLOAD, audioTrackConfig.offload)
                publishExtras()
                // Visualizer sync: the tap runs one AudioTrack buffer ahead, plus Bluetooth latency.
                val frameBytes = when (audioTrackConfig.encoding) {
                    C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_32BIT -> 4
                    C.ENCODING_PCM_24BIT -> 3
                    else -> 2
                } * Integer.bitCount(audioTrackConfig.channelConfig).coerceAtLeast(1)
                val bufferMs = audioTrackConfig.bufferSize * 1000L / (frameBytes.toLong() * audioTrackConfig.sampleRate.coerceAtLeast(1))
                val btExtra = if (c.output.state.value.type == OutputType.BLUETOOTH) 200 else 30
                tap.latencyMs = (bufferMs + btExtra).toInt().coerceIn(40, 1200)
                if (c.settings.state.value.bitPerfectUsb) {
                    c.output.applyBitPerfect(true, source?.sampleRate ?: audioTrackConfig.sampleRate)
                }
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                // Auto Enhance only works on lossy sources.
                c.dsp.lossySource = format.sampleMimeType !in LOSSLESS_MIMES
                // The decoder reads the next song a little before it plays: on a song-to-song change this arrives
                // while the old song is still on, and the change itself then clears the old song's details. So it's
                // kept by song and shown when that song actually plays (else the next song lost its codec, and with
                // it the Lossless / Hi-Res badge).
                val id = runCatching {
                    eventTime.timeline.takeUnless { it.isEmpty }?.getWindow(eventTime.windowIndex, androidx.media3.common.Timeline.Window())?.mediaItem?.mediaId
                }.getOrNull()
                if (id != null) inputFormats[id] = format
                if (id == null || id == player.currentMediaItem?.mediaId) showInputFormat(format)
            }
        })
        c.effects.attach(player.audioSessionId)
        mixer = SmartMixer(
            player, mainMix, tap, c.library,
            settings = { c.settings.state.value },
            blocked = {
                // "End of track" sleep must let the song actually end: a mix would jump past it.
                sleepJob?.isActive == true || wakeJob?.isActive == true || sleepEndOfTrack || com.sonora.player.cast.CastState.target.value != null ||
                    (c.settings.state.value.bitPerfectUsb && c.dsp.usbOutput)
            },
            makeDeck = ::makeDeck,
            decoder = MixDecoder(buildDataSourceFactory()),
            inCall = {
                val m = (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).mode
                m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION ||
                    m == android.media.AudioManager.MODE_RINGTONE || m == android.media.AudioManager.MODE_CALL_SCREENING
            },
        )
        mixer.start(scope)
        DjMemory.init(filesDir)
        DjDesk.mixer = mixer

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                onTrackChanged(mediaItem)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) mixer.onUserSeek()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                // The queue changed: the widget's "Up next" follows.
                pushWidget()
                // And it's saved, also while paused, when nothing else would before the app is closed.
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    saveSoon?.cancel()
                    saveSoon = scope.launch { delay(800); saveQueue() }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                pushWidget()
                if (isPlaying) consecutiveErrors = 0
                if (!isPlaying) { saveQueue(); savePodcastProgress() }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Whatever was already playing elsewhere when you pressed play is yours to have kept on: only what
                // starts after this pauses Radioly (see makeWayForOthers).
                mainHandler.removeCallbacks(othersCheck)
                othersStrikes = 0
                othersBaseline = othersMediaPlaying()
                // Pausing the music of a ringing alarm (lock screen, headphones, watch) stops the alarm.
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST && com.sonora.player.alarm.Ringing.state.value?.tone == false) {
                    com.sonora.player.alarm.AlarmService.tell(this@PlaybackService, com.sonora.player.alarm.AlarmService.STOP)
                }
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepEndOfTrack) {
                    player.pauseAtEndOfMediaItems = false
                    sleepEndOfTrack = false
                    publishExtras()
                }
            }

            override fun onTracksChanged(tracks: Tracks) = extractEmbeddedLyrics(tracks)

            override fun onPlayerError(error: PlaybackException) = recoverFromError(error)
        })
        getSystemService(android.media.AudioManager::class.java)?.registerAudioPlaybackCallback(othersPlayback, mainHandler)

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        // Casting. The phone serves local songs and relays YouTube to the TV; CastPlayer hands playback over to a
        // Chromecast / Google TV and back by itself (the hub rewrites the queue so the TV can reach every song).
        val yt = com.sonora.player.BuildConfig.YOUTUBE
        val castServer = com.sonora.player.cast.CastServer(
            this, c.http,
            resolveYouTube = { vid ->
                if (!yt) null else runCatching { c.youtube.resolver.resolve(vid, dataSaver = false, forCast = true).url }.getOrNull()
            },
            // Music videos on Radioly's TV page: the same official video the player shows as video art.
            wantsVideo = { yt && com.sonora.player.cast.GoogleCast.TV_PAGE && c.settings.state.value.tvVideo },
            findVideo = { title, artist, seconds, youtubeId ->
                if (!yt) null
                else youtubeId?.let { c.youtube.song(it) }?.takeIf { it.isVideo }?.videoId
                    ?: kotlinx.coroutines.runBlocking { runCatching { c.youtube.videoArt(title, artist, seconds)?.videoId }.getOrNull() }
            },
            resolveVideo = { id -> if (!yt) null else runCatching { c.youtube.resolver.resolveVideo(id, 1080) }.getOrNull() },
        )
        castHub = com.sonora.player.cast.CastHub(this, castServer, c.http)
        castPlayer = com.sonora.player.cast.GoogleCast.wrap(this, player, castHub)
        // What the system's now-playing card sees: Radioly's player, plus the Lyrics / More line when you ask for it.
        val sessionPlayer = InfoPlayer(castPlayer ?: player)
        castHub.sessionPlayer = sessionPlayer
        nowInfo = NowPlayingInfo(this, scope, sessionPlayer)

        session = MediaLibrarySession.Builder(this, sessionPlayer, LibraryCallback())
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(buttons(false))
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_sonora) },
        )

        // Live-apply settings that don't need a new player.
        scope.launch {
            c.settings.flow.map { Triple(it.skipSilence, it.playbackSpeed, it.playbackPitch) }
                .distinctUntilChanged().drop(1).collect { (skip, speed, pitch) ->
                    player.skipSilenceEnabled = skip
                    applySpeed()
                }
        }
        scope.launch { c.podcasts.speed.drop(1).collect { applySpeed() } }
        scope.launch {
            c.settings.flow.map { it.audioOffload }.distinctUntilChanged().drop(1).collect { applyOffload(it) }
        }
        scope.launch {
            c.settings.flow.map { it.bitPerfectUsb }.distinctUntilChanged().drop(1).collect {
                c.output.applyBitPerfect(it, source?.sampleRate ?: 48_000)
            }
        }
        scope.launch {
            c.stats.favorites.collect { favs ->
                // The same song the heart button toggles (the TV's while casting), or a tap would flip straight back.
                val id = YtIds.statsId(activePlayer.currentMediaItem?.mediaId)
                setFavoriteState(id != null && id in favs)
            }
        }

        restoreQueue()
    }

    // ---------------------------------------------------------------- data sources (local + YouTube + radio)

    /**
     * Songs go through the cached sources below. Internet radio is live: it must never touch the disk cache (it would
     * fill it with an endless stream), and stations get Radioly's own user agent, as Radio Browser asks.
     */
    private fun mediaSourceFactory(): MediaSource.Factory {
        val songs = DefaultMediaSourceFactory(buildDataSourceFactory())
        val radio = DefaultMediaSourceFactory(
            OkHttpDataSource.Factory(c.http).setUserAgent("Radioly/${com.sonora.player.BuildConfig.VERSION_NAME} (https://radioly.in)"),
        )
        return object : MediaSource.Factory {
            override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
                songs.setDrmSessionManagerProvider(provider); radio.setDrmSessionManagerProvider(provider)
            }
            override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
                songs.setLoadErrorHandlingPolicy(policy); radio.setLoadErrorHandlingPolicy(policy)
            }
            override fun getSupportedTypes(): IntArray = songs.supportedTypes
            override fun createMediaSource(mediaItem: MediaItem): MediaSource =
                // Podcast episodes skip the song cache too: an hour-long episode would push out dozens of songs.
                if (isRadio(mediaItem.mediaId) || isPodcast(mediaItem.mediaId)) radio.createMediaSource(mediaItem) else songs.createMediaSource(mediaItem)
        }
    }

    private fun isRadio(mediaId: String?) = mediaId?.startsWith("radio:") == true
    private fun isPodcast(mediaId: String?) = com.sonora.player.data.PodcastIds.isPodcast(mediaId)

    /**
     * content:// and file:// play directly; http(s) goes through a disk cache; "ytm:<videoId>" is resolved
     * to a fresh googlevideo URL on the loader thread (cached by NewPipe resolver until it expires).
     */
    private fun buildDataSourceFactory(): DataSource.Factory {
        val network = YouTubeDataSource.Factory(OkHttpDataSource.Factory(c.http).setUserAgent(InnerTube.USER_AGENT)) { c.youtube.resolver.forget(it) }
        val cached = CacheDataSource.Factory()
            .setCache(c.mediaCache)
            .setUpstreamDataSourceFactory(network)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val base = DefaultDataSource.Factory(this, cached)
        val online = ResolvingDataSource.Factory(base) { spec ->
            if (spec.uri.scheme != "ytm") return@Factory spec
            val videoId = spec.uri.schemeSpecificPart
            val s = c.settings.state.value
            // Separate quality ceilings for Wi-Fi and mobile data.
            val dataSaver = if (isMetered()) s.ytDataSaver else s.ytDataSaverWifi
            val stream = try {
                c.youtube.resolver.resolve(videoId, dataSaver)
            } catch (e: Exception) {
                throw IOException("Couldn't load the stream: ${e.message}", e)
            }
            // Only needed for the songs around the one playing: don't let hours of radio pile up every stream seen.
            if (ytStreams.size > 64) ytStreams.clear()
            ytStreams[videoId] = stream
            // SoundCloud sends a short list of addresses that expire: never one kept from before.
            if (YtIds.isSoundCloud(videoId)) return@Factory spec.buildUpon().setUri(Uri.parse(stream.url)).setKey(null).build()
            // The cache key names the exact stream (itag): data saver and full quality are different files, and
            // splicing cached bytes of one onto the network bytes of the other corrupts playback.
            // clen (the file's exact size) too: the same itag can come as different files (e.g. a loudness-normalised
            // "drc" variant), and those must not share cached bytes either.
            val streamUri = Uri.parse(stream.url)
            val variant = (streamUri.getQueryParameter("itag") ?: "${stream.mimeType}-${stream.bitrate}") +
                (streamUri.getQueryParameter("clen")?.let { "-$it" } ?: "")
            spec.buildUpon().setUri(Uri.parse(stream.url)).setKey("yt:$videoId:$variant").build()
        }
        // No YouTube in the Play build, so no offline store either.
        if (!com.sonora.player.BuildConfig.YOUTUBE) return base
        // Downloaded songs are read straight from the offline store (no network, no URL resolution);
        // the store is read-only here so streaming never fills it.
        return CacheDataSource.Factory()
            .setCache(c.downloads.cache)
            .setCacheKeyFactory(c.downloads.playbackKeyFactory)
            .setCacheWriteDataSinkFactory(null)
            .setUpstreamDataSourceFactory(online)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private fun isMetered(): Boolean = runCatching {
        getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
    }.getOrDefault(false)

    // ---------------------------------------------------------------- mixing (see SmartMix.kt)

    private val mainMix = MixParams()
    private lateinit var mixer: SmartMixer

    private fun renderers(hiRes: Boolean, processors: () -> Array<androidx.media3.common.audio.AudioProcessor>) =
        object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = ProcessingSink(
                // Radioly's stage runs in front of Media3's sink, not inside it: Media3 skips its own audio
                // processors whenever it plays float (which Hi-Res output means for every song). See ProcessingSink.
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build(),
                processors(),
            )
        }
            // 32-bit float PCM keeps 24-bit / hi-res sources intact instead of truncating to 16-bit.
            .setEnableAudioFloatOutput(hiRes)
            // Float output also skips Media3's speed/pitch stage: let Android's AudioTrack change speed and pitch then.
            .setEnableAudioTrackPlaybackParams(hiRes)
            .setEnableDecoderFallback(true)

    /** The second deck: plays the end of the outgoing song while the main player starts the next one. */
    private fun makeDeck(): Pair<ExoPlayer, MixParams> {
        val eq = MixParams()
        val deck = ExoPlayer.Builder(this, renderers(c.settings.state.value.hiResOutput) { arrayOf(DspProcessor(c.dsp), MixEqProcessor(eq)) })
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ false,
            )
            .setMediaSourceFactory(mediaSourceFactory())
            .build()
        // Same audio session as the main player, so the equalizer and effects shape both decks the same way.
        deck.setAudioSessionId(player.audioSessionId)
        deck.playbackParameters = player.playbackParameters
        return deck to eq
    }

    private val ytStreams = java.util.concurrent.ConcurrentHashMap<String, ResolvedStream>()
    private val retried = HashSet<String>()
    /** Songs that failed in a row with nothing playing in between (stops a repeat-all queue of broken songs looping). */
    private var consecutiveErrors = 0

    /** Expired / rejected YouTube URL → re-resolve once; otherwise skip the broken track. */
    private fun recoverFromError(error: PlaybackException) {
        val item = player.currentMediaItem ?: return
        // A station dropped (flaky stream, lost signal): try it once more before moving to the next one.
        if (isRadio(item.mediaId) && retried.add(item.mediaId)) {
            // (Not if you, or another app, paused it meanwhile.)
            scope.launch { delay(1500); if (player.currentMediaItem?.mediaId == item.mediaId && player.playWhenReady) { player.prepare(); player.play() } }
            return
        }
        val videoId = YtIds.videoId(item.mediaId)
        // Lost the connection mid-stream: every streamed song after this one would fail the same way, and skipping
        // through them all would throw away your place in the queue. Stay on this song and carry on once the phone
        // is back online.
        if (videoId != null && !c.network.online.value && isNetworkDown(error) &&
            !(com.sonora.player.BuildConfig.YOUTUBE && c.downloads.isDownloaded(videoId))) {
            if (networkWait?.isActive != true) networkWait = scope.launch {
                delay(2000)
                c.network.online.first { it }
                if (player.playerError != null && YtIds.videoId(player.currentMediaItem?.mediaId) == videoId) player.prepare()
            }
            return
        }
        if (com.sonora.player.BuildConfig.YOUTUBE && videoId != null && retried.add(videoId)) {
            c.youtube.resolver.invalidate(videoId)
            player.prepare()
            player.play()
            return
        }
        // The room stays on the host's song, whether or not it plays here.
        if (com.sonora.player.data.Together.following) return
        // Every song in the queue has failed since anything last played: stop here instead of cycling forever.
        if (++consecutiveErrors >= player.mediaItemCount.coerceAtLeast(1)) {
            consecutiveErrors = 0
            return
        }
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        }
    }

    private var networkWait: Job? = null

    /** The failure is the phone having no way to reach the server (no route / DNS / connection refused). */
    private fun isNetworkDown(error: Throwable): Boolean {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth++ < 12) {
            if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException) return true
            e = e.cause
        }
        return false
    }

    // ---- Making way for other apps. When something else starts playing while a song is on (a YouTube video, an
    // Instagram reel or story, a video on X, another player), Radioly pauses, and stays paused: it never starts again
    // by itself when that's over. Only you start it again.
    //
    // ExoPlayer already pauses when an app takes the audio for good. But apps that take it "for a moment" get the song
    // handed back the moment they let go (the song starting again on its own when you close a reel), and apps that only
    // ask to be ducked under leave it playing quietly beneath their video. So Radioly also watches what's playing: other
    // apps' media that starts while a song plays (or is held for a moment) pauses it for real. Calls, the assistant,
    // navigation prompts and notification sounds aren't media, so those still hand the song back as before.
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Other apps' media that was already playing when Radioly last started or stopped (left alone). */
    private var othersBaseline = 0
    /** Checks in a row that saw new media from another app (two, ~0.7 s apart, so a blip never pauses a song). */
    private var othersStrikes = 0

    /** How many players of other apps are sounding media right now. (Android lists only players that are playing.) */
    private fun othersMediaPlaying(): Int {
        if (!::player.isInitialized) return 0
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return 0
        val media = audio.activePlaybackConfigurations.count { it.audioAttributes.usage == android.media.AudioAttributes.USAGE_MEDIA }
        // Ours: the main player, and the mixer's second deck while two songs overlap. (Video artwork has no sound.)
        val ours = (if (player.isPlaying) 1 else 0) + (if (::mixer.isInitialized && mixer.deckPlaying) 1 else 0)
        return (media - ours).coerceAtLeast(0)
    }

    private val othersCheck = object : Runnable {
        override fun run() {
            if (!player.playWhenReady) { othersStrikes = 0; return }
            if (othersMediaPlaying() <= othersBaseline) { othersStrikes = 0; return }
            if (++othersStrikes < 2) { mainHandler.postDelayed(this, 700); return }
            othersStrikes = 0
            android.util.Log.i("PlaybackService", "another app started playing: pausing")
            // A real pause: when the other app is done, the song waits for you.
            player.pause()
        }
    }

    private val othersPlayback = object : android.media.AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<android.media.AudioPlaybackConfiguration>) {
            if (!::player.isInitialized) return
            val others = othersMediaPlaying()
            when {
                // Paused: whatever plays elsewhere now isn't news when you press play again.
                !player.playWhenReady -> { othersBaseline = others; othersStrikes = 0; mainHandler.removeCallbacks(othersCheck) }
                others < othersBaseline -> othersBaseline = others
                others > othersBaseline && othersStrikes == 0 -> {
                    mainHandler.removeCallbacks(othersCheck)
                    mainHandler.postDelayed(othersCheck, 700)
                }
            }
        }
    }

    /**
     * Keeps queues going when you near the end: YouTube queues with "song radio", queues of phone songs with more
     * from the phone that go with them ([com.sonora.player.data.LocalMixes]).
     */
    private var radioJob: Job? = null
    private fun maybeExtendWithRadio(force: Boolean = false) {
        // In a friend's room the next song is theirs to choose.
        if (!c.settings.state.value.ytAutoplay || radioJob?.isActive == true || com.sonora.player.data.Together.following) return
        val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
        if ((remaining > 2 && !force) || player.repeatMode != Player.REPEAT_MODE_OFF) return
        val lastLocal = player.getMediaItemAt(player.mediaItemCount - 1).mediaId.toLongOrNull()
        if (lastLocal != null) {
            radioJob = scope.launch {
                val ids = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).mediaId.toLongOrNull() }
                val seeds = listOfNotNull(
                    lastLocal, player.currentMediaItem?.mediaId?.toLongOrNull(),
                    (player.currentMediaItemIndex - 1).takeIf { it >= 0 }?.let { player.getMediaItemAt(it).mediaId.toLongOrNull() },
                ).distinct()
                val more = runCatching { c.mixes.nextLocal(seeds, ids.toSet(), 15, sessionSkippedArtists.toSet()) }.getOrDefault(emptyList())
                    .filter { it.id.toString() !in sessionSkippedIds }
                if (more.isNotEmpty() && !com.sonora.player.data.Together.following) { autoplayAdded += more.map { it.id.toString() }; player.addMediaItems(more.map { it.toMediaItem() }) }
            }
            return
        }
        val lastYt = (player.mediaItemCount - 1 downTo 0).firstNotNullOfOrNull { YtIds.videoId(player.getMediaItemAt(it).mediaId) } ?: return
        val currentYt = YtIds.videoId(player.currentMediaItem?.mediaId) ?: return
        radioJob = scope.launch {
            val existing = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
            // Seeds: the songs you let play this session, newest first (never one you skipped), then the queue's end
            // and the song playing now if they weren't skipped.
            val listened = sessionPlayed.reversed().mapNotNull { YtIds.videoId(it) }.take(2)
            val skippedVids = sessionSkippedIds.mapNotNull { YtIds.videoId(it) }.toSet()
            val seeds = (listened + listOfNotNull(lastYt, currentYt).filter { it !in skippedVids }).distinct()
                .ifEmpty { listOf(currentYt) }
            val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaMetadata }
                .map { com.sonora.player.data.Recommender.songKey(it.title?.toString().orEmpty(), it.artist?.toString().orEmpty()) }.toSet()
            val more = runCatching {
                c.mixes.nextFor(seeds, existing + sessionSkippedIds, 25, sessionSkippedArtists.toSet(), excludeKeys = queued, sessionArtists = sessionArtists.keys.toSet())
            }.getOrDefault(emptyList())
            if (more.isNotEmpty() && !com.sonora.player.data.Together.following) { autoplayAdded += more.map { it.mediaId }; player.addMediaItems(more.map { it.toMediaItem() }) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    /** What the session plays through right now: the phone, a Chromecast (CastPlayer) or a DLNA TV. */
    private val activePlayer: Player get() = session.player

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveQueue()
        // Judge by the active player: while casting, the phone's ExoPlayer is paused but the TV is still playing.
        val p = activePlayer
        if (!p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        c.audioTap.clock = null
        com.sonora.player.tiles.SleepStatus.state.value = com.sonora.player.tiles.SleepStatus.State() // the timer goes with the player
        getSystemService(android.media.AudioManager::class.java)?.unregisterAudioPlaybackCallback(othersPlayback)
        mainHandler.removeCallbacks(othersCheck)
        nowInfo.release()
        mixer.release()
        finishHistory()
        saveQueue()
        c.effects.release()
        castHub.release()
        session.release()
        // CastPlayer releases the ExoPlayer it wraps.
        castPlayer?.release() ?: player.release()
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- track change

    // ---- listening history (feeds the taste analyser)
    private var historyItem: MediaItem? = null
    private var listenedMs = 0L
    private var historyTicker: Job? = null

    /** Row id of the current listen once it has been saved (it is saved as soon as it counts). */
    private var historyRowId: Long? = null
    private var historyStartedAt = 0L

    private var hearSeconds = 0

    /** Adds the last seconds played on this phone's headphones to the week's listening. */
    private fun countHearing() {
        val n = hearSeconds
        hearSeconds = 0
        if (com.sonora.player.cast.CastState.target.value != null) return
        c.hearing.add(n.toFloat(), c.output.state.value.type, c.settings.state.value.hearingWarning)
    }

    private fun startHistoryTicker() {
        if (historyTicker?.isActive == true) return
        historyTicker = scope.launch {
            var sinceFlush = 0L
            var sinceSave = 0L
            while (true) {
                delay(1000)
                if (!player.isPlaying) continue
                // A station that's actually playing (not just queued or restored) goes to Recent and is counted once.
                player.currentMediaItem?.takeIf { isRadio(it.mediaId) && it.mediaId != radioCounted }?.let { item ->
                    radioCounted = item.mediaId
                    (com.sonora.player.data.Station.fromMediaItem(item)
                        ?: com.sonora.player.data.RadioIds.uuid(item.mediaId)?.let { c.radio.station(it) })?.let { c.radio.played(it) }
                }
                listenedMs += 1000
                sinceFlush += 1000
                podcastTick()
                hearSeconds++
                if (hearSeconds >= 15) { countHearing() }
                // The queue is otherwise saved on song changes and pauses: if the process dies mid-song (an update
                // installing, low memory), resume close to where it was instead of from the top of the song.
                sinceSave += 1000
                if (sinceSave >= 30_000) { sinceSave = 0; saveQueue() }
                val item = historyItem ?: continue
                // Save the listen the moment it counts, so a killed app or a crash never loses it…
                if (historyRowId == null && historyRowPending.not() && listenedMs >= thresholdFor(item)) {
                    historyRowPending = true
                    val event = eventFor(item, listenedMs, skipped = false)
                    val gen = historyGen
                    c.scope.launch {
                        val rowId = runCatching { c.history.insert(event) }
                            .onFailure { android.util.Log.w("SonoraHistory", "insert failed", it) }.getOrNull()
                        // Hand the row back on the main thread, and only if this is still the same listen: a skip while
                        // the insert ran must not pin the old song's row onto the next one.
                        withContext(Dispatchers.Main) { if (gen == historyGen) historyRowId = rowId }
                        c.scrobbler.listened(event.title, event.artist, event.album, event.durationMs, event.playedAt)
                    }
                }
                // …and keep its listening time up to date every 30 s.
                val id = historyRowId
                if (id != null && sinceFlush >= 30_000) {
                    sinceFlush = 0
                    val ms = listenedMs
                    c.scope.launch { runCatching { c.history.updateListen(id, ms, false) } }
                }
            }
        }
    }

    private var historyRowPending = false
    private var radioCounted: String? = null

    // ---------------------------------------------------------------- podcasts

    /** The episode playing now, so its place is saved every few seconds and on pause. */
    private var podcastNow: com.sonora.player.data.Episode? = null
    private var podcastTicks = 0

    /** Music plays at the speed set in Audio; podcasts at their own (people listen to talk faster). */
    private fun applySpeed() {
        val s = c.settings.state.value
        player.playbackParameters = if (isPodcast(player.currentMediaItem?.mediaId)) PlaybackParameters(c.podcasts.speed.value, 1f)
        else PlaybackParameters(s.playbackSpeed, s.playbackPitch)
    }

    private fun onPodcastChanged(item: MediaItem?) {
        // The one that just ended played to its end; one skipped keeps the place saved a moment ago.
        podcastNow?.let { prev ->
            if (player.currentMediaItem?.mediaId != prev.mediaId && player.playbackState != Player.STATE_IDLE) {
                val saved = c.podcasts.progressOf(prev)
                if (saved != null && saved.durationMs > 0 && saved.leftMs < 45_000) c.podcasts.setPlayed(prev, true)
            }
        }
        podcastNow = com.sonora.player.data.Episode.fromMediaItem(item)
            ?: item?.mediaId?.let { com.sonora.player.data.PodcastIds.key(it) }?.let { c.podcasts.episode(it) }
        applySpeed()
        val ep = podcastNow ?: return
        // Back where you left off (unless it's finished, or the queue was restored there already).
        val saved = c.podcasts.progressOf(ep) ?: return
        if (!saved.done && saved.positionMs > 5_000 && player.currentPosition < 3_000) player.seekTo(saved.positionMs)
    }

    private fun podcastTick() {
        if (podcastNow == null) return
        if (++podcastTicks % 5 == 0) savePodcastProgress()
    }

    private fun savePodcastProgress() {
        val ep = podcastNow ?: return
        if (player.currentMediaItem?.mediaId != ep.mediaId) return
        val pos = player.currentPosition
        if (pos <= 0) return
        c.podcasts.saveProgress(ep, pos, player.duration.takeIf { it > 0 } ?: ep.durationMs)
    }
    /** Bumped each time a listen is closed, so a late insert result can tell it belongs to an earlier song. */
    private var historyGen = 0

    private fun durationOf(item: MediaItem): Long =
        item.mediaMetadata.durationMs?.takeIf { it > 0 } ?: c.library.song(item.mediaId.toLongOrNull() ?: -1)?.durationMs ?: 0L

    private fun thresholdFor(item: MediaItem): Long {
        val d = durationOf(item)
        return if (d > 0) min(30_000L, d / 2) else 30_000L
    }

    private fun eventFor(item: MediaItem, heard: Long, skipped: Boolean): com.sonora.player.data.db.PlayEventEntity {
        val md = item.mediaMetadata
        return com.sonora.player.data.db.PlayEventEntity(
            mediaId = item.mediaId,
            title = md.title?.toString().orEmpty(),
            artist = md.artist?.toString().orEmpty(),
            album = md.albumTitle?.toString(),
            artUri = md.artworkUri?.toString(),
            durationMs = durationOf(item),
            playedAt = historyStartedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
            listenedMs = heard,
            skipped = skipped,
        )
    }

    /** Closes the track that just ended: final listening time for a saved listen, or a skip if abandoned early. */
    private fun finishHistory() {
        val item = historyItem ?: return
        val heard = listenedMs
        val id = historyRowId
        historyGen++
        historyItem = null
        historyRowId = null
        historyRowPending = false
        listenedMs = 0
        val artist = com.sonora.player.data.splitArtists(item.mediaMetadata.artist?.toString().orEmpty()).firstOrNull()
        if (id != null) {
            c.scope.launch { runCatching { c.history.updateListen(id, heard, false) } }
            onSessionListen(item.mediaId, artist, skipped = false)
        } else if (heard >= 2000) {
            val event = eventFor(item, heard, skipped = heard < thresholdFor(item))
            c.scope.launch { runCatching { c.history.insert(event) } }
            onSessionListen(item.mediaId, artist, skipped = event.skipped)
        }
    }

    /**
     * What this listening session teaches autoplay, live: songs you let play become its seeds and their artists rank
     * up; an artist skipped twice is left out; and two skips in a row of songs autoplay picked mean it guessed wrong,
     * so the rest of its guesses make way for new ones grown from what you did listen to.
     */
    private fun onSessionListen(mediaId: String, artist: String?, skipped: Boolean) {
        if (isRadio(mediaId) || isPodcast(mediaId)) return
        if (!skipped) {
            sessionPlayed.remove(mediaId); sessionPlayed += mediaId
            artist?.let { sessionArtists[it] = (sessionArtists[it] ?: 0) + 1 }
            skipStreak = 0
            return
        }
        sessionSkippedIds += mediaId
        // Skipped the same artist twice this session: autoplay leaves them out for now.
        artist?.let { a ->
            val n = (sessionSkips[a] ?: 0) + 1
            sessionSkips[a] = n
            if (n >= 2) sessionSkippedArtists += a
        }
        if (mediaId in autoplayAdded) skipStreak++ else skipStreak = 0
        if (skipStreak >= 2) { skipStreak = 0; mainHandler.post { rethinkAutoplay() } }
    }

    /** Swaps the autoplay songs still to come for a fresh batch seeded by what you've actually listened to. */
    private fun rethinkAutoplay() {
        if (!c.settings.state.value.ytAutoplay || player.repeatMode != Player.REPEAT_MODE_OFF) return
        if (sessionPlayed.none { YtIds.videoId(it) != null }) return
        val cur = player.currentMediaItemIndex
        // Only songs autoplay added, after the one playing now; anything you queued yourself stays.
        val doomed = (player.mediaItemCount - 1 downTo cur + 1).filter { player.getMediaItemAt(it).mediaId in autoplayAdded }
        if (doomed.isEmpty()) return
        radioJob?.cancel()
        doomed.forEach { player.removeMediaItem(it) }
        android.util.Log.w("Autoplay", "two skips of autoplay picks: replaced ${doomed.size} upcoming songs")
        maybeExtendWithRadio(force = true)
    }

    private val sessionSkips = HashMap<String, Int>()
    private val sessionSkippedArtists = LinkedHashSet<String>()
    /** Media ids you let play this session, oldest first. */
    private val sessionPlayed = LinkedHashSet<String>()
    private val sessionSkippedIds = HashSet<String>()
    /** Artists you listened through this session, and how many times. */
    private val sessionArtists = HashMap<String, Int>()
    /** Media ids autoplay put in the queue (not ones you chose). */
    private val autoplayAdded = HashSet<String>()
    private var skipStreak = 0

    private fun onTrackChanged(item: MediaItem?) {
        finishHistory()
        // A radio station or a podcast isn't a song: it stays out of play history, Recap and scrobbles.
        historyItem = item?.takeUnless { isRadio(it.mediaId) || isPodcast(it.mediaId) }
        onPodcastChanged(item)
        if (item?.mediaId != radioCounted) radioCounted = null
        historyStartedAt = System.currentTimeMillis()
        startHistoryTicker()
        mixer.onTrackChanged()
        item?.takeUnless { isRadio(it.mediaId) || isPodcast(it.mediaId) }?.mediaMetadata?.let { md ->
            c.scope.launch { c.scrobbler.nowPlaying(md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(), md.albumTitle?.toString()) }
        }
        val songId = item?.mediaId?.toLongOrNull()
        val statsId = YtIds.statsId(item?.mediaId)
        source = null
        extras = Bundle(extras).apply {
            remove(Extras.BIT_DEPTH); remove(Extras.SAMPLE_RATE); remove(Extras.BITRATE); remove(Extras.CODEC)
        }
        // Already read ahead (a song flowing into the next): show it now.
        item?.mediaId?.let { inputFormats[it] }?.let(::showInputFormat)
        setFavoriteState(statsId != null && c.stats.isFavorite(statsId))
        pushWidget()
        saveQueue()
        maybeExtendWithRadio()

        // Count a play once the listener has heard 30s (or half of a short track).
        playCountJob?.cancel()
        if (statsId != null) {
            val song = songId?.let { c.library.song(it) }
            val durationMs = song?.durationMs ?: item?.mediaMetadata?.durationMs ?: 60_000L
            val threshold = min(30_000L, durationMs / 2)
            playCountJob = scope.launch {
                var heard = 0L
                while (heard < threshold) {
                    delay(1000)
                    if (player.isPlaying) heard += 1000
                }
                // A failed write (e.g. storage full) must not take playback down with it.
                runCatching { c.stats.recordPlay(statsId) }.onFailure { android.util.Log.w("SonoraStats", "play count not saved", it) }
            }
            if (song != null) probeSource(song)
        }
        YtIds.videoId(item?.mediaId)?.let { vid ->
            retried.remove(vid)
            ytStreams[vid]?.let { s ->
                extras.putString(Extras.CODEC, s.codec?.substringBefore('.')?.uppercase()?.replace("MP4A", "AAC") ?: "YouTube")
                if (s.bitrate > 0) extras.putInt(Extras.BITRATE, s.bitrate)
                publishExtras()
            }
        }
    }

    /** The decoder's input format of the last few songs, by media id (see onAudioInputFormatChanged). */
    private val inputFormats = object : LinkedHashMap<String, Format>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Format>?) = size > 6
    }

    /** Codec, rate, channels and bitrate of the song that's playing, for the quality chip and Audio sheet. */
    private fun showInputFormat(format: Format) {
        extras.putString(Extras.CODEC, codecName(format.sampleMimeType))
        if (source == null) {
            extras.putInt(Extras.SAMPLE_RATE, format.sampleRate.coerceAtLeast(0))
            extras.putInt(Extras.CHANNELS, format.channelCount.coerceAtLeast(0))
        }
        // Opus/AAC formats rarely carry a bitrate; YouTube streams know theirs from when they were resolved.
        val br = format.bitrate.takeIf { it > 0 }
            ?: YtIds.videoId(player.currentMediaItem?.mediaId)?.let { ytStreams[it]?.bitrate }?.takeIf { it > 0 }
        if (br != null) extras.putInt(Extras.BITRATE, br)
        publishExtras()
    }

    private fun probeSource(song: Song) {
        scope.launch {
            val f = withContext(Dispatchers.IO) { AudioProbe.probe(this@PlaybackService, song.uri, song.mimeType) }
            if (player.currentMediaItem?.mediaId != song.id.toString()) return@launch
            source = f
            if (f != null) {
                extras.putInt(Extras.SAMPLE_RATE, f.sampleRate)
                extras.putInt(Extras.BIT_DEPTH, f.bitDepth)
                extras.putInt(Extras.CHANNELS, f.channels)
            }
            if (song.bitrate > 0 && !extras.containsKey(Extras.BITRATE)) extras.putInt(Extras.BITRATE, song.bitrate)
            if (!extras.containsKey(Extras.CODEC)) extras.putString(Extras.CODEC, song.extension)
            publishExtras()
        }
    }

    private fun extractEmbeddedLyrics(tracks: Tracks) {
        val songId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        for (group in tracks.groups) {
            for (i in 0 until group.length) {
                val metadata = group.getTrackFormat(i).metadata ?: continue
                for (j in 0 until metadata.length()) {
                    val text = when (val e = metadata.get(j)) {
                        is VorbisComment -> e.value.takeIf { e.key.equals("LYRICS", true) || e.key.equals("UNSYNCEDLYRICS", true) }
                        is TextInformationFrame -> e.values.firstOrNull()
                            .takeIf { e.id == "TXXX" && (e.description?.contains("LYRICS", true) == true) }
                        is BinaryFrame -> if (e.id == "USLT") parseUslt(e.data) else null
                        else -> null
                    }
                    if (!text.isNullOrBlank()) {
                        c.lyrics.putEmbedded(songId, text)
                        return
                    }
                }
            }
        }
    }

    /** ID3v2 USLT: encoding(1) language(3) descriptor(\0-terminated) text. */
    private fun parseUslt(data: ByteArray): String? = runCatching {
        if (data.size < 5) return null
        val enc = data[0].toInt()
        val charset = when (enc) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
        val wide = enc == 1 || enc == 2
        var i = 4
        if (wide) {
            while (i + 1 < data.size && !(data[i].toInt() == 0 && data[i + 1].toInt() == 0)) i += 2
            i += 2
        } else {
            while (i < data.size && data[i].toInt() != 0) i++
            i += 1
        }
        if (i >= data.size) null else String(data, i, data.size - i, charset).trim('\u0000', ' ', '\n')
    }.getOrNull()

    // ---------------------------------------------------------------- extras, widget, favorites

    private fun publishExtras() {
        extras.putLong(Extras.SLEEP_ENDS_AT, sleepEndsAt)
        extras.putBoolean(Extras.SLEEP_END_OF_TRACK, sleepEndOfTrack)
        com.sonora.player.tiles.SleepStatus.state.value = com.sonora.player.tiles.SleepStatus.State(sleepEndsAt, sleepEndOfTrack)
        extras.putBoolean(Extras.FAVORITE, currentFavorite)
        session.setSessionExtras(Bundle(extras))
    }

    private fun setFavoriteState(fav: Boolean) {
        if (fav == currentFavorite) return
        currentFavorite = fav
        session.setMediaButtonPreferences(buttons(fav))
        publishExtras()
        pushWidget()
    }

    private fun buttons(favorite: Boolean): List<CommandButton> = listOf(
        CommandButton.Builder(if (favorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setDisplayName(if (favorite) "Remove from favorites" else "Add to favorites")
            .setSessionCommand(favoriteCommand)
            .build(),
    )

    private fun describe(index: Int): String =
        player.getMediaItemAt(index).mediaMetadata.let { n -> listOfNotNull(n.title?.toString(), n.artist?.toString()).joinToString(" · ") }

    private fun pushWidget() {
        val item = player.currentMediaItem
        val md = item?.mediaMetadata ?: MediaMetadata.EMPTY
        WidgetBridge.push(
            this,
            title = md.title?.toString(),
            artist = md.artist?.toString(),
            artUri = md.artworkUri,
            isPlaying = player.isPlaying,
            upNext = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { describe(it) },
            later = player.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }
                ?.let { player.currentTimeline.getNextWindowIndex(it, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled) }
                ?.takeIf { it != C.INDEX_UNSET && it != player.currentMediaItemIndex }?.let { describe(it) },
            album = md.albumTitle?.toString()?.takeIf { it.isNotBlank() },
            liked = currentFavorite,
            queue = upcoming(6),
        )
    }

    /** The next [n] songs in play order (shuffle included), as "Title · Artist". */
    private fun upcoming(n: Int): List<String> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val out = ArrayList<String>(n)
        var i = player.currentMediaItemIndex
        while (out.size < n) {
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (i == C.INDEX_UNSET || i == player.currentMediaItemIndex || i !in 0 until player.mediaItemCount) break
            out += describe(i)
        }
        return out
    }

    private fun applyOffload(enabled: Boolean) {
        val prefs = AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (enabled) AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                else AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
            )
            .setIsGaplessSupportRequired(true)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(prefs).build()
    }

    // ---------------------------------------------------------------- sleep timer

    private fun setSleepTimer(minutes: Int, endOfTrack: Boolean) {
        if (!endOfTrack) com.sonora.player.tiles.SleepStatus.remember(this, minutes)
        startSleep(minutes * 60_000L, endOfTrack)
    }

    /** Adds [minutes] to what's left of the running timer (or starts one that long). */
    private fun extendSleep(minutes: Int) {
        val left = (sleepEndsAt - System.currentTimeMillis()).coerceAtLeast(0L)
        startSleep(left + minutes * 60_000L, false)
    }

    private fun startSleep(durationMs: Long, endOfTrack: Boolean) {
        sleepJob?.cancel()
        sleepEndsAt = 0
        sleepEndOfTrack = false
        player.pauseAtEndOfMediaItems = false
        when {
            endOfTrack -> {
                sleepEndOfTrack = true
                player.pauseAtEndOfMediaItems = true
            }
            durationMs > 0 -> {
                sleepEndsAt = System.currentTimeMillis() + durationMs
                sleepJob = scope.launch {
                    delay((durationMs - FADE_MS).coerceAtLeast(0L))
                    // Gentle fade-out over the last seconds instead of an abrupt stop. The active player, so a timer
                    // set while casting stops the TV, not the (already paused) phone.
                    val p = activePlayer
                    val start = p.volume
                    val steps = 20
                    try {
                        repeat(steps) { i ->
                            p.volume = start * (1f - (i + 1f) / steps)
                            delay(FADE_MS / steps)
                        }
                        p.pause()
                        sleepEndsAt = 0
                        publishExtras()
                    } finally {
                        // Also when the timer is cancelled or extended mid-fade: never leave the volume turned down.
                        // (runCatching: this also runs when the service is torn down and the player is released.)
                        runCatching { p.volume = start }
                    }
                }
            }
        }
        publishExtras()
    }

    /** Fades in over [ms] of actual playing, so a station that's slow to connect doesn't use the fade up in silence. */
    private fun wakeFade(ms: Long) {
        wakeJob?.cancel()
        wakeJob = null
        if (ms <= 0) { player.volume = 1f; return }
        startSleep(0L, false) // last night's timer mustn't stop the alarm
        player.volume = com.sonora.player.alarm.Alarm.gain(0f)
        wakeJob = scope.launch {
            var done = 0L
            while (done < ms) {
                player.volume = com.sonora.player.alarm.Alarm.gain(done.toFloat() / ms)
                delay(200)
                if (player.isPlaying) done += 200
            }
            player.volume = 1f
        }
    }

    // ---------------------------------------------------------------- queue persistence

    private fun saveQueue() {
        if (player.mediaItemCount == 0) return
        val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        val q = SavedQueue(
            queued.map { it.mediaId }, player.currentMediaItemIndex, player.currentPosition, player.shuffleModeEnabled, player.repeatMode,
            titles = queued.map { it.mediaMetadata.title?.toString().orEmpty() },
        )
        // Stamped on the main thread (monotonic for the whole process, even across service restarts), so a slower
        // older save can't overwrite a newer one.
        val seq = System.nanoTime()
        c.scope.launch { c.queueStore.save(q.copy(details = QueueDetails.all(queued)), seq) }
    }

    private suspend fun savedItems(): Pair<List<MediaItem>, SavedQueue>? {
        c.library.ensureLoaded()
        val q = c.queueStore.load() ?: return null
        // On a cold start (process death, then play from the notification / headphones) the stored YouTube song details
        // are still being read in: without them, restored YouTube songs would have no title, artist or cover.
        if (q.mediaIds.any { YtIds.isYouTube(it) }) kotlinx.coroutines.withTimeoutOrNull(3000) { c.youtube.metaLoaded.first { it } }
        // Songs that no longer resolve (deleted files) drop out, so the saved index is re-mapped onto what's left.
        val items = ArrayList<MediaItem>(q.mediaIds.size)
        var index = -1
        var current = false
        q.mediaIds.forEachIndexed { i, id ->
            val known = YtIds.videoId(id)?.let { c.youtube.song(it) }?.takeIf { it.title.isNotBlank() }?.toMediaItem()
            val item = (known ?: resolve(QueueDetails.item(id, q.details[id], q.titles.getOrNull(i)))).takeIf { it.localConfiguration != null }
                // A local song id that now belongs to a different song (MediaStore re-numbered it) counts as gone.
                ?.takeUnless { r ->
                    val saved = q.titles.getOrNull(i)
                    id.toLongOrNull() != null && !saved.isNullOrEmpty() && r.mediaMetadata.title?.toString() != saved
                }
            if (i == q.index) { index = items.size; current = item != null }
            if (item != null) items += item
        }
        if (items.isEmpty()) return null
        // The song that was playing is gone: start the one after it from the top.
        val fixed = q.copy(index = index.coerceIn(0, items.lastIndex), positionMs = if (current) q.positionMs else 0L)
        return items to fixed
    }

    private fun restoreQueue() {
        scope.launch {
            val (items, q) = savedItems() ?: return@launch
            if (player.mediaItemCount > 0) return@launch
            val index = q.index.coerceIn(0, items.lastIndex)
            player.setMediaItems(items, index, q.positionMs)
            player.shuffleModeEnabled = q.shuffle
            player.repeatMode = q.repeatMode
            player.prepare()
            nameUnknownSongs()
        }
    }

    /** Online songs that lost their name or cover (saved before queues kept them): looked up again, in place. */
    private suspend fun nameUnknownSongs() {
        fun nameless() = (0 until player.mediaItemCount).filter { player.getMediaItemAt(it).let { i -> YtIds.isYouTube(i.mediaId) && (i.mediaMetadata.title.isNullOrEmpty() || i.mediaMetadata.artworkUri == null) } }
        val ids = nameless().mapNotNull { YtIds.videoId(player.getMediaItemAt(it).mediaId) }.distinct()
        if (ids.isEmpty()) return
        c.network.online.first { it }
        val songs = runCatching { c.youtube.songs(ids) }.getOrDefault(emptyList()).associateBy { it.mediaId }
        // The queue may have changed meanwhile, so each is looked for again.
        nameless().forEach { i ->
            val item = player.getMediaItemAt(i)
            val song = songs[item.mediaId] ?: return@forEach
            // A name that's still known beats "Unavailable song".
            if (!song.isUnavailable || item.mediaMetadata.title.isNullOrEmpty()) player.replaceMediaItem(i, song.toMediaItem())
        }
    }

    private fun resolve(item: MediaItem): MediaItem {
        if (item.localConfiguration != null) return item
        // A song from a car's list ("ctx|list|song") added on its own.
        AutoLibrary.rawId(item.mediaId)?.let { return resolve(item.buildUpon().setMediaId(it).build()) }
        val id = item.mediaId
        id.toLongOrNull()?.let { songId -> c.library.song(songId)?.let { return it.toMediaItem() } }
        YtIds.videoId(id)?.let { videoId ->
            // Keep the metadata the controller sent; just attach the resolvable URI.
            return if (item.mediaMetadata.title != null) item.buildUpon().online(videoId).build()
            else c.youtube.mediaItem(videoId)
        }
        if (id.startsWith("content://") || id.startsWith("file://")) {
            return item.buildUpon().setUri(Uri.parse(id)).build()
        }
        // A station: from the item itself (sent by the app) or, for a restored queue, from favourites / recent.
        if (isRadio(id)) {
            val station = com.sonora.player.data.Station.fromMediaItem(item)
                ?: com.sonora.player.data.RadioIds.uuid(id)?.let { c.radio.station(it) }
            return station?.toMediaItem() ?: item
        }
        if (isPodcast(id)) {
            val ep = com.sonora.player.data.Episode.fromMediaItem(item)
                ?: com.sonora.player.data.PodcastIds.key(id)?.let { c.podcasts.episode(it) }
            return ep?.toMediaItem() ?: item
        }
        return item
    }

    // ---------------------------------------------------------------- session callback

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(sleepCommand)
                .add(favoriteCommand)
                .apply {
                    // Routing audio and casting to an address are Radioly's own: other apps that connect to the
                    // session (Android Auto, watches, the system's media controls) get playback controls only.
                    if (controller.packageName == packageName) {
                        add(SessionCommand(Commands.WAKE_FADE, Bundle.EMPTY))
                        add(SessionCommand(Commands.SET_OUTPUT, Bundle.EMPTY))
                        add(SessionCommand(Commands.CAST_DLNA, Bundle.EMPTY))
                        add(SessionCommand(Commands.STOP_CAST, Bundle.EMPTY))
                    }
                }
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(buttons(currentFavorite))
                .build()
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
            publishExtras()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                Commands.SLEEP_TIMER -> args.getInt(Commands.ARG_ADD_MINUTES, 0).let { add ->
                    if (add > 0) extendSleep(add)
                    else setSleepTimer(args.getInt(Commands.ARG_MINUTES, 0), args.getBoolean(Commands.ARG_END_OF_TRACK, false))
                }
                Commands.WAKE_FADE -> wakeFade(args.getLong(Commands.ARG_FADE_MS, 0L))
                Commands.SET_OUTPUT -> {
                    // Route Radioly's audio to a specific output (-1 = let Android decide).
                    val id = args.getInt(Commands.ARG_DEVICE_ID, -1)
                    val device = if (id < 0) null else getSystemService(android.media.AudioManager::class.java)
                        .getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }
                    player.setPreferredAudioDevice(device)
                    c.output.preferredDeviceId = device?.id ?: -1
                    c.output.refresh()
                }
                Commands.CAST_DLNA -> {
                    val device = com.sonora.player.cast.DlnaDevice(
                        args.getString(Commands.ARG_NAME).orEmpty(), args.getString(Commands.ARG_LOCATION).orEmpty(),
                        args.getString(Commands.ARG_AV).orEmpty(), args.getString(Commands.ARG_RC),
                    )
                    if (device.avTransport.isNotEmpty()) castHub.startDlna(device, player, this@PlaybackService.session)
                }
                Commands.STOP_CAST -> {
                    castHub.stopDlna(player, this@PlaybackService.session)
                    castHub.stopGoogleCast()
                }
                Commands.TOGGLE_FAVORITE -> {
                    // The song actually playing (on the TV while casting; cast items keep their media ids).
                    val mediaId = activePlayer.currentMediaItem?.mediaId
                    val id = YtIds.statsId(mediaId)
                    if (id != null) scope.launch {
                        val fav = runCatching { c.stats.toggleFavorite(id) }
                            .onFailure { android.util.Log.w("SonoraStats", "favourite not saved", it) }.getOrNull() ?: return@launch
                        setFavoriteState(fav)
                        // Mirror the heart to a YouTube Music "like" when signed in.
                        if (com.sonora.player.BuildConfig.YOUTUBE) YtIds.videoId(mediaId)?.let { c.youtube.setLiked(it, fav) }
                    }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            c.library.ensureLoaded()
            // Only items the player can actually load (a voice search or a folder id resolves to nothing playable).
            val playable = mediaItems.map { resolve(it) }.filter { it.localConfiguration != null }.toMutableList()
            // Nothing playable: fail the request rather than hand back an empty list (that would clear the queue).
            if (playable.isEmpty() && mediaItems.isNotEmpty()) throw UnsupportedOperationException("Nothing playable")
            playable
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val (items, q) = savedItems() ?: throw UnsupportedOperationException("Nothing to resume")
            MediaSession.MediaItemsWithStartPosition(items, q.index.coerceIn(0, items.lastIndex), q.positionMs)
        }

        /**
         * Playing from a car or an assistant: a song tapped inside a list plays with the rest of that list, "Shuffle"
         * plays the list shuffled, and a voice request ("play … on Radioly") plays its best match.
         */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val single = mediaItems.singleOrNull()
            val query = single?.requestMetadata?.searchQuery
            val contextual = single != null && (single.mediaId.startsWith(AutoLibrary.CTX) || single.mediaId.startsWith(AutoLibrary.SHUFFLE))
            if (single == null || (!contextual && query == null)) {
                return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
            }
            return scope.future {
                val found = if (contextual) auto.expand(single.mediaId) else auto.playFromSearch(query.orEmpty(), single.requestMetadata.extras)
                val (items, index) = found ?: throw UnsupportedOperationException("Nothing playable")
                // "Shuffle" already shuffled the list; the player's own shuffle would shuffle it again.
                if (single.mediaId.startsWith(AutoLibrary.SHUFFLE)) player.shuffleModeEnabled = false
                MediaSession.MediaItemsWithStartPosition(items, index, C.TIME_UNSET)
            }
        }

        // ---- Android Auto / external browsers (see AutoLibrary.kt)

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootParams = LibraryParams.Builder().setExtras(auto.rootExtras()).build()
            return Futures.immediateFuture(LibraryResult.ofItem(browsableItem(AutoLibrary.ROOT, "Radioly"), rootParams))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            val item = auto.item(mediaId, browser.packageName)
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val limit = params?.extras?.getInt(androidx.media3.session.MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4) ?: 4
            val items = auto.children(parentId, browser.packageName, limit)
            LibraryResult.ofItemList(ImmutableList.copyOf(page(items, page, pageSize)), params)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val found = auto.search(query, browser.packageName)
            searchResults[browser.packageName + "|" + query] = found
            session.notifySearchResultChanged(browser, query, found.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val found = searchResults[browser.packageName + "|" + query] ?: auto.search(query, browser.packageName)
            LibraryResult.ofItemList(ImmutableList.copyOf(page(found, page, pageSize)), params)
        }
    }

    private fun page(items: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return items
        val from = (page.toLong() * pageSize).coerceAtMost(items.size.toLong()).toInt()
        val to = (from + pageSize).coerceAtMost(items.size)
        return items.subList(from, to)
    }

    companion object {
        private const val FADE_MS = 10_000L

        fun codecName(mime: String?): String? = when (mime) {
            null -> null
            "audio/flac" -> "FLAC"
            "audio/alac" -> "ALAC"
            "audio/mpeg" -> "MP3"
            "audio/mp4a-latm" -> "AAC"
            "audio/opus" -> "Opus"
            "audio/vorbis" -> "Vorbis"
            "audio/raw" -> "PCM"
            "audio/ac3" -> "AC-3"
            "audio/eac3" -> "E-AC-3"
            "audio/x-ms-wma" -> "WMA"
            else -> mime.substringAfter('/').uppercase()
        }

        fun encodingName(encoding: Int): String = when (encoding) {
            C.ENCODING_PCM_16BIT -> "16-bit PCM"
            C.ENCODING_PCM_24BIT -> "24-bit PCM"
            C.ENCODING_PCM_32BIT -> "32-bit PCM"
            C.ENCODING_PCM_FLOAT -> "32-bit float"
            C.ENCODING_PCM_8BIT -> "8-bit PCM"
            else -> "Compressed (offload)"
        }
    }
}

/** Codecs that carry every bit of the original (Auto Enhance leaves these alone). */
private val LOSSLESS_MIMES = setOf(
    androidx.media3.common.MimeTypes.AUDIO_FLAC, androidx.media3.common.MimeTypes.AUDIO_ALAC,
    androidx.media3.common.MimeTypes.AUDIO_RAW, androidx.media3.common.MimeTypes.AUDIO_WAV,
    "audio/x-wav", "audio/x-flac", "audio/wav",
)
