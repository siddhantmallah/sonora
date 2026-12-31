package com.sonora.player.ui.fluid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.playback.OutputType
import com.sonora.player.ui.MainViewModel

/** What the island speaks up about on its own: where the sound goes, the connection, and the sleep timer. */
@Composable
fun IslandEvents(vm: MainViewModel) {
    val output by vm.c.output.state.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()

    // Headphones in: say so, and offer to carry on if something was paused. Out: say why the music stopped.
    // Android flips the route back and forth for a moment while Bluetooth connects: wait for it to settle, and
    // speak only if where the sound goes really changed since the last thing said.
    val lastOutput = remember { arrayOfNulls<OutputType>(1) }
    LaunchedEffect(output.type) {
        if (lastOutput[0] == null) { lastOutput[0] = output.type; return@LaunchedEffect }
        kotlinx.coroutines.delay(450)
        val before = lastOutput[0]
        lastOutput[0] = output.type
        if (before == null || before == output.type) return@LaunchedEffect
        fun isPersonal(t: OutputType) = t == OutputType.BLUETOOTH || t == OutputType.WIRED || t == OutputType.USB
        val name = output.deviceName?.takeIf { it.isNotBlank() } ?: output.type.label
        when {
            isPersonal(output.type) && !isPersonal(before) -> {
                val p = vm.player.value
                if (p.hasMedia && !p.isPlaying) {
                    Island.show("$name connected", L.drawable.lucide_ic_headphones, action = "Resume" to { vm.c.playerConnection.togglePlay() })
                } else Island.show("$name connected", L.drawable.lucide_ic_headphones)
            }
            isPersonal(before) && !isPersonal(output.type) ->
                Island.show(when {
                    vm.player.value.isPlaying -> "Playing on the phone speaker"
                    output.deviceName != null -> "Switched to the phone speaker" // Chosen in the output list; they're still connected.
                    else -> "Headphones disconnected"
                }, L.drawable.lucide_ic_speaker)
        }
    }

    val lastOnline = remember { arrayOfNulls<Boolean>(1) }
    LaunchedEffect(online) {
        val before = lastOnline[0]
        lastOnline[0] = online
        if (before == null || before == online) return@LaunchedEffect
        if (!online) Island.show("You're offline · your downloads still play", L.drawable.lucide_ic_wifi_off)
        else Island.show("Back online", L.drawable.lucide_ic_wifi)
    }

    // A queue you'd put together was replaced or cleared: offer it back.
    LaunchedEffect(Unit) {
        vm.c.playerConnection.lost.collect { l ->
            Island.show(
                if (l.cleared) "Up next cleared" else "Your queue was replaced",
                L.drawable.lucide_ic_history, action = "Undo" to { vm.bringBack(l.queue); Unit }, ms = 7000,
            )
        }
    }

    val lastSleep = remember { longArrayOf(-1L) }
    LaunchedEffect(player.sleepEndsAt, player.sleepEndOfTrack, player.connected) {
        // Before the player connects its state is a blank default: a timer already running would look newly set.
        if (!player.connected) return@LaunchedEffect
        val ends = if (player.sleepEndOfTrack) Long.MAX_VALUE else player.sleepEndsAt
        val before = lastSleep[0]
        lastSleep[0] = ends
        if (before < 0 || ends == before || IslandHush.sleepPage) return@LaunchedEffect
        when {
            player.sleepEndOfTrack -> Island.show("Sleep after this song", L.drawable.lucide_ic_moon)
            // A new end time: set from nothing, switched from "after this song", or extended.
            ends > 0 -> {
                val t = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(ends))
                Island.show("Sleep timer · music stops at $t", L.drawable.lucide_ic_moon)
            }
        }
    }
}

/** What the island keeps quiet about: the Sleep page shows its own timer, in light that suits a dark room. */
internal object IslandHush {
    @Volatile var sleepPage = false
}
