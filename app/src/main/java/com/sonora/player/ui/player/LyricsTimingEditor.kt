package com.sonora.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.lyrics.Lyrics
import com.sonora.player.lyrics.LyricsTiming
import com.sonora.player.lyrics.TimedLine
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.LIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

/** The song whose lyrics are being timed. */
data class TimingTarget(val songId: Long, val mediaId: String?, val title: String, val durationMs: Long, val lyrics: Lyrics)

/** Opens the timing editor from the lyrics page; [LyricsTimingHost] draws it over the player. */
object LyricsTimingUi {
    var open by mutableStateOf<TimingTarget?>(null)
}

@Composable
fun LyricsTimingHost(vm: MainViewModel) {
    val t = LyricsTimingUi.open ?: return
    // Work in progress isn't lost to a stray Back: the page asks first.
    var leaving by remember(t) { mutableStateOf(false) }
    Dialog({ leaving = true }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Editor(vm, t, leaving, onStay = { leaving = false }, onLeave = { leaving = true }) { LyricsTimingUi.open = null }
    }
}

/** Set each line's time by tapping along with the song. */
@Composable
private fun Editor(vm: MainViewModel, t: TimingTarget, leaving: Boolean, onStay: () -> Unit, onLeave: () -> Unit, onClose: () -> Unit) {
    val conn = vm.c.playerConnection
    val player by vm.player.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val start = remember(t) { LyricsTiming.start(t.lyrics) }
    var lines by remember(t) { mutableStateOf(start) }
    val here = player.mediaId == t.mediaId
    var at by remember(t) { mutableIntStateOf(if (here) LyricsTiming.next(start, conn.positionMs) else 0) }
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { now = conn.positionMs; delay(100) } }
    val list = rememberLazyListState()
    LaunchedEffect(at) { list.animateScrollToItem((at - 2).coerceAtLeast(0)) }
    val changed = lines != start
    LaunchedEffect(leaving) { if (leaving && !changed) onClose() }

    Column(Modifier.fillMaxSize().background(Color(0xFF101012)).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Round(L.drawable.lucide_ic_x, "Close") { onLeave() }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Lyrics timing", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(t.title, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Pill("Save", enabled = changed && lines.any { it.ms != null }) {
                scope.launch { vm.c.lyrics.saveTimed(t.songId, LyricsTiming.toLrc(lines, t.durationMs)); onClose() }
            }
        }
        Text(
            if (here) "Play the song and tap Mark as each line starts. Tap a line to hear it or to do it again." else "Another song is playing. Go back to this one to carry on.",
            color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
            itemsIndexed(lines) { i, line -> LineRow(line, i == at, onPick = { at = i; if (here) line.ms?.let { conn.seekTo((it - 1_500).coerceAtLeast(0)) } }) { d -> lines = LyricsTiming.nudge(lines, i, d) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Round(L.drawable.lucide_ic_rotate_ccw, "Back 3 seconds", here) { conn.seekTo((conn.positionMs - 3_000).coerceAtLeast(0)) }
            Round(if (player.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, if (player.isPlaying) "Pause" else "Play") { conn.togglePlay() }
            Text(clock(now), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(58.dp))
            Box(
                Modifier.weight(1f).height(56.dp).alpha(if (here) 1f else 0.4f).clip(RoundedCornerShape(50)).background(Color.White).clickable(enabled = here, role = Role.Button) {
                    lines = LyricsTiming.mark(lines, at, conn.positionMs)
                    if (at < lines.lastIndex) at++
                },
                contentAlignment = Alignment.Center,
            ) { Text("Mark", color = Color.Black, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        }
    }
    if (leaving && changed) com.sonora.player.ui.components.AppDialog(
        onDismissRequest = onStay, title = { Text("Leave without saving?") }, text = { Text("The times you've set for this song are lost.") },
        confirmButton = { com.sonora.player.ui.components.AppButton(small = true, onClick = onClose) { Text("Leave") } },
        dismissButton = { com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = onStay) { Text("Keep editing") } },
    )
}

@Composable
private fun LineRow(line: TimedLine, on: Boolean, onPick: () -> Unit, onNudge: (Long) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Color.White.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onPick).semantics { selected = on }.padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                line.ms?.let(::clock) ?: "–", color = Color.White.copy(alpha = if (line.ms != null) 0.8f else 0.35f), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.width(62.dp), maxLines = 1,
            )
            Text(line.text, color = Color.White.copy(alpha = if (on) 1f else 0.7f), style = MaterialTheme.typography.bodyLarge, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        }
        if (on && line.ms != null) Row(Modifier.padding(start = 62.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Earlier" to -100L, "Later" to 100L).forEach { (name, d) ->
                Text(
                    name, color = Color.White, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClickLabel = "$name by a tenth of a second", role = Role.Button) { onNudge(d) }.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

private fun clock(ms: Long) = "%d:%02d.%d".format(ms / 60_000, ms / 1000 % 60, ms % 1000 / 100)

@Composable
private fun Pill(text: String, enabled: Boolean, onClick: () -> Unit) = Text(
    text, color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.alpha(if (enabled) 1f else 0.35f).clip(RoundedCornerShape(50)).background(Color.White).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 20.dp, vertical = 10.dp),
)

@Composable
private fun Round(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { LIcon(icon, label, tint = Color.White, size = 20.dp) }
