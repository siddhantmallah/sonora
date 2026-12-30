package com.sonora.player.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.MainViewModel.ImportState
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.SectionHeader

private const val YT = com.sonora.player.BuildConfig.YOUTUBE

/** Bring in a playlist: paste a Spotify, Apple Music or YouTube link, or choose an M3U file. */
@Composable
fun ImportScreen(vm: MainViewModel, actions: UiActions) {
    val state by vm.importState.collectAsStateWithLifecycle()
    var link by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importFile(uri) }
    val busy = state is ImportState.Reading || state is ImportState.Matching
    fun go() { if (link.isNotBlank() && !busy) { keyboard?.hide(); vm.importLink(link) } }
    // A finished import is done with once you leave; one still running carries on.
    DisposableEffect(Unit) {
        onDispose { vm.importState.value.let { if (it is ImportState.Done || it is ImportState.Failed) vm.resetImport() } }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace() + 16.dp)) {
        item {
            AmbientHeader(vm, actions, "Import playlist", onBack = { actions.back() }) {
                Text(
                    if (YT) "Paste a playlist or album link from Spotify, Apple Music or YouTube and Radioly finds the same songs."
                    else "Paste a playlist or album link from Spotify or Apple Music and Radioly finds the songs you have on this phone.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                )
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                OutlinedTextField(
                    link, { link = it }, singleLine = true, enabled = !busy, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Playlist link") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go() }),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (link.isBlank()) AppButton(enabled = !busy, onClick = { clipboard.getText()?.text?.let { link = it.trim(); go() } }) { Text("Paste link") }
                    else AppButton(enabled = !busy, onClick = { go() }) { Text("Import") }
                    // Phones label these files in many ways, so all files are offered and the content decides.
                    AppButton(enabled = !busy, solid = false, onClick = { picker.launch(arrayOf("*/*")) }) { Text("Choose M3U file") }
                }
            }
        }
        when (val s = state) {
            ImportState.Idle -> item {
                Note("The playlist has to be public. From another app you can also use Share and pick Radioly.")
            }
            ImportState.Reading -> item { Progress("Reading the playlist…", null, null, null) { vm.resetImport() } }
            is ImportState.Matching -> item {
                Progress(s.title, "Finding songs · ${s.done} of ${s.total}", s.art, s.done / s.total.coerceAtLeast(1).toFloat()) { vm.resetImport() }
            }
            is ImportState.Failed -> item { Note(s.message) }
            is ImportState.Done -> {
                item {
                    Card {
                        Cover(s.art)
                        Column(Modifier.weight(1f)) {
                            Text(s.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${s.found} of ${s.found + s.missing.size} songs added to your library",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                            AppButton(small = true, onClick = { s.playlistId?.let(actions::playlist) ?: s.savedId?.let(actions::saved) }) { Text("Open playlist") }
                        }
                    }
                }
                if (s.capped) item { Note("Spotify only shows the first ${com.sonora.player.data.PlaylistImport.SPOTIFY_CAP} songs of a playlist to other apps, so a longer one is cut there.") }
                if (s.missing.isNotEmpty()) {
                    item { SectionHeader("Not found · ${s.missing.size}") }
                    itemsIndexed(s.missing) { _, t ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                            Text(t.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (t.artist.isNotBlank()) Text(
                                t.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
)

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).clip(RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
    verticalAlignment = Alignment.CenterVertically, content = content,
)

@Composable
private fun Cover(art: String?) {
    if (art == null) return
    Artwork(Uri.parse(art), Modifier.size(72.dp), RoundedCornerShape(10.dp))
    Spacer(Modifier.width(14.dp))
}

@Composable
private fun Progress(title: String, line: String?, art: String?, fraction: Float?, onCancel: () -> Unit) = Card {
    Cover(art)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        val bar = Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
        Box(Modifier.fillMaxWidth()) {
            if (fraction == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ fraction }, bar)
        }
        Spacer(Modifier.height(10.dp))
        AppButton(small = true, solid = false, onClick = onCancel) { Text("Cancel") }
    }
}
