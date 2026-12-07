package com.sonora.player.ui.radio

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.sonora.player.data.RadioGenres
import com.sonora.player.data.RadioMoods
import com.sonora.player.data.Station
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.FavoriteHeart
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.LargeTitle
import com.sonora.player.ui.components.LocalNetworkEpoch
import com.sonora.player.ui.components.LocalNowPlayingId
import com.sonora.player.ui.components.PlayingBars
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.components.TopCircle
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.fluid.flowing
import com.sonora.player.ui.fluid.liquidPress
import com.sonora.player.ui.screens.PillTabs
import com.sonora.player.ui.screens.StatusBarScrim
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import com.composables.icons.lucide.R as L

/** The part of the day "For right now" is tuned to, as one of the app's mood phrases. */
private class Moment(val label: String, val query: String)

private fun momentNow(): Moment = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> Moment("Morning", "fresh morning songs")
    in 12..16 -> Moment("Afternoon", "feel good afternoon songs")
    in 17..21 -> Moment("Evening", "evening chill songs")
    else -> Moment("Late night", "late night songs")
}

/** Selected-pill value while a search is showing, so no genre (not even "All") looks picked. */
private const val SEARCHING = "\u0000search"

/** How many rows a "Popular" list shows before "Show all". */
private const val PREVIEW_ROWS = 8

/**
 * Radio: search the Radio Browser directory, pick a genre, or browse your stations, what suits the hour and what's
 * popular nearby and worldwide.
 */
@Composable
fun RadioScreen(vm: MainViewModel, actions: UiActions) {
    val radio = vm.c.radio
    val favorites by radio.favorites.collectAsStateWithLifecycle()
    val recent by radio.recent.collectAsStateWithLifecycle()
    val reachable by radio.reachable.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val nowId = LocalNowPlayingId.current
    val favIds = remember(favorites) { favorites.mapTo(HashSet()) { it.uuid } }

    var query by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var searched by rememberSaveable { mutableStateOf("") }
    // Typing settles for a moment before the directory is asked; clearing the field goes back at once.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) searched = "" else { delay(400); searched = q }
    }
    // Bumped by "Try again" and when the phone comes back online: every list asks again.
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(online) { if (online && !reachable) attempt++ }

    val country = remember { Locale.getDefault().country.uppercase(Locale.ROOT).takeIf { it.length == 2 } }
    val countryName = remember(country) {
        country?.let { c -> runCatching { Locale.Builder().setRegion(c).build().displayCountry }.getOrNull() }?.takeIf { it.isNotBlank() }
    }
    val moment = remember { momentNow() }

    // Home sections (null while loading). Top lists and tags are cached for 30 minutes, so coming back is instant.
    val forNow by produceState<List<Station>?>(null, attempt) {
        val tags = RadioMoods.tagsFor(moment.query)
        val local = if (country != null) radio.byTags(tags, country) else emptyList()
        value = if (local.size >= 6) local else (local + radio.byTags(tags, null)).distinctBy { it.uuid }.take(30)
    }
    val popularLocal by produceState<List<Station>?>(null, attempt) {
        value = if (country != null) radio.top(country, 40) else emptyList()
    }
    val popularWorld by produceState<List<Station>?>(null, attempt) { value = radio.top(null, 40) }

    // A search or a genre (null while loading).
    val results by produceState<List<Station>?>(null, searched, genre, attempt) {
        val g = genre
        value = null
        value = when {
            searched.isNotEmpty() -> radio.search(searched, 60)
            g != null -> radio.byTag(g, limit = 60)
            else -> emptyList()
        }
    }
    val browsing = searched.isEmpty() && query.isBlank() && genre == null

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var allLocal by rememberSaveable { mutableStateOf(false) }
    var allWorld by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item(key = "top") {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TopCircle(L.drawable.lucide_ic_chevron_left, "Back") { actions.back() }
                    }
                    LargeTitle("Radio")
                }
            }
            item(key = "search") {
                RadioSearchField(
                    query = query,
                    onChange = { q ->
                        query = q
                        if (q.isNotBlank()) genre = null
                    },
                    onSubmit = {
                        searched = query.trim()
                        focus.clearFocus()
                    },
                )
            }
            item(key = "genres") {
                val options = remember { listOf<Pair<String?, String>>(null to "All") + RadioGenres.map { (label, tag) -> tag to label } }
                PillTabs(
                    options = options,
                    selected = if (query.isNotBlank()) SEARCHING else genre,
                    onSelect = { tag ->
                        genre = if (tag == genre) null else tag
                        query = ""
                        searched = ""
                        focus.clearFocus()
                        scope.launch { if (list.firstVisibleItemIndex > 2) list.animateScrollToItem(2) }
                    },
                )
            }

            if (browsing) {
                val nothingLoaded = forNow?.isEmpty() == true && popularLocal?.isEmpty() == true && popularWorld?.isEmpty() == true
                if (favorites.isNotEmpty()) {
                    item(key = "fav-h") { SectionHeader("Your stations") }
                    item(key = "fav") { StationCardRow(favorites, nowId) { i -> vm.playStations(favorites, i) } }
                }
                if (recent.isNotEmpty()) {
                    item(key = "recent-h") { SectionHeader("Recently played") }
                    item(key = "recent") { StationCardRow(recent, nowId) { i -> vm.playStations(recent, i) } }
                }
                if (nothingLoaded && (!online || !reachable)) {
                    item(key = "unreachable") { Unreachable(online) { attempt++ } }
                } else {
                    val now = forNow
                    if (now == null || now.isNotEmpty()) {
                        item(key = "now-h") {
                            SectionHeader("For right now") {
                                Text(
                                    moment.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                        item(key = "now") {
                            if (now == null) SkeletonCards() else StationCardRow(now, nowId) { i -> vm.playStations(now, i) }
                        }
                    }
                    if (country != null) {
                        stationList(
                            key = "local", title = "Popular in ${countryName ?: country}", stations = popularLocal,
                            showAll = allLocal, onShowAll = { allLocal = !allLocal },
                            nowId = nowId, favIds = favIds, vm = vm,
                        )
                    }
                    stationList(
                        key = "world", title = "Popular worldwide", stations = popularWorld,
                        showAll = allWorld, onShowAll = { allWorld = !allWorld },
                        nowId = nowId, favIds = favIds, vm = vm,
                    )
                }
            } else {
                val found = results
                when {
                    found == null || (query.isNotBlank() && query.trim() != searched) -> {
                        item(key = "loading") { SkeletonRows(8) }
                    }
                    found.isEmpty() && (!online || !reachable) -> {
                        item(key = "unreachable") { Unreachable(online) { attempt++ } }
                    }
                    found.isEmpty() -> item(key = "empty") {
                        val label = RadioGenres.firstOrNull { it.second == genre }?.first
                        EmptyState(
                            L.drawable.lucide_ic_search_x, "No stations found",
                            if (searched.isNotEmpty()) "Nothing in the radio directory matches “$searched”."
                            else "No ${label ?: "matching"} stations are on the air right now.",
                        )
                    }
                    else -> {
                        item(key = "results-h") {
                            val label = if (searched.isNotEmpty()) "Stations" else RadioGenres.firstOrNull { it.second == genre }?.first ?: "Stations"
                            SectionHeader(label) {
                                Text(
                                    "${found.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                        itemsIndexed(found, key = { _, s -> "r-${s.uuid}" }) { i, s ->
                            StationRow(
                                s, playing = nowId == s.mediaId, favorite = s.uuid in favIds,
                                onClick = { focus.clearFocus(); vm.playStations(found, i) },
                                onFavorite = { radio.toggleFavorite(s) },
                            )
                        }
                    }
                }
            }
        }

        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 40 } }
        StatusBarScrim(scrolled)
    }
}

/** A titled list of station rows inside [RadioScreen]: [PREVIEW_ROWS] at first, all on "Show all". */
private fun androidx.compose.foundation.lazy.LazyListScope.stationList(
    key: String,
    title: String,
    stations: List<Station>?,
    showAll: Boolean,
    onShowAll: () -> Unit,
    nowId: String?,
    favIds: Set<String>,
    vm: MainViewModel,
) {
    if (stations != null && stations.isEmpty()) return
    item(key = "$key-h") {
        SectionHeader(title) {
            if (stations != null && stations.size > PREVIEW_ROWS) {
                AppButton(onClick = onShowAll, small = true, solid = false) { Text(if (showAll) "Show less" else "Show all") }
            }
        }
    }
    if (stations == null) {
        item(key = "$key-loading") { SkeletonRows(5) }
        return
    }
    val shown = if (showAll) stations else stations.take(PREVIEW_ROWS)
    itemsIndexed(shown, key = { _, s -> "$key-${s.uuid}" }) { i, s ->
        StationRow(
            s, playing = nowId == s.mediaId, favorite = s.uuid in favIds,
            onClick = { vm.playStations(stations, i) },
            onFavorite = { vm.c.radio.toggleFavorite(s) },
        )
    }
}

/**
 * One station in a list: its logo, name, genres and country, stream quality and a heart. While it's on the air,
 * the logo dims under moving bars and the name takes the accent colour.
 */
@Composable
fun StationRow(
    station: Station,
    playing: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().flowing().liquidPress(0.98f).clickable(onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            StationLogo(station, Modifier.fillMaxSize(), RoundedCornerShape(12.dp), inset = 6.dp, iconSize = 22.dp)
            if (playing) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)))
                PlayingBars(Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                station.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (playing) FontWeight.Bold else FontWeight.Medium,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                station.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                if (playing) {
                    LiveBadge()
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    station.quality, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
        Box(
            Modifier.size(44.dp).bounceClick(if (favorite) "Remove from your stations" else "Add to your stations", shape = CircleShape, onClick = onFavorite),
            contentAlignment = Alignment.Center,
        ) {
            FavoriteHeart(favorite, size = 22.dp, offTint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * A station as a 140 dp card for horizontal shelves (like Home's track cards): its logo centred on a softly tinted
 * square (favicons are mostly small logos, not cover art), the name in up to two lines and its main genre.
 */
@Composable
fun StationCard(station: Station, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.width(140.dp).flowing().liquidPress().clickable(onClick = onClick)) {
        Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
            StationLogo(station, Modifier.fillMaxSize(), RoundedCornerShape(12.dp), inset = 24.dp, iconSize = 40.dp)
            if (playing) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)))
                PlayingBars(Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            station.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
            color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        val tag = station.topTags.firstOrNull() ?: station.countryName
        if (tag != null) {
            Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A titled row of [StationCard]s for Home; tapping one plays it, with the rest of the row queued after it. */
@Composable
fun RadioShelf(title: String, stations: List<Station>, vm: MainViewModel, onSeeAll: (() -> Unit)? = null) {
    if (stations.isEmpty()) return
    val nowId = LocalNowPlayingId.current
    val action: (@Composable () -> Unit)? = if (onSeeAll != null) {
        { AppButton(onClick = onSeeAll, small = true, solid = false) { Text("See all") } }
    } else null
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title, action = action)
        StationCardRow(stations, nowId) { i -> vm.playStations(stations, i) }
    }
}

@Composable
private fun StationCardRow(stations: List<Station>, nowId: String?, onPlay: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(stations, key = { _, s -> s.uuid }) { i, s ->
            StationCard(s, playing = nowId == s.mediaId, onClick = { onPlay(i) })
        }
    }
}

/**
 * A station's logo on a softly tinted tile, fitted (never cropped) with [inset] around it. Shows a radio glyph
 * until the logo loads, and instead of it when there's none, it fails, or it's a tiny favicon that would only blur.
 */
@Composable
private fun StationLogo(station: Station, modifier: Modifier, shape: Shape, inset: Dp, iconSize: Dp) {
    val tile = lerp(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.primary, 0.08f)
    val uri = station.favicon
    var shown by remember(uri) { mutableStateOf(false) }
    val cover = remember(station.name) { stationCover(station.name) }
    Box(
        modifier.clip(shape).then(if (shown) Modifier.background(tile) else Modifier.background(cover.brush)),
        contentAlignment = Alignment.Center,
    ) {
        if (!shown) {
            if (cover.initials.isNotEmpty()) Text(
                cover.initials, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1,
                fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (iconSize * 0.95f).toSp() },
            ) else LIcon(L.drawable.lucide_ic_radio, null, tint = Color.White.copy(alpha = 0.85f), size = iconSize)
        }
        if (uri != null) {
            // Retries after reconnecting, like the app's other artwork.
            key(LocalNetworkEpoch.current.value) {
                AsyncImage(
                    model = uri,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    onState = { s ->
                        shown = s is AsyncImagePainter.State.Success && s.painter.intrinsicSize.let { sz ->
                            sz == Size.Unspecified || minOf(sz.width, sz.height) >= 24f
                        }
                    },
                    modifier = Modifier.fillMaxSize().padding(inset).clip(RoundedCornerShape(inset / 2))
                        .graphicsLayer { alpha = if (shown) 1f else 0f },
                )
            }
        }
    }
}

/** A logo-less station's stand-in cover: two shades of a hue picked from its name, and up to two initials. */
private class StationCover(val brush: androidx.compose.ui.graphics.Brush, val initials: String)

private fun stationCover(name: String): StationCover {
    val hue = ((name.lowercase().hashCode() and 0x7fffffff) % 360).toFloat()
    val a = Color.hsv(hue, 0.55f, 0.78f)
    val b = Color.hsv((hue + 38f) % 360f, 0.65f, 0.52f)
    val words = name.split(' ', '-', '_', '.', '|', '/').filter { w -> w.firstOrNull()?.isLetterOrDigit() == true }
    val initials = when {
        words.size >= 2 -> "${words[0].first()}${words[1].first()}"
        words.size == 1 -> words[0].take(2)
        else -> ""
    }.uppercase()
    return StationCover(androidx.compose.ui.graphics.Brush.linearGradient(listOf(a, b)), initials)
}

/** Small accent pill next to the quality line of the station that's on the air. */
@Composable
private fun LiveBadge() {
    Text(
        "LIVE",
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.6.sp),
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** The page's search bar, in the same pill as Search's. */
@Composable
private fun RadioSearchField(query: String, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val focus = remember { FocusRequester() }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp).height(48.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable { runCatching { focus.requestFocus() } }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(L.drawable.lucide_ic_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    "Stations, genres, cities", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                )
            }
            BasicTextField(
                value = query, onValueChange = onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    .clickable { onChange("") },
                contentAlignment = Alignment.Center,
            ) { LIcon(L.drawable.lucide_ic_x, "Clear", tint = MaterialTheme.colorScheme.surface, size = 13.dp) }
        }
    }
}

@Composable
private fun Unreachable(online: Boolean, onRetry: () -> Unit) {
    EmptyState(
        L.drawable.lucide_ic_wifi_off,
        "Can't reach the radio directory",
        if (!online) "You're offline. Radio needs an internet connection."
        else "The station directory isn't answering right now. Try again in a moment.",
    ) {
        AppButton(onClick = onRetry, small = true, solid = false) {
            LIcon(L.drawable.lucide_ic_refresh_cw, null, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text("Try again")
        }
    }
}

// ------------------------------------------------------------------ loading placeholders

@Composable
private fun pulse(): State<Float> {
    // Read only while drawing (graphicsLayer), so the placeholders shimmer without recomposing every frame.
    val t = rememberInfiniteTransition(label = "radioSkeleton")
    return t.animateFloat(0.45f, 0.9f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "a")
}

@Composable
private fun SkeletonCards() {
    val a = pulse()
    val c = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).graphicsLayer { alpha = a.value },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(4) {
            Column(Modifier.width(140.dp)) {
                Box(Modifier.size(140.dp).clip(RoundedCornerShape(12.dp)).background(c))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.width(104.dp).height(12.dp).clip(RoundedCornerShape(6.dp)).background(c))
                Spacer(Modifier.height(6.dp))
                Box(Modifier.width(64.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(c))
            }
        }
    }
}

@Composable
private fun SkeletonRows(count: Int) {
    val a = pulse()
    val c = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(Modifier.fillMaxWidth().graphicsLayer { alpha = a.value }) {
        repeat(count) { i ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(c))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(if (i % 2 == 0) 0.62f else 0.48f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(c))
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.fillMaxWidth(0.36f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(c))
                }
            }
        }
    }
}
