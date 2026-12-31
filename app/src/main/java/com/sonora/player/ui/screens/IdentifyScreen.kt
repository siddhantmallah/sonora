package com.sonora.player.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sonora.player.data.CloudException
import com.sonora.player.data.IdentifiedSong
import com.sonora.player.data.SharedSong
import com.sonora.player.data.Track
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.components.bottomBarSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.composables.icons.lucide.R as L

private const val LISTEN_MS = 9_000L

/** Names found before, on this phone. */
private class Heard(context: Context) {
    private val prefs = context.getSharedPreferences("identified", Context.MODE_PRIVATE)
    var list by mutableStateOf(runCatching {
        JSONArray(prefs.getString("songs", "[]")).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { IdentifiedSong(it.getString("t"), it.getString("a"), it.optString("al")) } } }
    }.getOrDefault(emptyList()))
        private set

    fun add(s: IdentifiedSong) {
        list = (listOf(s) + list.filter { it.title != s.title || it.artist != s.artist }).take(50)
        prefs.edit().putString("songs", JSONArray().apply { list.forEach { put(JSONObject().put("t", it.title).put("a", it.artist).put("al", it.album)) } }.toString()).apply()
    }
}

/** Listens through the microphone for a few seconds and names the song playing nearby. */
@Composable
fun IdentifyScreen(vm: MainViewModel, actions: UiActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val found = remember { Heard(context) }
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var ok by remember { mutableStateOf(allowed()) }
    // Each try gets a number; 0 is none yet.
    var turn by remember { mutableIntStateOf(if (ok) 1 else 0) }
    var listening by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    var hit by remember { mutableStateOf<IdentifiedSong?>(null) }
    var track by remember { mutableStateOf<Track?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        ok = it
        if (it) turn++ else message = "Radioly needs the microphone to hear the song. You can allow it in Android's settings."
    }
    LaunchedEffect(Unit) { if (!ok) ask.launch(Manifest.permission.RECORD_AUDIO) }
    LaunchedEffect(turn) {
        if (turn == 0) return@LaunchedEffect
        hit = null; track = null; message = null
        // It would hear Radioly otherwise.
        vm.c.playerConnection.pause()
        listening = true
        val clip = File(context.cacheDir, "identify.m4a")
        try {
            record(context, clip) { level = it }
            level = 0f
            val s = vm.c.cloud.identify(clip)
            if (s == null) message = "No match. Move closer to the music and try again." else {
                hit = s
                found.add(s)
                track = vm.findShared(SharedSong(s.title, s.artist))
            }
        } catch (e: CloudException) { message = e.message }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("Radioly", "identify", e); message = "Couldn't use the microphone. Another app may be using it." }
        finally { listening = false; level = 0f; clip.delete() }
    }
    fun play(s: IdentifiedSong) = scope.launch {
        val t = vm.findShared(SharedSong(s.title, s.artist))
        if (t == null) com.sonora.player.ui.fluid.Island.say(context, "Couldn't find “${s.title}”") else { vm.playTracks(listOf(t)); actions.openPlayer() }
    }

    Column(Modifier.fillMaxSize()) {
        AmbientHeader(vm, actions, "Identify a song", onBack = { actions.back() })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val s = hit
                    if (s != null) {
                        Artwork(track?.art, Modifier.size(200.dp), RoundedCornerShape(16.dp))
                        Spacer(Modifier.height(18.dp))
                        Text(s.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        Text(
                            listOf(s.artist, s.album).filter { it.isNotBlank() && it != s.title }.joinToString(" · "), style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp),
                        )
                    } else {
                        // Swells with what the microphone hears.
                        val swell by animateFloatAsState(1f + 0.45f * level, spring(dampingRatio = 0.7f, stiffness = 220f), label = "level")
                        Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(128.dp).graphicsLayer { scaleX = swell; scaleY = swell }.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f), CircleShape))
                            Box(Modifier.size(128.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                                LIcon(L.drawable.lucide_ic_mic, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, size = 44.dp)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            message ?: if (listening) "Listening…" else "Hold your phone near the music", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    if (!listening) Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (s != null && track != null) AppButton(onClick = { vm.playTracks(listOfNotNull(track)); actions.openPlayer() }) { Text("Play") }
                        AppButton(solid = s == null || track == null, onClick = { if (ok) turn++ else ask.launch(Manifest.permission.RECORD_AUDIO) }) { Text(if (turn == 0) "Listen" else "Listen again") }
                    }
                }
            }
            val before = found.list.filter { it != hit }
            if (before.isNotEmpty()) {
                item { SectionHeader("Found before") }
                items(before, key = { it.title + "|" + it.artist }) { s -> ListRow(s.title, s.artist, null, fallback = L.drawable.lucide_ic_music) { play(s) } }
            }
            item {
                Text(
                    "The recording goes to AudD, which names the song, and isn't kept by Radioly.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
        }
    }
}

/** A few seconds from the microphone into [file], telling how loud it is (0 to 1) as it goes. */
private suspend fun record(context: Context, file: File, onLevel: (Float) -> Unit) {
    @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
    try {
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioChannels(1)
        r.setAudioSamplingRate(44_100)
        r.setAudioEncodingBitRate(96_000)
        r.setOutputFile(file.path)
        r.prepare()
        r.start()
        repeat((LISTEN_MS / 100).toInt()) { delay(100); onLevel(kotlin.math.sqrt(r.maxAmplitude / 32_767f).coerceIn(0f, 1f)) }
        r.stop()
    } finally { r.release() }
}
