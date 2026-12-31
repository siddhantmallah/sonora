package com.sonora.player.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.Cloud
import com.sonora.player.data.CloudException
import com.sonora.player.data.SharedList
import com.sonora.player.data.SharedSong
import com.sonora.player.data.Together
import com.sonora.player.data.TogetherState
import com.sonora.player.data.Track
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.AppDialog
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.TextInputDialog
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.fluid.Island
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

private fun shareText(context: Context, text: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

/** Runs [work], saying what went wrong if it does. */
private suspend fun trying(context: Context, work: suspend () -> Unit): Boolean = try { work(); true } catch (e: CloudException) { Island.say(context, e.message ?: "Something went wrong"); false }

@Composable
private fun Field(value: String, label: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(14.dp))

// ================================================================== listening together

@Composable
fun TogetherScreen(vm: MainViewModel, actions: UiActions, joinCode: String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.c.together.state.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(vm.c.sharedLists.me) }
    var code by remember { mutableStateOf(joinCode.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    fun join(c: String) = scope.launch { busy = true; trying(context) { vm.c.together.join(c) }; busy = false }
    LaunchedEffect(joinCode) { if (!joinCode.isNullOrBlank() && state == TogetherState.Off) join(joinCode) }

    Column(Modifier.fillMaxSize()) {
        AmbientHeader(vm, actions, "Listen together", onBack = { actions.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = bottomBarSpace())) {
            when (val s = state) {
                is TogetherState.Hosting -> {
                    Text("Your room's code", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.code, fontSize = 48.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("Friends with this code hear what you play, as you play it.", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp, bottom = 20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppButton(onClick = { shareText(context, "Listen with me on Radioly: ${Cloud.SITE}/r/${s.code}") }) { Text("Send the link") }
                        AppButton(solid = false, onClick = { vm.c.together.leave() }) { Text("Close the room") }
                    }
                }
                is TogetherState.Guest -> {
                    Text("Listening with ${s.host}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(s.song.art.takeIf { it.isNotEmpty() }?.let(Uri::parse) ?: player.artUri.takeIf { s.note == null }, Modifier.size(72.dp), RoundedCornerShape(10.dp))
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(s.song.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(s.note ?: s.song.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    AppButton(solid = false, onClick = { vm.c.together.leave() }) { Text("Leave") }
                }
                TogetherState.Joining -> CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally))
                TogetherState.Off -> {
                    Text("Start a room", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (player.hasMedia) "Everyone hears the song you're playing, at the same moment, each on their own phone." else "Play a song first, then start a room with it.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
                    )
                    Field(name, "Your name") { name = it.take(30) }
                    Spacer(Modifier.height(12.dp))
                    AppButton(enabled = player.hasMedia && !busy && name.isNotBlank(), onClick = {
                        vm.c.sharedLists.me = name
                        scope.launch { busy = true; trying(context) { vm.c.together.host(name.trim()) }; busy = false }
                    }) { Text("Start") }
                    Spacer(Modifier.height(36.dp))
                    Text("Join a room", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Field(code, "Code or link") { code = it.take(80) }
                    Spacer(Modifier.height(12.dp))
                    val c = Together.code(code, 6)
                    AppButton(enabled = c != null && !busy, onClick = { join(c!!) }) { Text("Join") }
                }
            }
        }
    }
}

// ================================================================== shared playlists

/** The playlists you make with others. */
@Composable
fun SharedListsScreen(vm: MainViewModel, actions: UiActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists by vm.c.sharedLists.lists.collectAsStateWithLifecycle()
    var making by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        AmbientHeader(vm, actions, "Shared playlists", onBack = { actions.back() })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton(onClick = { making = true }) { Text("New") }
                    AppButton(solid = false, onClick = { joining = true }) { Text("Open a link") }
                }
            }
            if (lists.isEmpty()) item { EmptyState(L.drawable.lucide_ic_users, "Nothing shared yet", "Make a playlist and send its link. Everyone who has it can add songs.") }
            items(lists, key = { it.code }) { l ->
                ListRow(l.name, songCount(l.songs.size), l.songs.firstOrNull { it.art.isNotEmpty() }?.art?.let(Uri::parse), fallback = L.drawable.lucide_ic_users) { actions.sharedList(l.code) }
            }
        }
    }
    if (making) NewList(vm, { making = false }) { name -> scope.launch { trying(context) { actions.sharedList(vm.c.sharedLists.make(name, emptyList()).code) }; making = false } }
    if (joining) TextInputDialog("Open a shared playlist", "", "Open", { joining = false }) { text ->
        val c = Together.code(text, 12)
        if (c == null) Island.say(context, "That isn't a shared playlist's link") else { joining = false; actions.sharedList(c) }
    }
}

/** Names a new shared playlist, and you, the first time. */
@Composable
fun NewList(vm: MainViewModel, onDismiss: () -> Unit, initial: String = "", onMake: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    var me by remember { mutableStateOf(vm.c.sharedLists.me) }
    var busy by remember { mutableStateOf(false) }
    AppDialog(
        onDismissRequest = onDismiss, title = { Text("Share a playlist") },
        text = {
            Column {
                Field(name, "Its name") { name = it.take(80) }
                Spacer(Modifier.height(10.dp))
                Field(me, "Your name, shown beside songs you add") { me = it.take(30) }
            }
        },
        confirmButton = { AppButton(small = true, enabled = name.isNotBlank() && !busy, onClick = { busy = true; vm.c.sharedLists.me = me; onMake(name.trim()) }) { Text("Make it") } },
        dismissButton = { AppButton(small = true, solid = false, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** One shared playlist: it looks for changes every few seconds while it's open. */
@Composable
fun SharedListScreen(vm: MainViewModel, actions: UiActions, code: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lists by vm.c.sharedLists.lists.collectAsStateWithLifecycle()
    val l = lists.firstOrNull { it.code == code }
    var problem by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    // Taken off this phone: stop asking, or the next look would bring it back.
    LaunchedEffect(code, gone) {
        while (!gone) {
            try { vm.c.sharedLists.open(code); problem = null } catch (e: CloudException) { problem = e.message; if (e.gone) return@LaunchedEffect }
            delay(10_000)
        }
    }
    fun play(at: Int) = scope.launch {
        if (l == null || starting) return@launch
        starting = true
        val order = l.songs.drop(at)
        // The first one plays as soon as it's found, and the rest join behind it.
        val first = order.withIndex().firstNotNullOfOrNull { (i, s) -> vm.findShared(s)?.let { i to it } }
        starting = false
        if (first == null) { Island.say(context, "Couldn't find these songs right now"); return@launch }
        vm.playTracks(listOf(first.second))
        val rest = vm.findAllShared(order.drop(first.first + 1))
        if (vm.player.value.mediaId == first.second.key) vm.c.playerConnection.addItems(rest.map { it.mediaItem() }, byYou = false)
    }

    Column(Modifier.fillMaxSize()) {
        AmbientHeader(vm, actions, l?.name ?: "Shared playlist", onBack = { actions.back() })
        if (l == null) {
            if (problem != null) EmptyState(L.drawable.lucide_ic_users, "Can't open it", problem!!) else CircularProgressIndicator(Modifier.padding(40.dp).align(Alignment.CenterHorizontally))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppButton(enabled = l.songs.isNotEmpty() && !starting, onClick = { play(0) }) { Text(if (starting) "Finding…" else "Play") }
                    AppButton(solid = false, onClick = { adding = true }) { Text("Add songs") }
                    Spacer(Modifier.weight(1f))
                    IconButton({ shareText(context, "Add songs to “${l.name}” on Radioly: ${Cloud.SITE}/l/${l.code}") }) { LIcon(L.drawable.lucide_ic_share_2, "Send the link", size = 20.dp) }
                    IconButton({ renaming = true }) { LIcon(L.drawable.lucide_ic_pencil, "Rename", size = 20.dp) }
                    IconButton({ gone = true; vm.c.sharedLists.forget(code); actions.back() }) { LIcon(L.drawable.lucide_ic_trash_2, "Take off this phone", size = 20.dp) }
                }
            }
            if (problem != null) item { Text(problem!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            if (l.songs.isEmpty()) item { EmptyState(L.drawable.lucide_ic_music, "No songs yet", "Add some, then send the link to your friends.") }
            itemsIndexed(l.songs, key = { _, s -> s.key }) { i, s ->
                Row(Modifier.animateItem().fillMaxWidth().clickable { play(i) }.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(s.art.takeIf { it.isNotEmpty() }?.let(Uri::parse), Modifier.size(48.dp), RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOf(s.artist, if (s.by.isBlank()) "" else "added by ${s.by}").filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton({ scope.launch { trying(context) { vm.c.sharedLists.remove(code, s.key) } } }) { LIcon(L.drawable.lucide_ic_x, "Remove ${s.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp) }
                }
            }
        }
    }
    if (adding && l != null) AddToShared(vm, l) { adding = false }
    if (renaming && l != null) TextInputDialog("Rename for everyone", l.name, "Save", { renaming = false }) { n -> renaming = false; scope.launch { trying(context) { vm.c.sharedLists.rename(code, n) } } }
}

/** Search your phone, and online where there is one, and add as you go. */
@Composable
private fun AddToShared(vm: MainViewModel, l: SharedList, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val songs by vm.songs.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(emptySet<String>()) }
    val results by produceState(emptyList<Track>(), query, songs) {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) { value = emptyList(); return@produceState }
        val mine = songs.filter { s -> "${s.title} ${s.artist}".lowercase().let { t -> words.all { it in t } } }.take(8).map { Track.Local(it) }
        value = mine
        if (!com.sonora.player.BuildConfig.YOUTUBE) return@produceState
        delay(350)
        value = mine + try { vm.yt.search(query.trim(), com.sonora.player.youtube.YtSearchFilter.SONGS).allSongs.take(20).map { Track.Online(it) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    fun add(id: String, s: SharedSong) { sent = sent + id; scope.launch { if (!trying(context) { vm.c.sharedLists.add(l.code, listOf(s)) }) sent = sent - id } }
    AppDialog(
        onDismissRequest = onDone, title = { Text("Add songs") },
        text = {
            Column(Modifier.height(380.dp)) {
                Field(query, "Song or artist") { query = it }
                LazyColumn(Modifier.padding(top = 8.dp)) {
                    if (query.isBlank() && player.hasMedia && player.title.isNotBlank()) item {
                        AddRow("Playing now: ${player.title}", player.artist, player.artUri, "now" + player.mediaId in sent) {
                            add("now" + player.mediaId, SharedSong.of(player.mediaId, player.title, player.artist, player.artUri, player.durationMs))
                        }
                    }
                    items(results.distinctBy { it.key }, key = { it.key }) { t -> AddRow(t.title, t.artist, t.art, t.key in sent) { add(t.key, SharedSong.of(t)) } }
                }
            }
        },
        confirmButton = { AppButton(small = true, onClick = onDone) { Text("Done") } },
    )
}

@Composable
private fun AddRow(title: String, artist: String, art: Uri?, done: Boolean, onAdd: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(enabled = !done, onClickLabel = "Add", onClick = onAdd).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Artwork(art, Modifier.size(42.dp), RoundedCornerShape(7.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LIcon(if (done) L.drawable.lucide_ic_check else L.drawable.lucide_ic_plus, if (done) "Added" else null, size = 20.dp)
    }

// ================================================================== a public profile

/** Your page at radioly.in/u/name: nothing is there until you put it up, and it only changes when you say so. */
@Composable
fun ProfileScreen(vm: MainViewModel, actions: UiActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = vm.c.sharedLists
    var up by remember { mutableStateOf(s.handle) }
    var handle by remember { mutableStateOf(s.handle.orEmpty()) }
    var name by remember { mutableStateOf(s.profileName) }
    var busy by remember { mutableStateOf(false) }
    val feed by vm.feed.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadFeed() }
    val p = feed.profile
    val songs = remember(p) { p.topTracks.distinctBy { it.mediaId }.take(10).map { SharedSong.of(it.mediaId, it.title, it.artist, it.artUri?.let(Uri::parse), it.durationMs) } }
    val artists = remember(p) { p.topArtists.take(10).map { a -> a.name to p.artistSeeds[a.name]?.artUri?.takeIf { it.startsWith("https://") }.orEmpty() } }
    val ok = Regex("[a-z0-9_]{3,20}").matches(handle)

    Column(Modifier.fillMaxSize()) {
        AmbientHeader(vm, actions, "Public profile", onBack = { actions.back() })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottomBarSpace())) {
            item {
                Text(
                    if (up == null) "A page on radioly.in with your top artists and songs, for anyone you send it to. It's made only when you publish it, and shows just what's below."
                    else "Your page is at radioly.in/u/$up. It stays as it is until you publish again.",
                    style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 16.dp),
                )
                Field(name, "Name") { name = it.take(40) }
                Spacer(Modifier.height(10.dp))
                Field(handle, "Address: radioly.in/u/…") { t -> handle = t.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20) }
                Row(Modifier.padding(top = 16.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton(enabled = ok && !busy && (songs.isNotEmpty() || artists.isNotEmpty()), onClick = {
                        scope.launch { busy = true; if (trying(context) { s.publish(handle, name.trim(), songs, artists) }) { up = s.handle; Island.say(context, "Published") }; busy = false }
                    }) { Text(if (up == null) "Publish" else "Publish again") }
                    if (up != null) {
                        AppButton(solid = false, onClick = { shareText(context, "${Cloud.SITE}/u/$up") }) { Text("Send") }
                        AppButton(solid = false, enabled = !busy, onClick = {
                            scope.launch { busy = true; if (trying(context) { s.unpublish() }) { up = null; Island.say(context, "Your page is gone") }; busy = false }
                        }) { Text("Take down") }
                    }
                }
            }
            if (songs.isEmpty() && artists.isEmpty()) item { EmptyState(L.drawable.lucide_ic_user_round, "Nothing to show yet", "Listen for a while, and your top artists and songs appear here.") }
            if (artists.isNotEmpty()) item { Text("Top artists", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp)) }
            items(artists) { Text(it.first, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 5.dp)) }
            if (songs.isNotEmpty()) item { Text("Top songs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp, bottom = 6.dp)) }
            items(songs) { Text(listOf(it.title, it.artist).filter { t -> t.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 5.dp)) }
        }
    }
}
