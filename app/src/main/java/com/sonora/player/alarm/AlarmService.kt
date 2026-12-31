package com.sonora.player.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import com.composables.icons.lucide.R as L
import com.sonora.player.BuildConfig
import com.sonora.player.R
import com.sonora.player.container
import com.sonora.player.playback.toMediaItem
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.toMediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Android's alarm clock went off, or something happened that can lose the alarm (restart, update, clock change). */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = context.container.alarms
        if (intent.action != RING) return store.schedule()
        // Keeps the phone awake until the service has taken over.
        runCatching {
            context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radioly:alarm-start").acquire(30_000)
        }
        store.rang(snoozed = intent.getBooleanExtra(SNOOZED, false))
        runCatching { ContextCompat.startForegroundService(context, AlarmService.intent(context, AlarmService.RING)) }
            .onFailure { Log.e("RadiolyAlarm", "couldn't start ringing", it) }
    }

    companion object {
        const val RING = "com.sonora.player.alarm.RING"
        const val SNOOZED = "snoozed"
    }
}

/** The alarm that's ringing now, for its screen; null when none is. */
object Ringing {
    /** [tone]: the music couldn't play, so the phone's own alarm sound does. */
    data class Now(val name: String, val tone: Boolean = false)

    val state = MutableStateFlow<Now?>(null)
}

/**
 * Rings: starts the playlist or station in the normal player, faded in from almost nothing, and shows the alarm's
 * screen. If no music comes (no internet, songs gone), the phone's own alarm sound takes over.
 */
class AlarmService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var ringing: Job? = null
    private var ending = false
    private var tone: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null

    private var volumeBefore = -1
    private var volumeSet = -1
    private var repeatBefore = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RING -> { ring(); return START_REDELIVER_INTENT } // if the process dies mid-alarm, ring again
            SNOOZE -> end(pause = true, snooze = true)
            KEEP -> end(pause = false)
            else -> end(pause = true)
        }
        return START_NOT_STICKY
    }

    private fun ring() {
        val a = container.alarms.alarm.value
        val name = a.sound?.name ?: "Alarm"
        val now = Ringing.Now(name)
        show(now)
        if (ringing?.isActive == true && !ending) return
        ending = false
        Ringing.state.value = now
        if (wake?.isHeld != true) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "radioly:alarm").apply { acquire(RING_FOR_MS + 60_000) }
        }
        ringing = scope.launch {
            val player = container.playerConnection
            player.attach(this@AlarmService)
            withTimeoutOrNull(6_000) { player.state.first { it.connected } }
            // A TV or speaker in another room wouldn't wake anyone.
            if (com.sonora.player.cast.CastState.target.value != null) { player.stopCasting(); delay(1_500) }
            val items = withTimeoutOrNull(10_000) { withContext(Dispatchers.Default) { items(a.sound) } }.orEmpty()
            if (items.isEmpty()) startTone(name) else {
                // Radioly was closed: last night's queue is still being read in. It has to be there before the alarm takes
                // its place, or it can't be kept under past queues.
                if (player.state.value.queue.isEmpty() && withContext(Dispatchers.IO) { runCatching { container.queueStore.load() }.getOrNull() } != null) {
                    withTimeoutOrNull(5_000) { player.state.first { it.queue.isNotEmpty() } }
                }
                repeatBefore = player.state.value.repeatMode
                setVolume(a.volume)
                player.wake(items, a.fadeMinutes * 60_000L)
            }
            var silent = 0
            repeat((RING_FOR_MS / 1000).toInt()) {
                delay(1_000)
                if (tone != null) return@repeat
                // On the phone: the alarm waits for the call to end.
                silent = if (player.state.value.isPlaying || inCall()) 0 else silent + 1
                // Android can refuse the sound in the first moment, before it has noticed the alarm is running; a station
                // can drop. Keep asking. (You pausing it ends the alarm, so this never argues with you.)
                if (silent > 0 && silent % 2 == 0 && silent < SILENT_SECONDS) player.nudge()
                if (silent >= SILENT_SECONDS) startTone(name)
            }
            end(pause = true)
        }
    }

    private suspend fun items(sound: AlarmSound?): List<MediaItem> {
        val c = container
        return when (sound) {
            is AlarmSound.Radio -> listOf(sound.station.toMediaItem())
            is AlarmSound.Playlist -> {
                c.library.ensureLoaded()
                c.playlists.entries(sound.id).first().mapNotNull { c.library.song(it.songId)?.toMediaItem() }
            }
            AlarmSound.Liked -> {
                c.library.ensureLoaded()
                if (BuildConfig.YOUTUBE) withTimeoutOrNull(3_000) { c.youtube.metaLoaded.first { it } }
                val liked = withTimeoutOrNull(3_000) { c.stats.favorites.first { it.isNotEmpty() } }.orEmpty()
                c.library.songs.value.filter { it.id in liked }.map { it.toMediaItem() } +
                    if (BuildConfig.YOUTUBE) c.youtube.knownSongs().filter { YtIds.statsId(it.mediaId) in liked }.map { it.toMediaItem() } else emptyList()
            }
            null -> emptyList()
        }
    }

    private fun inCall() = audio.mode.let { it == AudioManager.MODE_IN_CALL || it == AudioManager.MODE_IN_COMMUNICATION || it == AudioManager.MODE_RINGTONE }

    /** Your media volume may be off or low overnight: the alarm sets its own and puts yours back afterwards. */
    private fun setVolume(percent: Int) {
        if (volumeSet < 0) volumeBefore = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        volumeSet = (audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * percent / 100f).toInt().coerceAtLeast(1)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, volumeSet, 0) }.onFailure { Log.w(TAG, "volume", it) }
    }

    private fun startTone(name: String) {
        if (tone != null) return
        Log.w(TAG, "no music: using the phone's alarm sound")
        val now = Ringing.Now(name, tone = true)
        Ringing.state.value = now // before the pause below, so it isn't taken for you stopping the alarm
        show(now)
        container.playerConnection.pause()
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) <= audio.getStreamMinVolumeCompat()) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) / 2, 0) }
        }
        val sounds = listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION)
            .mapNotNull { RingtoneManager.getActualDefaultRingtoneUri(this, it) ?: RingtoneManager.getDefaultUri(it) }
        for (uri in sounds) {
            val p = MediaPlayer()
            val ok = runCatching {
                p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                p.setDataSource(this, uri)
                p.isLooping = true
                p.setVolume(0.1f, 0.1f)
                p.prepare()
                p.start()
            }.onFailure { Log.w(TAG, "tone", it); p.release() }.isSuccess
            if (!ok) continue
            tone = p
            scope.launch { for (i in 1..30) { delay(1_000); if (tone !== p) break; runCatching { p.setVolume(0.1f + 0.03f * i, 0.1f + 0.03f * i) } } }
            return
        }
    }

    private fun AudioManager.getStreamMinVolumeCompat() = if (Build.VERSION.SDK_INT >= 28) getStreamMinVolume(AudioManager.STREAM_ALARM) else 0

    private fun end(pause: Boolean, snooze: Boolean = false) {
        if (ending) return
        if (Ringing.state.value == null) { stopSelf(); return }
        ending = true
        val hadMusic = volumeSet >= 0
        Ringing.state.value = null
        ringing?.cancel()
        tone?.let { runCatching { it.stop() }; it.release() }
        tone = null
        if (snooze) container.alarms.snooze(System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L)
        val player = container.playerConnection
        scope.launch {
            if (hadMusic) {
                if (pause) {
                    player.pause()
                    delay(400) // full volume comes back only once it's quiet
                    player.endWake()
                    // Also when you turned the alarm itself up or down: that was about the alarm, not your music.
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, volumeBefore, 0) }
                        .onFailure { Log.w(TAG, "volume", it) }
                }
                if (repeatBefore >= 0) player.setRepeat(repeatBefore)
            }
            delay(300)
            player.detach(this@AlarmService)
            ServiceCompat.stopForeground(this@AlarmService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        tone?.release()
        Ringing.state.value = null
        runCatching { if (wake?.isHeld == true) wake?.release() }
        super.onDestroy()
    }

    private fun show(now: Ringing.Now) {
        val nm = getSystemService(NotificationManager::class.java)
        // Silent: the music is the sound. High, so the alarm's screen may open over the lock screen.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Music alarm", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "While the alarm is ringing"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            },
        )
        val screen = PendingIntent.getActivity(
            this, 42, Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(what: String, code: Int) = PendingIntent.getService(this, code, intent(this, what), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sonora)
            .setContentTitle("Alarm")
            .setContentText(if (now.tone) "${now.name} couldn't play" else now.name)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true) // a change of text mustn't drop down over the alarm's own screen
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(L.drawable.lucide_ic_moon, "Snooze", action(SNOOZE, 43))
            .addAction(L.drawable.lucide_ic_x, "Stop", action(STOP, 44))
            .apply { if (!now.tone) addAction(L.drawable.lucide_ic_music, "Keep playing", action(KEEP, 45)) }
            .build()
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        }.onFailure { Log.e(TAG, "foreground", it) }
    }

    companion object {
        const val RING = "ring"
        const val STOP = "stop"
        const val SNOOZE = "snooze"
        /** You're up: the alarm ends and the music carries on. */
        const val KEEP = "keep"
        const val SNOOZE_MINUTES = 10

        private const val TAG = "RadiolyAlarm"
        private const val CHANNEL = "radioly_alarm"
        private const val NOTIFICATION = 7401
        private const val RING_FOR_MS = 60 * 60_000L
        /** This long without music, and the phone's alarm sound takes over. */
        private const val SILENT_SECONDS = 25

        fun intent(context: Context, action: String): Intent = Intent(context, AlarmService::class.java).setAction(action)

        /** Tells a ringing alarm to [action]; does nothing when none is ringing. */
        fun tell(context: Context, action: String) {
            if (Ringing.state.value != null) runCatching { context.startService(intent(context, action)) }.onFailure { Log.w(TAG, action, it) }
        }
    }
}
