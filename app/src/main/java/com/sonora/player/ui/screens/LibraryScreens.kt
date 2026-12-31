package com.sonora.player.ui.screens

import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.sonora.player.ui.fluid.gooPiece
import com.sonora.player.ui.fluid.liquidPress
import com.sonora.player.ui.fluid.flowing
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.background
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.SettingsRepository
import com.sonora.player.data.Song
import com.sonora.player.data.SongSort
import com.sonora.player.data.formatLongDuration
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.SmartPlaylists
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LetterRail
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.MenuItem
import com.sonora.player.ui.components.PlayShuffleRow
import com.sonora.player.ui.components.SongActions
import com.sonora.player.ui.components.SongRow
import com.sonora.player.ui.components.TextInputDialog
import com.sonora.player.ui.components.dragHandle
import com.sonora.player.ui.components.rememberDragReorder
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

private val libraryTabs = listOf("Insights", "Playlists", "Songs", "Albums", "Artists", "Genres", "Folders")

@Composable
fun LibraryScreen(vm: MainViewModel, actions: UiActions) {
    val pager = rememberPagerState(initialPage = 1) { libraryTabs.size }
    val scope = rememberCoroutineScope()
    // Library itself stays built beside Search in the app's tabs pager; off-screen there, nothing in it is showing.
    val tabActive = androidx.compose.runtime.rememberUpdatedState(com.sonora.player.ui.fluid.LocalTabActive.current)
    // Scrolling a tab folds the title and this moment's card away, so the list gets the screen (most of all sideways).
    val fold = rememberHeaderCollapse()
    // A new tab starts with everything showing.
    androidx.compose.runtime.LaunchedEffect(pager.currentPage) { fold.collapsed = false }
    Column(Modifier.fillMaxSize().nestedScroll(fold)) {
        // Each tab's size, raised after its name. Only the phone's own library is counted: with no music on the
        // phone, those tabs show YouTube Music instead, so they get no number.
        val playlists by vm.playlists.collectAsStateWithLifecycle()
        val songs by vm.songs.collectAsStateWithLifecycle()
        val albums by vm.albums.collectAsStateWithLifecycle()
        val artists by vm.artists.collectAsStateWithLifecycle()
        val genres by vm.genres.collectAsStateWithLifecycle()
        val folders by vm.folders.collectAsStateWithLifecycle()
        val noLocal = rememberNoLocalMusic(vm)
        val counts = remember(playlists.size, songs.size, albums.size, artists.size, genres.size, folders.size, noLocal) {
            fun n(v: Int) = if (v > 0) "%,d".format(v) else null
            buildMap {
                n(playlists.size)?.let { put(1, it) }
                if (!noLocal) {
                    n(songs.size)?.let { put(2, it) }
                    n(albums.size)?.let { put(3, it) }
                    n(artists.size)?.let { put(4, it) }
                    n(genres.size)?.let { put(5, it) }
                    n(folders.size)?.let { put(6, it) }
                }
            }
        }
        AmbientHeader(
            vm, actions, "Library", collapsed = fold.collapsed,
            // Your artists' pictures in mixed sizes over the title, folding away with it.
            aboveTitle = { PortraitStrip(vm, actions) },
            // The tab's name in big type, sliding with the pages; the next tabs wait faintly beside it.
            titleContent = {
                BigTabTitle(libraryTabs, pager, Modifier.weight(1f).padding(end = 12.dp)) { i -> scope.launch { pager.quickScrollTo(i) } }
            },
        ) {
            PillTabs(libraryTabs.mapIndexed { i, l -> i to l }, pager.currentPage, counts = counts) { i -> scope.launch { pager.quickScrollTo(i) } }
        }
        // This moment's card for the library ("Your evening songs", "You're offline…"), over every tab.
        val libHint by vm.libraryHint.collectAsStateWithLifecycle()
        androidx.compose.animation.AnimatedVisibility(
            !fold.collapsed,
            enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
        ) {
            Column {
                // Your liked songs, pinned over every tab (they used to be a tile on Home).
                LikedPin(vm, actions)
                com.sonora.player.ui.fluid.ContextHint(libHint, { vm.runNow(it) }, Modifier.padding(horizontal = 16.dp))
            }
        }
        HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
            // Neighbouring tabs are built ahead of time; tell them whether they're actually showing so their
            // animations only run when you can see them.
            val onScreen = remember(page) {
                androidx.compose.runtime.derivedStateOf { tabActive.value && kotlin.math.abs(pager.currentPage - page + pager.currentPageOffsetFraction) < 1f }
            }
            androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.components.LocalOnScreen provides onScreen) {
            when (page) {
                0 -> InsightsTab(vm, actions)
                1 -> PlaylistsTab(vm, actions)
                2 -> SongsTab(vm, actions)
                3 -> AlbumsTab(vm, actions)
                4 -> ArtistsTab(vm, actions)
                5 -> GenresTab(vm, actions)
                else -> FoldersTab(vm, actions)
            }
            }
        }
    }
}

@Composable
private fun SongsTab(vm: MainViewModel, actions: UiActions) {
    // No music on the phone: YouTube Music instead of an empty tab.
    if (rememberNoLocalMusic(vm)) { OnlineSongsTab(vm, actions); return }
    val songs by vm.sortedSongs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    // Only the current song matters here, so the list doesn't recompose on every player event.
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    var sortMenu by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Letter index for the A–Z rail (only meaningful for alphabetical sorts).
    val keyOf: (Song) -> String = when (settings.songSort) {
        SongSort.ARTIST -> { s -> s.artist }
        SongSort.ALBUM -> { s -> s.album }
        else -> { s -> s.title }
    }
    val recent = remember(songs) { songs.sortedByDescending { it.dateAddedSec }.take(12) }
    // The hero's totals, worked out once per library change.
    val heroLine = remember(songs) {
        val totalMs = songs.sumOf { it.durationMs }
        val hours = totalMs / 3_600_000.0
        listOf(
            if (hours >= 1) "%.0f hours".format(hours) else "${totalMs / 60_000} min",
            "${songs.mapTo(HashSet()) { it.artist }.size} artists", "${songs.mapTo(HashSet()) { it.albumId }.size} albums",
        ).joinToString(" · ")
    }
    // Items above the song list: hero, (recently added header + row), "All songs" header.
    val before = 1 + (if (recent.size >= 4) 2 else 0) + 1
    val alphabetical = settings.songSort == SongSort.TITLE || settings.songSort == SongSort.ARTIST || settings.songSort == SongSort.ALBUM
    // In an A–Z sort the list is split under big pale letters; each letter's header is one more list item.
    val letters = remember(songs, settings.songSort, alphabetical) {
        if (!alphabetical) emptyList() else songs.indices.groupBy { com.sonora.player.ui.components.indexLetter(keyOf(songs[it])) }.toList()
    }
    val firstIndexByLetter = remember(letters, before) {
        val m = LinkedHashMap<Char, Int>()
        var at = before
        for ((ch, idx) in letters) { m[ch] = at; at += 1 + idx.size }
        m
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        item(key = "hero") { SongsHero(songs.size, heroLine, recent.map { it.artUri }, onShuffle = { vm.shuffle(songs) }, onPlay = { vm.play(songs) }) }
        if (recent.size >= 4) {
            item(key = "recent-h") { HomeHeader("Recently added") }
            item(key = "recent") {
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(recent, key = { _, s -> "ra-${s.id}" }) { i, s -> ColourSongCard(s) { vm.play(recent, i) } }
                }
            }
        }
        item(key = "all-h") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 28.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "All songs", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black, fontSize = 26.sp, letterSpacing = (-0.8).sp),
                )
                Box {
                    com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { sortMenu = true }) {
                        LIcon(L.drawable.lucide_ic_arrow_down_up, null, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(settings.songSort.label)
                    }
                    com.sonora.player.ui.components.AppMenu(sortMenu, { sortMenu = false }) {
                        SongSort.entries.forEach { s ->
                            MenuItem(s.label, if (s == settings.songSort) L.drawable.lucide_ic_check else L.drawable.lucide_ic_dot) {
                                vm.c.settings.set(SettingsRepository.Keys.songSort, s.name)
                                sortMenu = false
                            }
                        }
                    }
                }
            }
        }
        if (alphabetical) {
            for ((ch, idx) in letters) {
                item(key = "letter-$ch", contentType = "letter") { LetterHeader(ch) }
                items(idx.size, key = { songs[idx[it]].id }, contentType = { "song" }) { k ->
                    val i = idx[k]
                    val song = songs[i]
                    SongRow(
                        song, { vm.play(songs, i) }, actions.song, isCurrent = nowId == song.id,
                        modifier = Modifier.padding(end = 18.dp).nowStrip(nowId == song.id, song.artUri),
                    )
                }
            }
        } else itemsIndexed(songs, key = { _, s -> s.id }, contentType = { _, _ -> "song" }) { i, song ->
            SongRow(song, { vm.play(songs, i) }, actions.song, isCurrent = nowId == song.id, modifier = Modifier.nowStrip(nowId == song.id, song.artUri))
        }
    }
    // The A–Z rail only appears once you're in the song list, so it never covers the hero card.
    val inList by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex >= before - 1 } }
    androidx.compose.animation.AnimatedVisibility(
        visible = alphabetical && inList,
        enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(),
        modifier = Modifier.align(Alignment.CenterEnd),
    ) {
        LetterRail(firstIndexByLetter.keys.toList(), listState) { letter -> firstIndexByLetter[letter] }
    }
    }
}

@Composable
private fun AlbumsTab(vm: MainViewModel, actions: UiActions) {
    if (rememberNoLocalMusic(vm)) { OnlineAlbumsTab(vm, actions); return }
    val albums by vm.albums.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val setWall: (Boolean) -> Unit = { vm.c.settings.set(SettingsRepository.Keys.albumWall, it) }
    if (settings.albumWall) { AlbumWall(albums, actions, setWall) { AlbumsHero(vm, albums) }; return }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = com.sonora.player.ui.components.bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { AlbumsHero(vm, albums) }
        item(key = "all-h", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            Row(Modifier.padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { com.sonora.player.ui.components.LiveHeading("All albums", MaterialTheme.typography.titleLarge) }
                WallGridSwitch(wall = false, setWall)
            }
        }
        items(albums, key = { it.id }) { album -> AlbumCard(album) { actions.album(album.id) } }
    }
}

/**
 * A few of your artists' pictures in mixed sizes, like photos pinned up over Library's title: artists you've liked
 * first (their own photos), then the phone's artists with the most songs. Tap one to open them. Hidden with fewer
 * than two pictures.
 */
@Composable
private fun PortraitStrip(vm: MainViewModel, actions: UiActions) {
    val liked by vm.likedArtists.collectAsStateWithLifecycle()
    val onPhone by vm.artists.collectAsStateWithLifecycle()
    val people = remember(liked, onPhone) {
        val out = ArrayList<Triple<String, Uri, () -> Unit>>()
        val seen = HashSet<String>()
        for (a in liked) {
            val uri = a.artUri?.let(Uri::parse) ?: continue
            if (seen.add(a.name.lowercase())) out += Triple(a.name, uri) { actions.likedArtist(a) }
        }
        for (a in onPhone.sortedByDescending { it.songs.size }) {
            if (out.size >= 4) break
            val uri = a.artUri ?: continue
            if (seen.add(a.name.lowercase())) out += Triple(a.name, uri) { actions.artist(a.name) }
        }
        out.take(4)
    }
    if (people.size < 2) return
    val sizes = listOf(92.dp to 118.dp, 108.dp to 152.dp, 78.dp to 84.dp, 64.dp to 112.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        people.forEachIndexed { i, (name, uri, open) ->
            val (w, h) = sizes[i]
            Artwork(
                uri,
                Modifier.size(w, h).clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "Open $name", onClick = open)
                    .semantics { contentDescription = name },
                RoundedCornerShape(6.dp), L.drawable.lucide_ic_mic_vocal,
            )
        }
    }
}

@Composable
private fun AlbumsHero(vm: MainViewModel, albums: List<com.sonora.player.data.Album>) {
    TabHero(inset = 0.dp,
        arts = albums.shuffled(java.util.Random(albums.size.toLong())).take(6).map { it.artUri },
        label = "ON THIS PHONE", big = "${albums.size}", unit = if (albums.size == 1) "album" else "albums",
        line = "${albums.map { it.artist }.distinct().size} artists · ${albums.sumOf { it.songs.size }} songs",
        primary = "Play a random album" to { albums.randomOrNull()?.let { vm.play(it.songs) } }, primaryIcon = L.drawable.lucide_ic_disc_3,
        secondary = "Shuffle all" to { vm.shuffle(albums.flatMap { it.songs }) }, secondaryIcon = L.drawable.lucide_ic_shuffle,
    )
}

/** Wall (covers in mixed sizes) or Grid (even covers with names): Albums' two looks, remembered. */
@Composable
private fun WallGridSwitch(wall: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(true to "Wall", false to "Grid").forEach { (v, label) ->
            val sel = v == wall
            Text(
                label, style = MaterialTheme.typography.labelLarge,
                color = if (sel) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .background(if (sel) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                    .clickable(onClickLabel = "Show albums as a $label".lowercase().replaceFirstChar { it.uppercase() }) { onChange(v) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

/** One spot on the album wall: an album's cover, or the tile that goes off to find more music. */
private sealed interface WallTile {
    data class Cover(val album: com.sonora.player.data.Album) : WallTile
    data object FindMusic : WallTile
}

/**
 * Albums as a wall of covers in mixed sizes, like a shelf of records: blocks of five on a four-column grid, a big
 * square, tall and wide covers among small ones, the pattern turning from block to block. Covers only (each says
 * its album and artist to TalkBack); the last tile finds more music. Built a block at a time as you scroll.
 */
@Composable
private fun AlbumWall(
    albums: List<com.sonora.player.data.Album>,
    actions: UiActions,
    setWall: (Boolean) -> Unit,
    hero: @Composable () -> Unit,
) {
    val tiles = remember(albums) { albums.map { WallTile.Cover(it) } + WallTile.FindMusic }
    val blocks = remember(tiles) { tiles.chunked(5) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.sonora.player.ui.components.bottomBarSpace(16.dp)),
        verticalArrangement = Arrangement.spacedBy(WALL_GAP),
    ) {
        item(key = "hero") { hero() }
        item(key = "all-h") {
            Row(Modifier.padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { com.sonora.player.ui.components.LiveHeading("All albums", MaterialTheme.typography.titleLarge) }
                WallGridSwitch(wall = true, setWall)
            }
        }
        itemsIndexed(blocks, key = { i, _ -> "wall-$i" }) { i, block -> WallBlock(block, i, actions) }
    }
}

private val WALL_GAP = 6.dp

@Composable
private fun WallBlock(block: List<WallTile>, index: Int, actions: UiActions) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val u = (maxWidth - WALL_GAP * 3) / 4
        val two = u * 2 + WALL_GAP
        @Composable fun tile(i: Int, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp) {
            val t = block.getOrNull(i)
            if (t == null) Spacer(Modifier.size(w, h)) else WallTileView(t, Modifier.size(w, h), actions)
        }
        @Composable fun quad(from: Int) {
            Column(verticalArrangement = Arrangement.spacedBy(WALL_GAP)) {
                Row(horizontalArrangement = Arrangement.spacedBy(WALL_GAP)) { tile(from, u, u); tile(from + 1, u, u) }
                Row(horizontalArrangement = Arrangement.spacedBy(WALL_GAP)) { tile(from + 2, u, u); tile(from + 3, u, u) }
            }
        }
        // A short last block is just small covers, in rows of four.
        if (block.size < 5) {
            Row(horizontalArrangement = Arrangement.spacedBy(WALL_GAP)) { for (i in block.indices) tile(i, u, u) }
            return@BoxWithConstraints
        }
        Row(horizontalArrangement = Arrangement.spacedBy(WALL_GAP)) {
            when (index % 4) {
                0 -> { tile(0, two, two); quad(1) }
                2 -> { quad(0); tile(4, two, two) }
                else -> {
                    tile(0, u, two)
                    Column(verticalArrangement = Arrangement.spacedBy(WALL_GAP)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(WALL_GAP)) { tile(1, u, u); tile(2, u, u) }
                        tile(3, two, u)
                    }
                    tile(4, u, two)
                }
            }
        }
    }
}

@Composable
private fun WallTileView(t: WallTile, modifier: Modifier, actions: UiActions) {
    val shape = RoundedCornerShape(6.dp)
    when (t) {
        is WallTile.Cover -> Artwork(
            t.album.artUri,
            modifier.clip(shape).clickable(onClickLabel = "Open album") { actions.album(t.album.id) }
                .semantics { contentDescription = "${t.album.title}, ${t.album.artist}" },
            shape, L.drawable.lucide_ic_disc_3,
        )
        WallTile.FindMusic -> Column(
            modifier.clip(shape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f))
                .clickable(onClick = actions::searchYouTube).padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_plus, null, tint = MaterialTheme.colorScheme.onSurface, size = 16.dp)
            }
            Text("Find music", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.surface, maxLines = 2)
        }
    }
}

private val gridFull: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan =
    { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }

@Composable
private fun ArtistsTab(vm: MainViewModel, actions: UiActions) {
    if (rememberNoLocalMusic(vm)) { OnlineArtistsTab(vm, actions); return }
    val artists by vm.artists.collectAsStateWithLifecycle()
    val liked by vm.likedArtists.collectAsStateWithLifecycle()
    val top = remember(artists) { artists.sortedByDescending { it.songs.size }.take(10) }
    LazyVerticalGrid(
        GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.sonora.player.ui.components.bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = gridFull) {
            TabHero(
                arts = top.mapNotNull { it.artUri }, label = "ON THIS PHONE", big = "${artists.size}",
                unit = if (artists.size == 1) "artist" else "artists",
                line = "${artists.sumOf { it.songs.size }} songs · ${artists.sumOf { it.albums.size }} albums",
                primary = "Shuffle all" to { vm.shuffle(artists.flatMap { it.songs }) }, primaryIcon = L.drawable.lucide_ic_shuffle,
                secondary = top.firstOrNull()?.let { t -> "Play ${t.name}" to { vm.play(t.songs) } }, secondaryIcon = L.drawable.lucide_ic_mic_vocal,
                inset = 0.dp,
            )
        }
        if (liked.isNotEmpty()) {
            item(key = "liked-h", span = gridFull) { com.sonora.player.ui.components.LiveHeading("Artists you like", MaterialTheme.typography.titleLarge, Modifier.padding(top = 8.dp)) }
            item(key = "liked", span = gridFull) { LikedArtistsRow(vm, actions, PaddingValues(0.dp)) }
        }
        if (top.size >= 3) {
            item(key = "top-h", span = gridFull) { com.sonora.player.ui.components.LiveHeading("Most on your phone", MaterialTheme.typography.titleLarge, Modifier.padding(top = 8.dp)) }
            item(key = "top", span = gridFull) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(top.size, key = { "t-" + top[it].name }) { i ->
                        val a = top[i]
                        Column(Modifier.width(132.dp).clickable { actions.artist(a.name) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Artwork(a.artUri, Modifier.size(132.dp), CircleShape, L.drawable.lucide_ic_mic_vocal)
                            Spacer(Modifier.height(8.dp))
                            Text(a.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(songCount(a.songs.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item(key = "all-h", span = gridFull) { com.sonora.player.ui.components.LiveHeading("All artists", MaterialTheme.typography.titleLarge, Modifier.padding(top = 8.dp)) }
        items(artists, key = { it.name }) { a ->
            Column(Modifier.clickable { actions.artist(a.name) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Artwork(a.artUri, Modifier.fillMaxWidth().aspectRatio(1f), CircleShape, L.drawable.lucide_ic_mic_vocal)
                Spacer(Modifier.height(6.dp))
                Text(a.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(songCount(a.songs.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A colour for a name that stays the same every time (for genre tiles). */
private fun tint(name: String): Color {
    val palette = listOf(0xFF7C3AED, 0xFFB4235A, 0xFF0E7C86, 0xFF2B4FD8, 0xFFC2410C, 0xFF15803D, 0xFF9D174D, 0xFF4338CA)
    return Color(palette[(name.hashCode() and 0x7fffffff) % palette.size])
}

@Composable
private fun GenresTab(vm: MainViewModel, actions: UiActions) {
    if (rememberNoLocalMusic(vm)) { OnlineGenresTab(vm, actions); return }
    val genres by vm.genres.collectAsStateWithLifecycle()
    if (genres.isEmpty()) {
        EmptyState(L.drawable.lucide_ic_tags, "No genres", "Genre tags are read from your files on Android 11 and newer.")
        return
    }
    val sorted = remember(genres) { genres.sortedByDescending { it.songs.size } }
    LazyVerticalGrid(
        GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.sonora.player.ui.components.bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = gridFull) {
            TabHero(
                arts = sorted.mapNotNull { it.songs.firstOrNull()?.artUri }, label = "ON THIS PHONE", big = "${genres.size}",
                unit = if (genres.size == 1) "genre" else "genres",
                line = "Biggest: " + sorted.take(3).joinToString(", ") { it.name },
                primary = "Shuffle all" to { vm.shuffle(genres.flatMap { it.songs }.distinctBy { it.id }) }, primaryIcon = L.drawable.lucide_ic_shuffle,
                secondary = sorted.firstOrNull()?.let { g -> "Play ${g.name}" to { vm.play(g.songs) } }, secondaryIcon = L.drawable.lucide_ic_tags,
                inset = 0.dp,
            )
        }
        item(key = "all-h", span = gridFull) { com.sonora.player.ui.components.LiveHeading("All genres", MaterialTheme.typography.titleLarge, Modifier.padding(top = 8.dp)) }
        items(sorted, key = { it.name }) { g ->
            // A colour tile per genre with its album art tucked in the corner, like Search's mood cards.
            Box(
                Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(16.dp))
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(tint(g.name), tint(g.name).copy(alpha = 0.75f))))
                    .clickable { actions.genre(g.name) },
            ) {
                Artwork(
                    g.songs.firstOrNull()?.artUri,
                    Modifier.size(64.dp).align(Alignment.BottomEnd).offset(x = 12.dp, y = 8.dp)
                        .graphicsLayer { rotationZ = 18f; shadowElevation = 8.dp.toPx(); shape = RoundedCornerShape(8.dp); clip = true },
                    RoundedCornerShape(8.dp), L.drawable.lucide_ic_tags,
                )
                Column(Modifier.padding(12.dp)) {
                    Text(g.name, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(songCount(g.songs.size), color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun FoldersTab(vm: MainViewModel, actions: UiActions) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    var hiding by remember { mutableStateOf<String?>(null) }
    val sorted = remember(folders) { folders.sortedByDescending { it.songs.size } }
    LazyVerticalGrid(
        GridCells.Adaptive(160.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.sonora.player.ui.components.bottomBarSpace(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = gridFull) {
            TabHero(
                arts = sorted.mapNotNull { it.songs.firstOrNull()?.artUri }, label = "ON THIS PHONE", big = "${folders.size}",
                unit = if (folders.size == 1) "folder" else "folders",
                line = "${folders.sumOf { it.songs.size }} songs",
                primary = "Shuffle all" to { vm.shuffle(folders.flatMap { it.songs }) }, primaryIcon = L.drawable.lucide_ic_shuffle,
                inset = 0.dp,
            )
        }
        item(key = "all-h", span = gridFull) { com.sonora.player.ui.components.LiveHeading("All folders", MaterialTheme.typography.titleLarge, Modifier.padding(top = 8.dp)) }
        items(sorted, key = { it.path }) { f ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable { actions.folder(f.path) }.padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    // The folder's own music, as a small 2×2 cover stack.
                    val covers = f.songs.map { it.artUri }.distinct().take(4)
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                        if (covers.size >= 4) {
                            Column { covers.chunked(2).forEach { r -> Row { r.forEach { c -> Artwork(c, Modifier.size(28.dp), RoundedCornerShape(0.dp)) } } } }
                        } else if (covers.isNotEmpty()) {
                            Artwork(covers.first(), Modifier.fillMaxSize(), RoundedCornerShape(10.dp), L.drawable.lucide_ic_folder)
                        } else LIcon(L.drawable.lucide_ic_folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).clickable { hiding = f.path },
                        contentAlignment = Alignment.Center,
                    ) { LIcon(L.drawable.lucide_ic_eye_off, "Hide folder", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp) }
                }
                Spacer(Modifier.height(10.dp))
                Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(songCount(f.songs.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    f.path.removePrefix("/storage/emulated/0/"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    hiding?.let { path ->
        com.sonora.player.ui.components.AppDialog(
            onDismissRequest = { hiding = null },
            title = { Text("Hide “${path.substringAfterLast('/')}”?") },
            text = { Text("Songs in this folder and its subfolders won't appear in Radioly. Files are not deleted. Undo any time in Settings → Hidden folders.") },
            confirmButton = { com.sonora.player.ui.components.AppButton(small = true, onClick = { vm.c.settings.excludeFolder(path, true); hiding = null }) { Text("Hide") } },
            dismissButton = { com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { hiding = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlaylistsTab(vm: MainViewModel, actions: UiActions) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val saved by vm.c.savedLists.lists.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val signedIn by vm.ytSignedIn.collectAsStateWithLifecycle()
    val liked by vm.likedTracks.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.loadFeed() }
    var creating by remember { mutableStateOf(false) }
    val smart = listOf(
        SmartPlaylists.MOST_PLAYED to L.drawable.lucide_ic_trending_up,
        SmartPlaylists.RECENTLY_PLAYED to L.drawable.lucide_ic_history,
        SmartPlaylists.RECENTLY_ADDED to L.drawable.lucide_ic_sparkles,
        SmartPlaylists.NEVER_PLAYED to L.drawable.lucide_ic_compass,
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        item {
            // Same quick-access tiles as Home.
            val dls by vm.downloadedTracks.collectAsStateWithLifecycle()
            val tiles = listOf(
                ShortcutItem("Liked songs", null, liked = true, sub = if (liked.isEmpty()) "Tap ♥ on a song" else songCount(liked.size)) { actions.liked() },
                if (com.sonora.player.BuildConfig.YOUTUBE) ShortcutItem("Downloads", null, icon = L.drawable.lucide_ic_circle_arrow_down, sub = if (dls.isEmpty()) "Play without signal" else songCount(dls.size)) { actions.downloads() }
                else ShortcutItem("Radio", null, icon = L.drawable.lucide_ic_radio, sub = "Live stations, near and far") { actions.radio() },
                ShortcutItem("Your Replay", null, replay = true, sub = "Your listening, looked back") { actions.replay() },
                ShortcutItem("New playlist", null, icon = L.drawable.lucide_ic_plus, sub = if (playlists.isEmpty()) "Make your own mix" else "${playlists.size} so far") { creating = true },
                ShortcutItem("Import playlist", null, icon = L.drawable.lucide_ic_link, sub = "From a link or a file") { actions.importPlaylist() },
                ShortcutItem("Podcasts", null, icon = L.drawable.lucide_ic_podcast, sub = podcastSub(vm)) { actions.podcasts() },
            ) + listOfNotNull(
                if (com.sonora.player.data.Cloud.together) ShortcutItem("Shared playlists", null, icon = L.drawable.lucide_ic_users, sub = "Made with friends") { actions.sharedLists() } else null,
                if (com.sonora.player.BuildConfig.YOUTUBE) ShortcutItem("Radio", null, icon = L.drawable.lucide_ic_radio, sub = "Live stations, near and far") { actions.radio() } else null,
            )
            // The four cards are one liquid: they split out of Liked songs when Library opens, and a pressed card
            // swells and runs into its neighbours before springing back.
            val goo = com.sonora.player.ui.fluid.rememberGoo()
            com.sonora.player.ui.fluid.GooGroup(
                goo, MaterialTheme.colorScheme.surfaceContainerHigh, Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), softness = 6.dp, rim = 0.35f,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    tiles.chunked(2).forEachIndexed { r, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { c, item ->
                                val i = r * 2 + c
                                val from = when (i) { 0 -> null; 1, 2 -> 0; else -> 1 }
                                GooTile(
                                    item,
                                    Modifier.weight(1f).gooPiece(
                                        goo, i, 20.dp, pourFrom = from, delayMs = 90L * i,
                                        fill = tileColours(item),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (com.sonora.player.BuildConfig.YOUTUBE && signedIn) {
            item {
                com.sonora.player.ui.components.SectionHeader("YouTube Music")
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Albums" to com.sonora.player.youtube.YtBrowse.LIBRARY_ALBUMS,
                        "Artists" to com.sonora.player.youtube.YtBrowse.LIBRARY_ARTISTS,
                        "History" to com.sonora.player.youtube.YtBrowse.HISTORY,
                    ).forEach { (label, id) ->
                        Text(
                            label, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { actions.yt(id) }.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            // Your YouTube Music playlists as big cards, like Home's rows.
            if (feed.ytPlaylists.isNotEmpty()) item {
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(feed.ytPlaylists, key = { "yt-${it.browseId}" }) { p ->
                        Column(Modifier.width(150.dp).clickable { actions.yt(p.browseId) }) {
                            Artwork(
                                com.sonora.player.youtube.hiResThumb(p.thumbnail, 400)?.let(Uri::parse),
                                Modifier.size(150.dp), RoundedCornerShape(12.dp), L.drawable.lucide_ic_list_music,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(p.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                p.subtitle.ifBlank { "YouTube Music playlist" }, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else if (com.sonora.player.BuildConfig.YOUTUBE) {
            item {
                ListRow("Connect YouTube Music", "Sign in to see your playlists here", null, fallback = L.drawable.lucide_ic_log_in) { actions.ytLogin() }
            }
        }

        // Smart playlists as colour tiles.
        item { com.sonora.player.ui.components.SectionHeader("Made for you") }
        item {
            val tints = listOf(listOf(Color(0xFFB4235A), Color(0xFFFF7A59)), listOf(Color(0xFF2B4FD8), Color(0xFF7C3AED)),
                listOf(Color(0xFF0E7C86), Color(0xFF34C759)), listOf(Color(0xFF4338CA), Color(0xFF0EA5E9)))
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(smart, key = { _, it -> "smart-${it.first}" }) { i, (id, icon) ->
                    Column(Modifier.width(150.dp).clickable { actions.playlist(id) }) {
                        Box(
                            Modifier.size(150.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Brush.linearGradient(tints[i % tints.size])),
                        ) {
                            LIcon(icon, null, tint = Color.White.copy(alpha = 0.9f), size = 34.dp, modifier = Modifier.align(Alignment.TopStart).padding(14.dp))
                            Text(
                                SmartPlaylists.name(id), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).padding(14.dp),
                            )
                        }
                    }
                }
            }
        }

        // Saved from online: playlists and albums you kept, and the DJ's mixes.
        if (saved.isNotEmpty()) {
            item { com.sonora.player.ui.components.SectionHeader("Saved") }
            item {
                androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(saved, key = { "sv-${it.id}" }) { l ->
                        Column(Modifier.width(150.dp).clickable { actions.saved(l.id) }) {
                            Box {
                                Artwork(l.art?.let { com.sonora.player.youtube.hiResThumb(it, 360) ?: it }?.let(Uri::parse), Modifier.size(150.dp), RoundedCornerShape(12.dp), L.drawable.lucide_ic_list_music)
                                if (l.fromDj) Box(
                                    Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 3.dp),
                                ) { Text("DJ", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(l.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(songCount(l.songs.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Your own playlists.
        item {
            com.sonora.player.ui.components.SectionHeader("Your playlists") {
                com.sonora.player.ui.components.AppButton(onClick = { creating = true }, small = true, solid = false) {
                    LIcon(L.drawable.lucide_ic_plus, null, size = 16.dp); Spacer(Modifier.width(6.dp)); Text("New")
                }
            }
        }
        if (playlists.isEmpty()) {
            item {
                Text(
                    "Make a playlist from any song's menu, or tap New.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        } else item {
            androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(playlists, key = { "pl-${it.id}" }) { p ->
                    Column(Modifier.width(150.dp).clickable { actions.playlist(p.id) }) {
                        Box(
                            Modifier.size(150.dp).clip(RoundedCornerShape(12.dp))
                                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(tint(p.name), tint(p.name + "x")))),
                            contentAlignment = Alignment.Center,
                        ) { LIcon(L.drawable.lucide_ic_list_music, null, tint = Color.White, size = 44.dp) }
                        Spacer(Modifier.height(6.dp))
                        Text(p.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(songCount(p.songCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (creating) {
        TextInputDialog("New playlist", "", "Create", { creating = false }) { vm.createPlaylist(it); creating = false }
    }
}

@Composable
fun ListRow(
    title: String,
    subtitle: String,
    art: Uri?,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(8.dp),
    @DrawableRes fallback: Int = L.drawable.lucide_ic_music,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().flowing().liquidPress(0.98f).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(art, Modifier.size(48.dp), shape, fallback)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) trailing()
        else LIcon(L.drawable.lucide_ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
    }
}

// ------------------------------------------------------------------ detail screens

@Composable
fun DetailTopBar(onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.sonora.player.ui.components.TopCircle(L.drawable.lucide_ic_chevron_left, "Back", onBack)
        Spacer(Modifier.weight(1f))
        actions()
    }
}

@Composable
fun DetailHeader(art: Uri?, title: String, subtitle: String, meta: String, @DrawableRes fallback: Int = L.drawable.lucide_ic_disc_3, round: Boolean = false) {
    val shape = if (round) CircleShape else RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(top = 8.dp), contentAlignment = Alignment.Center) {
            // A soft glow of the artwork's own colours behind it.
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                Artwork(
                    art,
                    Modifier.size(220.dp)
                        .graphicsLayer { scaleX = 1.06f; scaleY = 1.06f; translationY = 16.dp.toPx(); alpha = 0.6f }
                        .blur(40.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded),
                    shape, fallback,
                )
            }
            Artwork(art, Modifier.size(220.dp), shape, fallback)
        }
        Spacer(Modifier.height(20.dp))
        Text(
            title, style = MaterialTheme.typography.headlineSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(2.dp))
        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(18.dp))
    }
}

private fun meta(songs: List<Song>) = "${songs.size} songs • ${formatLongDuration(songs.sumOf { it.durationMs })}"

/** What an album or artist page shows when it isn't on this phone: a way back, and a way to find it. */
@Composable
internal fun MissingPage(title: String, body: String, actions: UiActions, search: Boolean = false) {
    Column(Modifier.fillMaxSize().then(Modifier.statusBarsPadding())) {
        DetailTopBar(onBack = { actions.back() })
        Spacer(Modifier.height(48.dp))
        com.sonora.player.ui.components.EmptyState(L.drawable.lucide_ic_mic_vocal, title, body,
            action = if (!search) null else ({ com.sonora.player.ui.components.AppButton(onClick = { actions.searchYouTube() }) { Text("Search") } }))
    }
}

@Composable
fun AlbumScreen(vm: MainViewModel, albumId: Long, actions: UiActions) {
    val albums by vm.albums.collectAsStateWithLifecycle()
    val artists by vm.artists.collectAsStateWithLifecycle()
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    val album = albums.firstOrNull { it.id == albumId }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    if (album == null) { MissingPage("This album isn't on your phone", "It may have been deleted or moved.", actions); return }
    val more = remember(album, artists) { artists.firstOrNull { it.name == album.artist }?.albums.orEmpty().filter { it.id != album.id } }
    // The whole page takes the cover's colours; nothing shows until they're known (a moment), so it never flashes
    // the theme's colours first.
    val tone = rememberSettledTone(album.artUri) ?: return
    val facts by androidx.compose.runtime.produceState<com.sonora.player.data.MusicFacts?>(null, album.id) { value = vm.c.facts.album(album.title, album.artist) }
    val barcode = rememberBarcode(vm, album.title, album.artist)
    val lossless = remember(album) { album.songs.isNotEmpty() && album.songs.all { it.extension in LOSSLESS_FILES } }
    val quality = if (lossless) "Lossless" else null
    // Tags often list several ("Alternative;Indie Rock;Dance"): the first is the one the record is filed under.
    val genre = remember(album) { album.songs.firstNotNullOfOrNull { it.genre?.split(';', '/', ',', '|')?.firstOrNull()?.trim()?.takeIf(String::isNotBlank) } } ?: facts?.genre
    val year = album.year.takeIf { it > 0 } ?: facts?.year
    TonedPage(tone, accentTitles = true) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
            item(key = "hero") {
                AlbumHero(
                    tone, album.artUri, "album:${album.id}", album.title, album.artist,
                    listOfNotNull(year?.toString(), quality).joinToString(" · "), tags = listOfNotNull("Album", genre),
                    onBack = { actions.back() }, onPlay = { vm.play(album.songs) }, onShuffle = { vm.shuffle(album.songs) },
                    onArtist = { actions.artist(album.artist) }, glitch = vm.settings.collectAsStateWithLifecycle().value.glitchCovers,
                    topActions = {
                        ToneCircle(L.drawable.lucide_ic_share_2, "Share a card", tone, size = 42.dp, over = tone.bleed) {
                            com.sonora.player.ui.share.ShareCards.open = com.sonora.player.ui.share.ShareContent(album.title, album.artist, album.artUri, listOfNotNull(year?.toString(), songCount(album.songs.size)).joinToString(" · "))
                        }
                        ToneCircle(L.drawable.lucide_ic_pencil, "Edit tags", tone, size = 42.dp, over = tone.bleed) { actions.editAlbumTags(album.id) }
                        ToneCircle(L.drawable.lucide_ic_list_plus, "Add to playlist", tone, size = 42.dp, over = tone.bleed) { actions.addToPlaylist(album.songs) }
                    },
                )
            }
            itemsIndexed(album.songs, key = { _, s -> s.id }) { i, song ->
                SongRow(
                    song, { vm.play(album.songs, i) }, actions.song, isCurrent = nowId == song.id,
                    // Only the songs someone else is on say so: the album's own artist is already in the header.
                    subtitle = song.artist.takeIf { !it.equals(album.artist, ignoreCase = true) && it != "<unknown>" }.orEmpty(),
                    leading = { TrackNumber(if (song.trackNumber % 1000 > 0) song.trackNumber % 1000 else i + 1, nowId == song.id) },
                )
            }
            item(key = "footer") { AlbumFooter(album.songs.size, album.durationMs, quality, facts?.releasedText, facts?.copyright, barcode) }
            if (more.isNotEmpty()) {
                item {
                    com.sonora.player.ui.components.SectionHeader("More by ${album.artist}") {
                        com.sonora.player.ui.components.AppButton(onClick = { actions.artist(album.artist) }, small = true, solid = false) { Text("Artist") }
                    }
                }
                item { AlbumRow(more, actions) }
            }
        }
        val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 500 } }
        StatusBarScrim(scrolled)
    }
}

private val LOSSLESS_FILES = setOf("FLAC", "WAV", "ALAC", "AIFF", "AIF", "APE", "WV")

@Composable
fun ArtistScreen(vm: MainViewModel, name: String, actions: UiActions) {
    val artists by vm.artists.collectAsStateWithLifecycle()
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    val artist = artists.firstOrNull { it.name == name }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    HeroStatusBar(list)
    // Their YouTube Music page, found by name (GitHub build): shown in place of an empty page when they aren't on
    // the phone, and linked from the page when they are.
    // (looked up yet, their page's id)
    val online by androidx.compose.runtime.produceState(!com.sonora.player.BuildConfig.YOUTUBE to null as String?, name) {
        if (!com.sonora.player.BuildConfig.YOUTUBE) return@produceState
        value = true to runCatching { vm.yt.artistId(name) }.getOrNull()
    }
    val (ytLooked, ytId) = online
    if (artist == null) {
        ytId?.let { com.sonora.player.ui.youtube.YtBrowseScreen(vm, it, actions); return }
        // Still looking them up online: a calm page, not "no songs" flashing first.
        if (!ytLooked) { Box(Modifier.fillMaxSize()); return }
        MissingPage("No songs by $name on your phone", if (com.sonora.player.BuildConfig.YOUTUBE) "Search YouTube Music to hear more from them." else "Search to find them, or a station that plays them.", actions, search = true)
        return
    }
    val tracks = remember(artist) { artist.songs.map { com.sonora.player.data.Track.Local(it) } }
    val likedKeys by vm.likedArtistKeys.collectAsStateWithLifecycle()
    val liked = com.sonora.player.data.ArtistLikes.key(artist.name) in likedKeys
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
            item(key = "hero") {
                // The same head as an artist's online page: their photo across the top, the name in big type.
                com.sonora.player.ui.youtube.ArtistHero(
                    artist.name,
                    listOf(if (artist.albums.size == 1) "1 album" else "${artist.albums.size} albums", meta(artist.songs)).joinToString(" · "),
                    artist.artUri, vm, actions, liked,
                    onLike = { vm.toggleArtistLike(artist.name, null, artist.artUri?.toString()) },
                    onPlay = { vm.play(artist.songs) }, onShuffle = { vm.shuffle(artist.songs) }, onRadio = null,
                    badge = if (ytId != null) "Also on YouTube Music" else "On your phone",
                    onBadge = ytId?.let { id -> { actions.yt(id) } },
                )
            }
            // What you play most of theirs, numbered in big pale type; then everything.
            val insights = vm.insights.value
            val plays = insights?.topSongs.orEmpty().filter { t -> t.artist.contains(artist.name, ignoreCase = true) }.map { it.title.lowercase() }
            val top = (artist.songs.sortedBy { s -> plays.indexOf(s.title.lowercase()).let { if (it < 0) Int.MAX_VALUE else it } }).take(5)
            if (artist.songs.size > 5) {
                item(key = "top-h") { HomeHeader("Top songs") }
                itemsIndexed(top, key = { _, s -> "top-" + s.id }) { i, song ->
                    SongRow(
                        song, { vm.play(top, i) }, actions.song, isCurrent = nowId == song.id, subtitle = song.album,
                        leading = {
                            Text(
                                "${i + 1}", maxLines = 1, softWrap = false, modifier = Modifier.width(44.dp),
                                color = if (nowId == song.id) Color(0xFFE5243B) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
                                style = MaterialTheme.typography.displaySmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black, fontSize = 36.sp, lineHeight = 36.sp, letterSpacing = (-1.5).sp),
                            )
                        },
                    )
                }
            }
            if (artist.albums.isNotEmpty()) {
                item { HomeHeader("Albums") }
                item { AlbumRow(artist.albums, actions) }
            }
            item { HomeHeader(if (artist.songs.size > 5) "All songs · ${artist.songs.size}" else "Songs") }
            itemsIndexed(artist.songs, key = { _, s -> s.id }) { i, song ->
                SongRow(song, { vm.play(artist.songs, i) }, actions.song, isCurrent = nowId == song.id, subtitle = song.album)
            }
            ytId?.let { id ->
                item(key = "yt-all") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        com.sonora.player.ui.components.AppButton(solid = false, onClick = { actions.yt(id) }) { Text("All their songs on YouTube Music") }
                    }
                }
            }
        }
        val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 500 } }
        StatusBarScrim(scrolled)
    }
}

@Composable
fun CollectionScreen(title: String, subtitle: String, songs: List<Song>, actions: UiActions, loading: Boolean = false) {
    val vm = actions.vm
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    HeroStatusBar(list)
    val tracks = remember(songs) { songs.map { com.sonora.player.data.Track.Local(it) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
            item(key = "hero") {
                CollectionHero(
                    tracks, title, listOf(subtitle, meta(songs)).filter { it.isNotBlank() }.joinToString(" · "),
                    heroColors(songs.firstOrNull()?.artUri, listOf(Color(0xFF3B2F8F), Color(0xFF0E7C86))), actions,
                    badge = { LIcon(L.drawable.lucide_ic_list_music, null, tint = Color.White, size = 22.dp) },
                    shuffleLabel = "Shuffle",
                    topActions = { HeroCircle(L.drawable.lucide_ic_list_plus, "Add to playlist") { actions.addToPlaylist(songs) } },
                    onPlay = { vm.play(songs) }, onShuffle = { vm.shuffle(songs) },
                )
            }
            if (loading) {
                // Still loading: keep the page calm instead of flashing an empty state.
            } else if (songs.isEmpty()) {
                item { EmptyState(L.drawable.lucide_ic_list_music, "Nothing here yet", "Songs you add will show up here.") }
            } else {
                item { com.sonora.player.ui.components.SectionHeader("Artists in here") }
                item { ArtistsRow(tracks, { if (it == 1) "1 song" else "$it songs" }) { t -> vm.playTracks(t) } }
                item { com.sonora.player.ui.components.SectionHeader("Songs · ${songs.size}") }
            }
            itemsIndexed(songs, key = { _, s -> s.id }) { i, song ->
                SongRow(song, { vm.play(songs, i) }, actions.song, isCurrent = nowId == song.id)
            }
        }
        val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 500 } }
        StatusBarScrim(scrolled)
    }
}

@Composable
fun PlaylistScreen(vm: MainViewModel, id: Long, actions: UiActions) {
    if (id < 0) {
        val loaded by remember(id) { vm.smartPlaylist(id) }.collectAsState(initial = null)
        val songs = loaded.orEmpty()
        CollectionScreen(SmartPlaylists.name(id), "", songs, actions, loading = loaded == null)
        return
    }
    val name by remember(id) { vm.playlistName(id) }.collectAsState(initial = "")
    val loadedEntries by remember(id) { vm.playlistEntries(id) }.collectAsState(initial = null)
    val entries = loadedEntries.orEmpty()
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val songs = entries.map { it.second }
    var sharing by remember { mutableStateOf(false) }
    val shareScope = androidx.compose.runtime.rememberCoroutineScope()
    val shareContext = androidx.compose.ui.platform.LocalContext.current
    if (sharing) NewList(vm, { sharing = false }, name.orEmpty()) { n ->
        shareScope.launch {
            try { actions.sharedList(vm.c.sharedLists.make(n, songs.map { com.sonora.player.data.SharedSong.of(com.sonora.player.data.Track.Local(it)) }).code) }
            catch (e: com.sonora.player.data.CloudException) { com.sonora.player.ui.fluid.Island.say(shareContext, e.message ?: "Couldn't share it") }
            sharing = false
        }
    }
    val exporter = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("audio/x-mpegurl"),
    ) { uri -> if (uri != null) vm.exportPlaylist(uri, name ?: "Playlist", songs) }

    // Local copy so drag-reorder feels instant; persisted on drop.
    val order = remember(entries) { mutableStateListOf(*entries.toTypedArray()) }
    val reorder = rememberDragReorder(64.dp) { from, to ->
        val moved = order.removeAt(from)
        order.add(to, moved)
        vm.reorderPlaylist(order.map { it.first })
    }

    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    HeroStatusBar(list)
    val tracks = remember(songs) { songs.map { com.sonora.player.data.Track.Local(it) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
            item(key = "hero") {
                CollectionHero(
                    tracks, name ?: "", meta(songs),
                    heroColors(songs.firstOrNull()?.artUri, listOf(Color(0xFF3B2F8F), Color(0xFF0E7C86))), actions,
                    badge = { LIcon(L.drawable.lucide_ic_list_music, null, tint = Color.White, size = 22.dp) },
                    shuffleLabel = "Shuffle",
                    topActions = {
                        HeroCircle(if (editing) L.drawable.lucide_ic_check else L.drawable.lucide_ic_arrow_down_up, "Reorder") { editing = !editing }
                        HeroCircle(L.drawable.lucide_ic_pencil, "Rename") { renaming = true }
                        if (songs.isNotEmpty() && com.sonora.player.data.Cloud.together) HeroCircle(L.drawable.lucide_ic_users, "Share with friends") { sharing = true }
                        if (songs.isNotEmpty()) HeroCircle(L.drawable.lucide_ic_share, "Export as a file") {
                            exporter.launch((name ?: "Playlist").replace(Regex("""[\\/:*?"<>|]"""), "_") + ".m3u8")
                        }
                        HeroCircle(L.drawable.lucide_ic_trash_2, "Delete") { deleting = true }
                    },
                    onPlay = { vm.play(songs) }, onShuffle = { vm.shuffle(songs) },
                )
            }
            if (loadedEntries == null) {
                // Loading.
            } else if (songs.isEmpty()) {
                item { EmptyState(L.drawable.lucide_ic_list_plus, "Empty playlist", "Use “Add to playlist” from any song's menu.") }
            } else {
                item { com.sonora.player.ui.components.SectionHeader("Artists in this playlist") }
                item { ArtistsRow(tracks, { if (it == 1) "1 song" else "$it songs" }) { t -> vm.playTracks(t) } }
                item {
                    com.sonora.player.ui.components.SectionHeader(if (editing) "Drag to reorder" else "Songs · ${songs.size}") {
                        if (editing) com.sonora.player.ui.components.AppButton(onClick = { editing = false }, small = true) { Text("Done") }
                    }
                }
            }
            itemsIndexed(order, key = { _, e -> e.first.entryId }) { i, (entry, song) ->
                val rowActions = SongActions(
                    onPlayNext = actions.song.onPlayNext, onAddToQueue = actions.song.onAddToQueue,
                    onAddToPlaylist = actions.song.onAddToPlaylist, onToggleFavorite = actions.song.onToggleFavorite,
                    isFavorite = actions.song.isFavorite, onGoToAlbum = actions.song.onGoToAlbum,
                    onGoToArtist = actions.song.onGoToArtist, onRemove = { vm.removeFromPlaylist(entry.entryId) },
                    onEditTags = actions.song.onEditTags,
                )
                SongRow(
                    song, { vm.play(order.map { it.second }, i) }, rowActions,
                    modifier = reorder.rowModifier(i).height(64.dp),
                    isCurrent = nowId == song.id,
                    leading = if (editing) {
                        {
                            Box(Modifier.size(50.dp).dragHandle(reorder, i, order.size), contentAlignment = Alignment.Center) {
                                LIcon(L.drawable.lucide_ic_grip_vertical, "Drag to reorder")
                            }
                        }
                    } else null,
                )
            }
        }
        val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 500 } }
        StatusBarScrim(scrolled)
    }

    if (renaming) {
        TextInputDialog("Rename playlist", name ?: "", "Save", { renaming = false }) { vm.renamePlaylist(id, it); renaming = false }
    }
    if (deleting) {
        com.sonora.player.ui.components.AppDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete “${name ?: ""}”?") },
            text = { Text("The songs stay on your phone; only the playlist is removed.") },
            confirmButton = { com.sonora.player.ui.components.AppButton(small = true, onClick = { vm.deletePlaylist(id); deleting = false; actions.back() }) { Text("Delete") } },
            dismissButton = { com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Home-style hero card for a Library tab: a blurred mosaic of artwork behind a big number, a summary line and
 * two pills (solid white + glass).
 */
@Composable
fun TabHero(
    arts: List<Uri>,
    label: String,
    big: String,
    unit: String,
    line: String,
    primary: Pair<String, () -> Unit>,
    primaryIcon: Int,
    secondary: Pair<String, () -> Unit>? = null,
    secondaryIcon: Int = L.drawable.lucide_ic_play,
    inset: androidx.compose.ui.unit.Dp = 16.dp,
    /** Music from here is playing right now: the bite says so, with bars that move to it. */
    playingHere: Boolean = false,
    /** The icon beside [label] in the bite: a phone for "On this phone". */
    labelIcon: Int = L.drawable.lucide_ic_smartphone,
) {
    val white = Color.White
    val mosaic = arts.distinct().take(6)
    // Fluid glass: the label sits in a soft bite out of the card's top corner.
    val shape = remember { com.sonora.player.ui.components.NotchShape(26.dp, 14.dp, topEnd = 150.dp to 40.dp) }
    Box(Modifier.fillMaxWidth().padding(horizontal = inset, vertical = 8.dp)) {
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF3B2F8F), Color(0xFF0E7C86)))),
    ) {
        // Blurred at quarter size (same look, a fraction of the GPU work as covers load).
        com.sonora.player.ui.components.BlurredMosaic(mosaic, Modifier.matchParentSize(), blur = 40.dp)
        Box(
            Modifier.matchParentSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.30f), Color.Black.copy(alpha = 0.55f))),
            ),
        )
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(big, color = white, fontSize = 56.sp, lineHeight = 58.sp, fontWeight = FontWeight.Bold)
                Text(" $unit", color = white.copy(alpha = 0.9f), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
            }
            Text(line, style = MaterialTheme.typography.bodyLarge, color = white.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.height(44.dp).clip(RoundedCornerShape(50)).background(white).clickable(onClick = primary.second).padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LIcon(primaryIcon, null, tint = Color.Black, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(primary.first, color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                if (secondary != null) {
                    Row(
                        Modifier.height(44.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.28f))
                            .clickable(onClick = secondary.second).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(secondaryIcon, null, tint = white, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(secondary.first, color = white, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
        // In the bite: where these come from.
        Row(
            Modifier.align(Alignment.TopEnd).width(150.dp).height(40.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.animation.AnimatedContent(playingHere, label = "biteLabel") { live ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (live) LiveBars(MaterialTheme.colorScheme.primary)
                    else LIcon(labelIcon, null, tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f), size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (live) "Playing here" else if (label == label.uppercase()) label.lowercase().replaceFirstChar { it.uppercase() } else label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Three little bars bouncing out of step, like a level meter: "this is playing". */
@Composable
private fun LiveBars(color: Color) {
    // Songs sits built beside the Library page you're on (and Library beside Search): off-screen or under the full
    // player, still bars instead of an animation ticking every frame.
    if (!com.sonora.player.ui.components.LocalOnScreen.current.value || com.sonora.player.ui.components.LocalPlayerCovering.current.value) {
        androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
            val w = size.width / 5
            for (i in 0 until 3) {
                val h = size.height * 0.5f
                drawRoundRect(color, androidx.compose.ui.geometry.Offset(i * 2 * w, size.height - h), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
            }
        }
        return
    }
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "bars")
    val phase by t.animateFloat(
        0f, (2 * Math.PI).toFloat(),
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)),
        label = "barsPhase",
    )
    androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
        val w = size.width / 5
        for (i in 0 until 3) {
            val h = size.height * (0.35f + 0.65f * (0.5f + 0.5f * kotlin.math.sin(phase * (i + 1) + i * 1.9f)))
            drawRoundRect(color, androidx.compose.ui.geometry.Offset(i * 2 * w, size.height - h), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
        }
    }
}

internal fun songCount(n: Int) = if (n == 1) "1 song" else "$n songs"

/** A card's own colours (a diagonal gradient), painted as part of the liquid (see gooPiece's fill). */
private fun tileColours(item: ShortcutItem): List<Color> = when {
    item.liked -> listOf(Color(0xFFFF5E7E), Color(0xFFE0123F))
    item.replay -> listOf(Color(0xFF9D7BFF), Color(0xFF5B2EE0))
    item.icon == L.drawable.lucide_ic_link -> listOf(Color(0xFF5B8DEF), Color(0xFF2F55C8))
    item.icon == L.drawable.lucide_ic_circle_arrow_down || item.icon == L.drawable.lucide_ic_radio -> listOf(Color(0xFF2FD3B4), Color(0xFF0B8C7E))
    else -> listOf(Color(0xFFFFB054), Color(0xFFF2672E))
}

/**
 * A Library card: a slab of coloured liquid (painted by its group, see GooGroup) with a live icon on it, the name and
 * what's inside, and a large faint copy of the icon sinking off its corner.
 */
@Composable
private fun GooTile(item: ShortcutItem, modifier: Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val icon = when {
        item.liked -> L.drawable.lucide_ic_heart
        item.replay -> L.drawable.lucide_ic_rotate_ccw
        else -> item.icon ?: L.drawable.lucide_ic_music
    }
    Box(
        // No grey press highlight: the card's liquid swelling is the feedback.
        modifier.height(92.dp).clip(shape).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            onClickLabel = item.title, onClick = item.onClick,
        ),
    ) {
        // The big faint icon, cut off by the card's corner.
        LIcon(
            icon, null, tint = Color.White.copy(alpha = 0.16f), size = 78.dp,
            modifier = Modifier.align(Alignment.BottomEnd).graphicsLayer { translationX = 18.dp.toPx(); translationY = 20.dp.toPx(); rotationZ = -12f },
        )
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
            when {
                item.liked -> com.sonora.player.ui.fluid.BeatingHeart(32.dp, color = Color.White, rings = true)
                item.replay -> com.sonora.player.ui.fluid.TurningReplay(22.dp)
                icon == L.drawable.lucide_ic_circle_arrow_down -> com.sonora.player.ui.fluid.LandingArrow(24.dp)
                else -> LIcon(icon, null, tint = Color.White, size = 22.dp)
            }
            Spacer(Modifier.weight(1f))
            Text(item.title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.sub?.let { Text(it, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}


/** The Songs tab's head: how many songs in big type with the cut, your newest covers fanned beside it, Shuffle and Play. */
@Composable
private fun SongsHero(count: Int, line: String, arts: List<Uri?>, onShuffle: () -> Unit, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                BigTitle("%,d".format(count), size = 72f)
                Text(
                    if (count == 1) "song on this phone" else "songs on this phone",
                    style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // A fan of the newest covers, tilted like cards in a hand.
            val fan = arts.filterNotNull().take(3)
            if (fan.isNotEmpty()) Box(Modifier.size(width = 118.dp, height = 104.dp)) {
                fan.forEachIndexed { i, u ->
                    Artwork(
                        u,
                        Modifier.align(Alignment.BottomEnd).offset(x = (-i * 22).dp, y = (-i * 6).dp)
                            .graphicsLayer { rotationZ = (i - 1) * -8f }.size(72.dp)
                            .shadow(6.dp, RoundedCornerShape(10.dp)),
                        RoundedCornerShape(10.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.sonora.player.ui.components.AppButton(onClick = onShuffle, modifier = Modifier.weight(1f).height(50.dp)) {
                LIcon(L.drawable.lucide_ic_shuffle, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Shuffle all")
            }
            com.sonora.player.ui.components.AppButton(onClick = onPlay, solid = false, modifier = Modifier.weight(1f).height(50.dp)) {
                LIcon(L.drawable.lucide_ic_play, null, size = 18.dp); Spacer(Modifier.width(8.dp)); Text("Play")
            }
        }
    }
}

/** A recently added song as a colour card: the cover's colour, the cover, the title in heavy type. */
@Composable
private fun ColourSongCard(song: Song, onClick: () -> Unit) {
    val c = rememberCardColours(song.artUri?.toString())
    val current = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull() == song.id
    Column(
        Modifier.width(140.dp).clip(RoundedCornerShape(14.dp)).background(c.bg)
            .clickable(onClickLabel = "Play ${song.title}", onClick = onClick).padding(10.dp),
    ) {
        if (current) com.sonora.player.ui.components.NowPlayingArtwork(song.artUri, Modifier.size(120.dp), RoundedCornerShape(10.dp))
        else Artwork(song.artUri, Modifier.size(120.dp), RoundedCornerShape(10.dp))
        Spacer(Modifier.height(8.dp))
        Text(
            song.title, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black, letterSpacing = (-0.3).sp, lineHeight = 17.sp),
        )
        Text(song.artist, color = c.ink.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
    }
}

/** A letter of the A–Z list in big pale type. */
@Composable
private fun LetterHeader(ch: Char) {
    Text(
        ch.toString(), maxLines = 1,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
        style = MaterialTheme.typography.displayMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black, fontSize = 52.sp, lineHeight = 52.sp, letterSpacing = (-2).sp),
        modifier = Modifier.padding(start = 14.dp, top = 14.dp).semantics { heading() },
    )
}

/** The song that's playing sits on a strip of its cover's colour. */
@Composable
internal fun Modifier.nowStrip(current: Boolean, art: Uri?): Modifier {
    if (!current) return this
    val c = rememberCardColours(art?.toString())
    return this.padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.bg.copy(alpha = 0.35f))
}


/** Liked songs as a red bar pinned at the top of Library: fanned covers, how many, and Play. */
@Composable
private fun LikedPin(vm: MainViewModel, actions: UiActions) {
    val liked by vm.likedTracks.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp).height(64.dp).clip(shape)
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFFE5243B), Color(0xFF9E1230))))
            .clickable(onClickLabel = "Open liked songs", onClick = actions::liked)
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fan = liked.take(3).map { it.art }
        Box(Modifier.width(if (fan.isEmpty()) 40.dp else (40 + (fan.size - 1) * 14).dp).height(44.dp)) {
            if (fan.isEmpty()) Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_heart, null, tint = Color.White, size = 20.dp)
            }
            fan.forEachIndexed { i, u ->
                Artwork(
                    u, Modifier.align(Alignment.CenterStart).offset(x = (i * 14).dp).graphicsLayer { rotationZ = (i - 1) * 6f }.size(40.dp)
                        .shadow(4.dp, RoundedCornerShape(8.dp)),
                    RoundedCornerShape(8.dp),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Liked songs", color = Color.White, maxLines = 1,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Black, letterSpacing = (-0.3).sp),
            )
            Text(
                if (liked.isEmpty()) "Tap the heart on any song" else if (liked.size == 1) "1 song" else "${liked.size} songs",
                color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            )
        }
        if (liked.isNotEmpty()) Box(
            Modifier.size(44.dp).clip(CircleShape).background(Color.White).clickable(onClickLabel = "Play liked songs") { vm.playTracks(liked) },
            contentAlignment = Alignment.Center,
        ) { LIcon(L.drawable.lucide_ic_play, null, tint = Color(0xFFE5243B), size = 20.dp) }
    }
}

/** "3 shows" once you follow some; otherwise what Podcasts is. */
@Composable
private fun podcastSub(vm: com.sonora.player.ui.MainViewModel): String {
    val subs by vm.c.podcasts.subscriptions.collectAsStateWithLifecycle()
    return if (subs.isEmpty()) "Shows, news and stories" else "${subs.size} show${if (subs.size == 1) "" else "s"}"
}
