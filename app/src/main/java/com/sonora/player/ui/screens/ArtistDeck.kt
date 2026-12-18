package com.sonora.player.ui.screens

import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import com.sonora.player.ui.components.carouselCard
import com.sonora.player.ui.components.carouselParallax
import com.sonora.player.ui.components.riseIn
import androidx.compose.animation.core.animateFloat
import com.sonora.player.ui.fluid.liquidPress
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.sonora.player.data.TopArtist
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.SectionHeader
import com.sonora.player.ui.player.rememberArtPalette
import com.sonora.player.youtube.InnerTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import com.composables.icons.lucide.R as L

/** The two colours an artist's card is painted in, from the cover of the song of theirs you play most. */
internal data class CardColours(val bg: Color, val ink: Color)

internal val FallbackCard = CardColours(Color(0xFF3B3D42), Color(0xFFE9E9EC))

@Composable
internal fun rememberCardColours(art: String?): CardColours {
    val palette by rememberArtPalette(art?.let(Uri::parse), emptyList())
    return remember(palette) {
        fun chroma(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
        val best = palette.maxByOrNull(::chroma) ?: return@remember FallbackCard
        if (chroma(best) < 0.12f) return@remember FallbackCard
        var bg = best
        var i = 0
        while (bg.luminance() > 0.16f && i < 12) { bg = lerp(bg, Color.Black, 0.12f); i++ }
        CardColours(bg, lerp(best, Color.White, 0.72f))
    }
}

/** A thin slanted cut through big type, like the Library title: a real gap, so what's behind shows through. */
private fun Modifier.typeCut(lineHeight: androidx.compose.ui.unit.TextUnit): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        rotate(-3f) {
            drawRect(
                // Through the first line, just under the middle of its letters.
                Color.Black, Offset(-12f, lineHeight.toPx() * 0.5f), Size(size.width + 24f, 3.dp.toPx()),
                blendMode = BlendMode.DstOut,
            )
        }
    }

/**
 * Home's "Your artists" shelf: the artists you've played most lately as small colour cards; tap one to open the
 * deck there. Hidden until there are three of them.
 */
@Composable
fun YourArtistsShelf(vm: MainViewModel, actions: UiActions) {
    val insights by vm.insights.collectAsStateWithLifecycle()
    val liked by vm.likedArtists.collectAsStateWithLifecycle()
    val top = insights?.topArtists.orEmpty()
    // One row for both: the artists you've hearted first, then the ones you play most that you haven't.
    val likedKeys = liked.map { it.name.lowercase() }.toSet()
    val cards = liked.map { ArtistCard(it.name, it.artUri, liked = true, minutes = top.firstOrNull { t -> t.name.equals(it.name, true) }?.minutes, entity = it) } +
        top.filter { it.name.lowercase() !in likedKeys }.map { ArtistCard(it.name, it.art, liked = false, minutes = it.minutes, entity = null) }
    if (cards.size < 2) return
    Column {
        HomeHeader("Your artists") {
            // The deck: your most played, one big card at a time with their music video.
            if (top.size >= 3) com.sonora.player.ui.components.AppButton(small = true, solid = false, onClick = { actions.yourArtists(0) }) {
                LIcon(L.drawable.lucide_ic_layers, null, size = 16.dp); Spacer(Modifier.width(6.dp)); Text("Deck")
            }
        }
        val row = androidx.compose.foundation.lazy.rememberLazyListState()
        // Who's playing now: their card gets moving bars and a slowly turning photo.
        val now by vm.player.collectAsStateWithLifecycle()
        val nowArtist = now.artist.lowercase()
        LazyRow(state = row, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(cards.take(16), key = { _, it -> "ya-" + it.name.lowercase() }) { i, a ->
                val c = rememberCardColours(a.art)
                val key = "ya-" + a.name.lowercase()
                val playingThem = now.isPlaying && a.name.length > 1 && nowArtist.contains(a.name.lowercase())
                Box(
                    Modifier.riseIn(i).carouselCard(row, key).liquidPress(0.96f)
                        .width(156.dp).height(196.dp).clip(RoundedCornerShape(12.dp)).background(c.bg)
                        .clickable(onClickLabel = "Open ${a.name}") { if (a.entity != null) actions.likedArtist(a.entity) else actions.artist(a.name) }
                        .semantics { contentDescription = a.name + if (a.liked) ", liked" else "" },
                ) {
                    // The cut through the first line, from its real baseline, like every other big title.
                    val base = remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
                    Text(
                        a.name, color = c.ink, fontWeight = FontWeight.Black, fontSize = 26.sp, lineHeight = 25.sp,
                        letterSpacing = (-0.8).sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { base.floatValue = it.getLineBaseline(0) },
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).bigCut(26f) { base.floatValue },
                    )
                    val spin = if (playingThem) {
                        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin")
                        t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(9000, easing = androidx.compose.animation.core.LinearEasing)), label = "r")
                    } else null
                    Artwork(
                        a.art?.let(Uri::parse),
                        Modifier.align(Alignment.BottomEnd).padding(10.dp).carouselParallax(row, key, 14f)
                            .graphicsLayer { rotationZ = spin?.value ?: 0f }.size(84.dp),
                        CircleShape, L.drawable.lucide_ic_mic_vocal,
                    )
                    if (playingThem) NowBars(c.ink, Modifier.align(Alignment.TopEnd).padding(12.dp))
                    Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp)) {
                        if (a.liked) com.sonora.player.ui.components.SmallHeart(size = 16.dp)
                        a.minutes?.takeIf { it > 0 }?.let {
                            Text("$it min", color = c.ink.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** Four little bars bouncing out of step: this artist is playing right now. */
@Composable
private fun NowBars(color: Color, modifier: Modifier = Modifier) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "bars")
    val p by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "p")
    androidx.compose.foundation.Canvas(modifier.size(18.dp, 14.dp)) {
        val w = size.width / 7f
        for (i in 0 until 4) {
            val h = size.height * (0.3f + 0.7f * kotlin.math.abs(kotlin.math.sin((p + i * 0.27f) * 2 * Math.PI)).toFloat())
            drawRoundRect(color, Offset(i * w * 2f, size.height - h), Size(w, h), androidx.compose.ui.geometry.CornerRadius(w / 2))
        }
    }
}

private data class ArtistCard(
    val name: String, val art: String?, val liked: Boolean, val minutes: Int?,
    val entity: com.sonora.player.data.db.LikedArtistEntity?,
)

/**
 * Your artists as a deck of colour cards, the front one playing a music video of their song you play most (silent,
 * only where video artwork is allowed). Swipe up for the next artist and down to go back: the deck follows your
 * finger and the cards slide into their new places. Opens on [start].
 */
@Composable
fun ArtistDeckScreen(vm: MainViewModel, start: Int, actions: UiActions) {
    val insights by vm.insights.collectAsStateWithLifecycle()
    val artists = insights?.topArtists.orEmpty()
    val songs = insights?.topSongs.orEmpty()
    var index by rememberSaveable { mutableIntStateOf(start) }
    val n = artists.size
    if (n > 0 && index >= n) index = n - 1
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    Box(Modifier.fillMaxSize().background(Color(0xFF050505))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)).clickable(onClick = { actions.back() }),
                    contentAlignment = Alignment.Center,
                ) { LIcon(L.drawable.lucide_ic_chevron_left, "Back", tint = Color.White, size = 22.dp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Your artists", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Most played lately · swipe up", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                }
                if (n > 0) Text("${index + 1} / $n", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
            }
            if (insights == null) return@Column
            if (n == 0) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("Play some music and your artists line up here.", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyLarge)
                }
                return@Column
            }
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(top = 16.dp)
                    .pointerInput(n) {
                        val threshold = 70.dp.toPx()
                        val slop = viewConfiguration.touchSlop
                        // One gesture moves the deck one card at most, decided when the finger lifts.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var total = 0f
                            var dragging = false
                            while (true) {
                                val e = awaitPointerEvent()
                                val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                total += ch.position.y - ch.previousPosition.y
                                if (!dragging && abs(total) > slop) dragging = true
                                if (dragging) {
                                    ch.consume()
                                    val t = total
                                    scope.launch { drag.snapTo(t) }
                                }
                            }
                            if (dragging) {
                                when {
                                    total < -threshold && index < n - 1 -> index += 1
                                    total > threshold && index > 0 -> index -= 1
                                }
                            }
                            scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 380f)) }
                        }
                    },
            ) {
                // Room under the front card for the next two names, above the dock.
                val frontH = (maxHeight - com.sonora.player.ui.components.bottomBarSpace(0.dp) - 190.dp).coerceIn(300.dp, 540.dp)
                val cardW = (maxWidth - 104.dp).coerceAtLeast(220.dp)
                fun slotTop(k: Int): Dp = when {
                    k < 0 -> -frontH - 40.dp
                    k == 0 -> 0.dp
                    // The next card shows its name just under the front one; the one after peeks below that.
                    else -> frontH + 10.dp + 78.dp * (k - 1)
                }
                // The card that just left (above), the front one and the two waiting below; later ones lie on top.
                for (k in -1..2) {
                    val i = index + k
                    if (i !in 0 until n) continue
                    val a = artists[i]
                    key(a.name) {
                        val top by animateDpAsState(slotTop(k), spring(dampingRatio = 0.82f, stiffness = 300f), label = "deckTop")
                        val rot by animateFloatAsState(when (k) { 1 -> -2f; 2 -> 1.5f; else -> 0f }, label = "deckRot")
                        val follow = if (k == 0) 1f else 0.35f
                        DeckCard(
                            vm, actions, a, songs, front = k == 0,
                            Modifier.align(Alignment.TopCenter).width(cardW).height(if (k == 0) frontH else 200.dp)
                                // The front card lies on top; the waiting ones show below it, nearest first.
                                .zIndex(when (k) { 0 -> 3f; 1 -> 2f; 2 -> 1f; else -> 0f })
                                .graphicsLayer {
                                    translationY = with(density) { top.toPx() } + drag.value * follow
                                    rotationZ = rot
                                    alpha = if (k < 0) 0f else 1f
                                },
                        )
                    }
                }
                // Where you are in the deck: one dot per artist in their card's colour.
                Column(
                    Modifier.align(Alignment.TopEnd).padding(end = 14.dp, top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    artists.forEachIndexed { i, a ->
                        val c = rememberCardColours(a.art)
                        val s by animateFloatAsState(if (i == index) 1.5f else 1f, label = "deckDot")
                        Box(Modifier.size(9.dp).graphicsLayer { scaleX = s; scaleY = s }.clip(CircleShape).background(c.ink))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckCard(
    vm: MainViewModel,
    actions: UiActions,
    a: TopArtist,
    songs: List<com.sonora.player.data.TopSong>,
    front: Boolean,
    modifier: Modifier,
) {
    val c = rememberCardColours(a.art)
    Column(
        modifier.shadow(18.dp, RoundedCornerShape(8.dp), clip = false).clip(RoundedCornerShape(8.dp)).background(c.bg)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Text(
            a.name.uppercase().let { if (it.length > 14 && ' ' in it) it.replaceFirst(' ', '\n') else it }.lowercase()
                .split('\n').joinToString("\n") { line -> line.split(' ').joinToString(" ") { w -> w.replaceFirstChar { ch -> ch.uppercase() } } },
            color = c.ink, fontWeight = FontWeight.Black, fontSize = 44.sp, lineHeight = 44.sp, letterSpacing = (-1.4).sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.typeCut(44.sp),
        )
        if (!front) return@Column
        Spacer(Modifier.height(14.dp))
        // The front card's picture: the cover of their song you play most, with its music video over it when allowed.
        val titles = remember(a, songs) {
            (a.topSongs + songs.filter { s -> com.sonora.player.data.splitArtists(s.artist).any { it.equals(a.name, true) } }.map { it.title }).distinct()
        }
        Box(Modifier.fillMaxWidth().weight(1f, fill = true).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
            Artwork(a.art?.let(Uri::parse), Modifier.fillMaxSize(), RoundedCornerShape(6.dp), L.drawable.lucide_ic_mic_vocal)
            if (com.sonora.player.BuildConfig.YOUTUBE) {
                val shown = DeckVideo(vm, titles, a.name, Modifier.fillMaxSize())
                if (shown) Text(
                    "Music video · muted", color = Color.White, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(10.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color.White).clickable { actions.artist(a.name) }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LIcon(L.drawable.lucide_ic_mic_vocal, null, tint = Color.Black, size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text("Open artist", color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "${a.minutes} min lately", color = c.ink, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.25f)).padding(horizontal = 14.dp, vertical = 12.dp),
            )
        }
    }
}

/**
 * A music video for [artist] (of one of [titles], or their best known), silent and looping, cropped to fill; follows the Video artwork settings
 * (on, Wi-Fi only unless allowed on mobile data). Returns whether a frame is showing.
 */
@OptIn(UnstableApi::class)
@Composable
private fun DeckVideo(vm: MainViewModel, titles: List<String>, artist: String, modifier: Modifier): Boolean {
    val c = vm.c
    val settings by c.settings.state.collectAsStateWithLifecycle()
    val online by c.network.online.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val metered = remember(online) {
        runCatching { context.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true)
    }
    val allowed = settings.videoArt && online && (!metered || settings.videoArtMobile)
    val maxHeight = if (metered) 360 else 480
    var videoId by remember { mutableStateOf<String?>(null) }
    val url by produceState<String?>(null, titles, artist, allowed) {
        value = null
        if (!allowed) return@produceState
        val found = runCatching { vm.yt.artistVideo(artist, titles)?.videoId }
        val id = found.getOrNull() ?: return@produceState
        videoId = id
        val r = withContext(Dispatchers.IO) { runCatching { vm.yt.resolver.resolveVideo(id, maxHeight) } }
        value = r.getOrNull()
    }
    val player = remember {
        val upstream = OkHttpDataSource.Factory(c.http).setUserAgent(InnerTube.USER_AGENT)
        val source = CacheDataSource.Factory().setCache(c.videoArtCache).setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build().apply {
            volume = 0f
            // Never touches the music: no audio, no audio focus.
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    var shown by remember { mutableStateOf(false) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { shown = true }
            override fun onVideoSizeChanged(size: VideoSize) { videoSize = size }
            override fun onPlayerError(error: PlaybackException) { shown = false }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    LaunchedEffect(url) {
        shown = false
        val u = url ?: run { player.stop(); player.clearMediaItems(); return@LaunchedEffect }
        // The same key as the player's video artwork, so a video seen in either plays from the cache in the other.
        val format = Uri.parse(u).getQueryParameter("itag") ?: "h$maxHeight"
        player.setMediaItem(MediaItem.Builder().setUri(u).setCustomCacheKey("va:$videoId:$format").build())
        player.prepare()
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(lifecycle, url) { player.playWhenReady = url != null && lifecycle.isAtLeast(Lifecycle.State.STARTED) }
    val alpha by animateFloatAsState(if (shown && url != null) 1f else 0f, tween(600), label = "deckVideo")
    if (url == null && alpha == 0f) return false
    BoxWithConstraints(modifier.clipToBounds().graphicsLayer { this.alpha = alpha }, contentAlignment = Alignment.Center) {
        val vw = videoSize.width * videoSize.pixelWidthHeightRatio
        val vh = videoSize.height.toFloat()
        val aspect = (if (vw > 0f && vh > 0f) vw / vh else 16f / 9f).coerceIn(0.25f, 4f)
        val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val (w, h) = if (aspect > boxW / boxH) boxH * aspect to boxH else boxW to boxW / aspect
        val density = LocalDensity.current
        AndroidView(
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
            onRelease = { player.clearVideoTextureView(it) },
            modifier = with(density) { Modifier.requiredSize(w.toDp(), h.toDp()) },
        )
    }
    return shown
}
