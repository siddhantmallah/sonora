package com.sonora.player.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.DuplicateSet
import com.sonora.player.data.Duplicates
import com.sonora.player.data.Song
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.AppDialog
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.fluid.Island
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.composables.icons.lucide.R as L

/** Songs stored more than once: pick the copy to keep and put the others in the phone's trash. */
@Composable
fun DuplicatesScreen(vm: MainViewModel, actions: UiActions) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sets by produceState<List<DuplicateSet>?>(null, songs) { value = withContext(Dispatchers.Default) { Duplicates.find(songs) } }
    // Which copy stays, for sets where you chose another than the best one, and the sets you left alone.
    var picked by remember { mutableStateOf(mapOf<Long, Long>()) }
    var asking by remember { mutableStateOf<List<DuplicateSet>?>(null) }
    var going by remember { mutableStateOf<List<DuplicateSet>>(emptyList()) }

    fun kept(set: DuplicateSet): Song = set.all.firstOrNull { it.id == picked[set.keep.id] } ?: set.keep
    fun extras(of: List<DuplicateSet>) = of.flatMap { s -> s.all - kept(s) }

    fun finished() {
        val done = going
        val moves = done.flatMap { s -> (s.all - kept(s)).map { it.id to kept(s).id } }.toMap()
        going = emptyList()
        scope.launch {
            val n = vm.replaceSongs(moves)
            Island.say(context, if (n == moves.size) (if (n == 1) "1 copy removed" else "$n copies removed") else "Removed $n of ${moves.size}. The rest couldn't be removed.")
        }
    }
    val refused = { going = emptyList(); Island.say(context, "Nothing was removed") }
    var approved by remember { mutableStateOf(0) }
    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) refused() else if (Build.VERSION.SDK_INT >= 30) finished() else approved++
    }
    // Android 10 and older delete for good, one file at a time; 10 asks about each file.
    suspend fun deleteOld() {
        for (song in extras(going)) {
            try {
                withContext(Dispatchers.IO) { context.contentResolver.delete(song.uri, null, null) }
            } catch (e: SecurityException) {
                val ask = if (Build.VERSION.SDK_INT == 29) (e as? android.app.RecoverableSecurityException)?.userAction?.actionIntent?.intentSender else null
                if (ask != null) { approve.launch(IntentSenderRequest.Builder(ask).build()); return }
            }
        }
        finished()
    }
    LaunchedEffect(approved) { if (approved > 0) deleteOld() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) approved++ else refused() }

    fun remove(of: List<DuplicateSet>) {
        going = of
        val uris = extras(of).map(Song::uri)
        if (uris.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 30) {
            approve.launch(IntentSenderRequest.Builder(MediaStore.createTrashRequest(context.contentResolver, uris, true).intentSender).build())
        } else if (Build.VERSION.SDK_INT == 29 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        ) approved++
        else permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    // From Android 11 the system asks itself and the files stay in the trash for a month; before that, ask here.
    fun start(of: List<DuplicateSet>) { if (Build.VERSION.SDK_INT >= 30) remove(of) else asking = of }

    val found = sets.orEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarSpace() + 16.dp)) {
        item {
            AmbientHeader(vm, actions, "Duplicates", onBack = { actions.back() }) {
                if (found.isNotEmpty()) {
                    val extra = extras(found)
                    Text(
                        "${if (found.size == 1) "1 song is" else "${found.size} songs are"} stored more than once. The extra copies take ${Formatter.formatShortFileSize(context, extra.sumOf { it.sizeBytes })}.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    )
                    AppButton(onClick = { start(found) }, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp)) {
                        Text(if (extra.size == 1) "Remove 1 copy" else "Remove ${extra.size} copies")
                    }
                }
            }
        }
        if (sets != null && found.isEmpty()) item {
            EmptyState(L.drawable.lucide_ic_copy_check, "No duplicates", "Every song on this phone is stored once.")
        }
        items(found, key = { it.keep.id }) { set ->
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(set.keep.artUri, Modifier.size(48.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(set.keep.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(set.keep.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    AppButton(small = true, solid = false, onClick = { start(listOf(set)) }) { Text(if (set.extra.size == 1) "Remove copy" else "Remove ${set.extra.size}") }
                }
                set.all.forEach { song ->
                    val on = song.id == kept(set).id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(role = Role.RadioButton) { picked = picked + (set.keep.id to song.id) }
                            .semantics { selected = on }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(detail(song, Formatter.formatShortFileSize(context, song.sizeBytes)), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text(
                                song.path.removePrefix("/storage/emulated/0/"), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (on) "Keep" else "Remove", style = MaterialTheme.typography.labelLarge,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                            com.sonora.player.ui.components.LIcon(
                                if (on) L.drawable.lucide_ic_circle_check else L.drawable.lucide_ic_circle, null,
                                tint = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, size = 22.dp,
                            )
                        }
                    }
                }
            }
        }
    }

    asking?.let { of ->
        val n = extras(of).size
        AppDialog(
            onDismissRequest = { asking = null },
            title = { Text(if (n == 1) "Delete 1 copy?" else "Delete $n copies?") },
            text = { Text("They're deleted from this phone for good. The copies marked Keep stay.") },
            confirmButton = { AppButton(small = true, onClick = { asking = null; remove(of) }) { Text("Delete") } },
            dismissButton = { AppButton(small = true, solid = false, onClick = { asking = null }) { Text("Cancel") } },
        )
    }
}

private fun detail(s: Song, size: String): String =
    listOfNotNull(s.extension.ifBlank { null }, Duplicates.rate(s).takeIf { it > 0 }?.let { "${it / 1000} kbps" }, size).joinToString(" · ")
