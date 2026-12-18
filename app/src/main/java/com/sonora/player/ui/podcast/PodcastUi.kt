package com.sonora.player.ui.podcast

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.Episode
import com.sonora.player.data.EpisodeProgress
import com.sonora.player.data.Podcast
import com.sonora.player.data.PodcastGenres
import com.sonora.player.data.PodcastLinkException
import com.sonora.player.data.PodcastShow
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.LargeTitle
import com.sonora.player.ui.components.LocalNowPlayingId
import com.sonora.player.ui.components.PlayingBars
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.components.TopCircle
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.fluid.flowing
import com.sonora.player.ui.fluid.liquidPress
import com.sonora.player.ui.screens.PillTabs
import com.sonora.player.ui.screens.StatusBarScrim
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import com.composables.icons.lucide.R as L

private const val TOP = -1

/** Plays [e] on its own, from where you left it (the player service seeks there when it starts). */
fun MainViewModel.playEpisode(e: Episode) {
    c.playerConnection.playItems(listOf(e.toMediaItem()), 0, false)
}

/**
 * Podcasts: what you're in the middle of, your shows and their new episodes, then Apple's charts by category. Search
 * finds any show in Apple's directory; a pasted RSS or Apple Podcasts link opens that show directly.
 */
@Composable
fun PodcastsScreen(vm: MainViewModel, actions: UiActions) {
    val pods = vm.c.podcasts
    val subs by pods.subscriptions.collectAsStateWithLifecycle()
    val going by pods.inProgress.collectAsStateWithLifecycle()
    val progress by pods.progress.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var searched by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableIntStateOf(TOP) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(online) { if (online) attempt++ }
    val isLink = remember(query) { looksLikeLink(query) }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty() || isLink) searched = "" else { delay(400); searched = q }
    }

    val country = remember { Locale.getDefault().country.takeIf { it.length == 2 } }
    val place = remember(country) { country?.let { Locale.Builder().setRegion(it).build().displayCountry }?.takeIf { it.isNotBlank() } }

    val chart by produceState<List<Podcast>?>(null, genre, attempt) {
        value = null
        value = pods.top(genre.takeIf { it != TOP })
    }
    val latest by produceState<List<Episode>?>(null, subs.map { it.feedUrl }, attempt) {
        value = if (subs.isEmpty()) emptyList() else pods.latest()
    }
    val results by produceState<List<Podcast>?>(null, searched, attempt) {
        value = null
        value = if (searched.isEmpty()) emptyList() else pods.search(searched)
    }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var linkError by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    var allNew by rememberSaveable { mutableStateOf(false) }

    fun openLink() {
        if (opening) return
        opening = true; linkError = null
        scope.launch {
            try {
                val show = pods.fromLink(query)
                focus.clearFocus()
                query = ""
                actions.podcast(show.podcast.feedUrl)
            } catch (e: PodcastLinkException) {
                linkError = e.message
            } catch (e: Exception) {
                linkError = "Couldn't open that link."
            } finally {
                opening = false
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item(key = "top") {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TopCircle(L.drawable.lucide_ic_chevron_left, "Back") { actions.back() }
                    }
                    LargeTitle("Podcasts")
                }
            }
            item(key = "search") {
                SearchField(query, onChange = { query = it; linkError = null }, onSubmit = { if (isLink) openLink() else { searched = query.trim(); focus.clearFocus() } })
            }
            if (isLink) {
                item(key = "link") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { openLink() }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LIcon(L.drawable.lucide_ic_rss, null, tint = MaterialTheme.colorScheme.primary, size = 22.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(if (opening) "Opening…" else "Open this show", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("RSS feed or Apple Podcasts link", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            LIcon(L.drawable.lucide_ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
                        }
                        linkError?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
                        }
                    }
                }
            } else if (searched.isNotEmpty() || query.isNotBlank()) {
                val found = results
                when {
                    found == null || query.trim() != searched -> item(key = "loading") { Loading() }
                    found.isEmpty() -> item(key = "empty") {
                        EmptyState(
                            L.drawable.lucide_ic_search_x, "No shows found",
                            if (!online) "You're offline. Podcasts need an internet connection."
                            else "Nothing in the podcast directory matches “$searched”. You can also paste a show's RSS link.",
                        )
                    }
                    else -> {
                        item(key = "res-h") { SectionHeader("Shows") }
                        items(found, key = { "s-" + it.feedUrl }) { p -> ShowRow(p, subscribed = subs.any { it.feedUrl == p.feedUrl }) { focus.clearFocus(); actions.podcast(p.feedUrl, p) } }
                    }
                }
            } else {
                if (going.isNotEmpty()) {
                    item(key = "going-h") { SectionHeader("Continue listening") }
                    item(key = "going") {
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(going, key = { it.key }) { e -> ContinueCard(e, progress[e.key]) { vm.playEpisode(e) } }
                        }
                    }
                }
                if (subs.isNotEmpty()) {
                    item(key = "subs-h") { SectionHeader("Your podcasts") }
                    item(key = "subs") { CoverRow(subs) { p -> actions.podcast(p.feedUrl, p) } }
                    val l = latest
                    item(key = "new-h") { SectionHeader("New episodes") }
                    when {
                        l == null -> item(key = "new-loading") { Loading(3) }
                        l.isEmpty() -> item(key = "new-empty") {
                            Text(
                                "No episodes yet.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                        else -> {
                            val shown = if (allNew) l else l.take(5)
                            items(shown, key = { "n-" + it.key }) { e -> EpisodeRow(vm, e, progress[e.key], showShow = true) }
                            if (l.size > 5) item(key = "new-more") {
                                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                                    AppButton(onClick = { allNew = !allNew }, small = true, solid = false) { Text(if (allNew) "Show less" else "Show all ${l.size}") }
                                }
                            }
                        }
                    }
                }
                item(key = "genres") {
                    val options = remember { listOf(TOP to "Top") + PodcastGenres.map { (label, id) -> id to label } }
                    PillTabs(options, genre, Modifier.padding(top = 12.dp)) { g ->
                        genre = g
                        scope.launch { if (list.firstVisibleItemIndex > 3) list.animateScrollToItem(3) }
                    }
                }
                val c = chart
                val title = if (genre == TOP) (if (place != null) "Top in $place" else "Top podcasts") else PodcastGenres.first { it.second == genre }.first
                item(key = "chart-h") { SectionHeader(title) }
                when {
                    c == null -> item(key = "chart-loading") { Loading() }
                    c.isEmpty() -> item(key = "chart-empty") {
                        EmptyState(
                            L.drawable.lucide_ic_wifi_off, "Can't reach the podcast directory",
                            if (!online) "You're offline. Podcasts need an internet connection." else "It isn't answering right now. Try again in a moment.",
                        ) { AppButton(onClick = { attempt++ }, small = true, solid = false) { Text("Try again") } }
                    }
                    else -> itemsIndexed(c, key = { _, p -> "c-" + p.feedUrl }) { i, p ->
                        ShowRow(p, rank = i + 1, subscribed = subs.any { it.feedUrl == p.feedUrl }) { actions.podcast(p.feedUrl, p) }
                    }
                }
                item(key = "note") {
                    Text(
                        "Shows come from Apple's podcast directory, which lists almost every public podcast whatever app it's on. " +
                            "Episodes play straight from each show's own feed. Shows only one app can play (platform exclusives) aren't available.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            }
        }
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 40 } }
        StatusBarScrim(scrolled)
    }
}

/** One show: its cover, what it's about, Subscribe, and every episode in its feed. */
@Composable
fun PodcastShowScreen(vm: MainViewModel, actions: UiActions, feedUrl: String) {
    val pods = vm.c.podcasts
    val subs by pods.subscriptions.collectAsStateWithLifecycle()
    val progress by pods.progress.collectAsStateWithLifecycle()
    val known = remember(feedUrl) { pods.known(feedUrl) ?: Podcast(feedUrl, "", null, null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    // "Couldn't load" only once the request has actually failed (the client gives up after 30 seconds at most).
    val show by produceState<PodcastShow?>(null, feedUrl, attempt) {
        failed = false
        value = pods.show(known)
        failed = value == null
    }
    val p = show?.podcast ?: known
    val subscribed = subs.any { it.feedUrl == feedUrl }
    val list = rememberLazyListState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var unplayedOnly by rememberSaveable { mutableStateOf(false) }
    val nowId = LocalNowPlayingId.current

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomBarSpace())) {
            item(key = "top") {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TopCircle(L.drawable.lucide_ic_chevron_left, "Back") { actions.back() }
                    }
                }
            }
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(p.artwork?.let(Uri::parse), Modifier.size(132.dp), RoundedCornerShape(18.dp), fallback = L.drawable.lucide_ic_podcast)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title.ifBlank { "Podcast" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        p.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        p.genre?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            item(key = "actions") {
                val eps = show?.episodes.orEmpty()
                // "Resume" when you're partway into one; otherwise the newest you haven't finished.
                val next = eps.firstOrNull { progress[it.key]?.let { pr -> !pr.done && pr.positionMs > 15_000 } == true }
                    ?: eps.firstOrNull { progress[it.key]?.done != true }
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton(onClick = { next?.let(vm::playEpisode) }, enabled = next != null, modifier = Modifier.weight(1f)) {
                        LIcon(L.drawable.lucide_ic_play, null, size = 18.dp, tint = MaterialTheme.colorScheme.surface)
                        Spacer(Modifier.width(8.dp))
                        val resuming = next != null && (progress[next.key]?.positionMs ?: 0) > 15_000
                        Text(if (resuming) "Resume" else "Play latest", maxLines = 1)
                    }
                    AppButton(onClick = { pods.toggleSubscription(p) }, solid = false, modifier = Modifier.weight(1f), enabled = p.title.isNotBlank()) {
                        LIcon(if (subscribed) L.drawable.lucide_ic_check else L.drawable.lucide_ic_plus, null, size = 18.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(if (subscribed) "Subscribed" else "Subscribe", maxLines = 1)
                    }
                }
            }
            show?.description?.takeIf { it.isNotBlank() }?.let { d ->
                item(key = "about") {
                    Text(
                        d, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().animateContentSize().clickable { expanded = !expanded }.padding(horizontal = 20.dp),
                    )
                }
            }
            val s = show
            when {
                s == null && failed -> item(key = "failed") {
                    EmptyState(L.drawable.lucide_ic_wifi_off, "Couldn't load the episodes", "The show's feed isn't answering right now.") {
                        AppButton(onClick = { attempt++ }, small = true, solid = false) { Text("Try again") }
                    }
                }
                s == null -> item(key = "loading") { Loading(6) }
                s.episodes.isEmpty() -> item(key = "none") { EmptyState(L.drawable.lucide_ic_podcast, "No episodes", "This feed has no playable episodes.") }
                else -> {
                    item(key = "eps-h") {
                        SectionHeader(if (s.episodes.size >= 500) "Latest ${s.episodes.size} episodes" else "${s.episodes.size} episodes") {
                            AppButton(onClick = { unplayedOnly = !unplayedOnly }, small = true, solid = unplayedOnly) { Text("Unplayed") }
                        }
                    }
                    val eps = if (unplayedOnly) s.episodes.filter { progress[it.key]?.done != true } else s.episodes
                    items(eps, key = { "e-" + it.key }) { e -> EpisodeRow(vm, e, progress[e.key], playing = nowId == e.mediaId) }
                }
            }
        }
        val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 1 } }
        StatusBarScrim(scrolled)
    }
}

/** A Home shelf: your podcasts' new episodes when you follow some, else what's top where you are. */
@Composable
fun HomePodcasts(vm: MainViewModel, actions: UiActions) {
    val pods = vm.c.podcasts
    val subs by pods.subscriptions.collectAsStateWithLifecycle()
    val going by pods.inProgress.collectAsStateWithLifecycle()
    val progress by pods.progress.collectAsStateWithLifecycle()
    val top by produceState(emptyList<Podcast>()) { value = pods.top(limit = 25) }
    val seeAll: @Composable () -> Unit = { AppButton(onClick = actions::podcasts, small = true, solid = false) { Text("See all") } }
    Column(Modifier.fillMaxWidth()) {
        if (going.isNotEmpty()) {
            SectionHeader("Continue listening", action = seeAll)
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(going.take(10), key = { it.key }) { e -> ContinueCard(e, progress[e.key]) { vm.playEpisode(e) } }
            }
        }
        if (subs.isNotEmpty() && going.isEmpty()) {
            SectionHeader("Your podcasts", action = seeAll)
            CoverRow(subs) { p -> actions.podcast(p.feedUrl, p) }
        } else if (subs.isEmpty() && top.isNotEmpty()) {
            SectionHeader("Top podcasts", action = seeAll)
            CoverRow(top) { p -> actions.podcast(p.feedUrl, p) }
        }
    }
}

// ------------------------------------------------------------------ pieces

@Composable
private fun CoverRow(shows: List<Podcast>, onOpen: (Podcast) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shows, key = { it.feedUrl }) { p ->
            Column(Modifier.width(132.dp).flowing().liquidPress().clickable { onOpen(p) }) {
                Artwork(p.artwork?.let(Uri::parse), Modifier.size(132.dp), RoundedCornerShape(14.dp), fallback = L.drawable.lucide_ic_podcast)
                Spacer(Modifier.height(6.dp))
                Text(p.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                p.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun ContinueCard(e: Episode, pr: EpisodeProgress?, onPlay: () -> Unit) {
    Column(Modifier.width(220.dp).flowing().liquidPress().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onPlay).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(e.art?.let(Uri::parse), Modifier.size(48.dp), RoundedCornerShape(10.dp), fallback = L.drawable.lucide_ic_podcast)
            Spacer(Modifier.width(10.dp))
            Text(e.showTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(8.dp))
        Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(40.dp))
        Spacer(Modifier.height(8.dp))
        ProgressLine(pr?.fraction ?: 0f)
        Spacer(Modifier.height(4.dp))
        Text(pr?.let { "${minutes(it.leftMs)} left" } ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShowRow(p: Podcast, rank: Int? = null, subscribed: Boolean = false, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (rank != null) {
            Text("$rank", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(30.dp))
        }
        Artwork(p.artwork?.let(Uri::parse), Modifier.size(56.dp), RoundedCornerShape(12.dp), fallback = L.drawable.lucide_ic_podcast)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(p.author, p.genre).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (subscribed) LIcon(L.drawable.lucide_ic_circle_check, "Subscribed", tint = MaterialTheme.colorScheme.primary, size = 18.dp)
    }
}

@Composable
private fun EpisodeRow(vm: MainViewModel, e: Episode, pr: EpisodeProgress?, showShow: Boolean = false, playing: Boolean = LocalNowPlayingId.current == e.mediaId) {
    var menu by remember { mutableStateOf(false) }
    val done = pr?.done == true
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = { vm.playEpisode(e) }, onLongClick = { menu = true })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (showShow) {
            Artwork(e.art?.let(Uri::parse), Modifier.size(52.dp), RoundedCornerShape(10.dp), fallback = L.drawable.lucide_ic_podcast)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(if (showShow) e.showTitle else null, date(e.publishedAt)).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = when { playing -> MaterialTheme.colorScheme.primary; done -> MaterialTheme.colorScheme.onSurfaceVariant; else -> MaterialTheme.colorScheme.onSurface },
            )
            e.description?.takeIf { it.isNotBlank() && !showShow }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val label = when {
                    done -> "Played"
                    pr != null && pr.positionMs > 15_000 && pr.durationMs > 0 -> "${minutes(pr.leftMs)} left"
                    e.durationMs > 0 -> minutes(e.durationMs)
                    else -> null
                }
                if (pr != null && !done && pr.positionMs > 15_000) {
                    ProgressLine(pr.fraction, Modifier.width(56.dp))
                    Spacer(Modifier.width(8.dp))
                }
                label?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable { vm.playEpisode(e) },
            contentAlignment = Alignment.Center,
        ) {
            if (playing) PlayingBars(Modifier.size(18.dp))
            else LIcon(if (done) L.drawable.lucide_ic_check else L.drawable.lucide_ic_play, if (done) "Played" else "Play", size = 18.dp)
        }
        androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(if (done) "Mark as unplayed" else "Mark as played") },
                onClick = { menu = false; vm.c.podcasts.setPlayed(e, !done) },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Play next") },
                onClick = { menu = false; vm.c.playerConnection.playNextItems(listOf(e.toMediaItem())) },
            )
        }
    }
}

@Composable
private fun ProgressLine(f: Float, modifier: Modifier = Modifier.fillMaxWidth()) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))) {
        Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(4.dp).background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun Loading(rows: Int = 6) {
    Column(Modifier.fillMaxWidth()) {
        repeat(rows) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.6f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.fillMaxWidth(0.35f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh))
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val focus = remember { FocusRequester() }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp).height(48.dp)
            .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable { runCatching { focus.requestFocus() } }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(L.drawable.lucide_ic_search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Shows, topics, or paste an RSS link", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = query, onValueChange = onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, keyboardType = KeyboardType.Uri),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)).clickable { onChange("") },
                contentAlignment = Alignment.Center,
            ) { LIcon(L.drawable.lucide_ic_x, "Clear", tint = MaterialTheme.colorScheme.surface, size = 13.dp) }
        }
    }
}

private fun looksLikeLink(q: String): Boolean {
    val t = q.trim()
    if (t.contains(' ')) return false
    return t.startsWith("http://") || t.startsWith("https://") || Regex("^[\\w.-]+\\.[a-z]{2,}/\\S*", RegexOption.IGNORE_CASE).matches(t)
}

private fun minutes(ms: Long): String {
    val m = (ms / 60_000).toInt()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else if (m >= 1) "$m min" else "${ms / 1000} s"
}

private fun date(at: Long): String? {
    if (at <= 0) return null
    val now = System.currentTimeMillis()
    if (now - at < 7 * DateUtils.DAY_IN_MILLIS) return DateUtils.getRelativeTimeSpanString(at, now, DateUtils.DAY_IN_MILLIS).toString()
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), if (now - at > 300 * DateUtils.DAY_IN_MILLIS) "dMMMyyyy" else "dMMM")
    return java.text.SimpleDateFormat(pattern, Locale.getDefault()).format(java.util.Date(at))
}
