package com.sonora.player.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.Song
import com.sonora.player.data.SongTags
import com.sonora.player.data.Tags
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.Artwork
import kotlinx.coroutines.launch

private val TagsSaver = listSaver<SongTags?, String>(
    save = { t -> if (t == null) emptyList() else listOf(t.title, t.artist, t.album, t.albumArtist, t.year) },
    restore = { l -> if (l.isEmpty()) null else SongTags(l[0], l[1], l[2], l[3], l[4]) },
)

/** Fix the tags inside a song's file, or what a whole album's songs share: the names, the year and the cover. */
@Composable
fun TagScreen(vm: MainViewModel, actions: UiActions, songIds: List<Long>, wholeAlbum: Boolean) {
    // The songs as they were on opening: saving changes them, and can move them to another album.
    val songs = remember { songIds.mapNotNull { vm.c.library.song(it) } }
    if (songs.isEmpty()) { MissingPage("This song isn't on your phone", "It may have been deleted or moved.", actions); return }
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val saving by vm.tagSaving.collectAsStateWithLifecycle()
    var all by remember { mutableStateOf<List<SongTags?>?>(null) }
    var typed by rememberSaveable(stateSaver = TagsSaver) { mutableStateOf<SongTags?>(null) }
    var cover by remember { mutableStateOf<ByteArray?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val read = songs.map { vm.c.tagEditor.read(it.uri) }
        all = read
        if (typed == null) typed = start(read, wholeAlbum)
    }
    val readable = all.orEmpty().filterNotNull()
    val before = remember(all) { all?.let { start(it, wholeAlbum) } }

    fun save() {
        val was = before ?: return
        val now = typed ?: return
        // Files Radioly can't write are left out; the page says so.
        val able = songs.filterIndexed { i, _ -> all?.get(i) != null }
        vm.saveTags(able, Tags.changes(was, now, cover)) { failed, albumId ->
            if (failed == 0) actions.tagsSaved(songs.first().albumId, albumId)
            else note = if (able.size == 1) "Couldn't change this file. It's still as it was."
            else "Couldn't change $failed of ${able.size} songs. Those are still as they were."
        }
    }
    val refused = "Radioly needs your permission to change ${if (songs.size == 1) "this file" else "these files"}."
    // Android 10 asks again for each file, so there each yes leads to the next question.
    var approved by remember { mutableStateOf(0) }
    val approve = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) note = refused
        else if (Build.VERSION.SDK_INT == 29) approved++
        else save()
    }
    LaunchedEffect(approved) {
        if (approved == 0) return@LaunchedEffect
        val next = vm.c.tagEditor.approval(songs.filterIndexed { i, _ -> all?.get(i) != null }.map(Song::uri))
        if (next != null) approve.launch(IntentSenderRequest.Builder(next).build()) else save()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) save() else note = refused }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { vm.c.tagEditor.cover(uri)?.let { cover = it } ?: run { note = "Couldn't open that picture." } }
    }
    fun askThenSave() {
        keyboard?.hide(); note = null
        val able = songs.filterIndexed { i, _ -> all?.get(i) != null }
        if (Build.VERSION.SDK_INT >= 30) {
            val request = MediaStore.createWriteRequest(context.contentResolver, able.map(Song::uri))
            approve.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } else if (Build.VERSION.SDK_INT == 29) approved++
        else if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) save()
        else permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    val edited = typed?.let { t -> before != null && Tags.yearOk(t.year) && !Tags.changes(before, t, cover).isEmpty } == true
    // The header stays put, so Save is in reach whichever field the keyboard is open for.
    Column(Modifier.fillMaxSize().imePadding()) {
    AmbientHeader(
        vm, actions, if (wholeAlbum) "Edit album" else "Edit song", onBack = { actions.back() },
        trailing = { AppButton(small = true, enabled = edited && !saving, onClick = ::askThenSave) { Text(if (saving) "Saving…" else "Save") } },
    )
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace() + 16.dp)) {
        note?.let { item { TagNote(it) } }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val shape = RoundedCornerShape(14.dp)
                val picked = remember(cover) { cover?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
                if (picked != null) Image(picked, "New cover", Modifier.size(112.dp).clip(shape), contentScale = ContentScale.Crop)
                else Artwork(songs.first().artUri, Modifier.size(112.dp), shape)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        if (wholeAlbum) (if (songs.size == 1) "The album's one song" else "Changes all ${songs.size} songs") else songs.first().path.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    )
                    Spacer(Modifier.height(10.dp))
                    AppButton(small = true, solid = false, enabled = !saving && readable.isNotEmpty(), onClick = {
                        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("Choose cover") }
                }
            }
        }
        val t = typed
        if (all != null && readable.isEmpty()) item { TagNote("Radioly can't change the tags in this kind of file.") }
        else if (t != null) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // An album's songs can differ; those fields are empty, and stay as they are unless filled in.
                    fun mixed(pick: (SongTags) -> String) = wholeAlbum && readable.map(pick).distinct().size > 1
                    if (!wholeAlbum) TagField("Title", t.title, !saving) { typed = t.copy(title = it) }
                    TagField("Artist", t.artist, !saving, mixed { it.artist }) { typed = t.copy(artist = it) }
                    TagField("Album", t.album, !saving, mixed { it.album }) { typed = t.copy(album = it) }
                    TagField("Album artist", t.albumArtist, !saving, mixed { it.albumArtist }) { typed = t.copy(albumArtist = it) }
                    TagField("Year", t.year, !saving, mixed { it.year }, year = true, wrong = !Tags.yearOk(t.year)) { typed = t.copy(year = it.filter(Char::isDigit).take(4)) }
                }
            }
            // The tags do go into the file, and other players show them; Android's own library never looks for them.
            if (songs.any { it.extension == "WAV" }) item { TagNote("Android doesn't read tags in WAV files, so here ${if (songs.size == 1) "this song keeps" else "those songs keep"} the file's name. Other players may show the changes.") }
            val skipped = songs.size - readable.size
            if (skipped > 0) item { TagNote("$skipped of these files ${if (skipped == 1) "is a kind" else "are kinds"} Radioly can't change, so ${if (skipped == 1) "it stays" else "they stay"} as ${if (skipped == 1) "it is" else "they are"}.") }
        }
    }
    }
}

private fun start(read: List<SongTags?>, wholeAlbum: Boolean): SongTags =
    read.filterNotNull().let { if (wholeAlbum) Tags.common(it) else it.firstOrNull() ?: SongTags() }

@Composable
private fun TagField(
    label: String, value: String, enabled: Boolean, mixed: Boolean = false, year: Boolean = false, wrong: Boolean = false,
    onChange: (String) -> Unit,
) = OutlinedTextField(
    value, onChange, label = { Text(label) }, enabled = enabled, singleLine = true, isError = wrong, shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth(),
    supportingText = when {
        wrong -> ({ Text("Four digits, like 2004") })
        mixed && value.isBlank() -> ({ Text("Differs between the songs. Left as it is unless you fill it in") })
        else -> null
    },
    keyboardOptions = KeyboardOptions(
        capitalization = if (year) KeyboardCapitalization.None else KeyboardCapitalization.Words,
        keyboardType = if (year) KeyboardType.Number else KeyboardType.Text, imeAction = if (year) ImeAction.Done else ImeAction.Next,
    ),
)

@Composable
private fun TagNote(text: String) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
)
