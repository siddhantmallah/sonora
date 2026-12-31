package com.sonora.player.ui.screens

import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.sonora.player.ui.fluid.liquidPress
import com.sonora.player.ui.fluid.flowing
import com.sonora.player.ui.components.liquidNeck
import com.sonora.player.ui.components.bounceClick
import androidx.compose.foundation.border
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.togetherWith
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.ui.Load
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.components.SongRow
import com.sonora.player.ui.youtube.YtSearchResults
import com.sonora.player.ui.youtube.shelves
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color as C
import com.sonora.player.youtube.YtPage
import com.sonora.player.youtube.YtSearchFilter
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import com.sonora.player.data.Song
import java.text.Normalizer
import com.composables.icons.lucide.R as L

private val diacritics = Regex("\\p{Mn}+")
private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(diacritics, "")

/** A song with its search text worked out once (lowercase, accents stripped), so typing doesn't redo it per key. */
private class SongKey(val song: Song, val title: String, val titleArtist: String, val full: String)

/** The normalised search text for the whole library, built once per library change (off the main thread). */
private var songIndexCache: Pair<List<Song>, List<SongKey>>? = null

private fun songIndex(songs: List<Song>): List<SongKey> {
    songIndexCache?.let { (list, index) -> if (list === songs) return index }
    val index = songs.map { s ->
        val ta = norm("${s.title} ${s.artist}")
        // Same as norm("title artist album"): normalising never reaches across a space, so the pieces join up exactly.
        SongKey(s, norm(s.title), ta, ta + " " + norm(s.album))
    }
    songIndexCache = songs to index
    return index
}

/**
 * Recent searches, kept on the device (most recent first). Read once per app run, off the main thread (see
 * [preloadSearchHistory]); a change made before that finishes reads it right away so nothing is lost.
 */
private object SearchHistory {
    private const val KEY = "recent"
    private var appContext: android.content.Context? = null
    private var prefs: android.content.SharedPreferences? = null
    var items by mutableStateOf(emptyList<String>())
        private set

    private fun read(p: android.content.SharedPreferences) = p.getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }

    suspend fun load(context: android.content.Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        val (p, saved) = withContext(Dispatchers.IO) {
            val p = app.getSharedPreferences("search", android.content.Context.MODE_PRIVATE)
            p to read(p)
        }
        if (prefs == null) { prefs = p; items = saved }
    }

    private fun loadNow(): android.content.SharedPreferences? {
        prefs?.let { return it }
        val p = appContext?.getSharedPreferences("search", android.content.Context.MODE_PRIVATE) ?: return null
        prefs = p
        items = read(p)
        return p
    }

    fun add(q: String) {
        val t = q.trim()
        if (t.length < 2) return
        loadNow()
        save(listOf(t) + items.filterNot { it.equals(t, ignoreCase = true) })
    }
    fun remove(q: String) { loadNow(); save(items - q) }
    fun clear() { loadNow(); save(emptyList()) }
    private fun save(list: List<String>) {
        items = list.take(12)
        prefs?.edit()?.putString(KEY, items.joinToString("\n"))?.apply()
    }
}

/** Reads recent searches in the background ahead of time, so the Search tab opens with them already there. */
suspend fun preloadSearchHistory(context: android.content.Context) = SearchHistory.load(context)

@Composable
fun SearchScreen(vm: MainViewModel, actions: UiActions) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val history = SearchHistory
    LaunchedEffect(Unit) { history.load(context) }
    var query by rememberSaveable { mutableStateOf("") }
    // What the results show; typing only shows suggestions until you submit or pick one.
    var submitted by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }

    fun submit(q: String) {
        query = q
        submitted = q.trim()
        history.add(q)
        focusManager.clearFocus()
    }

    val fold = rememberHeaderCollapse()
    Column(Modifier.fillMaxSize().nestedScroll(fold)) {
        AmbientHeader(
            vm, actions, "Search", collapsed = fold.collapsed,
            titleContent = { BigTitle("Search", Modifier.weight(1f).padding(end = 12.dp)) },
        ) {
            SearchField(
                query, onChange = { query = it; if (it.isBlank()) submitted = "" },
                onSubmit = { submit(query) }, onFocus = { focused = it }, onIdentify = if (com.sonora.player.data.Cloud.identify) ({ actions.identify() }) else null,
            )
        }
        val typing = query.isNotBlank() && query.trim() != submitted
        val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
        // Swiped away to Home or Library while typing: let go of the field so the keyboard doesn't stay up over them.
        LaunchedEffect(tabActive, focused) { if (!tabActive && focused) focusManager.clearFocus() }
        // Back steps out of a search (results → start screen) instead of leaving the Search tab. Not while the player
        // is up: Back closes it, even when this handler was registered after the player's (activity recreated).
        androidx.activity.compose.BackHandler(enabled = query.isNotBlank() && tabActive && !actions.playerBack()) {
            query = ""
            submitted = ""
            focusManager.clearFocus()
        }
        val mode = when {
            query.isBlank() -> 0
            typing -> 1
            else -> 2
        }
        // Search stays built beside Home and Library: off-screen, the playing bars on its results rest.
        val onScreen = androidx.compose.runtime.rememberUpdatedState(tabActive)
        androidx.compose.runtime.CompositionLocalProvider(com.sonora.player.ui.components.LocalOnScreen provides onScreen) {
        androidx.compose.animation.AnimatedContent(
            mode, label = "search",
            transitionSpec = {
                val forward = targetState > initialState
                // Quick: in ~170ms, out in 90ms.
                (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150, delayMillis = 20)) +
                    androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(170, easing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.2f, 1f))) { if (forward) it / 30 else -it / 30 }) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90))
            },
        ) { m ->
            when (m) {
                0 -> SearchHome(vm, actions, history, ::submit)
                1 -> Suggestions(vm, actions, query, ::submit) { query = it }
                // The Play build searches your phone and the radio; the GitHub build searches YouTube Music too.
                else -> if (com.sonora.player.BuildConfig.YOUTUBE) SearchResults(vm, actions, submitted) else PlaySearch(vm, actions, submitted)
            }
        }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onSubmit: () -> Unit, onFocus: (Boolean) -> Unit, onIdentify: (() -> Unit)? = null) {
    val focus = remember { FocusRequester() }
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    // Fluid: once you type, a round Search button splits off the end of the bar like a drop pulling away, joined by a
    // neck of liquid that thins and lets go.
    val split by androidx.compose.animation.core.animateFloatAsState(
        if (query.isNotEmpty()) 1f else 0f,
        androidx.compose.animation.core.spring(dampingRatio = 0.55f, stiffness = 260f), label = "searchSplit",
    )
    val h = 48.dp
    val gap = 8.dp
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp).height(h),
    ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { h.toPx() }
        val gapPx = with(density) { gap.toPx() }
        val fieldRight = wPx - split * (hPx + gapPx)
        val cx = wPx - hPx / 2
        // The bar, the drop and the neck between them, all one liquid.
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val r = hPx / 2
            drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(fieldRight.coerceAtLeast(hPx), hPx), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            if (split > 0.02f) {
                drawCircle(fill, r * split.coerceIn(0f, 1f).let { 0.55f + 0.45f * it }, androidx.compose.ui.geometry.Offset(cx, r))
                liquidNeck(fieldRight, cx, r, r, fill, gapPx * 1.4f)
            }
        }
        Row(
            Modifier.width(with(density) { fieldRight.coerceAtLeast(hPx).toDp() }).fillMaxHeight()
                .clip(RoundedCornerShape(50))
                .clickable { runCatching { focus.requestFocus() } }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LIcon(L.drawable.lucide_ic_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text("Songs, artists, albums, lyrics…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = query, onValueChange = onChange, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        .onFocusChanged { onFocus(it.isFocused) },
                )
            }
            if (query.isEmpty() && onIdentify != null) Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onIdentify), contentAlignment = Alignment.Center,
            ) { LIcon(L.drawable.lucide_ic_mic, "Identify a song playing nearby", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp) }
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                        .clickable { onChange("") },
                    contentAlignment = Alignment.Center,
                ) { LIcon(L.drawable.lucide_ic_x, "Clear", tint = MaterialTheme.colorScheme.surface, size = 13.dp) }
            }
        }
        // The drop: search now.
        if (split > 0.5f) Box(
            Modifier.align(Alignment.CenterEnd).size(h).graphicsLayer { alpha = ((split - 0.5f) / 0.4f).coerceIn(0f, 1f) }
                .bounceClick("Search", shape = CircleShape, onClick = onSubmit),
            contentAlignment = Alignment.Center,
        ) { LIcon(L.drawable.lucide_ic_arrow_right, null, tint = MaterialTheme.colorScheme.onSurface, size = 20.dp) }
    }
}

// ------------------------------------------------------------------ before you type

/** A mood or genre; [personal] moods are tuned to your top language. */
private data class Mood(val name: String, val query: String, val color: Long, val personal: Boolean = false)

private val moods = listOf(
    Mood("Chill", "chill", 0xFF3E7CB1, true), Mood("Party", "party hits", 0xFFD9480F, true),
    Mood("Romance", "romantic", 0xFFC2255C, true), Mood("Workout", "workout", 0xFFB02A2A, true),
    Mood("Focus", "focus instrumental", 0xFF2B8A8A), Mood("Lo-fi", "lofi", 0xFF5F5AA2, true),
    Mood("Bollywood", "bollywood hits", 0xFFB7791F), Mood("Punjabi", "punjabi hits", 0xFF2F7D46),
    Mood("Indie", "indian indie", 0xFF7A5C3E), Mood("Devotional", "devotional", 0xFFA0522D),
    Mood("Hip-hop", "hip hop hits", 0xFF4A4A4A), Mood("Latin", "latin hits", 0xFFB5338A),
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SearchHome(vm: MainViewModel, actions: UiActions, history: SearchHistory, onQuery: (String) -> Unit) {
    val feed by vm.feed.collectAsStateWithLifecycle()
    val moodCards by vm.moodCards.collectAsStateWithLifecycle()
    val profile = feed.profile
    val artists = profile.topArtists.take(10)
    val quick = remember(profile) {
        buildList {
            profile.topArtists.firstOrNull()?.let { add("${it.name} radio") }
            val lang = profile.languages.firstOrNull()?.name
            profile.vibes.take(2).forEach { v -> add(listOfNotNull(v.name, lang).joinToString(" ") + " songs") }
            if (lang != null) add("New $lang songs")
            profile.topArtists.getOrNull(1)?.let { add("Songs like ${it.name}") }
        }.distinct().take(5)
    }
    // Sideways there's room for four mood tiles a row instead of two.
    val moodCols = if (com.sonora.player.ui.components.isLandscapeWide()) 4 else 2
    val ideas by vm.searchIdeas.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        if (ideas.isNotEmpty()) item(key = "ideas") { com.sonora.player.ui.fluid.ContextIdeas(ideas, onQuery) }
        if (history.items.isNotEmpty()) {
            item {
                SectionHeader("Recent") { com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = history::clear) { Text("Clear") } }
            }
            // Recent searches as chips: tap to search again, hold to forget one.
            item(key = "recent") {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    history.items.take(8).forEach { q ->
                        Text(
                            q, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 220.dp).clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .combinedClickable(onClickLabel = "Search $q", onLongClickLabel = "Remove from recent", onLongClick = { history.remove(q) }) { onQuery(q) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }

        if (artists.isNotEmpty()) {
            item { SectionHeader("Your artists") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(artists, key = { "a-${it.name}" }) { a ->
                        val art = profile.artistSeeds[a.name]?.artUri?.let(android.net.Uri::parse)
                        Column(Modifier.width(76.dp).clickable { onQuery(a.name) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            com.sonora.player.ui.components.Artwork(art, Modifier.size(76.dp), CircleShape, L.drawable.lucide_ic_mic_vocal)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                a.name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (quick.isNotEmpty()) {
            item { SectionHeader("Try") }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(quick, key = { "q-$it" }) { q ->
                        Text(
                            q, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { onQuery(q) }.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }

        item { SectionHeader("Browse") }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (com.sonora.player.BuildConfig.YOUTUBE) {
                    BrowseCard("Charts", "Top songs and artists", L.drawable.lucide_ic_trending_up, Modifier.weight(1f)) {
                        actions.yt(com.sonora.player.youtube.YtBrowse.CHARTS)
                    }
                    BrowseCard("Explore", "New releases and moods", L.drawable.lucide_ic_compass, Modifier.weight(1f)) {
                        actions.yt(com.sonora.player.youtube.YtBrowse.EXPLORE)
                    }
                } else {
                    BrowseCard("Radio", "Live stations, near and far", L.drawable.lucide_ic_radio, Modifier.weight(1f)) { actions.radio() }
                    BrowseCard("Podcasts", "Shows, news and stories", L.drawable.lucide_ic_podcast, Modifier.weight(1f)) { actions.podcasts() }
                }
            }
        }
        if (com.sonora.player.BuildConfig.YOUTUBE) item {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowseCard("Podcasts", "Shows, news and stories", L.drawable.lucide_ic_podcast, Modifier.weight(1f)) { actions.podcasts() }
                BrowseCard("Radio", "Live stations, near and far", L.drawable.lucide_ic_radio, Modifier.weight(1f)) { actions.radio() }
            }
        }

        item {
            SectionHeader("Moods & genres")
            // Only once you're on Search: it's built beside Home at launch, and two dozen searches then would crowd
            // Home's own loading (and tune the moods before your taste profile has loaded).
            val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
            LaunchedEffect(tabActive) { if (tabActive && com.sonora.player.BuildConfig.YOUTUBE) vm.loadMoods(moods.map { Triple(it.name, it.query, it.personal) }) }
        }
        // Mood tiles in staggered columns of mixed heights, like a wall of posters.
        item(key = "moods") {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(moodCols) { c ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        moods.filterIndexed { i, _ -> i % moodCols == c }.forEachIndexed { r, m ->
                            val card = moodCards[m.name]
                            val tall = (r + c) % 2 == 0
                            MoodTile(m, card, Modifier.fillMaxWidth().height(if (tall) 168.dp else 118.dp)) {
                                // Open the mood's best playlist; otherwise search for it. The Play build tunes in a station for it.
                                if (!com.sonora.player.BuildConfig.YOUTUBE) vm.playSkyMix(m.name, m.query)
                                else card?.playlistId?.let { actions.yt(it) } ?: onQuery(m.query)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseCard(title: String, subtitle: String, icon: Int, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.flowing().liquidPress().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(14.dp),
    ) {
        LIcon(icon, null, tint = MaterialTheme.colorScheme.primary, size = 22.dp)
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

/**
 * A mood / genre card filled live from YouTube Music: real covers from that mood stacked in the corner, the mood
 * name, and the artists you'll hear. Shows soft placeholders while it loads.
 */
@Composable
private fun MoodTile(m: Mood, card: com.sonora.player.ui.MoodCard?, modifier: Modifier, onClick: () -> Unit) {
    val base = C(m.color)
    Box(
        modifier.flowing().liquidPress().clip(RoundedCornerShape(12.dp)).background(base)
            .clickable(onClickLabel = "Open ${m.name}", onClick = onClick),
    ) {
        // Covers: up to three, overlapping, top-right.
        Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(width = 96.dp, height = 62.dp).graphicsLayer { rotationZ = 4f }) {
            val covers = card?.covers.orEmpty()
            if (covers.isEmpty()) {
                repeat(3) { i ->
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(end = (i * 16).dp, top = (i * 3).dp).size(52.dp)
                            .clip(RoundedCornerShape(6.dp)).background(C.White.copy(alpha = 0.10f + i * 0.04f)),
                    )
                }
            } else {
                covers.take(3).asReversed().forEachIndexed { ri, url ->
                    val i = covers.take(3).size - 1 - ri
                    com.sonora.player.ui.components.Artwork(
                        android.net.Uri.parse(url),
                        // A hairline edge instead of a drop shadow: shadows on every cover made this page heavy
                        // to scroll.
                        Modifier.align(Alignment.TopEnd).padding(end = (i * 18).dp, top = (i * 3).dp)
                            .size((58 - i * 5).dp)
                            .border(0.8.dp, C.Black.copy(alpha = 0.28f), RoundedCornerShape(6.dp)),
                        RoundedCornerShape(6.dp),
                    )
                }
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 10.dp, bottom = 10.dp)) {
            BigTitle(m.name, size = 28f, color = C.White)
            Text(
                card?.artists?.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: " ",
                color = C.White.copy(alpha = 0.82f), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}

// ------------------------------------------------------------------ while typing

@Composable
private fun Suggestions(vm: MainViewModel, actions: UiActions, query: String, onSubmit: (String) -> Unit, onFill: (String) -> Unit) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val artists by vm.artists.collectAsStateWithLifecycle()
    val nowId = com.sonora.player.ui.components.LocalNowPlayingId.current?.toLongOrNull()
    var online by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query) {
        delay(150)
        online = vm.yt.suggestions(query.trim()).take(8)
    }
    // Matching runs off the main thread against a once-built index, so typing stays smooth on big libraries.
    // The previous matches stay up until the new ones are ready.
    val local by produceState(emptyList<com.sonora.player.data.Artist>() to emptyList<Song>(), query, songs, artists) {
        value = withContext(Dispatchers.Default) {
            val terms = norm(query).split(' ').filter { it.isNotBlank() }
            val first = terms.firstOrNull().orEmpty()
            val foundArtists = artists.filter { a -> val hay = norm(a.name); terms.all { it in hay } }.take(2)
            val foundSongs = songIndex(songs).filter { k -> terms.all { it in k.titleArtist } }
                .sortedBy { if (it.title.startsWith(first)) 0 else 1 }.take(3).map { it.song }
            Pair(foundArtists, foundSongs)
        }
    }
    val (localArtists, localSongs) = local
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        items(online.ifEmpty { listOf(query.trim()) }, key = { "s-$it" }) { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onSubmit(s) }.padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LIcon(L.drawable.lucide_ic_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
                Spacer(Modifier.width(14.dp))
                Text(highlight(s, query), style = MaterialTheme.typography.bodyLarge, maxLines = 1, modifier = Modifier.weight(1f).padding(vertical = 13.dp))
                IconButton(onClick = { onFill("$s ") }) {
                    LIcon(L.drawable.lucide_ic_arrow_up_left, "Use this", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
                }
            }
        }
        if (localArtists.isNotEmpty() || localSongs.isNotEmpty()) {
            item { SectionHeader("On this phone") }
            items(localArtists, key = { "la-${it.name}" }) { a ->
                ListRow(a.name, "Artist · ${a.songs.size} songs", a.artUri, CircleShape, L.drawable.lucide_ic_mic_vocal) { actions.artist(a.name) }
            }
            itemsIndexed(localSongs, key = { _, s -> "ls-${s.id}" }) { i, s ->
                SongRow(s, { vm.play(localSongs, i) }, actions.song, isCurrent = nowId == s.id)
            }
        }
    }
}

/** Bolds the part of a suggestion you haven't typed yet (YouTube Music style). */
private fun highlight(s: String, typed: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val t = typed.trim()
    if (t.isNotEmpty() && s.startsWith(t, ignoreCase = true)) {
        append(s.substring(0, t.length))
        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
        append(s.substring(t.length))
        pop()
    } else append(s)
}

// ------------------------------------------------------------------ results

@Composable
private fun SearchResults(vm: MainViewModel, actions: UiActions, query: String) {
    val online by vm.online.collectAsStateWithLifecycle()
    if (!online) { OfflineSearch(vm, actions, query); return }
    val songs by vm.songs.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(YtSearchFilter.ALL) }
    var result by remember { mutableStateOf<Load<YtPage>?>(null) }
    LaunchedEffect(query, filter) {
        result = Load.Loading
        result = searchOrError(vm, query, filter)
    }
    // When results arrive, build them a section per frame (top result first) instead of the whole page in one go,
    // which used to stall a single frame for ~40 ms. The rest lands within a few frames, below the top result.
    var stage by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(result) {
        stage = 0
        val ready = result as? Load.Ready ?: return@LaunchedEffect
        val total = ready.data.shelves.size + 2
        while (stage < total) {
            stage++
            androidx.compose.runtime.withFrameNanos { }
        }
    }
    // Matched off the main thread against the once-built index (it shows below the top result anyway).
    val localSongs by produceState(emptyList<Song>(), query, songs) {
        value = withContext(Dispatchers.Default) {
            val terms = norm(query).split(' ').filter { it.isNotBlank() }
            songIndex(songs).filter { k -> terms.all { it in k.full } }.take(3).map { it.song }
        }
    }

    Column(Modifier.fillMaxSize()) {
        PillTabs(YtSearchFilter.entries.map { it to it.label }, filter) { filter = it }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
            when (val r = result) {
                null, is Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                is Load.Error -> item { EmptyState(L.drawable.lucide_ic_wifi_off, "Couldn't search online", r.message) }
                is Load.Ready -> {
                    val shelves = r.data.shelves
                    val top = shelves.firstOrNull { it.title.equals("Top result", true) }
                    top?.items?.firstOrNull()?.takeIf { stage >= 1 }?.let { hero -> item(key = "top") { TopResult(hero, vm, actions) } }
                    if (stage >= 2 && filter == YtSearchFilter.ALL && localSongs.isNotEmpty()) {
                        item { SectionHeader("On this phone") }
                        item {
                            androidx.compose.foundation.lazy.LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(localSongs, key = { _, s -> "ls-${s.id}" }) { i, s ->
                                    TrackCard(com.sonora.player.data.Track.Local(s)) { vm.play(localSongs, i) }
                                }
                            }
                        }
                    }
                    val rest = shelves.map { if (it === top) it.copy(title = "", items = it.items.drop(1)) else it }.filter { it.items.isNotEmpty() }
                    if (shelves.isEmpty()) {
                        item { EmptyState(L.drawable.lucide_ic_search_x, "No results", "Nothing on ${if (filter == YtSearchFilter.SOUNDCLOUD) "SoundCloud" else "YouTube Music"} matches “$query”.") }
                    } else {
                        // "All": swipeable song grid and card rows, like Home's shelves. A specific filter: a plain list.
                        shelves(rest.take((stage - 2).coerceAtLeast(0)), vm, actions, homeStyle = filter == YtSearchFilter.ALL)
                    }
                }
            }
        }
    }
}

/**
 * A YouTube Music search as a [Load]. A search that was cancelled (you changed the query or filter while it ran)
 * rethrows instead of turning into an error, so it can't overwrite the newer search's results.
 */
private suspend fun searchOrError(vm: MainViewModel, query: String, filter: YtSearchFilter): Load<YtPage> = try {
    Load.Ready(vm.yt.search(query, filter))
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Exception) {
    Load.Error(e.message ?: "Search failed")
}

/** The best match as a Home-style hero card: its artwork blurred behind, the cover, what it is, and Play. */
@Composable
private fun TopResult(item: com.sonora.player.youtube.YtItem, vm: MainViewModel, actions: UiActions) {
    val isArtist = item is com.sonora.player.youtube.YtCollection && item.kind == com.sonora.player.youtube.YtKind.ARTIST
    val cover = com.sonora.player.youtube.hiResThumb(item.thumbnail, 400)?.let(android.net.Uri::parse)
    val colors = heroColors(cover, listOf(androidx.compose.ui.graphics.Color(0xFF3B2F8F), androidx.compose.ui.graphics.Color(0xFFB4235A)))
    val open = {
        when (item) {
            is com.sonora.player.youtube.YtSong -> vm.playYt(listOf(item))
            is com.sonora.player.youtube.YtCollection -> actions.yt(item.browseId)
            else -> Unit
        }
    }
    val white = androidx.compose.ui.graphics.Color.White
    val glass = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.28f)
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(196.dp).clip(RoundedCornerShape(24.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(colors)).clickable(onClick = open),
    ) {
        com.sonora.player.ui.components.BlurredArt(cover, Modifier.matchParentSize())
        Box(
            Modifier.matchParentSize().background(
                androidx.compose.ui.graphics.Brush.horizontalGradient(
                    listOf(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f), androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.15f)),
                ),
            ),
        )
        Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            com.sonora.player.ui.components.Artwork(
                cover,
                Modifier.size(132.dp).graphicsLayer {
                    shadowElevation = 14.dp.toPx(); shape = if (isArtist) CircleShape else RoundedCornerShape(14.dp); clip = true
                },
                if (isArtist) CircleShape else RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("TOP RESULT", style = MaterialTheme.typography.labelSmall, color = white.copy(alpha = 0.75f))
                Text(
                    item.title, style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = white, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    when (item) {
                        is com.sonora.player.youtube.YtSong -> "Song · ${item.artistNames}"
                        is com.sonora.player.youtube.YtCollection -> item.subtitle.ifBlank { item.kind.name.lowercase().replaceFirstChar { it.uppercase() } }
                        else -> item.subtitle
                    },
                    style = MaterialTheme.typography.bodySmall, color = white.copy(alpha = 0.8f), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.height(38.dp).clip(RoundedCornerShape(50)).background(white).clickable(onClick = open).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(if (isArtist) L.drawable.lucide_ic_arrow_right else L.drawable.lucide_ic_play, null, tint = androidx.compose.ui.graphics.Color.Black, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isArtist) "Open" else "Play", color = androidx.compose.ui.graphics.Color.Black, style = MaterialTheme.typography.labelLarge)
                    }
                    if (item is com.sonora.player.youtube.YtSong) {
                        Row(
                            Modifier.height(38.dp).clip(RoundedCornerShape(50)).background(glass).clickable { vm.startRadio(item) }.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LIcon(L.drawable.lucide_ic_radio, null, tint = white, size = 16.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Radio", color = white, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YouTubeSearch(vm: MainViewModel, actions: UiActions, query: String, submitted: Int) {
    var filter by rememberSaveable { mutableStateOf(YtSearchFilter.ALL) }
    var result by remember { mutableStateOf<Load<YtPage>?>(null) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(query, filter, submitted) {
        val q = query.trim()
        if (q.length < 2) { result = null; suggestions = emptyList(); return@LaunchedEffect }
        delay(if (submitted > 0) 0 else 450)
        result = Load.Loading
        result = searchOrError(vm, q, filter)
    }

    PillTabs(YtSearchFilter.entries.map { it to it.label }, filter) { filter = it }
    when (val r = result) {
        null -> Text(
            "Search all of YouTube Music: songs, albums, artists, videos and playlists. Tap a song to start a radio of similar tracks.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
        is Load.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Error -> EmptyState(L.drawable.lucide_ic_wifi_off, "Search failed", r.message)
        is Load.Ready -> if (r.data.shelves.isEmpty()) {
            EmptyState(L.drawable.lucide_ic_search_x, "No results", "Nothing on ${if (filter == YtSearchFilter.SOUNDCLOUD) "SoundCloud" else "YouTube Music"} matches “$query”.")
        } else YtSearchResults(vm, actions, r.data)
    }
}

@Composable
private fun LibrarySearch(vm: MainViewModel, actions: UiActions, query: String) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val albums by vm.albums.collectAsStateWithLifecycle()
    val artists by vm.artists.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()

    // Every word must match somewhere in title / artist / album (accent-insensitive).
    val terms = remember(query) { norm(query).split(' ').filter { it.isNotBlank() } }
    val songHits = remember(terms, songs) {
        if (terms.isEmpty()) emptyList() else songs.filter { s ->
            val hay = norm("${s.title} ${s.artist} ${s.album}")
            terms.all { it in hay }
        }.sortedBy { if (norm(it.title).startsWith(terms.first())) 0 else 1 }.take(60)
    }
    val albumHits = remember(terms, albums) {
        if (terms.isEmpty()) emptyList() else albums.filter { a -> val hay = norm("${a.title} ${a.artist}"); terms.all { it in hay } }.take(10)
    }
    val artistHits = remember(terms, artists) {
        if (terms.isEmpty()) emptyList() else artists.filter { a -> val hay = norm(a.name); terms.all { it in hay } }.take(10)
    }

    if (terms.isNotEmpty() && songHits.isEmpty() && albumHits.isEmpty() && artistHits.isEmpty()) {
        EmptyState(L.drawable.lucide_ic_search_x, "Not in your library", "Nothing matches “$query” on this phone.") {
            if (com.sonora.player.BuildConfig.YOUTUBE) com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { vm.searchYouTube.value = true }) { Text("Search YouTube Music instead") }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        if (artistHits.isNotEmpty()) {
            item { SectionHeader("Artists") }
            items(artistHits, key = { "ar-${it.name}" }) { a ->
                ListRow(a.name, "${a.songs.size} songs", a.artUri, CircleShape, L.drawable.lucide_ic_mic_vocal) { actions.artist(a.name) }
            }
        }
        if (albumHits.isNotEmpty()) {
            item { SectionHeader("Albums") }
            items(albumHits, key = { "al-${it.id}" }) { a ->
                ListRow(a.title, a.artist, a.artUri, fallback = L.drawable.lucide_ic_disc_3) { actions.album(a.id) }
            }
        }
        if (songHits.isNotEmpty()) {
            item { SectionHeader("Songs") }
            itemsIndexed(songHits, key = { _, s -> "s-${s.id}" }) { i, song ->
                SongRow(song, { vm.play(songHits, i) }, actions.song, isCurrent = player.songId == song.id)
            }
        }
        if (terms.isEmpty() && com.sonora.player.BuildConfig.YOUTUBE) {
            item {
                Row(Modifier.fillMaxWidth().clickable { vm.searchYouTube.value = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    LIcon(L.drawable.lucide_ic_youtube, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Instant, offline search of your music. Switch to YouTube Music above to search everything else.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}


/** The Play build's search: radio stations by name or genre, and the music on this phone. */
@Composable
private fun PlaySearch(vm: MainViewModel, actions: UiActions, query: String) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val albums by vm.albums.collectAsStateWithLifecycle()
    val artists by vm.artists.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val favorites by vm.c.radio.favorites.collectAsStateWithLifecycle()
    val terms = remember(query) { norm(query).split(' ').filter { it.isNotBlank() } }
    val songHits = remember(terms, songs) {
        if (terms.isEmpty()) emptyList() else songs.filter { s -> val hay = norm("${s.title} ${s.artist} ${s.album}"); terms.all { it in hay } }
            .sortedBy { if (norm(it.title).startsWith(terms.first())) 0 else 1 }.take(40)
    }
    val albumHits = remember(terms, albums) {
        if (terms.isEmpty()) emptyList() else albums.filter { a -> val hay = norm("${a.title} ${a.artist}"); terms.all { it in hay } }.take(8)
    }
    val artistHits = remember(terms, artists) {
        if (terms.isEmpty()) emptyList() else artists.filter { a -> val hay = norm(a.name); terms.all { it in hay } }.take(8)
    }
    // Stations named like the search, then stations tagged with it ("jazz", "lofi", "bollywood").
    var stations by remember(query) { mutableStateOf<List<com.sonora.player.data.Station>?>(null) }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) { stations = emptyList(); return@LaunchedEffect }
        val named = vm.c.radio.search(q, limit = 20)
        val tagged = vm.c.radio.byTag(q.lowercase(), limit = 20)
        stations = (named + tagged).distinctBy { it.uuid }.take(30)
    }
    val found = stations
    if (found != null && found.isEmpty() && songHits.isEmpty() && albumHits.isEmpty() && artistHits.isEmpty()) {
        EmptyState(L.drawable.lucide_ic_search_x, "No results", "No station or song on this phone matches “$query”.") {
            com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { actions.radio() }) { Text("Browse radio") }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        if (found == null) item(key = "loading") { com.sonora.player.ui.components.SectionHeader("Stations") }
        else if (found.isNotEmpty()) {
            item(key = "st-h") { SectionHeader("Stations") }
            itemsIndexed(found, key = { _, st -> "st-${st.uuid}" }) { i, st ->
                com.sonora.player.ui.radio.StationRow(
                    st, playing = player.mediaId == st.mediaId, favorite = favorites.any { it.uuid == st.uuid },
                    onClick = { vm.playStations(found, i) }, onFavorite = { vm.c.radio.toggleFavorite(st) },
                )
            }
        }
        if (artistHits.isNotEmpty()) {
            item { SectionHeader("Artists") }
            items(artistHits, key = { "ar-${it.name}" }) { a ->
                ListRow(a.name, "${a.songs.size} songs", a.artUri, CircleShape, L.drawable.lucide_ic_mic_vocal) { actions.artist(a.name) }
            }
        }
        if (albumHits.isNotEmpty()) {
            item { SectionHeader("Albums") }
            items(albumHits, key = { "al-${it.id}" }) { a ->
                ListRow(a.title, a.artist, a.artUri, fallback = L.drawable.lucide_ic_disc_3) { actions.album(a.id) }
            }
        }
        if (songHits.isNotEmpty()) {
            item { SectionHeader("On this phone") }
            itemsIndexed(songHits, key = { _, s -> "s-${s.id}" }) { i, song ->
                SongRow(song, { vm.play(songHits, i) }, actions.song, isCurrent = player.songId == song.id)
            }
        }
    }
}

/** Search without internet: your downloads and the music on this phone. */
@Composable
private fun OfflineSearch(vm: MainViewModel, actions: UiActions, query: String) {
    val downloaded by vm.downloadedTracks.collectAsStateWithLifecycle()
    val terms = remember(query) { norm(query).split(' ').filter { it.isNotBlank() } }
    val hits = remember(terms, downloaded) {
        downloaded.filter { t -> val hay = norm("${t.title} ${t.artist}"); terms.all { it in hay } }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LIcon(L.drawable.lucide_ic_wifi_off, null, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text("You're offline. Showing your downloads and this phone's music.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (hits.isNotEmpty()) {
            SectionHeader("Downloaded")
            hits.take(8).forEachIndexed { i, t ->
                com.sonora.player.ui.screens.ListRow(t.title, t.artist, t.art) { vm.playTracks(hits, i) }
            }
        }
        Box(Modifier.weight(1f)) { LibrarySearch(vm, actions, query) }
    }
}
