package com.sonora.player.ui.tv

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.sonora.player.BuildConfig
import com.sonora.player.container
import com.sonora.player.data.Track
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.BlurredArt
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.theme.SonoraTheme
import com.sonora.player.youtube.YtSearchFilter
import com.sonora.player.youtube.hiResThumb
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

/** Radioly on a television: the same music and the same player, laid out for a remote and a sofa. */
class TvActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels { viewModelFactory { initializer { MainViewModel(container) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        container.playerConnection.attach(this)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            // A television is dark, whatever the phone's setting is.
            SonoraTheme(settings.copy(themeMode = com.sonora.player.data.ThemeMode.DARK)) { TvApp(vm) }
        }
    }

    override fun onDestroy() {
        container.playerConnection.detach(this)
        super.onDestroy()
    }

    /** The remote's own media buttons work on every screen. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val conn = container.playerConnection
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> conn.togglePlay()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (!conn.state.value.isPlaying) conn.togglePlay()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> conn.pause()
            KeyEvent.KEYCODE_MEDIA_NEXT -> conn.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> conn.previous()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }
}

private val Page = Color(0xFF0B0B0D)
private val Dim = Color.White.copy(alpha = 0.62f)
/** Televisions cut the picture's edges off: nothing that matters goes closer than this. */
private val Side = 48.dp

private enum class TvPage { HOME, SEARCH, PLAYER }

@Composable
private fun TvApp(vm: MainViewModel) {
    var page by rememberSaveable { mutableStateOf(TvPage.HOME) }
    // For music on the television itself, or on a drive plugged into it. Everything online works without it.
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshLibrary() }
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        vm.loadFeed()
        if (!asked) {
            asked = true
            ask.launch(
                if (Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.READ_MEDIA_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
                else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE),
            )
        }
    }
    BackHandler(page != TvPage.HOME) { page = TvPage.HOME }
    Box(Modifier.fillMaxSize().background(Page)) {
        when (page) {
            TvPage.HOME -> TvHome(vm, { page = TvPage.SEARCH }) { page = TvPage.PLAYER }
            TvPage.SEARCH -> TvSearch(vm) { page = TvPage.PLAYER }
            TvPage.PLAYER -> TvPlayer(vm)
        }
    }
}

/** Something the remote can land on: it grows and gets a white edge, so where you are is clear from across the room. */
@Composable
private fun Focusable(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp), content: @Composable (Boolean) -> Unit) {
    var on by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (on) 1.08f else 1f, label = "focus")
    Box(
        modifier.graphicsLayer { scaleX = scale; scaleY = scale }.onFocusChanged { on = it.isFocused }
            .then(if (on) Modifier.border(BorderStroke(3.dp, Color.White), shape) else Modifier).clip(shape)
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content(on) }
}

@Composable
private fun Card(title: String, sub: String, art: Uri?, size: Dp = 150.dp, modifier: Modifier = Modifier, @DrawableRes fallback: Int = L.drawable.lucide_ic_music, onClick: () -> Unit) {
    Column(Modifier.width(size)) {
        Focusable(title, onClick, modifier) { Artwork(art, Modifier.size(size), RoundedCornerShape(12.dp), fallback) }
        Spacer(Modifier.height(12.dp))
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (sub.isNotBlank()) Text(sub, color = Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Shelf(title: String, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    // The whole row comes into view with its heading and the names under the covers, not just the cover you're on.
    val row = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var here by remember { mutableStateOf(false) }
    LaunchedEffect(here) { if (here) { delay(60); row.bringIntoView() } }
    Column(Modifier.bringIntoViewRequester(row).onFocusChanged { here = it.hasFocus }.padding(top = 20.dp, bottom = 12.dp)) {
        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = Side))
        // The padding leaves room for the focused card to grow.
        LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(horizontal = Side, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), content = content)
    }
}

@Composable
private fun RoundButton(@DrawableRes icon: Int, label: String, size: Dp = 52.dp, modifier: Modifier = Modifier, main: Boolean = false, onClick: () -> Unit) =
    Focusable(label, onClick, modifier, CircleShape) { on ->
        val lit = on || main
        Box(Modifier.size(size).background(if (lit) Color.White else Color.White.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            LIcon(icon, label, tint = if (lit) Color.Black else Color.White, size = size * 0.44f)
        }
    }

@Composable
private fun TvHome(vm: MainViewModel, onSearch: () -> Unit, onPlayer: () -> Unit) {
    val player by vm.player.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val albums by vm.albums.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val saved by vm.c.savedLists.lists.collectAsStateWithLifecycle()
    val stations by vm.c.radio.favorites.collectAsStateWithLifecycle()
    val songs by vm.songs.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { first.requestFocus() } }
    fun play(tracks: List<Track>, at: Int = 0) { vm.playTracks(tracks, at); onPlayer() }
    val top by androidx.compose.runtime.produceState(emptyList<com.sonora.player.data.Station>()) {
        value = runCatching { vm.c.radio.top(java.util.Locale.getDefault().country) }.getOrDefault(emptyList()).take(20)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 32.dp, bottom = 32.dp)) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(horizontal = Side), verticalAlignment = Alignment.CenterVertically) {
                Text("Radioly", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                if (player.hasMedia) Focusable("Open the player", onPlayer, shape = RoundedCornerShape(50)) { on ->
                    Row(Modifier.background(Color.White.copy(alpha = if (on) 0.22f else 0.10f)).padding(start = 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(player.artUri, Modifier.size(40.dp), CircleShape)
                        Text(player.title, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp).width(180.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                RoundButton(L.drawable.lucide_ic_search, "Search", modifier = Modifier.focusRequester(first), onClick = onSearch)
                if (songs.isNotEmpty()) { Spacer(Modifier.width(14.dp)); RoundButton(L.drawable.lucide_ic_shuffle, "Shuffle all your songs") { vm.shuffleAll(); onPlayer() } }
            }
        }
        if (feed.recent.isNotEmpty()) item(key = "recent") {
            Shelf("Recently played") { itemsIndexed(feed.recent.take(20), key = { _, t -> t.key }) { i, t -> Card(t.title, t.artist, t.art) { play(feed.recent, i) } } }
        }
        val mixes = listOfNotNull(feed.because, feed.discover) + feed.dailyMixes
        if (mixes.isNotEmpty()) item(key = "mixes") {
            Shelf("Made for you") { items(mixes, key = { it.id }) { m -> Card(m.title, m.subtitle, m.covers.firstOrNull()) { play(m.tracks) } } }
        }
        if (saved.isNotEmpty()) item(key = "saved") {
            Shelf("Saved") { items(saved, key = { it.id }) { l -> Card(l.title, "${l.songs.size} songs", l.art?.let { Uri.parse(hiResThumb(it, 400) ?: it) }, fallback = L.drawable.lucide_ic_list_music) { play(l.songs.map { Track.Online(it) }) } } }
        }
        if (playlists.any { it.songCount > 0 }) item(key = "playlists") {
            Shelf("Playlists") {
                items(playlists.filter { it.songCount > 0 }, key = { it.id }) { p ->
                    Card(p.name, "${p.songCount} songs", null, fallback = L.drawable.lucide_ic_list_music) { scope.launch { play(vm.playlistEntries(p.id).first().map { Track.Local(it.second) }) } }
                }
            }
        }
        if (albums.isNotEmpty()) item(key = "albums") {
            Shelf("Albums") { items(albums.sortedByDescending { it.dateAddedSec }.take(60), key = { it.id }) { a -> Card(a.title, a.artist, a.artUri, fallback = L.drawable.lucide_ic_disc_3) { play(a.songs.map { Track.Local(it) }) } } }
        }
        val radio = (stations + top).distinctBy { it.uuid }
        if (radio.isNotEmpty()) item(key = "radio") {
            Shelf("Radio") { itemsIndexed(radio, key = { _, s -> s.uuid }) { i, s -> Card(s.name, s.country.orEmpty(), s.favicon?.let(Uri::parse), fallback = L.drawable.lucide_ic_radio) { vm.playStations(radio, i); onPlayer() } } }
        }
    }
}

@Composable
private fun TvSearch(vm: MainViewModel, onPlayer: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var asked by rememberSaveable { mutableStateOf("") }
    val songs by vm.songs.collectAsStateWithLifecycle()
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { field.requestFocus() } }
    // Null while looking.
    val found by produceState<List<Track>?>(emptyList(), asked, songs) {
        val words = asked.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) { value = emptyList(); return@produceState }
        value = null
        val mine = songs.filter { s -> "${s.title} ${s.artist} ${s.album}".lowercase().let { t -> words.all { it in t } } }.take(20).map { Track.Local(it) }
        // Your own songs are there at once; the online ones join them.
        if (mine.isNotEmpty()) value = mine
        value = mine + if (!BuildConfig.YOUTUBE) emptyList() else try { vm.yt.search(asked, YtSearchFilter.SONGS).allSongs.take(30).map { Track.Online(it) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    Column(Modifier.fillMaxSize().padding(top = 32.dp)) {
        val style = TextStyle(color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        var on by remember { mutableStateOf(false) }
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        // The remote lands on the first result of each new search.
        val firstRow = remember { FocusRequester() }
        var landed by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(found) { if (asked != landed && !found.isNullOrEmpty()) { landed = asked; delay(80); runCatching { firstRow.requestFocus() } } }
        BasicTextField(
            query, { query = it }, Modifier.padding(horizontal = Side).fillMaxWidth().focusRequester(field).onFocusChanged { on = it.isFocused }, textStyle = style, singleLine = true, cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { asked = query.trim(); keyboard?.hide() }),
            decorationBox = { inner ->
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.10f)).then(if (on) Modifier.border(3.dp, Color.White, RoundedCornerShape(14.dp)) else Modifier).padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LIcon(L.drawable.lucide_ic_search, null, tint = Dim, size = 24.dp)
                    Box(Modifier.padding(start = 14.dp).weight(1f)) { if (query.isEmpty()) Text("Song or artist", style = style.copy(color = Dim)); inner() }
                }
            },
        )
        val list = found
        if (list == null || asked.isNotEmpty() && list.isEmpty()) Text(if (list == null) "Looking…" else "Nothing found", color = Dim, fontSize = 18.sp, modifier = Modifier.padding(horizontal = Side, vertical = 24.dp))
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = Side, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(list.distinctBy { it.key }, key = { _, t -> t.key }) { i, t ->
                var here by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(firstRow) else Modifier).onFocusChanged { here = it.isFocused }.clip(RoundedCornerShape(12.dp)).background(if (here) Color.White else Color.Transparent)
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { vm.playTracks(list.distinctBy { it.key }, i); onPlayer() }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(t.art, Modifier.size(56.dp), RoundedCornerShape(8.dp))
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(t.title, color = if (here) Color.Black else Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artist, color = if (here) Color.Black.copy(alpha = 0.65f) else Dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The song on the left, its words on the right, and the controls along the bottom. */
@Composable
private fun TvPlayer(vm: MainViewModel) {
    val s by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    var pos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { pos = conn.positionMs; delay(200) } }
    val version by vm.c.lyrics.version.collectAsStateWithLifecycle()
    val lyrics by produceState<com.sonora.player.lyrics.Lyrics?>(null, s.mediaId, s.durationMs > 0, version) {
        value = null
        value = vm.nowPlayingAsSong()?.let { runCatching { vm.c.lyrics.load(it) }.getOrNull() }
    }
    val play = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { play.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        BlurredArt(s.artUri, Modifier.fillMaxSize(), alpha = 0.55f)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        Column(Modifier.fillMaxSize().padding(horizontal = Side, vertical = 32.dp)) {
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val words = lyrics?.takeIf { l -> l.lines.any { it.text.isNotBlank() } }
                Column(Modifier.weight(1f)) {
                    Artwork(s.artUri, Modifier.size(230.dp), RoundedCornerShape(16.dp))
                    Spacer(Modifier.height(18.dp))
                    Text(s.title.ifBlank { "Nothing playing" }, color = Color.White, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(s.artist, color = Dim, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (words != null) TvLyrics(words, pos, Modifier.weight(1.2f).fillMaxHeight().padding(start = 40.dp))
            }
            Spacer(Modifier.height(18.dp))
            if (s.durationMs > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(clock(pos), color = Dim, fontSize = 14.sp, modifier = Modifier.width(56.dp))
                Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((pos.toFloat() / s.durationMs).coerceIn(0f, 1f)).background(Color.White))
                }
                Text(clock(s.durationMs), color = Dim, fontSize = 14.sp, modifier = Modifier.padding(start = 14.dp))
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(L.drawable.lucide_ic_skip_back, "Previous") { conn.previous() }
                if (s.durationMs > 0) RoundButton(L.drawable.lucide_ic_rewind, "Back 10 seconds") { conn.seekTo((conn.positionMs - 10_000).coerceAtLeast(0)) }
                RoundButton(if (s.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, if (s.isPlaying) "Pause" else "Play", 64.dp, Modifier.focusRequester(play), main = true) { conn.togglePlay() }
                if (s.durationMs > 0) RoundButton(L.drawable.lucide_ic_fast_forward, "Forward 10 seconds") { conn.seekTo((conn.positionMs + 10_000).coerceAtMost(s.durationMs)) }
                RoundButton(L.drawable.lucide_ic_skip_forward, "Next") { conn.next() }
                Spacer(Modifier.width(12.dp))
                RoundButton(if (s.shuffle) L.drawable.lucide_ic_list_ordered else L.drawable.lucide_ic_shuffle, if (s.shuffle) "Play in order" else "Shuffle") { conn.toggleShuffle() }
                val liked = com.sonora.player.youtube.YtIds.statsId(s.mediaId) in favorites
                RoundButton(if (liked) L.drawable.lucide_ic_heart_off else L.drawable.lucide_ic_heart, if (liked) "Unlike" else "Like") { conn.toggleFavorite() }
            }
        }
    }
}

@Composable
private fun TvLyrics(l: com.sonora.player.lyrics.Lyrics, pos: Long, modifier: Modifier) {
    val at = l.indexAt(pos)
    val list = rememberLazyListState()
    var shown by remember(l) { mutableIntStateOf(-1) }
    LaunchedEffect(at, l) { if (at != shown) { shown = at; list.animateScrollToItem((at - 2).coerceAtLeast(0)) } }
    // Nothing here to land on: the remote goes from button to button, not line to line.
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), userScrollEnabled = false) {
        itemsIndexed(l.lines) { i, line ->
            Text(line.text, color = Color.White.copy(alpha = if (!l.synced) 0.85f else if (i == at) 1f else 0.38f), fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
