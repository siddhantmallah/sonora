package com.sonora.player.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.Load
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.youtube.YtCard
import com.sonora.player.ui.youtube.YtSongRow
import com.sonora.player.youtube.YtBrowse
import com.sonora.player.youtube.YtCollection
import com.sonora.player.youtube.YtKind
import com.sonora.player.youtube.YtSearchFilter
import com.sonora.player.youtube.YtSong
import com.sonora.player.youtube.hiResThumb
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/*
 * The Library with no music on the phone (YouTube builds): instead of four empty tabs, Songs, Albums, Artists and
 * Genres show YouTube Music. Signed in, that's your own YouTube Music library (liked songs, saved albums, artists
 * you follow); otherwise what's popular where you are. As soon as songs appear on the phone, the tabs go back to them.
 */

/** True once the phone's library has loaded and turned out empty, in a build with YouTube Music. */
@Composable
fun rememberNoLocalMusic(vm: MainViewModel): Boolean {
    if (!com.sonora.player.BuildConfig.YOUTUBE) return false
    val loaded by vm.c.library.loaded.collectAsStateWithLifecycle()
    val songs by vm.c.library.songs.collectAsStateWithLifecycle()
    return loaded && songs.isEmpty()
}

private val country: String get() = java.util.Locale.getDefault().country.ifBlank { "US" }
private val countryName: String get() = java.util.Locale.getDefault().displayCountry.ifBlank { "the world" }

/** Loads [block] once per [key]; retried when the key changes (e.g. signing in). */
@Composable
private fun <T> rememberOnline(key: Any?, block: suspend () -> T): Load<T> {
    var state by remember(key) { mutableStateOf<Load<T>>(Load.Loading) }
    LaunchedEffect(key) {
        state = try {
            Load.Ready(block())
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Error(e.message ?: "Couldn't reach YouTube Music")
        }
    }
    return state
}

@Composable
private fun <T> OnlineLoad(state: Load<T>, empty: (T) -> Boolean, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Loading -> Box(Modifier.fillMaxSize().padding(top = 80.dp), contentAlignment = Alignment.TopCenter) {
            CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
        }
        is Load.Error -> EmptyState(
            L.drawable.lucide_ic_wifi_off, "No music on this phone yet",
            "Songs you add show up here. YouTube Music couldn't be reached right now.",
        )
        is Load.Ready -> if (empty(state.data)) EmptyState(L.drawable.lucide_ic_music, "No music on this phone yet", "Songs you add show up here.")
            else content(state.data)
    }
}

private fun thumbs(urls: List<String?>): List<Uri> = urls.mapNotNull { hiResThumb(it, 400)?.let(Uri::parse) }

private val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

@Composable
fun OnlineSongsTab(vm: MainViewModel, actions: UiActions) {
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val state = rememberOnline(signedIn) {
        val liked = if (signedIn) runCatching { vm.yt.browse(YtBrowse.LIKED_SONGS).allSongs }.getOrDefault(emptyList()) else emptyList()
        if (liked.isNotEmpty()) true to liked else false to vm.yt.topSongs(country, 50)
    }
    OnlineLoad(state, { it.second.isEmpty() }) { (mine, songs) ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item(key = "hero") {
                TabHero(
                    arts = thumbs(songs.take(12).map { it.thumbnail }),
                    label = "YouTube Music", labelIcon = L.drawable.lucide_ic_globe, big = "${songs.size}", unit = if (songs.size == 1) "song" else "songs",
                    line = if (mine) "Your liked songs · nothing on this phone yet" else "Top songs in $countryName · nothing on this phone yet",
                    primary = "Shuffle" to { vm.playYt(songs, shuffle = true) }, primaryIcon = L.drawable.lucide_ic_shuffle,
                    secondary = "Play" to { vm.playYt(songs) }, secondaryIcon = L.drawable.lucide_ic_play,
                )
            }
            item(key = "h") {
                Text(
                    if (mine) "Liked on YouTube Music" else "Popular in $countryName", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp),
                )
            }
            itemsIndexed(songs, key = { i, s -> "o$i-${s.videoId}" }) { i, s -> YtSongRow(s, vm, actions) { vm.playYt(songs, i) } }
        }
    }
}

@Composable
private fun OnlineCollectionsGrid(
    vm: MainViewModel, actions: UiActions, items: List<YtCollection>, unit: String, line: String, header: String,
    minSize: androidx.compose.ui.unit.Dp,
    /** Rows between the hero and the grid (the artists you like, on the Artists tab). */
    top: (androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit)? = null,
) {
    LazyVerticalGrid(
        GridCells.Adaptive(minSize),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = full) {
            TabHero(
                arts = thumbs(items.take(6).map { it.thumbnail }), label = "YouTube Music", labelIcon = L.drawable.lucide_ic_globe, big = "${items.size}",
                unit = unit, line = line,
                primary = "Open ${items.first().title}" to { actions.yt(items.first().browseId) }, primaryIcon = L.drawable.lucide_ic_play,
                inset = 0.dp,
            )
        }
        top?.invoke(this)
        item(key = "h", span = full) { Text(header, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
        items(items, key = { it.browseId }) { YtCard(it, vm, actions, fill = true) }
    }
}

@Composable
fun OnlineAlbumsTab(vm: MainViewModel, actions: UiActions) {
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val state = rememberOnline(signedIn) {
        fun albums(p: com.sonora.player.youtube.YtPage) =
            p.shelves.flatMap { it.items }.filterIsInstance<YtCollection>().filter { it.kind == YtKind.ALBUM }.distinctBy { it.browseId }
        val saved = if (signedIn) runCatching { albums(vm.yt.browse(YtBrowse.LIBRARY_ALBUMS)) }.getOrDefault(emptyList()) else emptyList()
        if (saved.isNotEmpty()) true to saved else false to albums(vm.yt.browse(YtBrowse.EXPLORE))
    }
    OnlineLoad(state, { it.second.isEmpty() }) { (mine, albums) ->
        OnlineCollectionsGrid(
            vm, actions, albums, if (albums.size == 1) "album" else "albums",
            if (mine) "Saved in YouTube Music · nothing on this phone yet" else "New releases · nothing on this phone yet",
            if (mine) "Your albums on YouTube Music" else "New albums & singles", 150.dp,
        )
    }
}

@Composable
fun OnlineArtistsTab(vm: MainViewModel, actions: UiActions) {
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val state = rememberOnline(signedIn) {
        fun artists(p: com.sonora.player.youtube.YtPage) =
            p.shelves.flatMap { it.items }.filterIsInstance<YtCollection>().filter { it.kind == YtKind.ARTIST }.distinctBy { it.browseId }
        val followed = if (signedIn) runCatching { artists(vm.yt.browse(YtBrowse.LIBRARY_ARTISTS)) }.getOrDefault(emptyList()) else emptyList()
        if (followed.isNotEmpty()) true to followed else false to artists(vm.yt.browse(YtBrowse.CHARTS))
    }
    val liked by vm.likedArtists.collectAsStateWithLifecycle()
    OnlineLoad(state, { it.second.isEmpty() }) { (mine, artists) ->
        OnlineCollectionsGrid(
            vm, actions, artists, if (artists.size == 1) "artist" else "artists",
            if (mine) "In your YouTube Music library · nothing on this phone yet" else "Top artists right now · nothing on this phone yet",
            if (mine) "Your artists on YouTube Music" else "Top artists", 104.dp,
            top = if (liked.isEmpty()) null else ({
                item(key = "liked-h", span = full) { Text("Artists you like", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
                item(key = "liked", span = full) { LikedArtistsRow(vm, actions, PaddingValues(0.dp)) }
            }),
        )
    }
}

/** Genres to explore online: a name and what to look for. */
private val onlineGenres = listOf(
    "Pop" to "pop hits", "Hip-hop" to "hip hop hits", "Bollywood" to "bollywood hits", "Punjabi" to "punjabi hits",
    "Rock" to "rock classics", "Indie" to "indie hits", "EDM" to "edm hits", "R&B" to "r&b hits",
    "Lo-fi" to "lofi beats", "Jazz" to "jazz classics", "Classical" to "classical essentials", "Devotional" to "devotional songs",
    "K-pop" to "k-pop hits", "Latin" to "latin hits", "Ghazals" to "ghazals", "Sufi" to "sufi songs",
)

@Composable
fun OnlineGenresTab(vm: MainViewModel, actions: UiActions) {
    // Each genre's best playlist (its cover and where it opens), filled in as they arrive.
    val lists = remember { mutableStateMapOf<String, YtCollection>() }
    LaunchedEffect(Unit) {
        val gate = Semaphore(4)
        coroutineScope {
            onlineGenres.filter { it.first !in lists }.map { (name, query) ->
                async {
                    gate.withPermit {
                        runCatching { vm.yt.search("$query playlist", YtSearchFilter.PLAYLISTS) }.getOrNull()
                            ?.shelves?.flatMap { it.items }?.filterIsInstance<YtCollection>()?.firstOrNull()
                            ?.let { lists[name] = it }
                    }
                }
            }.awaitAll()
        }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = full) {
            val first = lists[onlineGenres.first().first]
            TabHero(
                arts = thumbs(onlineGenres.mapNotNull { lists[it.first]?.thumbnail }), label = "YouTube Music", labelIcon = L.drawable.lucide_ic_globe,
                big = "${onlineGenres.size}", unit = "genres", line = "To explore · nothing on this phone yet",
                primary = "Play ${onlineGenres.first().first}" to { first?.let { actions.yt(it.browseId) } }, primaryIcon = L.drawable.lucide_ic_tags,
                inset = 0.dp,
            )
        }
        item(key = "h", span = full) { Text("Genres to explore", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
        items(onlineGenres, key = { it.first }) { (name, _) ->
            val list = lists[name]
            val base = genreTint(name)
            Box(
                Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(base, base.copy(alpha = 0.7f))))
                    .clickable(enabled = list != null, onClickLabel = "Open $name") { list?.let { actions.yt(it.browseId) } },
            ) {
                Text(
                    name, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(14.dp),
                )
                if (list?.thumbnail != null) Artwork(
                    hiResThumb(list.thumbnail, 226)?.let(Uri::parse),
                    Modifier.align(Alignment.BottomEnd).padding(10.dp).size(54.dp), RoundedCornerShape(10.dp),
                )
            }
        }
    }
}

private fun genreTint(name: String): Color {
    val palette = listOf(0xFF7C3AED, 0xFFB4235A, 0xFF0E7C86, 0xFF2B4FD8, 0xFFC2410C, 0xFF15803D, 0xFF9D174D, 0xFF4338CA)
    return Color(palette[(name.hashCode() and 0x7fffffff) % palette.size])
}
