package com.sonora.player.ui.youtube

import com.sonora.player.ui.fluid.sharedCover
import com.sonora.player.ui.fluid.flowing
import com.sonora.player.ui.fluid.liquidPress
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.formatDuration
import com.sonora.player.ui.Load
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.MenuItem
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.screens.DetailTopBar
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.InnerTube
import com.sonora.player.youtube.YouTubeAuth
import com.sonora.player.youtube.YtBrowse
import com.sonora.player.youtube.YtCollection
import com.sonora.player.youtube.YtItem
import com.sonora.player.youtube.YtKind
import com.sonora.player.youtube.YtPage
import com.sonora.player.youtube.YtShelf
import com.sonora.player.youtube.YtSong
import com.sonora.player.youtube.hiResThumb
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

// ------------------------------------------------------------------ YouTube tab

@Composable
fun YouTubeScreen(vm: MainViewModel, actions: UiActions) {
    val home by vm.ytHome.collectAsStateWithLifecycle()
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val account by vm.ytAccount.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadYtHome() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    com.sonora.player.ui.components.LiveHeading("YouTube Music", MaterialTheme.typography.headlineMedium, rest = 5f)
                    Text(
                        if (signedIn) "Signed in as ${account?.name ?: "your account"}" else "Browsing without an account",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = actions::searchYouTube) { LIcon(L.drawable.lucide_ic_search, "Search YouTube Music") }
                if (signedIn) {
                    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = actions::settings)) {
                        Artwork(account?.photo?.let(Uri::parse), Modifier.fillMaxSize(), CircleShape, L.drawable.lucide_ic_circle_user)
                    }
                } else {
                    com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = actions::ytLogin) { Text("Sign in") }
                }
            }
        }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (signedIn) {
                    item { Chip("Liked songs", L.drawable.lucide_ic_heart) { actions.yt(YtBrowse.LIKED_SONGS) } }
                    item { Chip("Playlists", L.drawable.lucide_ic_list_music) { actions.yt(YtBrowse.LIBRARY_PLAYLISTS) } }
                    item { Chip("Albums", L.drawable.lucide_ic_disc_3) { actions.yt(YtBrowse.LIBRARY_ALBUMS) } }
                    item { Chip("Artists", L.drawable.lucide_ic_mic_vocal) { actions.yt(YtBrowse.LIBRARY_ARTISTS) } }
                    item { Chip("History", L.drawable.lucide_ic_history) { actions.yt(YtBrowse.HISTORY) } }
                }
                item { Chip("Charts", L.drawable.lucide_ic_trending_up) { actions.yt(YtBrowse.CHARTS) } }
                item { Chip("Explore", L.drawable.lucide_ic_compass) { actions.yt(YtBrowse.EXPLORE) } }
            }
        }
        when (val h = home) {
            is Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            is Load.Error -> item {
                EmptyState(L.drawable.lucide_ic_wifi_off, "Couldn't load YouTube Music", h.message) {
                    com.sonora.player.ui.components.AppButton(onClick = { vm.loadYtHome(force = true) }) { Text("Try again") }
                }
            }
            is Load.Ready -> shelves(h.data.shelves, vm, actions, homeStyle = true)
        }
    }
}

@Composable
private fun Chip(label: String, icon: Int, onClick: () -> Unit) {
    com.sonora.player.ui.components.AppButton(onClick = onClick, small = true, solid = false) {
        LIcon(icon, null, size = 16.dp)
        androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

/** Renders a list of shelves: song shelves as a 4-row grid (home) or a vertical list, others as card rows. */
fun LazyListScope.shelves(shelves: List<YtShelf>, vm: MainViewModel, actions: UiActions, homeStyle: Boolean) {
    shelves.forEachIndexed { si, shelf ->
        if (shelf.title.isNotBlank()) {
            item(key = "h$si-${shelf.title}") {
                SectionHeader(shelf.title) {
                    shelf.moreBrowseId?.takeIf { it.isNotBlank() }?.let { id -> com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { actions.yt(id) }) { Text("More") } }
                }
            }
        }
        if (shelf.isSongList) {
            val songs = shelf.songs
            if (homeStyle && songs.size > 4) {
                item(key = "g$si") {
                    LazyHorizontalGrid(
                        GridCells.Fixed(4),
                        modifier = Modifier.fillMaxWidth().height(64.dp * 4),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        // Keyed by video: YouTube can list a song twice in one shelf, and a repeated key crashes the grid.
                        items(songs.distinctBy { it.videoId }, key = { it.videoId }) { s ->
                            YtSongRow(s, vm, actions, Modifier.width(320.dp)) { vm.startRadio(s) }
                        }
                    }
                }
            } else {
                itemsIndexed(songs, key = { i, s -> "s$si-$i-${s.videoId}" }) { i, s ->
                    YtSongRow(s, vm, actions) { vm.playYt(songs, i) }
                }
            }
        } else {
            item(key = "r$si") {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(shelf.items.distinctBy { it.key }, key = { it.key }) { it -> YtCard(it, vm, actions) }
                }
            }
        }
    }
}

@Composable
fun YtCard(item: YtItem, vm: MainViewModel, actions: UiActions, modifier: Modifier = Modifier, fill: Boolean = false) {
    val round = item is YtCollection && item.kind == YtKind.ARTIST
    val wide = item is YtSong && item.isVideo
    val width = if (wide) 220.dp else 150.dp
    val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
    Column(
        (if (fill) modifier else modifier.width(width)).flowing().liquidPress().clickable {
            when (item) {
                is YtSong -> vm.startRadio(item)
                is YtCollection -> actions.yt(item.browseId)
            }
        },
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Artwork(
            hiResThumb(item.thumbnail)?.let(Uri::parse),
            Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 1f)
                // Only the tab on screen: Home and Search are built side by side and can show the same album.
                .sharedCover((item as? YtCollection)?.browseId?.takeIf { tabActive }?.let { "yt:$it" }),
            if (round) CircleShape else RoundedCornerShape(12.dp),
            if (round) L.drawable.lucide_ic_mic_vocal else L.drawable.lucide_ic_disc_3,
        )
        Spacer(Modifier.height(6.dp))
        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        if (item.subtitle.isNotBlank()) {
            Text(
                item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One song's download, as a button: an arrow to save it for offline, a turning ring while it's on its way (tap to
 * cancel), a tick once it's on the phone. The tick does nothing when tapped: removing a download stays in the song's
 * menu, where a stray thumb can't do it. Draws nothing in builds without YouTube.
 */
@Composable
fun DownloadButton(song: YtSong, vm: MainViewModel, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 36.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, done: Color = MaterialTheme.colorScheme.primary) {
    if (!com.sonora.player.BuildConfig.YOUTUBE || YtIds.isSoundCloud(song.videoId)) return
    val states by vm.downloadStates.collectAsStateWithLifecycle()
    val icon = size * 0.52f
    when (states[song.videoId]) {
        com.sonora.player.playback.DlState.DONE -> Box(modifier.size(size), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_circle_check, "Downloaded", tint = done, size = icon)
        }
        com.sonora.player.playback.DlState.QUEUED, com.sonora.player.playback.DlState.DOWNLOADING ->
            Box(modifier.size(size).clip(CircleShape).clickable(onClickLabel = "Cancel download") { vm.downloads.cancel(song.videoId) }.then(Modifier.semantics { contentDescription = "Downloading" }), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(icon), color = done, strokeWidth = 2.dp)
                Box(Modifier.size(icon * 0.3f).background(done, RoundedCornerShape(1.5.dp)))
            }
        else -> Box(modifier.size(size).clip(CircleShape).clickable(onClickLabel = "Download") { vm.downloads.download(listOf(song)) }, contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_arrow_down_to_line, "Download", tint = tint, size = icon)
        }
    }
}

@Composable
fun YtSongRow(
    song: YtSong, vm: MainViewModel, actions: UiActions, modifier: Modifier = Modifier,
    /** Shown in big pale type instead of the cover (an artist's top songs); red while it plays. */
    number: Int? = null,
    /** Shown instead of the cover (an album's track numbers). */
    leading: (@Composable () -> Unit)? = null,
    /** The second line, instead of "artist • album"; blank for none. */
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val favorites = com.sonora.player.ui.components.LocalFavorites.current
    val isCurrent = com.sonora.player.ui.components.LocalNowPlayingId.current == song.mediaId
    val dlStates by vm.downloadStates.collectAsStateWithLifecycle()
    val dlState = dlStates[song.videoId]
    val downloaded = dlState == com.sonora.player.playback.DlState.DONE
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Row(
        modifier.fillMaxWidth().height(64.dp).flowing().liquidPress(0.98f).clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = hiResThumb(song.thumbnail, 226)?.let(Uri::parse)
        if (leading != null) leading()
        else if (number != null) Text(
            "$number", maxLines = 1, softWrap = false, modifier = Modifier.width(48.dp),
            color = if (isCurrent) Color(0xFFE5243B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
            style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Black, fontSize = 38.sp, lineHeight = 38.sp, letterSpacing = (-1.5).sp),
        )
        else if (isCurrent) com.sonora.player.ui.components.NowPlayingArtwork(art, Modifier.size(48.dp), RoundedCornerShape(8.dp))
        else Artwork(art, Modifier.size(48.dp), RoundedCornerShape(8.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                color = com.sonora.player.ui.components.trackTitleColor(isCurrent),
            )
            val second = subtitle ?: ((if (song.isVideo) "Video • " else "") + song.subtitle)
            val hearted = com.sonora.player.youtube.YtIds.statsId(song.mediaId) in favorites
            if (second.isNotBlank() || hearted) Row(verticalAlignment = Alignment.CenterVertically) {
                if (hearted) {
                    com.sonora.player.ui.components.SmallHeart()
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    second, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (song.durationSec > 0) {
            Spacer(Modifier.width(10.dp))
            Text(formatDuration(song.durationSec * 1000L), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(4.dp))
        DownloadButton(song, vm)
        Box {
            IconButton(onClick = { menu = true }) { LIcon(L.drawable.lucide_ic_ellipsis_vertical, "More", size = 20.dp) }
            com.sonora.player.ui.components.AppMenu(menu, { menu = false }) {
                MenuItem("Start radio", L.drawable.lucide_ic_radio) { menu = false; vm.startRadio(song) }
                MenuItem("Play next", L.drawable.lucide_ic_list_start) { menu = false; vm.playNextYt(song) }
                MenuItem("Add to queue", L.drawable.lucide_ic_list_end) { menu = false; vm.addToQueueYt(song) }
                val pending = vm.downloads.isPending(song.videoId)
                if (!YtIds.isSoundCloud(song.videoId)) MenuItem(
                    when { downloaded -> "Remove download"; pending -> "Cancel download"; else -> "Download" },
                    if (pending) L.drawable.lucide_ic_x else L.drawable.lucide_ic_download,
                ) {
                    menu = false
                    when {
                        downloaded -> vm.downloads.remove(song.videoId)
                        pending -> vm.downloads.cancel(song.videoId)
                        else -> vm.downloads.download(listOf(song))
                    }
                }
                val liked = com.sonora.player.youtube.YtIds.statsId(song.mediaId) in favorites
                MenuItem(if (liked) "Unlike" else "Like", L.drawable.lucide_ic_heart) { menu = false; vm.toggleYtFavorite(song) }
                song.artists.firstOrNull { it.browseId != null }?.let { a ->
                    MenuItem("Go to artist", L.drawable.lucide_ic_mic_vocal) { menu = false; actions.yt(a.browseId!!) }
                }
                song.album?.browseId?.let { id -> MenuItem("Go to album", L.drawable.lucide_ic_disc_3) { menu = false; actions.yt(id) } }
                MenuItem("Share a card", L.drawable.lucide_ic_image) {
                    menu = false
                    com.sonora.player.ui.share.ShareCards.open = com.sonora.player.ui.share.ShareContent(song.title, song.artistNames, hiResThumb(song.thumbnail, 720)?.let(Uri::parse), note = song.album?.name?.takeIf { it != song.title }.orEmpty())
                }
                MenuItem("Share link", L.drawable.lucide_ic_share_2) {
                    menu = false
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, YtIds.link(song.videoId))
                    context.startActivity(Intent.createChooser(send, song.title))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ album / playlist / artist page

@Composable
fun YtBrowseScreen(vm: MainViewModel, browseId: String, actions: UiActions) {
    var state by remember(browseId) { mutableStateOf<Load<YtPage>>(Load.Loading) }
    val extra = remember(browseId) { mutableStateListOf<YtSong>() }
    var token by remember(browseId) { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val isArtist = browseId.startsWith("UC")

    LaunchedEffect(browseId) {
        state = try {
            vm.yt.browse(browseId).also { token = it.continuation }.let { Load.Ready(it) }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Error(e.message ?: "Couldn't load")
        }
    }
    // Infinite scroll for long playlists (e.g. thousands of liked songs).
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 6 } == true } }
    // One long-lived collector (not an effect keyed on nearEnd): the spinner row added while loading, or a small
    // scroll back up, flips nearEnd and must not cancel the page that's on its way (that used to drop the token
    // and end the list for good).
    LaunchedEffect(browseId) {
        if (isArtist) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { if (nearEnd) token else null }.collect { t ->
            if (t == null) return@collect
            loadingMore = true
            try {
                val more = vm.yt.more(t)
                extra += more.allSongs
                token = more.continuation?.takeIf { it != t }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                token = null
            } finally {
                loadingMore = false
            }
        }
    }

    val ready = (state as? Load.Ready)?.data
    if (ready != null) {
        // Playlists, albums and artists: Home-style hero with the cover (round for artists), then the content.
        val page = ready
        val songs = (page.allSongs + extra).distinctBy { it.videoId }
        val tracks = remember(songs.size) { songs.map { com.sonora.player.data.Track.Online(it) } }
        val cover = hiResThumb(page.thumbnail, 720)?.let(Uri::parse)
        val artistName = page.title ?: titleFor(browseId)
        val likedKeys by vm.likedArtistKeys.collectAsStateWithLifecycle()
        val liked = isArtist && com.sonora.player.data.ArtistLikes.key(artistName) in likedKeys
        val savedLists by vm.c.savedLists.lists.collectAsStateWithLifecycle()
        val savedHere = savedLists.any { it.id == "yt:$browseId" }
        // Liked from the phone's own page or before: keep their channel and picture for the liked-artists row.
        LaunchedEffect(liked, browseId) { if (liked) vm.fillInLikedArtist(artistName, browseId, cover?.toString()) }
        // Albums and playlists take their cover's colours, page and all; artists and library lists keep the theme.
        val toned = !isArtist && !browseId.startsWith("FE") && cover != null
        val isAlbum = browseId.startsWith("MPRE")
        // A small copy of the cover is plenty to read colours from, and arrives sooner.
        val tone = if (toned) (com.sonora.player.ui.screens.rememberSettledTone(hiResThumb(page.thumbnail, 226)?.let(Uri::parse)) ?: return)
        else com.sonora.player.ui.screens.themeTone()
        val pageTitle = page.title ?: titleFor(browseId)
        // An album's header reads "Artist • Album • 2018 • 12 songs • 40 minutes".
        val bits = remember(page.subtitle) { page.subtitle.orEmpty().split(" • ").map { it.trim() }.filter { it.isNotEmpty() } }
        val albumArtist = if (isAlbum) page.albumArtist else ""
        val albumYear = bits.firstOrNull { it.length == 4 && it.all(Char::isDigit) }
        val barcode = com.sonora.player.ui.screens.rememberBarcode(vm, if (isAlbum) pageTitle else "", albumArtist)
        val facts by androidx.compose.runtime.produceState<com.sonora.player.data.MusicFacts?>(null, browseId, pageTitle) {
            if (isAlbum) value = vm.c.facts.album(pageTitle, albumArtist)
        }
        if (!toned) com.sonora.player.ui.screens.HeroStatusBar(list)
        com.sonora.player.ui.screens.TonedPage(tone, accentTitles = isAlbum) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
                if (isArtist) item(key = "hero") {
                    ArtistHero(
                        artistName, page.subtitle, cover, vm, actions, liked,
                        onLike = { vm.toggleArtistLike(artistName, browseId, cover?.toString()) },
                        onPlay = if (songs.isEmpty()) null else ({ vm.playYt(songs) }),
                        onShuffle = if (songs.isEmpty()) null else ({ vm.smartShuffle(tracks) }),
                        onRadio = if (songs.isEmpty()) null else ({ vm.startRadio(songs.first()) }),
                    )
                } else if (toned) item(key = "hero") {
                    com.sonora.player.ui.screens.AlbumHero(
                        tone, cover, "yt:$browseId", pageTitle, albumArtist,
                        if (isAlbum) listOfNotNull(albumYear ?: facts?.year?.toString(), if (songs.size == 1) "1 song" else "${songs.size} songs").joinToString(" · ")
                        else page.subtitle ?: if (songs.size == 1) "1 song" else "${songs.size} songs",
                        tags = if (isAlbum) listOfNotNull(bits.firstOrNull { it.lowercase() in RELEASE_KINDS } ?: "Album", facts?.genre) else emptyList(),
                        onBack = { actions.back() }, onPlay = { vm.playYt(songs) }, onShuffle = { vm.smartShuffle(tracks) },
                        glitch = isAlbum && vm.settings.collectAsStateWithLifecycle().value.glitchCovers,
                        onArtist = songs.firstNotNullOfOrNull { s -> s.artists.firstOrNull { it.name.equals(albumArtist, ignoreCase = true) }?.browseId }?.let { id -> { actions.yt(id) } },
                        like = if (songs.isNotEmpty()) savedHere to { vm.toggleSaveYt(browseId, pageTitle, page.subtitle.orEmpty(), page.thumbnail, songs) } else null,
                        onDownload = if (songs.isEmpty()) null else ({ vm.downloads.download(songs) }),
                        canPlay = songs.isNotEmpty(),
                        fallback = L.drawable.lucide_ic_list_music,
                        topActions = {
                            if (isAlbum) com.sonora.player.ui.screens.ToneCircle(L.drawable.lucide_ic_share_2, "Share a card", tone, size = 42.dp, over = tone.bleed) {
                                com.sonora.player.ui.share.ShareCards.open = com.sonora.player.ui.share.ShareContent(pageTitle, albumArtist, cover, listOfNotNull(albumYear, if (songs.size == 1) "1 song" else "${songs.size} songs").joinToString(" · "))
                            }
                            if (songs.isNotEmpty()) com.sonora.player.ui.screens.ToneCircle(L.drawable.lucide_ic_radio, "Start radio", tone, size = 42.dp, over = tone.bleed) { vm.startRadio(songs.first()) }
                        },
                    )
                } else item(key = "hero") {
                    com.sonora.player.ui.screens.CollectionHero(
                        tracks, pageTitle,
                        page.subtitle ?: if (songs.isNotEmpty()) "${songs.size} songs" else {
                            val n = page.shelves.sumOf { it.items.size }
                            when (browseId) {
                                YtBrowse.LIBRARY_ARTISTS -> "$n artists"
                                YtBrowse.LIBRARY_ALBUMS -> "$n albums"
                                YtBrowse.LIBRARY_PLAYLISTS -> "$n playlists"
                                else -> "$n items"
                            }
                        },
                        com.sonora.player.ui.screens.heroColors(cover, listOf(Color(0xFF3B2F8F), Color(0xFFB4235A))), actions,
                        badge = { LIcon(L.drawable.lucide_ic_list_music, null, tint = Color.White, size = 22.dp) },
                        cover = cover,
                        coverKey = "yt:$browseId",
                        topActions = if (songs.isEmpty()) null else ({
                            com.sonora.player.ui.screens.HeroCircle(L.drawable.lucide_ic_radio, "Start radio") { vm.startRadio(songs.first()) }
                            com.sonora.player.ui.screens.HeroCircle(L.drawable.lucide_ic_download, "Download all") { vm.downloads.download(songs) }
                        }),
                        onPlay = { vm.playYt(songs) }, onShuffle = { vm.smartShuffle(tracks) },
                    )
                }
                page.description?.let { d ->
                    item {
                        var expanded by remember { mutableStateOf(false) }
                        Text(
                            d, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clickable { expanded = !expanded },
                        )
                    }
                }
                if (!isArtist && !isAlbum && songs.size >= 6) {
                    item { com.sonora.player.ui.components.SectionHeader("Artists in here") }
                    item { com.sonora.player.ui.screens.ArtistsRow(tracks, { if (it == 1) "1 song" else "$it songs" }) { t -> vm.playTracks(t) } }
                }
                // The header already says how many tracks; this list may still be loading more.
                if (!isArtist && !isAlbum && songs.isNotEmpty()) item { com.sonora.player.ui.components.SectionHeader("Songs") }
                if (browseId.startsWith("FE")) {
                    page.shelves.forEachIndexed { si, shelf ->
                        if (shelf.title.isNotBlank()) item(key = "lh$si") { com.sonora.player.ui.components.SectionHeader(shelf.title) }
                        if (shelf.isSongList) {
                            itemsIndexed(shelf.songs, key = { i, x -> "ls$si-$i-${x.videoId}" }) { i, x -> YtSongRow(x, vm, actions) { vm.playYt(shelf.songs, i) } }
                        } else {
                            val cols = if (shelf.items.all { it is YtCollection && it.kind == YtKind.ARTIST }) 3 else 2
                            val rows = shelf.items.chunked(cols)
                            items(rows.size, key = { r -> "lg$si-$r" }) { r ->
                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    rows[r].forEach { YtCard(it, vm, actions, Modifier.weight(1f), fill = true) }
                                    repeat(cols - rows[r].size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                } else if (isArtist) {
                    // Their top songs, numbered in big type; then the rest of their page as usual.
                    val top = page.shelves.indexOfFirst { it.isSongList }
                    page.shelves.getOrNull(top)?.let { shelf ->
                        item(key = "top-h") {
                            com.sonora.player.ui.components.SectionHeader(shelf.title.ifBlank { "Top songs" }) {
                                shelf.moreBrowseId?.takeIf { it.isNotBlank() }?.let { id -> com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { actions.yt(id) }) { Text("All songs") } }
                            }
                        }
                        itemsIndexed(shelf.songs, key = { i, x -> "top-$i-${x.videoId}" }) { i, x -> YtSongRow(x, vm, actions, number = i + 1) { vm.playYt(shelf.songs, i) } }
                    }
                    shelves(page.shelves.filterIndexed { i, _ -> i != top }, vm, actions, homeStyle = false)
                } else if (isAlbum && toned) {
                    // The record itself: numbered songs with no covers (they'd all be the same one), then its small
                    // print; whatever else the page offers (other versions, more by them) follows as usual.
                    val first = page.shelves.indexOfFirst { it.isSongList }
                    page.shelves.getOrNull(first)?.let { shelf ->
                        itemsIndexed(shelf.songs, key = { i, x -> "al-$i-${x.videoId}" }) { i, x ->
                            YtSongRow(
                                x, vm, actions,
                                leading = { com.sonora.player.ui.screens.TrackNumber(i + 1, com.sonora.player.ui.components.LocalNowPlayingId.current == x.mediaId) },
                                subtitle = x.artistNames.takeIf { !it.equals(albumArtist, ignoreCase = true) && it != "YouTube Music" }.orEmpty(),
                            ) { vm.playYt(shelf.songs, i) }
                        }
                        item(key = "footer") {
                            com.sonora.player.ui.screens.AlbumFooter(shelf.songs.size, shelf.songs.sumOf { it.durationSec } * 1000L, null, facts?.releasedText, facts?.copyright, barcode)
                        }
                    }
                    shelves(page.shelves.filterIndexed { i, _ -> i != first }, vm, actions, homeStyle = false)
                } else {
                    shelves(page.shelves, vm, actions, homeStyle = false)
                }
                if (extra.isNotEmpty()) {
                    itemsIndexed(extra, key = { i, s -> "x$i-${s.videoId}" }) { i, s ->
                        YtSongRow(s, vm, actions) { vm.playYt(songs, songs.indexOfFirst { it.videoId == s.videoId }.coerceAtLeast(0)) }
                    }
                }
                if (loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                if (page.shelves.isEmpty()) {
                    item { EmptyState(L.drawable.lucide_ic_list_music, "Nothing here yet", "This list is empty on YouTube Music.") }
                }
            }
            val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 500 } }
            com.sonora.player.ui.screens.StatusBarScrim(scrolled)
        }
        return
    }

    // Artists, and while loading: the plain page (this route draws under the status bar, so pad for it).
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        DetailTopBar(actions::back)
        when (val s = state) {
            is Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is Load.Error -> EmptyState(L.drawable.lucide_ic_wifi_off, "Couldn't load this page", s.message) {
                com.sonora.player.ui.components.AppButton(onClick = { state = Load.Loading; scope.launch { state = runCatching { vm.yt.browse(browseId) }.fold({ token = it.continuation; Load.Ready(it) }, { Load.Error(it.message ?: "") }) } }) { Text("Retry") }
            }
            is Load.Ready -> {
                val page = s.data
                val songs = (page.allSongs + extra).distinctBy { it.videoId }
                LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (page.thumbnail != null) {
                                Artwork(
                                    hiResThumb(page.thumbnail, 720)?.let(Uri::parse),
                                    Modifier.size(if (isArtist) 200.dp else 230.dp),
                                    if (isArtist) CircleShape else RoundedCornerShape(20.dp),
                                )
                                Spacer(Modifier.height(16.dp))
                            }
                            Text(page.title ?: titleFor(browseId), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            page.subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2) }
                            page.description?.let { d ->
                                var expanded by remember { mutableStateOf(false) }
                                Text(
                                    d, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 8.dp).clickable { expanded = !expanded },
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                    if (songs.isNotEmpty()) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                com.sonora.player.ui.components.AppButton(onClick = { vm.playYt(songs) }, modifier = Modifier.weight(1f)) {
                                    LIcon(L.drawable.lucide_ic_play, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Play")
                                }
                                com.sonora.player.ui.components.AppButton(solid = false, onClick = { vm.smartShuffle(songs.map { com.sonora.player.data.Track.Online(it) }) }, modifier = Modifier.weight(1f)) {
                                    LIcon(L.drawable.lucide_ic_shuffle, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Shuffle", maxLines = 1)
                                }
                                IconButton(onClick = { vm.startRadio(songs.first()) }) { LIcon(L.drawable.lucide_ic_radio, "Start radio", size = 20.dp) }
                                IconButton(onClick = { vm.downloads.download(songs) }) { LIcon(L.drawable.lucide_ic_download, "Download all", size = 20.dp) }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                    shelves(page.shelves, vm, actions, homeStyle = false)
                    if (extra.isNotEmpty()) {
                        itemsIndexed(extra, key = { i, s -> "x$i-${s.videoId}" }) { i, s ->
                            YtSongRow(s, vm, actions) { vm.playYt(songs, songs.indexOfFirst { it.videoId == s.videoId }.coerceAtLeast(0)) }
                        }
                    }
                    if (loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                    if (page.shelves.isEmpty()) {
                        item { EmptyState(L.drawable.lucide_ic_list_music, "Nothing here yet", "This list is empty on YouTube Music.") }
                    }
                }
            }
        }
    }
}

/** The words YouTube Music puts in an album's header that aren't its artist. */
private val RELEASE_KINDS = setOf("album", "ep", "single")

private fun titleFor(id: String) = when (id) {
    YtBrowse.LIKED_SONGS -> "Liked songs"
    YtBrowse.LIBRARY_PLAYLISTS -> "Your playlists"
    YtBrowse.LIBRARY_ALBUMS -> "Your albums"
    YtBrowse.LIBRARY_ARTISTS -> "Your artists"
    YtBrowse.HISTORY -> "History"
    YtBrowse.CHARTS -> "Charts"
    YtBrowse.EXPLORE -> "Explore"
    else -> "YouTube Music"
}

// ------------------------------------------------------------------ sign in

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtLoginScreen(vm: MainViewModel, actions: UiActions) {
    var done by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        DetailTopBar(actions::back)
        Text(
            "Sign in with Google. Radioly keeps only your music.youtube.com session on this phone and never sees your password.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                CookieManager.getInstance().setAcceptCookie(true)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) {
                            if (done || !url.startsWith(InnerTube.ORIGIN)) return
                            val cookie = CookieManager.getInstance().getCookie(InnerTube.ORIGIN)
                            if (YouTubeAuth.hasSession(cookie)) {
                                done = true
                                vm.yt.onSignedIn(cookie)
                                actions.back()
                            }
                        }
                    }
                    loadUrl("https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=" + Uri.encode("${InnerTube.ORIGIN}/"))
                }
            },
        )
    }
}

// ------------------------------------------------------------------ search results

@Composable
fun YtSearchResults(vm: MainViewModel, actions: UiActions, page: YtPage) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        shelves(page.shelves, vm, actions, homeStyle = false)
    }
}

/**
 * An artist's page head: their photo across the top, the name over its foot in big type with a cut, how much you've
 * listened lately, and Play, Shuffle, Radio and a heart in a row under it.
 */
@Composable
internal fun ArtistHero(
    name: String, subtitle: String?, cover: Uri?, vm: MainViewModel, actions: UiActions, liked: Boolean,
    onLike: () -> Unit, onPlay: (() -> Unit)?, onShuffle: (() -> Unit)?, onRadio: (() -> Unit)?,
    /** The pill at the top right: where this page comes from. Tappable when [onBadge] is given. */
    badge: String? = "On YouTube Music",
    onBadge: (() -> Unit)? = null,
) {
    val insights by vm.insights.collectAsStateWithLifecycle()
    val mine = insights?.topArtists?.firstOrNull { it.name.equals(name, ignoreCase = true) }?.minutes
    val line = listOfNotNull(subtitle?.takeIf { it.isNotBlank() && it != "Artist" }, mine?.takeIf { it > 0 }?.let { "$it min by you lately" })
        .joinToString(" · ").ifBlank { "Artist" }
    val topInset = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val words = name.trim().split(Regex("\\s+"))
    // Two short words stack like the mock ("Nila / Rao"); a long name stays on one or two lines at a size that fits.
    val stacked = words.size == 2 && words.all { it.length <= 9 }
    val size = when { stacked -> 64f; name.length <= 10 -> 64f; name.length <= 16 -> 50f; else -> 40f }
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(topInset + 400.dp)) {
            Artwork(cover, Modifier.fillMaxSize(), androidx.compose.ui.graphics.RectangleShape, L.drawable.lucide_ic_mic_vocal)
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.35f), 0.25f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = topInset + 8.dp, start = 12.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).clickable(onClickLabel = "Back", onClick = actions::back),
                    contentAlignment = Alignment.Center,
                ) { LIcon(L.drawable.lucide_ic_chevron_left, "Back", tint = Color.White, size = 22.dp) }
                Spacer(Modifier.weight(1f))
                if (badge != null) Text(
                    badge, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f))
                        .then(if (onBadge != null) Modifier.clickable(onClickLabel = badge, onClick = onBadge) else Modifier)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
            Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 20.dp, bottom = 18.dp)) {
                com.sonora.player.ui.screens.BigTitle(
                    if (stacked) words.joinToString("\n") else name, size = size, color = Color.White, maxLines = 2,
                )
                Spacer(Modifier.height(6.dp))
                Text(line, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            onPlay?.let {
                com.sonora.player.ui.components.AppButton(onClick = it) {
                    LIcon(L.drawable.lucide_ic_play, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Play")
                }
            }
            onShuffle?.let {
                com.sonora.player.ui.components.AppButton(solid = false, onClick = it) {
                    LIcon(L.drawable.lucide_ic_shuffle, null, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("Shuffle", maxLines = 1)
                }
            }
            onRadio?.let { IconButton(onClick = it) { LIcon(L.drawable.lucide_ic_radio, "Start radio", size = 22.dp) } }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(if (liked) Color(0xFFE5243B) else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClickLabel = if (liked) "Unlike artist" else "Like artist", onClick = onLike),
                contentAlignment = Alignment.Center,
            ) {
                LIcon(
                    L.drawable.lucide_ic_heart, if (liked) "Liked" else "Like",
                    tint = if (liked) Color.White else MaterialTheme.colorScheme.onSurface, size = 22.dp,
                )
            }
        }
    }
}
