package com.sonora.player.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Immutable
import com.sonora.player.data.Station
import com.sonora.player.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalTime
import java.time.ZonedDateTime

/** What the alarm plays. The station is kept whole, so it still rings after it leaves your list. */
@Immutable
sealed interface AlarmSound {
    val name: String

    data class Playlist(val id: Long, override val name: String) : AlarmSound
    data object Liked : AlarmSound { override val name = "Liked songs" }
    data class Radio(val station: Station) : AlarmSound { override val name get() = station.name }
}

@Immutable
data class Alarm(
    val on: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    /** Days it repeats on, 1 = Monday … 7 = Sunday. None: it rings once and turns itself off. */
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    val sound: AlarmSound? = null,
    val fadeMinutes: Int = 5,
    /** How loud it gets, out of 100. */
    val volume: Int = 50,
) {
    /** The next time it rings after [now]; null when it's off. */
    fun next(now: ZonedDateTime): ZonedDateTime? {
        if (!on) return null
        for (d in 0L..7L) {
            val day = now.toLocalDate().plusDays(d)
            if (days.isNotEmpty() && day.dayOfWeek.value !in days) continue
            // A time the clocks skip that night becomes the first one after it.
            val at = ZonedDateTime.of(day, LocalTime.of(hour, minute), now.zone)
            if (at.isAfter(now)) return at
        }
        return null
    }

    fun toJson(): String = JSONObject().put("on", on).put("hour", hour).put("minute", minute).put("days", JSONArray(days.sorted()))
        .put("fade", fadeMinutes).put("volume", volume)
        .apply {
            when (sound) {
                is AlarmSound.Playlist -> put("playlist", sound.id).put("name", sound.name)
                AlarmSound.Liked -> put("liked", true)
                is AlarmSound.Radio -> put("station", sound.station.toJson())
                null -> Unit
            }
        }.toString()

    companion object {
        fun fromJson(json: String?): Alarm = runCatching {
            val o = JSONObject(json ?: return Alarm())
            val d = o.getJSONArray("days")
            Alarm(
                on = o.getBoolean("on"), hour = o.getInt("hour").coerceIn(0, 23), minute = o.getInt("minute").coerceIn(0, 59),
                days = (0 until d.length()).map { d.getInt(it) }.filter { it in 1..7 }.toSet(),
                sound = when {
                    o.has("playlist") -> AlarmSound.Playlist(o.getLong("playlist"), o.optString("name"))
                    o.optBoolean("liked") -> AlarmSound.Liked
                    o.has("station") -> Station.fromJson(o.getJSONObject("station"))?.let { AlarmSound.Radio(it) }
                    else -> null
                },
                fadeMinutes = o.getInt("fade").coerceIn(1, 60), volume = o.getInt("volume").coerceIn(5, 100),
            )
        }.getOrDefault(Alarm())

        private val SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

        fun daysLine(days: Set<Int>): String = when (days) {
            emptySet<Int>() -> "Once"
            (1..7).toSet() -> "Every day"
            (1..5).toSet() -> "Weekdays"
            setOf(6, 7) -> "Weekends"
            else -> days.sorted().joinToString(", ") { SHORT[it - 1] }
        }

        /** "7 h 20 min", "2 days 3 h", "less than a minute". */
        fun span(ms: Long): String {
            val m = ms / 60_000
            val (days, hours, mins) = Triple(m / 1440, m / 60 % 24, m % 60)
            val parts = listOfNotNull(
                (if (days == 1L) "1 day" else "$days days").takeIf { days > 0 }, "$hours h".takeIf { hours > 0 },
                "$mins min".takeIf { mins > 0 && days == 0L },
            )
            return parts.joinToString(" ").ifEmpty { "less than a minute" }
        }

        /** Player volume at [t] (0..1) of the fade: slow at first, as ears hear loudness. */
        fun gain(t: Float): Float = t.coerceIn(0f, 1f).let { 0.015f + 0.985f * it * it }
    }
}

/** The one alarm: remembers it, and keeps Android's alarm clock set to its next time. */
class AlarmStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("alarm", Context.MODE_PRIVATE)
    private val manager = app.getSystemService(AlarmManager::class.java)

    private val _alarm = MutableStateFlow(Alarm.fromJson(prefs.getString("alarm", null)))
    val alarm: StateFlow<Alarm> = _alarm.asStateFlow()

    private val _snoozedUntil = MutableStateFlow(prefs.getLong("snooze", 0L))
    /** When a snoozed alarm rings again; 0 when it isn't snoozed. */
    val snoozedUntil: StateFlow<Long> = _snoozedUntil.asStateFlow()

    /** Android lets this app ring at an exact time (the Play edition has to be allowed to by hand). */
    fun allowed(): Boolean = Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()

    /** Changing the alarm also ends a snooze. */
    @Synchronized fun save(a: Alarm) {
        _alarm.value = a
        _snoozedUntil.value = 0
        prefs.edit().putString("alarm", a.toJson()).remove("snooze").apply()
        schedule()
    }

    @Synchronized fun snooze(until: Long) {
        _snoozedUntil.value = until
        prefs.edit().putLong("snooze", until).apply()
        schedule()
    }

    /** It's ringing: an alarm without days has done its job, one with days moves on to the next. */
    @Synchronized fun rang(snoozed: Boolean) {
        val a = _alarm.value
        if (!snoozed && a.days.isEmpty()) _alarm.value = a.copy(on = false)
        _snoozedUntil.value = 0
        // Written at once: the process may not live long if ringing goes wrong.
        prefs.edit().putString("alarm", _alarm.value.toJson()).remove("snooze").commit()
        schedule()
    }

    /** Sets Android's alarm clock. Also after a restart, an update or a clock change, which can lose or move it. */
    @Synchronized fun schedule() {
        val now = System.currentTimeMillis()
        // Further off than a snooze can be: the clock was set back meanwhile, so it's no longer worth anything.
        val snooze = _snoozedUntil.value.takeIf { it > now && it - now <= AlarmService.SNOOZE_MINUTES * 60_000L }
        if (snooze == null) _snoozedUntil.value = 0
        val regular = _alarm.value.takeIf { it.sound != null }?.next(ZonedDateTime.now())?.toInstant()?.toEpochMilli()
        val at = listOfNotNull(snooze, regular).minOrNull()
        val ring = PendingIntent.getBroadcast(
            app, 40, Intent(app, AlarmReceiver::class.java).setAction(AlarmReceiver.RING).putExtra(AlarmReceiver.SNOOZED, at != null && at == snooze),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null || !allowed()) { manager.cancel(ring); return }
        // What the lock screen's alarm icon opens.
        val show = PendingIntent.getActivity(
            app, 41, Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_TARGET, "alarm").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), ring) }
            .onFailure { android.util.Log.w("RadiolyAlarm", "not set", it) }
    }
}
