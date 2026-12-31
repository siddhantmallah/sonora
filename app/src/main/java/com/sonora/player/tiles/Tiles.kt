package com.sonora.player.tiles

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.media3.common.Player
import androidx.media3.session.SessionCommand
import com.composables.icons.lucide.R as L
import com.sonora.player.R
import com.sonora.player.container
import com.sonora.player.playback.Commands
import com.sonora.player.ui.MainActivity
import com.sonora.player.widget.WidgetBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** The sleep timer as the player has it, for the tile (which has no connection to the player of its own). */
object SleepStatus {
    data class State(val endsAt: Long = 0, val endOfTrack: Boolean = false) { val on: Boolean get() = endOfTrack || endsAt > 0 }

    val state = MutableStateFlow(State())

    private const val DEFAULT_MINUTES = 30
    private fun prefs(c: Context) = c.getSharedPreferences("tiles", Context.MODE_PRIVATE)

    /** The length you last set, which the tile starts again. */
    fun minutes(c: Context): Int = prefs(c).getInt("sleep_minutes", DEFAULT_MINUTES)
    fun remember(c: Context, minutes: Int) { if (minutes > 0) prefs(c).edit().putInt("sleep_minutes", minutes).apply() }
}

/** A tile that keeps its face up to date while the shade is open. */
abstract class LiveTile : TileService() {
    private var watching: Job? = null
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    abstract suspend fun watch()

    override fun onStartListening() {
        watching?.cancel()
        watching = ui.launch { watch() }
    }

    override fun onStopListening() { watching?.cancel() }

    override fun onDestroy() {
        ui.cancel()
        super.onDestroy()
    }

    protected fun face(on: Boolean, label: String, line: String, icon: Int, enabled: Boolean = true) {
        val t = qsTile ?: return
        t.state = when { !enabled -> Tile.STATE_UNAVAILABLE; on -> Tile.STATE_ACTIVE; else -> Tile.STATE_INACTIVE }
        // Before Android 10 a tile has one line only.
        if (Build.VERSION.SDK_INT >= 29) { t.label = label; t.subtitle = line } else t.label = if (on) line else label
        t.contentDescription = "$label, $line"
        t.icon = Icon.createWithResource(this, icon)
        t.updateTile()
    }
}

/** Play and pause, also when Radioly isn't running: it carries on with the queue you left. */
class PlayTile : LiveTile() {
    override suspend fun watch() {
        val app = applicationContext
        app.container.scope.launch { WidgetBridge.ensureRestored(app) }
        WidgetBridge.state.collect { s ->
            face(s.isPlaying, "Radioly", s.title ?: WidgetBridge.lastTitle(app) ?: "Open", if (s.isPlaying) L.drawable.lucide_ic_pause else R.drawable.ic_stat_sonora)
        }
    }

    override fun onClick() {
        // A tap can be what starts the app, so ask what was saved rather than what has been loaded so far.
        if (WidgetBridge.lastTitle(this) == null) return open()
        val app = applicationContext
        // Not this service's own scope: Android may let go of the tile before the player has started.
        app.container.scope.launch {
            runCatching {
                WidgetBridge.control(app) {
                    if (it.isPlaying) it.pause() else {
                        if (it.playbackState == Player.STATE_IDLE) it.prepare()
                        if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition(0)
                        it.play()
                    }
                }
            }.onFailure { android.util.Log.w("RadiolyTile", "play", it) }
        }
    }

    /** Nothing has ever played: there's only the app to open. */
    private fun open() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(intent)
    }
}

/** Starts the sleep timer at the length you last used, or turns it off. */
class SleepTile : LiveTile() {
    override suspend fun watch() {
        WidgetBridge.state.combine(SleepStatus.state) { now, sleep -> now.isPlaying to sleep }.collect { (playing, sleep) ->
            val line = when {
                sleep.endOfTrack -> "After this song"
                sleep.on -> "Until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(sleep.endsAt))
                !playing -> "Nothing playing"
                else -> "${SleepStatus.minutes(this)} min"
            }
            face(sleep.on, "Sleep timer", line, L.drawable.lucide_ic_moon, enabled = sleep.on || playing)
        }
    }

    override fun onClick() {
        val app = applicationContext
        val minutes = if (SleepStatus.state.value.on) 0 else SleepStatus.minutes(this)
        app.container.scope.launch {
            runCatching {
                WidgetBridge.control(app) {
                    it.sendCustomCommand(SessionCommand(Commands.SLEEP_TIMER, Bundle.EMPTY), Bundle().apply { putInt(Commands.ARG_MINUTES, minutes) })
                }
            }.onFailure { android.util.Log.w("RadiolyTile", "sleep", it) }
        }
    }
}

object Tiles {
    /** Asks Android to add both tiles, one after the other. [say] gets the outcome in words. */
    fun add(context: Context, say: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) return say("Pull down the shade twice, tap the pencil, and drag in Radioly and Sleep timer")
        ask(context, PlayTile::class.java, "Radioly", R.drawable.ic_stat_sonora) { first ->
            ask(context, SleepTile::class.java, "Sleep timer", L.drawable.lucide_ic_moon) { second ->
                val had = StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                if (first == had && second == had) say("Both tiles are already in the shade")
            }
        }
    }

    @RequiresApi(33)
    private fun ask(context: Context, tile: Class<*>, label: String, icon: Int, then: (Int) -> Unit) {
        val bar = context.getSystemService(StatusBarManager::class.java) ?: return
        bar.requestAddTileService(ComponentName(context, tile), label, Icon.createWithResource(context, icon), context.mainExecutor) { then(it) }
    }
}
