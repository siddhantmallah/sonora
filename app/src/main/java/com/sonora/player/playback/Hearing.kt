package com.sonora.player.playback

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import kotlin.math.pow

/** One day of listening on headphones: how long, and how much of a week's safe amount it used (1 = all of it). */
data class HearingDay(val minutes: Float = 0f, val dose: Float = 0f)

/**
 * The World Health Organization's advice for adults: 80 dB for 40 hours a week, and half the time for every 3 dB more.
 * A phone can't measure what reaches your ears, so the level is an estimate from the volume you've set.
 */
object SafeListening {
    /** What typical headphones give with the volume at the top. */
    private const val TOP_DB = 100f
    private const val SAFE_DB = 80f
    private const val WEEK_SECONDS = 40f * 3600f

    /** [attenuation]: how far below the top the volume is, in dB (0 or less). */
    fun level(attenuation: Float): Float = TOP_DB + attenuation.coerceIn(-100f, 0f)

    /**
     * How far below the top volume step [vol] of [top] is, in dB. [curve] is what Android says, used unless it claims
     * full loudness below the top: that means the headphones set their own volume and Android doesn't know it.
     */
    fun attenuation(vol: Int, top: Int, curve: Float?): Float = when {
        vol >= top -> 0f
        curve != null && curve.isFinite() && curve < -0.5f -> curve
        else -> -50f * (1f - vol.toFloat() / top.coerceAtLeast(1))
    }

    /** The share of a week's safe amount that [seconds] at [db] uses. */
    fun dose(db: Float, seconds: Float): Float = if (db < 60f) 0f else seconds * 2f.pow((db - SAFE_DB) / 3f) / WEEK_SECONDS

    /** The seven days up to [today], oldest first. */
    fun week(days: Map<LocalDate, HearingDay>, today: LocalDate): List<Pair<LocalDate, HearingDay>> =
        (6L downTo 0L).map { today.minusDays(it).let { d -> d to (days[d] ?: HearingDay()) } }
}

/** Keeps count of headphone listening and says so, once, when a week's safe amount is used up. */
class Hearing(private val context: Context) {
    private val prefs = context.getSharedPreferences("hearing", Context.MODE_PRIVATE)
    private val am = context.getSystemService(AudioManager::class.java)
    private val _days = MutableStateFlow(load())
    val days: StateFlow<Map<LocalDate, HearingDay>> = _days.asStateFlow()

    /** [seconds] more were played on this phone to [output]. */
    fun add(seconds: Float, output: OutputType, warn: Boolean) {
        val device = when (output) {
            // Most Bluetooth headphones set their own volume, and Android then answers "full" for them at every step:
            // the wired curve says what the step you chose means.
            OutputType.BLUETOOTH, OutputType.WIRED -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            OutputType.USB -> AudioDeviceInfo.TYPE_USB_HEADSET
            else -> return // Not at your ears.
        }
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (vol <= 0) return
        val top = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curve = if (Build.VERSION.SDK_INT >= 28) runCatching { am.getStreamVolumeDb(AudioManager.STREAM_MUSIC, vol, device) }.getOrNull() else null
        val down = SafeListening.attenuation(vol, top, curve)
        val today = LocalDate.now()
        val cur = _days.value[today] ?: HearingDay()
        val next = HearingDay(cur.minutes + seconds / 60f, cur.dose + SafeListening.dose(SafeListening.level(down), seconds))
        val keepFrom = today.minusDays(27)
        _days.value = _days.value.filterKeys { it >= keepFrom } + (today to next)
        prefs.edit().putString(KEY, _days.value.entries.joinToString(";") { (d, v) -> "$d,${v.minutes},${v.dose}" }).apply()
        if (warn && SafeListening.week(_days.value, today).sumOf { it.second.dose.toDouble() } >= 1.0) remind(today)
    }

    @SuppressLint("MissingPermission")
    private fun remind(today: LocalDate) {
        val last = prefs.getString(WARNED, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (last != null && last > today.minusDays(7)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        prefs.edit().putString(WARNED, today.toString()).apply()
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Listening volume", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        val open = PendingIntent.getActivity(
            context, 71,
            Intent(context, com.sonora.player.ui.MainActivity::class.java).putExtra(com.sonora.player.ui.MainActivity.EXTRA_TARGET, "hearing")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(com.composables.icons.lucide.R.drawable.lucide_ic_ear)
                .setContentTitle("That's a week of loud listening")
                .setContentText("Turning it down a little gives your ears a rest.")
                .setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    private fun load(): Map<LocalDate, HearingDay> = prefs.getString(KEY, null).orEmpty().split(';').mapNotNull { row ->
        val p = row.split(',')
        runCatching { LocalDate.parse(p[0]) to HearingDay(p[1].toFloat(), p[2].toFloat()) }.getOrNull()
    }.toMap()

    private companion object {
        const val KEY = "listening"
        const val WARNED = "warned"
        const val CHANNEL = "radioly_hearing"
        const val ID = 7100
    }
}
