package com.sonora.player.ui.player

import com.sonora.player.ui.fluid.trackSwipe
import com.sonora.player.ui.fluid.breathe
import com.sonora.player.ui.components.onPressChange
import com.sonora.player.ui.components.moatRing
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.Brush

import androidx.compose.foundation.border

import com.sonora.player.ui.components.bounceClick

import kotlin.math.min
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.max
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.preferredFrameRate
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.windowInsetsPadding
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawWithContent
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.Player
import com.sonora.player.data.Song
import com.sonora.player.data.formatDuration
import com.sonora.player.lyrics.Lyrics
import com.sonora.player.lyrics.LyricsCandidate
import com.sonora.player.lyrics.LyricsRepository
import com.sonora.player.playback.PlayerState
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.MenuItem
import com.sonora.player.ui.components.dragHandle
import com.sonora.player.ui.components.rememberDragReorder
import com.sonora.player.ui.screens.OutputCard
import com.sonora.player.ui.screens.quickScrollTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import com.composables.icons.lucide.R as L

private enum class Sheet { NONE, QUEUE, SLEEP, AUDIO, LYRICS_SEARCH, OUTPUT, STORY, MORE }

private val allPages = listOf("Cover", "Record", "Visualizer", "Lyrics")
private val White = Color.White

/**
 * Where the visualizer's shape should sit: the [area] it's centred on, inside the [page] it's drawn across. Plain
 * fields, not state, and only measured while drawing, so the player sliding or the pages swiping never recomposes
 * anything. Measured within the page, which the sheet's slide doesn't change.
 */
private class VizAnchor {
    var page: LayoutCoordinates? = null
    var area: LayoutCoordinates? = null
    private var last: androidx.compose.ui.geometry.Rect? = null

    /** The area as fractions of the page (0..1 each way), the last one known if it isn't laid out, or null before that. */
    fun fractions(): androidx.compose.ui.geometry.Rect? {
        val p = page
        val a = area
        if (p != null && a != null && p.isAttached && a.isAttached && p.size.width > 0 && p.size.height > 0) {
            // Clipped like the screen bounds were, so the shape slides in with its page.
            val b = p.localBoundingBoxOf(a)
            if (b.width > 0f && b.height > 0f) {
                val w = p.size.width.toFloat()
                val h = p.size.height.toFloat()
                last = androidx.compose.ui.geometry.Rect(b.left / w, b.top / h, b.right / w, b.bottom / h)
            }
        }
        return last
    }
}

/**
 * False while the player is kept ready but hidden (built ahead, so the first drag up from the mini player is smooth):
 * nothing in it listens, polls, plays video or reads sensors until it's actually on screen.
 */
val LocalPlayerAwake = androidx.compose.runtime.compositionLocalOf { true }

@Composable
fun NowPlayingScreen(
    vm: MainViewModel,
    actions: UiActions,
    onCollapse: () -> Unit,
    onDrag: (Float) -> Unit = {},
    onDragEnd: (velocityY: Float) -> Unit = {},
    /** The big cover's opacity: hidden while the cover is still flying up from the mini player. */
    coverAlpha: () -> Float = { 1f },
    modifier: Modifier = Modifier,
) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    // Swipe the title (or the mini player) to push the songs along like a deck: the cover slides with your finger.
    val trackSwipe = com.sonora.player.ui.fluid.rememberTrackSwipe(state, conn)
    // The push belongs to the song it was made on. When the swiped-to song becomes current, the deck only recentres
    // a frame later (in an effect); until then this frame would draw the song *after* it in the middle, and the
    // new title off to the side. So a push left over from the previous song counts as none.
    // By queue position, not song id: the same song twice in a row must still count as a new place in the deck.
    val deckFor = state.currentIndex
    val deckShift = { if (trackSwipe.currentIndex == deckFor) trackSwipe.offset.value else 0f }
    val localSong: Song? = vm.song(state.songId)
    val ytSong = if (com.sonora.player.BuildConfig.YOUTUBE) state.youtubeId?.let { vm.yt.song(it) } else null
    // YouTube tracks get a Song stand-in so lyrics, favorites and stats work the same way.
    val song: Song? = localSong ?: remember(state.mediaId, state.durationMs) { vm.nowPlayingAsSong() }
    val scope = rememberCoroutineScope()

    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var menu by remember { mutableStateOf(false) }
    val awake = LocalPlayerAwake.current
    // The player stays composed after it closes, so a glass sheet left open (closed by auto-drive, a notification
    // action…) would stay up while hidden: its Back handler would swallow Back in the app, the cast sheet would keep
    // scanning the network, and it would still be there next time. Closing the player closes its sheets, as before.
    // (Declared before the deep-link effect below, so a "queue" link taken while asleep still opens the queue.)
    LaunchedEffect(awake) { if (!awake) { sheet = Sheet.NONE; menu = false } }
    // The visualizer style you picked is remembered across launches. Getting the preferences only starts loading
    // them; the first read waits for the disk, so it happens off the main thread (null until it's back).
    val playerPrefs = run {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        remember { ctx.getSharedPreferences("player", android.content.Context.MODE_PRIVATE) }
    }
    var vizStyle by remember { mutableStateOf<VizStyle?>(null) }
    LaunchedEffect(playerPrefs) {
        if (vizStyle == null) vizStyle = withContext(Dispatchers.IO) {
            VizStyle.entries.getOrElse(playerPrefs.getInt("viz_style2", 0)) { VizStyle.ORB }
        }
    }
    val nextViz = {
        val nextStyle = VizStyle.entries[((vizStyle ?: VizStyle.ORB).ordinal + 1) % VizStyle.entries.size]
        vizStyle = nextStyle
        playerPrefs.edit().putInt("viz_style2", nextStyle.ordinal).apply()
    }
    // Sideways phones, open foldables, tablets and tabletop posture: the cover beside a stage (visualizer, lyrics or
    // up next) instead of the swipeable pages.
    val landscape = com.sonora.player.ui.LocalWindowLayout.current.sideBySide
    // The record page can be turned off in Settings; the pages after it then move up one.
    val recordOn = vm.c.settings.state.collectAsStateWithLifecycle().value.recordPage
    val pages = if (recordOn) allPages else allPages - "Record"
    val PAGE_COVER = 0
    val PAGE_RECORD = if (recordOn) 1 else -1
    val PAGE_VIZ = if (recordOn) 2 else 1
    val PAGE_LYRICS = if (recordOn) 3 else 2
    val pager = rememberPagerState { pages.size }
    // Where the portrait visualizer page sits within the player, for the full-screen visualizer. Read while drawing,
    // so the sheet sliding and the pages swiping don't recompose the player every frame.
    val vizAnchor = remember { VizAnchor() }
    // Landscape shows the visualizer or the lyrics on its stage. Keep that in step with the portrait pages, so
    // turning the phone keeps you on what you were looking at.
    var stage by rememberSaveable { mutableStateOf(STAGE_VIZ) }
    val stageLyrics = stage == STAGE_LYRICS
    var pendingPage by remember { mutableStateOf(-1) }
    LaunchedEffect(landscape) {
        if (landscape) { if (stage != STAGE_QUEUE) stage = if (pager.currentPage == PAGE_LYRICS) STAGE_LYRICS else STAGE_VIZ }
        else if (pendingPage >= 0) { val p = pendingPage; pendingPage = -1; pager.scrollToPage(p) }
    }

    // Opened from the now-playing pill or a shortcut: straight to the lyrics or the queue.
    val deepLink by com.sonora.player.ui.DeepLink.target.collectAsStateWithLifecycle()
    // Only once the player is actually showing: handled while it's still hidden, the queue sheet would open
    // underneath and Back would close the whole player instead of the sheet.
    LaunchedEffect(deepLink, awake) {
        if (!awake) return@LaunchedEffect
        when (deepLink) {
            "lyrics" -> { if (landscape) stage = STAGE_LYRICS else pager.scrollToPage(PAGE_LYRICS); com.sonora.player.ui.DeepLink.target.value = null }
            "queue" -> { sheet = Sheet.QUEUE; com.sonora.player.ui.DeepLink.target.value = null }
        }
    }
    // A glass sheet blurs the player and would have to re-blur every frame it moves, so the live visuals rest
    // while one is open. On the cover only the seek wave listens, and it needs just the bass and beat.
    val sheetOpen = sheet != Sheet.NONE
    val live = rememberLiveAudio(state.isPlaying && !sheetOpen && awake) {
        // The record page, like the cover, only has the seek wave listening.
        landscape || pager.currentPage + pager.currentPageOffsetFraction > maxOf(PAGE_RECORD, PAGE_COVER) + 0.01f
    }
    val fallback = listOf(Color(0xFF6D5BD0), Color(0xFF2B2250), Color(0xFFB2537A), Color(0xFF3A6EA5))
    val colors by rememberArtPalette(state.artUri, fallback)
    // Song colour player: one flat colour from the cover fills the player, the cover is a card on it, and play and
    // next are big tiles.
    val songColour = vm.c.settings.state.collectAsStateWithLifecycle().value.songColourPlayer

    // Kept as State and only read by the seek bar / lyrics, so ticking doesn't recompose the whole screen.
    // Paused, it still looks every half second, so a seek while paused (a tapped lyric, the notification, the lock
    // screen) moves the bar too; the value only changes, and redraws anything, when the position really moved.
    // In the background nothing shows it, so it stops (and picks up the real position again on return).
    val onScreen = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
        .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && awake
    val position = produceState(0L, state.mediaId, state.isPlaying, onScreen) {
        while (true) {
            value = conn.positionMs
            if (!onScreen) break
            delay(if (state.isPlaying) 200 else 500)
        }
    }

    // Background tone: the cover's most colourful shade, kept rich and only as dark as white text needs.
    val baseTarget = remember(colors, songColour) { if (songColour) songFlatColour(colors) else songDeepColour(colors) }
    // Kept as State and only read while drawing: the 700 ms fade on a track change then just redraws, instead of
    // recomposing the whole player every frame.
    val base = androidx.compose.animation.animateColorAsState(baseTarget, androidx.compose.animation.core.tween(700), label = "base")

    // Swipe down anywhere (outside scrolling lyrics) to close; the shell animates the sheet itself.
    val velocity = remember { androidx.compose.ui.input.pointer.util.VelocityTracker() }
    // The player itself is what glass sheets blur.
    val glass = remember { dev.chrisbanes.haze.HazeState() }
    // The gesture below runs for as long as the player is up, so it calls the latest handlers (they carry the screen
    // height, which changes when the phone turns), not the ones from when it started.
    val currentOnDrag by androidx.compose.runtime.rememberUpdatedState(onDrag)
    val currentOnDragEnd by androidx.compose.runtime.rememberUpdatedState(onDragEnd)

    Box(
        modifier.fillMaxSize()
            .drawBehind { drawRect(base.value) }
            .pointerInput(Unit) {
                var travelled = 0f
                detectVerticalDragGestures(
                    onDragStart = { velocity.resetTracking(); travelled = 0f },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        travelled += dy
                        velocity.addPosition(change.uptimeMillis, androidx.compose.ui.geometry.Offset(0f, travelled))
                        currentOnDrag(dy)
                    },
                    onDragEnd = { currentOnDragEnd(velocity.calculateVelocity().y) },
                    onDragCancel = { currentOnDragEnd(0f) },
                )
            },
    ) {
      // Recording the player for the glass to blur costs an extra full-screen pass every frame, so it only happens
      // while a glass sheet is actually open.
      // Smart mix blending into the next song: its cover opens over this one, in step with the mix. It stays over the
      // new song's own cover until the mix is over (the same picture), so the hand-back never flickers. A mix that's
      // called off closes again.
      val mixNow by com.sonora.player.playback.MixState.now.collectAsStateWithLifecycle()
      var lastMix by remember { mutableStateOf<com.sonora.player.playback.MixMoment?>(null) }
      LaunchedEffect(mixNow) { mixNow?.let { lastMix = it } }
      // The new song's cover stays drawn over until its opening has filled the screen, even once the mixer is done.
      val mix = (mixNow ?: lastMix)?.takeIf { it.fromId == state.mediaId || it.nextId == state.mediaId }
      // Where the mix is, worked out every frame from the mixer's last report and how fast it moves (the reports come
      // in steps), then eased a little so a correction never jumps. A called-off mix closes gently.
      val mixReveal = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
      val mixLatest by androidx.compose.runtime.rememberUpdatedState(mixNow)
      val mixDone by androidx.compose.runtime.rememberUpdatedState(lastMix?.nextId == state.mediaId)
      LaunchedEffect(mixNow != null) {
          var last = 0L
          // Running: where the mix is. Over: all the way open if it came through (the new song is playing), else shut.
          fun goal(): Float = mixLatest?.progressAt(android.os.SystemClock.elapsedRealtime()) ?: if (mixDone) 1f else 0f
          while (mixLatest != null || kotlin.math.abs(goal() - mixReveal.floatValue) > 0.001f) {
              androidx.compose.runtime.withFrameNanos { now ->
                  val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                  last = now
                  val k = when { mixLatest != null -> 18f; mixDone -> 7f; else -> 4f }
                  val eased = mixReveal.floatValue + (goal() - mixReveal.floatValue) * (1f - kotlin.math.exp(-k * dt))
                  // While the mix runs the opening only grows: a late report can't pull it back.
                  mixReveal.floatValue = if (mixLatest != null) maxOf(mixReveal.floatValue, eased) else eased
              }
          }
          mixReveal.floatValue = goal()
      }
      // Shut, or open all the way on the new song (whose own cover is underneath, the same picture): done with it.
      val mixClosed = mixNow == null && (mixReveal.floatValue == 0f || (lastMix?.nextId == state.mediaId && mixReveal.floatValue >= 1f))
      LaunchedEffect(mixClosed) { if (mixClosed) { lastMix = null; mixReveal.floatValue = 0f } }
      Box(Modifier.fillMaxSize().then(if (sheetOpen) Modifier.hazeSource(glass) else Modifier)) {
        // The song colour player is the flat colour alone (drawn behind everything above); no artwork backdrop.
        if (!songColour) LiveBackdrop(
            // Once the new song is playing, the old cover stays underneath until the new one's opening has filled.
            if (mix != null && mix.nextId == state.mediaId && mix.fromArt != null) mix.fromArt else state.artUri, state.isPlaying, live, tiltActive = awake && pager.currentPage == 0, base = { base.value }, showCover = !landscape,
            coverAlpha = coverAlpha,
            coverShift = deckShift,
            // Hidden, nobody can push the deck: don't load the neighbours' covers on every song change.
            prevArt = if (awake) trackSwipe.prevEntry?.artUri else null, nextArt = if (awake) trackSwipe.nextEntry?.artUri else null,
            isStation = com.sonora.player.data.RadioIds.isRadio(state.mediaId),
            prevIsStation = awake && com.sonora.player.data.RadioIds.isRadio(trackSwipe.prevEntry?.mediaId),
            nextIsStation = awake && com.sonora.player.data.RadioIds.isRadio(trackSwipe.nextEntry?.mediaId),
            overCover = { if (com.sonora.player.BuildConfig.YOUTUBE) VideoArtLayer(vm, state, active = awake && pager.currentPage == 0 && !sheetOpen) },
            mixArt = if (awake && !com.sonora.player.data.RadioIds.isRadio(state.mediaId)) mix?.nextArt else null,
            mixReveal = { mixReveal.floatValue },
        )
        // Visualizer / lyrics pages dim the artwork progressively as you swipe to them.
        // A station's logo is a light tile in the middle of the screen, not full-bleed art: any of it showing through
        // reads as a grey square behind the visualizer, so for radio the stage covers it completely.
        val stageAlpha = if (com.sonora.player.data.RadioIds.isRadio(state.mediaId)) 1f else 0.93f
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = if (landscape) 0f else (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f) }
                // Near-black stage so the neon visualizer pops (the lyrics page paints its own sky on top).
                .drawBehind { drawRect(androidx.compose.ui.graphics.lerp(base.value, Color.Black, 0.8f).copy(alpha = stageAlpha)) },
        )
        // The lyrics page sits on one flat colour taken from the cover, so the words always read first.
        val onLyrics by remember(landscape) {
            androidx.compose.runtime.derivedStateOf { if (landscape) stageLyrics else pager.currentPage + pager.currentPageOffsetFraction > PAGE_LYRICS - 1 + 0.001f }
        }
        val landLyrics by animateFloatAsState(if (landscape && stageLyrics) 1f else 0f, tween(400), label = "landLyrics")
        val lyricsColour by androidx.compose.animation.animateColorAsState(remember(colors) { songFlatColour(colors) }, tween(700), label = "lyricsColour")
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = if (landscape) landLyrics else (pager.currentPage + pager.currentPageOffsetFraction - (PAGE_LYRICS - 1)).coerceIn(0f, 1f) }
                .drawBehind { if (onLyrics) drawRect(lyricsColour) },
        )

        // Portrait: the visualizer spans the whole screen behind the player while its page is showing, fading as you
        // swipe away. Its shape is centred where the page is.
        if (!landscape) {
            val nearViz by remember { androidx.compose.runtime.derivedStateOf { abs(pager.currentPage + pager.currentPageOffsetFraction - PAGE_VIZ) < 1f } }
            Box(Modifier.fillMaxSize().onPlaced { vizAnchor.page = it })
            val style = vizStyle
            if (nearViz && style != null) {
                // Reading the swipe here redraws the shape as the page slides, even while paused.
                val focus = remember(pager) { { pager.currentPageOffsetFraction; vizAnchor.fractions() } }
                Visualizer(
                    live, colors, style, state.artUri,
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = (1f - abs(pager.currentPage + pager.currentPageOffsetFraction - PAGE_VIZ)).coerceIn(0f, 1f)
                    },
                    edges = false,
                    focus = focus,
                )
            }
        }
        if (landscape) LandscapeStage(
            vm, state, live, colors, position, vizStyle, nextViz, song, onCollapse, { base.value },
            sheetOpen = sheetOpen,
            stage = stage,
            onStage = { stage = it; pendingPage = when (it) { STAGE_LYRICS -> PAGE_LYRICS; STAGE_VIZ -> PAGE_VIZ; else -> -1 } },
            openSheet = { sheet = it },
        ) else
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                // On the lyrics page, the whole player (seek wave, glass buttons) runs at a steady 60 fps too, so it
                // doesn't drag the screen back to 120 Hz and squeeze the lyrics into 8 ms frames.
                .then(if (onLyrics) Modifier.preferredFrameRate(60f) else Modifier),
        ) {
            // ---- Top bar: glass buttons, page dots in a glass capsule (same glass as the app's dock)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassCircle(L.drawable.lucide_ic_chevron_down, "Close", onCollapse)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier.glassPill(RoundedCornerShape(50)).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        pages.forEachIndexed { i, label ->
                            val selected = pager.currentPage == i
                            val w by animateDpAsState(if (selected) 18.dp else 6.dp, label = "dot")
                            Box(
                                Modifier.clip(CircleShape)
                                    .clickable { scope.launch { pager.quickScrollTo(i) } }
                                    .padding(horizontal = 4.dp, vertical = 9.dp)
                                    .semantics { contentDescription = label },
                            ) {
                                Box(Modifier.width(w).height(6.dp).clip(CircleShape).background(White.copy(alpha = if (selected) 0.95f else 0.4f)))
                            }
                        }
                    }
                }
                GlassCircle(L.drawable.lucide_ic_ellipsis, "More") { sheet = Sheet.MORE }
            }

            // ---- Pages: live cover / record / visualizer / lyrics
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 0) { page ->
                Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                    when (page) {
                        // The live artwork is the backdrop of the whole screen; the cover page just leaves it clear.
                        PAGE_COVER -> if (songColour) SongColourCover(state.artUri) else Spacer(Modifier.fillMaxSize())
                        // The cover as the label of a still record: the wedge is how far in you are, drag round to seek.
                        PAGE_RECORD -> RecordPage(
                            artUri = state.artUri, position = position, durationMs = state.durationMs,
                            isPlaying = state.isPlaying, colors = colors,
                            seekable = !com.sonora.player.data.RadioIds.isRadio(state.mediaId),
                            onSeek = { conn.seekTo(it) }, onToggle = { conn.togglePlay() },
                        )
                        PAGE_VIZ -> Box(Modifier.fillMaxSize()) {
                            // Marks where the shape sits (above the style chip); the visualizer itself is drawn across
                            // the whole screen behind the player, so it isn't boxed into this page.
                            Spacer(Modifier.fillMaxSize().padding(top = 16.dp, bottom = 48.dp).onPlaced { vizAnchor.area = it })
                            Surface(
                                onClick = nextViz,
                                shape = RoundedCornerShape(50),
                                color = White.copy(alpha = 0.14f),
                                modifier = Modifier.align(Alignment.BottomCenter),
                            ) {
                                Text(
                                    (vizStyle ?: VizStyle.ORB).label,
                                    color = White, style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                            when {
                                state.audio.offload -> Column(
                                    Modifier.align(Alignment.Center).padding(horizontal = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        "Battery saver (audio offload) is on, so your phone's audio chip decodes the music and the visualizer can't see it.",
                                        color = White.copy(alpha = 0.85f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(White).clickable {
                                            vm.c.settings.set(com.sonora.player.data.SettingsRepository.Keys.audioOffload, false)
                                        }.padding(horizontal = 18.dp, vertical = 11.dp),
                                    ) { Text("Turn off battery saver", color = Color.Black, style = MaterialTheme.typography.labelLarge) }
                                }
                                // Above the shape, never across it.
                                !state.isPlaying -> Text(
                                    if (state.hasMedia) "Paused · press play to see it move" else "Play something to see it move",
                                    color = White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                                )
                            }
                        }
                        else -> if (song != null) {
                            LyricsPanel(vm, song, position, onSearch = { sheet = Sheet.LYRICS_SEARCH }, depthBlur = true, live = live)
                        } else {
                            Text("Lyrics are available for library songs", color = White.copy(alpha = 0.7f))
                        }
                    }
                }
            }

            Column(Modifier.padding(horizontal = 24.dp)) {
                // ---- Title
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f)
                            .trackSwipe(trackSwipe, androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toFloat())
                            .graphicsLayer {
                                val o = deckShift()
                                translationX = o * 0.6f
                                alpha = 1f - (kotlin.math.abs(o) / trackSwipe.width).coerceIn(0f, 0.85f)
                            },
                    ) {
                        Text(
                            state.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                            color = White, maxLines = 1,
                            // The marquee animates every frame while it scrolls, placed or not: only while awake.
                            modifier = if (awake) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2500) else Modifier,
                        )
                        Text(
                            state.artist, style = MaterialTheme.typography.titleMedium, color = White.copy(alpha = 0.72f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable(enabled = localSong != null || ytSong?.artists?.any { it.browseId != null } == true) {
                                onCollapse()
                                if (localSong != null) actions.artist(localSong.primaryArtist)
                                else ytSong?.artists?.firstOrNull { it.browseId != null }?.browseId?.let(actions::yt)
                            },
                        )
                    }
                    if (ytSong != null) com.sonora.player.ui.youtube.DownloadButton(ytSong, vm, size = 44.dp, tint = White.copy(alpha = 0.85f), done = White)
                    val favorites by vm.favorites.collectAsStateWithLifecycle()
                    val liked = com.sonora.player.youtube.YtIds.statsId(state.mediaId) in favorites
                    IconButton(onClick = { vm.toggleFavoriteMedia(state.mediaId) }) {
                        com.sonora.player.ui.components.FavoriteHeart(liked, size = 28.dp)
                    }
                }

                // ---- Seek bar + quality badge (Apple puts "Lossless" right under the scrubber)
                Spacer(Modifier.height(10.dp))
                SeekBar(position, state.durationMs, state.isPlaying, live, colors, frozen = sheetOpen, isLive = com.sonora.player.data.RadioIds.isRadio(state.mediaId), ruler = vm.c.settings.state.collectAsStateWithLifecycle().value.rulerSeek) { conn.seekTo(it) }
                if (songColour) {
                    // Shuffle and repeat move up beside the quality badge, so play and next get the whole row.
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).bounceClick("Shuffle", White) { conn.toggleShuffle() }, contentAlignment = Alignment.Center) {
                            LIcon(L.drawable.lucide_ic_shuffle, "Shuffle", tint = if (state.shuffle) White else White.copy(alpha = 0.55f))
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) PodcastSpeedChip(vm)
                            else if (state.audio.summary != null) QualityChip(state) { sheet = Sheet.AUDIO }
                        }
                        Box(Modifier.size(44.dp).bounceClick("Repeat", White) { conn.cycleRepeat() }, contentAlignment = Alignment.Center) {
                            LIcon(
                                if (state.repeatMode == Player.REPEAT_MODE_ONE) L.drawable.lucide_ic_repeat_1 else L.drawable.lucide_ic_repeat,
                                "Repeat", tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) White else White.copy(alpha = 0.55f),
                            )
                        }
                    }
                } else if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                    Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) { PodcastSpeedChip(vm) }
                } else if (state.audio.summary != null) {
                    Box(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.Center) {
                        QualityChip(state) { sheet = Sheet.AUDIO }
                    }
                }

                NowFactsLine(vm, state)

                // ---- Transport
                if (songColour) Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp).height(84.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                        TransportTile("Back 15 seconds", Modifier.weight(0.7f), onClick = { conn.seekTo((conn.positionMs - 15_000).coerceAtLeast(0)) }) { SkipGlyph(false, 30.dp) }
                    } else TransportTile("Previous", Modifier.weight(0.7f), onClick = { conn.previous() }) {
                        LIcon(L.drawable.lucide_ic_skip_back, null, tint = White, size = 30.dp)
                    }
                    TransportTile(if (state.isPlaying) "Pause" else "Play", Modifier.weight(1.3f), onClick = { conn.togglePlay() }) {
                        when {
                            state.isBuffering -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(30.dp), color = White, strokeWidth = 3.dp)
                            state.isPlaying -> LIcon(L.drawable.lucide_ic_pause, null, tint = White, size = 40.dp)
                            else -> LIcon(L.drawable.lucide_ic_play, null, tint = White, size = 40.dp)
                        }
                    }
                    if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                        TransportTile("Forward 30 seconds", Modifier.weight(1f), onClick = { conn.seekTo(conn.positionMs + 30_000) }) { SkipGlyph(true, 36.dp) }
                    } else TransportTile("Next", Modifier.weight(1f), onClick = { conn.next() }) {
                        LIcon(L.drawable.lucide_ic_skip_forward, null, tint = White, size = 36.dp)
                    }
                } else Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                        Box(Modifier.size(48.dp).bounceClick("Back 15 seconds", White) { conn.seekTo((conn.positionMs - 15_000).coerceAtLeast(0)) }, contentAlignment = Alignment.Center) { SkipGlyph(false, 28.dp) }
                    } else Box(Modifier.size(48.dp).bounceClick("Shuffle", White) { conn.toggleShuffle() }, contentAlignment = Alignment.Center) {
                        LIcon(L.drawable.lucide_ic_shuffle, "Shuffle", tint = if (state.shuffle) White else White.copy(alpha = 0.45f))
                    }
                    Box(Modifier.size(60.dp).bounceClick("Previous", White) { conn.previous() }, contentAlignment = Alignment.Center) {
                        LIcon(L.drawable.lucide_ic_skip_back, "Previous", tint = White, size = 34.dp)
                    }
                    PlayPauseButton(state.isPlaying, state.isBuffering) { conn.togglePlay() }
                    Box(Modifier.size(60.dp).bounceClick("Next", White) { conn.next() }, contentAlignment = Alignment.Center) {
                        LIcon(L.drawable.lucide_ic_skip_forward, "Next", tint = White, size = 34.dp)
                    }
                    if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                        Box(Modifier.size(48.dp).bounceClick("Forward 30 seconds", White) { conn.seekTo(conn.positionMs + 30_000) }, contentAlignment = Alignment.Center) { SkipGlyph(true, 28.dp) }
                    } else Box(Modifier.size(48.dp).bounceClick("Repeat", White) { conn.cycleRepeat() }, contentAlignment = Alignment.Center) {
                        LIcon(
                            if (state.repeatMode == Player.REPEAT_MODE_ONE) L.drawable.lucide_ic_repeat_1 else L.drawable.lucide_ic_repeat,
                            "Repeat", tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) White else White.copy(alpha = 0.45f),
                        )
                    }
                }

                // ---- Volume (system media volume, like Apple Music)
                VolumeSlider()

                // ---- Up next and the bottom bar, as one panel of glass with a bite out of its top corner where the
                // queue button sits; the bite closes in around it as you press, then wobbles back.
                val next = remember(state.queue, state.currentIndex) {
                    val pos = state.queue.indexOfFirst { it.index == state.currentIndex }
                    state.queue.getOrNull(pos + 1)
                }
                var queuePressed by remember { mutableStateOf(false) }
                val tension by com.sonora.player.ui.components.rememberSurfaceTension(queuePressed, next?.mediaId)
                val settle by com.sonora.player.ui.components.rememberSettle(state.isPlaying)
                val bite = (60f - 7f * tension - 2f * settle).dp
                val panel = if (next != null) com.sonora.player.ui.components.NotchShape(24.dp, (15f + 6f * tension).dp, topEnd = bite to bite)
                    else RoundedCornerShape(26.dp)
                val pulse = com.sonora.player.ui.fluid.LocalPulse.current
                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp)) {
                    Column(
                        Modifier.fillMaxWidth().glassPill(panel)
                            // The queue button's light: the song's colours pool out of the bite into the glass,
                            // swelling with the music and flaring on each beat, across both rows of the panel.
                            .drawBehind {
                                if (next == null || !pulse.enabled) return@drawBehind
                                val level = pulse.level.floatValue
                                val beat = pulse.beat.floatValue
                                val c = Offset(size.width - bite.toPx() / 2, bite.toPx() / 2)
                                val a = colors.getOrElse(0) { White }
                                val b = colors.getOrElse(2) { colors.getOrElse(1) { a } }
                                val r1 = size.width * (0.42f + 0.10f * level + 0.06f * beat)
                                drawCircle(
                                    Brush.radialGradient(listOf(a.copy(alpha = 0.16f + 0.22f * level + 0.18f * beat), Color.Transparent), c, r1),
                                    r1, c,
                                )
                                // A second colour, lower and further in, so the two rows blend rather than band.
                                val c2 = Offset(size.width * 0.62f, size.height * 0.85f)
                                val r2 = size.width * (0.38f + 0.08f * level)
                                drawCircle(
                                    Brush.radialGradient(listOf(b.copy(alpha = 0.10f + 0.16f * level + 0.10f * beat), Color.Transparent), c2, r2),
                                    r2, c2,
                                )
                            },
                    ) {
                        if (next != null) Row(
                            Modifier.fillMaxWidth().clickable { sheet = Sheet.QUEUE }.padding(start = 10.dp, top = 10.dp, bottom = 6.dp, end = 66.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(next.artUri, Modifier.size(38.dp), RoundedCornerShape(10.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                UpNextIn(position, state.durationMs, state.speed)
                                Text(
                                    next.title + if (next.artist.isNotBlank()) " · ${next.artist}" else "",
                                    style = MaterialTheme.typography.bodyMedium, color = White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        // ---- Lyrics · output device · sleep (· queue, when there's no bite for it)
                        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { scope.launch { pager.quickScrollTo(if (pager.currentPage == PAGE_LYRICS) PAGE_COVER else PAGE_LYRICS) } }) {
                                LIcon(L.drawable.lucide_ic_mic_vocal, "Lyrics", tint = if (pager.currentPage == PAGE_LYRICS) White else White.copy(alpha = 0.6f))
                            }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { OutputPill(vm) { sheet = Sheet.OUTPUT } }
                            IconButton(onClick = { sheet = Sheet.SLEEP }) {
                                LIcon(L.drawable.lucide_ic_timer, "Sleep timer",
                                    tint = if (state.sleepEndsAt > 0 || state.sleepEndOfTrack) White else White.copy(alpha = 0.6f))
                            }
                            if (next == null) IconButton(onClick = { sheet = Sheet.QUEUE }) {
                                LIcon(L.drawable.lucide_ic_list_music, "Queue", tint = White.copy(alpha = 0.6f))
                            }
                        }
                    }
                    // Centred in the bite, with the ring kept inside it: the light, not the ring, crosses the edge.
                    if (next != null) Box(
                        Modifier.align(Alignment.TopEnd).padding(top = bite / 2 - 23.dp, end = bite / 2 - 23.dp).size(46.dp)
                            // The moat around the queue button drains as the next song comes closer.
                            .moatRing(
                                progress = { if (state.durationMs > 0) 1f - position.value.toFloat() / state.durationMs else 0f },
                                color = { White.copy(alpha = 0.9f) }, track = White.copy(alpha = 0.14f),
                                radius = { (26.dp + (bite - 60.dp) / 4).toPx() }, stroke = 2.dp,
                                pulse = pulse, glow = false,
                            )
                            .then(Modifier.breathe(pulse, amount = 0.03f, kick = 0.02f))
                            .onPressChange { queuePressed = it }
                            .bounceClick("Queue", Color.Black, bounded = true, shape = CircleShape) { sheet = Sheet.QUEUE }
                            .background(White),
                        contentAlignment = Alignment.Center,
                    ) { LIcon(L.drawable.lucide_ic_list_music, "Queue", tint = Color.Black, size = 21.dp) }
                }
            }
        }
      }

        // Glass sheets live inside the player so they can blur it.
        when (sheet) {
            Sheet.OUTPUT -> OutputSheet(vm, state.audio, glass, onAudioDetails = { sheet = Sheet.AUDIO }) { sheet = Sheet.NONE }
            Sheet.AUDIO -> AudioSheet(vm, state, glass) { sheet = Sheet.NONE }
            Sheet.QUEUE -> QueueSheet(vm, state, glass) { sheet = Sheet.NONE }
            Sheet.SLEEP -> SleepSheet(state, glass, onSet = { m, eot -> conn.setSleepTimer(m, eot) }, onAdd = { conn.addSleepMinutes(it) }) { sheet = Sheet.NONE }
            Sheet.STORY -> SongStorySheet(vm, state, glass) { sheet = Sheet.NONE }
            Sheet.MORE -> MoreSheet(vm, actions, state, localSong, ytSong, song != null, glass, onCollapse, onOpen = { sheet = it }) { sheet = Sheet.NONE }
            Sheet.LYRICS_SEARCH -> if (song != null) {
                // Keyed to the song: if the track changes while you search, the fields, results and any save start
                // over for the new song instead of filing the old song's lyrics under it.
                androidx.compose.runtime.key(song.id) {
                    LyricsSearchSheet(vm, song, glass) { sheet = Sheet.NONE; scope.launch { pager.quickScrollTo(PAGE_LYRICS) } }
                }
            }
            else -> Unit
        }
    }

    when (sheet) {
        Sheet.QUEUE, Sheet.SLEEP, Sheet.STORY, Sheet.MORE -> Unit
        Sheet.AUDIO, Sheet.OUTPUT -> Unit
        Sheet.LYRICS_SEARCH -> Unit
        Sheet.NONE -> Unit
    }
}

@Composable
private fun PlayPauseButton(playing: Boolean, buffering: Boolean, onClick: () -> Unit) {
    // Slightly smaller while paused, and it gives under your finger on every tap.
    val scale by animateFloatAsState(if (playing) 1f else 0.94f, spring(dampingRatio = 0.5f), label = "pp")
    Box(
        Modifier.size(68.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .bounceClick(if (playing) "Pause" else "Play", Color.Black, bounded = true, scaleDown = 0.88f, shape = CircleShape, onClick = onClick)
            .background(White)
            .semantics { contentDescription = if (playing) "Pause" else "Play" },
        contentAlignment = Alignment.Center,
    ) {
        // (The spinner animates every frame: not while the player is hidden.)
        if (buffering && LocalPlayerAwake.current) CircularProgressIndicator(Modifier.size(30.dp), color = Color.Black, strokeWidth = 3.dp)
        else LIcon(if (playing) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play, null, tint = Color.Black, size = 34.dp)
    }
}

/**
 * Wavy seek bar in the style of Samsung / Android's media controls.
 *
 *  - The thumb moves continuously: the player position is extrapolated every frame between updates instead of
 *    jumping every 200 ms.
 *  - The played part is a wave in the artwork's colours. It always flows at a steady pace while playing (even
 *    without audio analysis), and its height follows an eased envelope of the bass and beats: it swells on
 *    loud, beat-heavy passages and relaxes in quiet ones instead of flickering frame to frame.
 *  - The wave tapers to flat at both ends so it meets the thumb cleanly, and flattens out when paused or dragging.
 *  - After a tap or drag the bar holds the new spot until the player confirms it, so it never snaps back.
 */
@Composable
fun SeekBar(
    positionState: androidx.compose.runtime.State<Long>,
    duration: Long,
    playing: Boolean,
    live: LiveAudio,
    colors: List<Color>,
    /** True while something covers the bar (a glass sheet): the wave and thumb rest until it's gone. */
    frozen: Boolean = false,
    /** A live stream (internet radio): no length to seek through. */
    isLive: Boolean = false,
    /**
     * The ruler style: the song runs along under a fixed line like a tape measure, a tick every 2 seconds (taller
     * every 10 and 30, labelled every 30). Drag it sideways to seek, with a light tick every 10 seconds; a tap does
     * nothing. The ticks near the line rise with the bass, and the played ones take the artwork's colours.
     */
    ruler: Boolean = false,
    onSeek: (Long) -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val labels = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 16)
    val seek = remember { SeekMotion() }
    val currentOnSeek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    fun commit(f: Float) {
        val ms = (f * duration).toLong()
        seek.hold(ms)
        currentOnSeek(ms)
    }
    // Feed the clock with real positions as they arrive. Paused, a new position (a seek from elsewhere) is shown
    // straight away, since no frame loop is running to glide there.
    val playingNow by androidx.compose.runtime.rememberUpdatedState(playing)
    LaunchedEffect(seek) {
        androidx.compose.runtime.snapshotFlow { positionState.value }.collect { seek.report(it, playingNow) }
    }
    // Frame loop: runs while playing, or until the wave has settled after a pause. Rests while [frozen]; on resuming,
    // the clock picks up from the real position.
    // Also rests while the player is built ahead but hidden (nothing shows it; it would tick every frame for nothing).
    val awake = LocalPlayerAwake.current
    LaunchedEffect(seek, playing, duration, frozen, awake) {
        if (frozen || !awake) return@LaunchedEffect
        var last = 0L
        while (true) {
            val settled = androidx.compose.runtime.withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
                last = now
                seek.step(dt, playing, drag != null, live.analyzer.bass, live.analyzer.beat)
            }
            if (!playing && settled) break
        }
    }
    val thumbH by animateDpAsState(if (drag != null) 26.dp else 18.dp, label = "thumbH")
    // Reused every frame instead of building a new path each time.
    val wavePath = remember { androidx.compose.ui.graphics.Path() }
    val gradient = remember(colors) {
        // Black-and-white or washed-out artwork would give a grey wave; use Radioly's own colours instead.
        val hsv = FloatArray(3)
        val colourful = colors.any { c ->
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[1] > 0.22f && hsv[2] > 0.18f
        }
        val src = if (colourful) colors else listOf(
            com.sonora.player.ui.theme.Brand.Violet, com.sonora.player.ui.theme.Brand.Pink, com.sonora.player.ui.theme.Brand.Coral,
        )
        src.take(3).map { androidx.compose.ui.graphics.lerp(it, White, 0.25f) } + androidx.compose.ui.graphics.lerp(src.last(), White, 0.55f)
    }
    val fraction by remember(duration) {
        androidx.compose.runtime.derivedStateOf {
            drag ?: if (duration > 0) (seek.shownMs / duration).coerceIn(0f, 1f) else 0f
        }
    }
    // Whole seconds shown under the bar; also what TalkBack reads (it changes once a second, not every frame).
    val shownSec by remember(duration) { androidx.compose.runtime.derivedStateOf { (fraction * duration / 1000).toLong() } }
    Column {
        Box(
            Modifier.fillMaxWidth().height(if (ruler) RULER_H else 36.dp)
                // TalkBack: a slider it can read and move (swipe up/down or the volume keys while focused).
                .semantics {
                    contentDescription = "Song position"
                    stateDescription = "${formatDuration(shownSec * 1000)} of ${formatDuration(duration)}"
                    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(
                        if (duration > 0) (shownSec * 1000f / duration).coerceIn(0f, 1f) else 0f, 0f..1f,
                    )
                    if (duration > 0) setProgress { v -> commit(v.coerceIn(0f, 1f)); true }
                }
                .then(
                    if (ruler) Modifier.pointerInput(duration) {
                        // A tape: your finger moves the song, not the line. Dragging left goes forward.
                        val pps = RULER_PPS.toPx()
                        var tick = 0L
                        detectHorizontalDragGestures(
                            onDragStart = {
                                drag = fraction
                                tick = (fraction * duration / 10_000).toLong()
                                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            },
                            onHorizontalDrag = { ch, dx ->
                                ch.consume()
                                if (duration <= 0) return@detectHorizontalDragGestures
                                val f = ((drag ?: fraction) - dx / pps * 1000f / duration).coerceIn(0f, 1f)
                                drag = f
                                val t = (f * duration / 10_000).toLong()
                                if (t != tick) { tick = t; haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove) }
                            },
                            onDragEnd = { drag?.let { if (duration > 0) commit(it) }; drag = null },
                            onDragCancel = { drag = null },
                        )
                    } else Modifier.pointerInput(duration) {
                        detectTapGestures { o -> if (duration > 0) commit((o.x / size.width).coerceIn(0f, 1f)) }
                    }
                )
                .pointerInput(duration, ruler) {
                    if (ruler) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { o -> drag = (o.x / size.width).coerceIn(0f, 1f) },
                        onHorizontalDrag = { ch, dx -> ch.consume(); drag = ((drag ?: 0f) + dx / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag?.let { if (duration > 0) commit(it) }; drag = null },
                        onDragCancel = { drag = null },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            if (ruler) Canvas(Modifier.fillMaxWidth().height(RULER_H)) {
                drawRuler(fraction, duration, seek.amp, seek.env, seek.phase, gradient, drag != null, labels, isLive)
            } else Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                val y = size.height / 2
                val x = size.width * fraction
                val stroke = 4.dp.toPx()
                val gap = 4.dp.toPx()
                // Unplayed: calm straight line, separated from the thumb by a small gap.
                if (x + gap < size.width) {
                    drawLine(White.copy(alpha = 0.22f), Offset(x + gap, y), Offset(size.width, y), stroke, StrokeCap.Round)
                }
                // Played: the wave.
                val end = (x - gap).coerceAtLeast(0f)
                if (end > 1f) {
                    val a = seek.amp * (2.6.dp.toPx() + seek.env * 4.2.dp.toPx())
                    val wavelength = 30.dp.toPx()
                    val k = 2f * Math.PI.toFloat() / wavelength
                    val rampIn = 10.dp.toPx()
                    val rampOut = 16.dp.toPx()
                    val phase = seek.phase
                    val path = wavePath
                    path.reset()
                    var px = 0f
                    path.moveTo(0f, y)
                    while (px < end) {
                        px = (px + 2f).coerceAtMost(end)
                        val taper = smooth01(px / rampIn) * smooth01((end - px) / rampOut)
                        path.lineTo(px, y + a * taper * kotlin.math.sin(px * k - phase))
                    }
                    drawPath(
                        path, androidx.compose.ui.graphics.Brush.horizontalGradient(gradient, 0f, end.coerceAtLeast(1f)),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
                    )
                }
                // Vertical pill thumb.
                val tw = 5.dp.toPx()
                val th = thumbH.toPx()
                drawRoundRect(White, Offset(x - tw / 2, y - th / 2), androidx.compose.ui.geometry.Size(tw, th), androidx.compose.ui.geometry.CornerRadius(tw / 2))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            if (isLive) {
                // A live stream (radio) has no length: say so instead of 0:00 / -0:00.
                Text("● LIVE", style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.8f))
            } else {
                Text(formatDuration(shownSec * 1000), style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.65f))
                Spacer(Modifier.weight(1f))
                Text("-" + formatDuration((duration - shownSec * 1000).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.65f))
            }
        }
    }
}

private val RULER_H = 64.dp
/** How far the tape moves for each second of the song. */
private val RULER_PPS = 4.dp

/** The ruler seek bar's tape: ticks scrolling under a fixed line in the middle. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRuler(
    fraction: Float, duration: Long, amp: Float, env: Float, phase: Float, gradient: List<Color>,
    dragging: Boolean, labels: androidx.compose.ui.text.TextMeasurer, isLive: Boolean,
) {
    val cx = size.width / 2f
    val top = 4.dp.toPx()
    val fade = 28.dp.toPx()
    val played = androidx.compose.ui.graphics.Brush.horizontalGradient(gradient, 0f, cx)
    val labelStyle = androidx.compose.ui.text.TextStyle(
        color = White.copy(alpha = 0.55f), fontSize = 10.sp,
        fontFeatureSettings = "tnum",
    )
    if (!isLive && duration > 0) {
        val pps = RULER_PPS.toPx()
        val nowSec = fraction * duration / 1000f
        val durSec = duration / 1000f
        var sec = (kotlin.math.floor((nowSec - cx / pps) / 2f) * 2f).coerceAtLeast(0f)
        val last = minOf(durSec, nowSec + cx / pps + 2f)
        val bump = 18.dp.toPx() * amp * (0.2f + env)
        while (sec <= last) {
            val x = cx + (sec - nowSec) * pps
            val whole = sec.toInt()
            val major = whole % 30 == 0
            val base = when { major -> 22.dp; whole % 10 == 0 -> 14.dp; else -> 8.dp }.toPx()
            val near = (1f - kotlin.math.abs(x - cx) / cx).coerceAtLeast(0f).let { it * it }
            val wobble = 0.55f + 0.45f * kotlin.math.sin(whole * 1.7f + phase * 1.3f)
            val h = base + bump * near * wobble
            val edge = smooth01(minOf(x, size.width - x) / fade)
            val w = if (major) 2.dp.toPx() else 1.2.dp.toPx()
            if (x < cx) drawLine(played, Offset(x, top), Offset(x, top + h), w, StrokeCap.Round, alpha = edge)
            else drawLine(White.copy(alpha = 0.3f * edge), Offset(x, top), Offset(x, top + h), w, StrokeCap.Round)
            if (major && edge > 0.05f) {
                val m = whole / 60
                val t = labels.measure("$m:${if (whole % 60 < 10) "0" else ""}${whole % 60}", labelStyle)
                drawText(t, topLeft = Offset(x - t.size.width / 2f, top + 42.dp.toPx()), alpha = edge)
            }
            sec += 2f
        }
    }
    // The line: still, in the middle, a little taller while you hold the tape.
    val lineH = (if (dragging) 46.dp else 38.dp).toPx()
    drawLine(White, Offset(cx, 0f), Offset(cx, lineH), 2.5.dp.toPx(), StrokeCap.Round)
    drawCircle(White, 3.5.dp.toPx(), Offset(cx, lineH))
}

/** One big pressable square of the song colour player's transport: a lighter panel of the song's colour. */
@Composable
private fun TransportTile(label: String, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(White.copy(alpha = 0.14f))
            .bounceClick(label, White, bounded = true, scaleDown = 0.95f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** The song colour player's cover page: the still cover as a card on the flat colour. */
@Composable
private fun SongColourCover(art: android.net.Uri?) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight) * 0.92f
        Artwork(
            art,
            Modifier.size(side).shadow(24.dp, RoundedCornerShape(18.dp), clip = false),
            RoundedCornerShape(18.dp),
        )
    }
}

/**
 * The song colour player's one colour: the cover's most colourful shade, deepened until white text reads on it
 * (4.5:1), or a soft graphite for black-and-white covers.
 */
private fun songFlatColour(colors: List<Color>): Color {
    fun chroma(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
    val best = colors.maxByOrNull(::chroma)
    var c = if (best == null || chroma(best) < 0.15f) Color(0xFF3B3D42) else best
    var i = 0
    while (c.luminance() > 0.18f && i < 12) { c = androidx.compose.ui.graphics.lerp(c, Color.Black, 0.12f); i++ }
    return c
}

/**
 * The player's background behind the live cover: the cover's most colourful shade with its hue and saturation kept
 * (a red cover gives a deep red player, not a brownish black), darkened just until white text reads; black-and-white
 * covers get their darkest grey.
 */
private fun songDeepColour(colors: List<Color>): Color {
    fun chroma(c: Color) = maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue)
    val best = colors.maxByOrNull(::chroma)
    if (best == null || chroma(best) < 0.12f) return androidx.compose.ui.graphics.lerp(colors.minBy { it.luminance() }, Color.Black, 0.55f)
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(best.toArgb(), hsv)
    hsv[1] = (hsv[1] * 1.15f).coerceAtMost(0.9f)
    var i = 0
    while (Color.hsv(hsv[0], hsv[1], hsv[2]).luminance() > 0.085f && i++ < 40) hsv[2] *= 0.94f
    return Color.hsv(hsv[0], hsv[1], hsv[2])
}

private fun smooth01(v: Float): Float {
    val t = v.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Per-frame state for [SeekBar]: an extrapolated position clock plus the wave's phase, height and envelope. */
@androidx.compose.runtime.Stable
private class SeekMotion {
    var shownMs by androidx.compose.runtime.mutableFloatStateOf(0f)
        private set
    var phase by androidx.compose.runtime.mutableFloatStateOf(0f)
        private set
    var amp by androidx.compose.runtime.mutableFloatStateOf(0f)
        private set
    var env by androidx.compose.runtime.mutableFloatStateOf(0f)
        private set

    private var anchorMs = 0L
    private var anchorNs = 0L
    private var heldMs = -1L
    private var heldAtNs = 0L
    private var initialised = false

    /** A real position from the player. Paused, it's shown as is (nothing is gliding toward it). */
    fun report(ms: Long, playing: Boolean = true) {
        val now = System.nanoTime()
        if (heldMs >= 0) {
            // Ignore stale positions until the player has caught up with the seek (or 2.5 s pass).
            if (kotlin.math.abs(ms - heldMs) > 1500 && now - heldAtNs < 2_500_000_000L) return
            heldMs = -1
        }
        anchorMs = ms
        anchorNs = now
        if (!initialised || !playing || kotlin.math.abs(shownMs - ms) > 1500f) {
            shownMs = ms.toFloat()
            initialised = true
        }
    }

    fun hold(ms: Long) {
        heldMs = ms
        heldAtNs = System.nanoTime()
        anchorMs = ms
        anchorNs = heldAtNs
        shownMs = ms.toFloat()
    }

    /** Advances one frame; returns true once everything has come to rest (only meaningful when paused). */
    fun step(dt: Float, playing: Boolean, dragging: Boolean, bass: Float, beat: Float): Boolean {
        // Position: extrapolate from the last report (capped so a stalled player doesn't run away), then ease.
        val sinceAnchor = (System.nanoTime() - anchorNs) / 1e6f
        val target = anchorMs + if (playing) sinceAnchor.coerceAtMost(1200f) else 0f
        val diff = target - shownMs
        shownMs = if (kotlin.math.abs(diff) > 1500f) target else shownMs + diff * (1f - kotlin.math.exp(-dt * 14f))

        // Height envelope: quick attack, slow release, so it breathes with the music instead of flickering.
        val energy = (bass * 0.85f + beat * 0.6f).coerceIn(0f, 1f)
        val rate = if (energy > env) 9f else 2.2f
        env += (energy - env) * (1f - kotlin.math.exp(-dt * rate))
        val ampTarget = if (playing && !dragging) 1f else 0f
        amp += (ampTarget - amp) * (1f - kotlin.math.exp(-dt * 6f))

        // Flow: steady pace, a little quicker when the music is intense.
        val twoPi = 2f * Math.PI.toFloat()
        phase = (phase + dt * twoPi * (0.75f + env * 0.6f) * amp) % (twoPi * 1000f)
        return amp < 0.01f && kotlin.math.abs(diff) < 5f
    }
}

@Composable
private fun QualityChip(state: PlayerState, onClick: () -> Unit) {
    val a = state.audio
    val badge = when {
        a.isHiRes -> "HI-RES"
        a.isLossless -> "LOSSLESS"
        else -> null
    }
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = White.copy(alpha = 0.12f)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            if (badge != null) {
                Text(
                    badge, color = Color.Black, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(com.sonora.player.ui.theme.Brand.Gold, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
                Spacer(Modifier.width(8.dp))
            } else {
                LIcon(L.drawable.lucide_ic_audio_lines, null, size = 14.dp, tint = White)
                Spacer(Modifier.width(6.dp))
            }
            Text(a.summary.orEmpty(), color = White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

// ------------------------------------------------------------------ lyrics

@Composable
private fun LyricsPanel(vm: MainViewModel, song: Song, positionState: androidx.compose.runtime.State<Long>, onSearch: () -> Unit, depthBlur: Boolean = true, live: LiveAudio? = null) {
    val playing by remember(vm) { vm.player.map { it.isPlaying }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    val version by vm.c.lyrics.version.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Re-run once the length is known (streams report it a moment after they start), which matching relies on.
    // The result remembers which song it's for, so a new song never shows the last one's lyrics while its own loads.
    val result by produceState(Triple<Long, Boolean, Lyrics?>(-1L, false, null), song.id, version, song.durationMs > 0) {
        if (value.first != song.id || value.third == null) value = Triple(song.id, false, null)
        value = Triple(song.id, true, vm.c.lyrics.load(song))
    }
    val (resultFor, loadedDone, loadedLyrics) = result
    val done = loadedDone && resultFor == song.id
    val loaded = if (resultFor == song.id) loadedLyrics else null
    // Unsynced lyrics get estimated timings so the current line can still be highlighted and followed.
    val lyrics = remember(loaded, song.durationMs) {
        if (loaded != null && !loaded.synced && song.durationMs > 0) com.sonora.player.lyrics.LrcParser.estimate(loaded, song.durationMs) else loaded
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { vm.c.app.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } }.getOrNull()
            }
            if (!text.isNullOrBlank()) vm.c.lyrics.save(song.id, text, "Imported file")
        }
    }
    var timing by remember(song.id) { mutableStateOf(false) }
    val under = rememberUnder(vm, song, lyrics)
    val editTiming = { if (lyrics != null) LyricsTimingUi.open = TimingTarget(song.id, vm.player.value.mediaId, song.title, song.durationMs, loaded ?: lyrics) }
    val shareLines: (Int) -> Unit = { from ->
        val shown = lyrics?.lines.orEmpty().filter { it.text.isNotBlank() }
        com.sonora.player.ui.share.ShareCards.open = com.sonora.player.ui.share.ShareContent(
            song.title, song.artist, vm.player.value.artUri, lines = shown.map { it.text }, from = shown.indexOf(lyrics?.lines?.getOrNull(from)).coerceAtLeast(0),
        )
    }

    // A steady 60 fps for the lyrics: word highlights and the glide look the same as at 120, but each frame gets a
    // full 16 ms instead of racing 8 ms deadlines (the fading list edges redraw the whole list every frame).
    Box(Modifier.fillMaxSize().preferredFrameRate(60f)) {
    when {
        !done -> LyricsSkeleton()
        lyrics == null || lyrics.lines.none { it.text.isNotBlank() } -> Column(
            Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(64.dp).glassPill(CircleShape), contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_mic_vocal, null, tint = White.copy(alpha = 0.85f), size = 28.dp)
            }
            Spacer(Modifier.height(16.dp))
            val instrumental = lyrics?.instrumental == true
            Text(if (instrumental) "Instrumental" else "No lyrics for this song yet", style = MaterialTheme.typography.titleMedium, color = White)
            Spacer(Modifier.height(4.dp))
            Text(
                if (instrumental) "No words in this one. If that's wrong, search for its lyrics." else "Search with a different title, or add an .lrc file.",
                style = MaterialTheme.typography.bodySmall, color = White.copy(alpha = 0.6f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LyricsPill("Search", L.drawable.lucide_ic_search, onSearch)
                LyricsPill("Add .lrc file", L.drawable.lucide_ic_file_text) { importer.launch(arrayOf("*/*")) }
            }
        }
        !lyrics.synced -> Column(Modifier.fillMaxSize()) {
            val scroll = rememberScrollState()
            Column(
                Modifier.weight(1f).fillMaxWidth().fadingEdges().verticalScroll(scroll).padding(vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                lyrics.lines.filter { it.text.isNotBlank() }.forEach { line ->
                    Text(line.text, style = PlainLyricStyle.copy(fontFamily = com.sonora.player.ui.theme.LocalAppFontFamily.current), color = White.copy(alpha = 0.88f))
                    under.lines[line.text]?.let { UnderLine(it, 0.6f, Modifier) }
                }
            }
            LyricsFooter(lyrics, synced = false, timing = false, onTiming = editTiming, onSearch = onSearch, onOffset = null, under = under, onEdit = editTiming, onShare = { shareLines(0) })
        }
        else -> {
            val conn = vm.c.playerConnection
            val onScreen = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
                .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && LocalPlayerAwake.current
            val current by produceState(lyrics.indexAt(conn.positionMs), lyrics, playing, onScreen) {
                while (true) {
                    if (!onScreen) { value = lyrics.indexAt(conn.positionMs); break }
                    val pos = conn.positionMs
                    val idx = lyrics.indexAt(pos)
                    value = idx
                    // Paused: check twice a second, so a tapped line or a seek from elsewhere still moves the highlight
                    // (not in the background, where nothing shows it).
                    if (!playing) { if (!onScreen) break; delay(500); continue }
                    // Sleep until the next line starts (a touch early so the scroll lands as it's sung), but never
                    // longer than 250 ms, so seeks and timing changes are picked up quickly.
                    val nextAt = lyrics.lines.getOrNull(idx + 1)?.let { it.timeMs - lyrics.offsetMs - LINE_LEAD_MS }
                    val wait = if (nextAt == null) 250L else (nextAt - pos).coerceIn(8L, 250L)
                    delay(wait)
                }
            }
            val list = rememberLazyListState()
            // Follow the song, but leave the list alone for a few seconds after you scroll it yourself.
            var userScrolledAt by remember { mutableStateOf(0L) }
            LaunchedEffect(list.isScrollInProgress) {
                if (list.isScrollInProgress && !autoScrolling) userScrolledAt = System.currentTimeMillis()
            }
            LaunchedEffect(current) {
                if (current >= 0 && System.currentTimeMillis() - userScrolledAt > 3500) {
                    autoScrolling = true
                    try {
                        val info = list.layoutInfo
                        val anchor = (info.viewportSize.height * LYRIC_ANCHOR).toInt()
                        val item = info.visibleItemsInfo.firstOrNull { it.index == current + 1 }
                        if (item != null) {
                            // On screen: glide it to the anchor. Item offsets don't include the top padding, so add
                            // it back (viewportStartOffset is minus that padding) to get where the line really is.
                            list.animateScrollBy(
                                (item.offset - info.viewportStartOffset - anchor).toFloat(),
                                tween(420, easing = androidx.compose.animation.core.CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)),
                            )
                        } else {
                            // Far away (after a seek): jump straight there. Offset 0 already sits below the top
                            // padding, which is the anchor.
                            list.scrollToItem(current + 1)
                        }
                    } finally {
                        autoScrolling = false
                    }
                }
            }
            Column(Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = list,
                    // No fade layer over the whole list (it had to be redrawn every frame as the sung line
                    // changed); each line fades itself near the edges instead, below.
                    modifier = Modifier.fillMaxSize(),
                    // Room above the first line and below the last, sized to the visible height, so any line can reach the anchor.
                    contentPadding = PaddingValues(top = maxHeight * LYRIC_ANCHOR, bottom = maxHeight * (1f - LYRIC_ANCHOR)),
                ) {
                    item { Spacer(Modifier.height(1.dp)) }
                    itemsIndexed(lyrics.lines) { i, line ->
                        val active = i == current
                        val distance = if (current < 0) i + 1 else abs(i - current)
                        val seek = { userScrolledAt = 0L; vm.c.playerConnection.seekTo((line.timeMs - lyrics.offsetMs).coerceAtLeast(0)) }
                        val rest by animateFloatAsState(if (active) 1f else LYRIC_REST_SCALE, tween(350), label = "lyric-scale")
                        val mod = Modifier.fillMaxWidth()
                            // Fades out near the top and bottom of the list, by where the line sits. Alpha is applied
                            // straight to the line's drawing (no extra layer), and only re-read when it scrolls.
                            // Lines not being sung shrink towards their left edge.
                            .graphicsLayer {
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                alpha = list.edgeFade(i + 1)
                                scaleX = rest; scaleY = rest
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                            }
                            .then(
                                // Depth: lines further from the one being sung soften a little.
                                // (Off in landscape: the wide lines make the per-frame blur too costly while scrolling.)
                                // Only the two lines either side get it (further ones sit in the fade), which keeps it cheap.
                                if (depthBlur && !active && current >= 0 && distance in 1..2 && android.os.Build.VERSION.SDK_INT >= 31)
                                    Modifier.blur(distance.toFloat().dp * 0.6f) else Modifier,
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(onClick = seek)
                            .padding(vertical = 9.dp, horizontal = 6.dp)
                        val below = under.lines[line.text]
                        // With words under it, the two move, fade and are tapped as one.
                        val own = if (below == null) mod else Modifier.fillMaxWidth()
                        val sung = @Composable { when {
                            line.text.isBlank() -> InstrumentalDots(active, own)
                            active && line.words.isNotEmpty() -> KaraokeLine(line, lyrics.offsetMs, vm.c.playerConnection, playing, live, own)
                            else -> {
                                val alpha by animateFloatAsState(if (active) 1f else if (i < current) 0.30f else 0.42f, tween(350), label = "lyric-alpha")
                                Text(line.text, style = LyricStyle.copy(fontFamily = com.sonora.player.ui.theme.LocalAppFontFamily.current), color = White.copy(alpha = alpha), modifier = own)
                            }
                        } }
                        if (below == null) sung() else Column(mod) { sung(); UnderLine(below, if (active) 0.8f else 0.36f, Modifier.padding(top = 3.dp)) }
                    }
                }
                }
                LyricsFooter(
                    lyrics, synced = true, timing = timing, onTiming = { if (lyrics.estimated) editTiming() else timing = !timing }, onSearch = onSearch,
                    under = under, onEdit = { timing = false; editTiming() }, onShare = { shareLines(current) },
                    onOffset = if (lyrics.estimated) null else { delta -> scope.launch { vm.c.lyrics.adjustOffset(song.id, delta, lyrics) } },
                )
            }
        }
    }
    }
}

/** What's shown under the lyrics' lines, by line, and the choice of it. */
private class UnderState(val mode: Int, val choices: List<Pair<Int, String>>, val lines: Map<String, String>, val status: String?, val onMode: (Int) -> Unit)

@Composable
private fun rememberUnder(vm: MainViewModel, song: Song, lyrics: Lyrics?): UnderState {
    val wanted = vm.settings.collectAsStateWithLifecycle().value.lyricsUnder
    val texts = remember(lyrics) { lyrics?.lines.orEmpty().map { it.text }.filter { it.isNotBlank() }.distinct() }
    // Worked out off the main thread; null until then.
    val latin by produceState<Map<String, String>?>(null, texts) {
        value = null
        value = withContext(Dispatchers.Default) { if (com.sonora.player.lyrics.Romanize.needed(texts.joinToString(" "))) texts.mapNotNull { t -> com.sonora.player.lyrics.Romanize.line(t)?.let { t to it } }.toMap() else emptyMap() }
    }
    val mode = if (wanted == 1 && latin?.isEmpty() == true || wanted == 2 && !com.sonora.player.data.Cloud.translate) 0 else wanted
    var retry by remember { mutableStateOf(0) }
    val meaning by produceState<Pair<Map<String, String>, String?>>(emptyMap<String, String>() to null, texts, mode == 2, retry) {
        value = emptyMap<String, String>() to null
        if (mode != 2 || texts.isEmpty()) return@produceState
        value = emptyMap<String, String>() to "Translating…"
        value = try {
            val out = vm.c.translator.translate(song.title, song.artist, texts, com.sonora.player.lyrics.LyricsTranslator.language())
            texts.zip(out).filter { it.second.isNotBlank() }.toMap() to null
        } catch (e: com.sonora.player.lyrics.TranslateException) { emptyMap<String, String>() to e.message }
    }
    val choices = buildList {
        add(0 to "Off")
        if (!latin.isNullOrEmpty()) add(1 to "Latin letters")
        if (com.sonora.player.data.Cloud.translate) add(2 to "Meaning")
    }
    return UnderState(mode, choices, if (mode == 1) latin.orEmpty() else if (mode == 2) meaning.first else emptyMap(), if (mode == 2) meaning.second else null) {
        if (it == 2 && mode == 2) retry++
        vm.c.settings.set(com.sonora.player.data.SettingsRepository.Keys.lyricsUnder, it)
    }
}

@Composable
private fun UnderLine(text: String, alpha: Float, modifier: Modifier) = Text(
    text, color = White.copy(alpha = alpha), modifier = modifier,
    style = PlainLyricStyle.copy(fontSize = 18.sp, lineHeight = 23.sp, fontFamily = com.sonora.player.ui.theme.LocalAppFontFamily.current),
)

/** Where the line being sung sits, as a share of the lyrics' visible height from the top. */
private const val LYRIC_ANCHOR = 0.3f

/** Lines switch (and start scrolling) this much before they're sung, so the glide finishes on the first word. */
private const val LINE_LEAD_MS = 150L

/**
 * How visible item [index] is near the list's edges: fading in over the top 14% of the visible height and out over
 * the bottom 22%, judged by the item's centre. Same feel as the old full-list gradient, without its extra layer.
 */
private fun androidx.compose.foundation.lazy.LazyListState.edgeFade(index: Int): Float {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return 1f
    val h = info.viewportSize.height.toFloat()
    if (h <= 0f) return 1f
    val y = (item.offset - info.viewportStartOffset + item.size / 2f) / h
    val top = (y / 0.14f).coerceIn(0f, 1f)
    val bottom = ((1f - y) / 0.22f).coerceIn(0f, 1f)
    val a = min(top, bottom)
    return a * a * (3f - 2f * a)
}

/** Set while the lyrics list scrolls itself, so that isn't mistaken for the user scrolling. */
private var autoScrolling = false

private val LyricStyle = androidx.compose.ui.text.TextStyle(
    fontSize = androidx.compose.ui.unit.TextUnit(34f, androidx.compose.ui.unit.TextUnitType.Sp),
    lineHeight = androidx.compose.ui.unit.TextUnit(37f, androidx.compose.ui.unit.TextUnitType.Sp),
    fontWeight = FontWeight.Black,
    letterSpacing = androidx.compose.ui.unit.TextUnit(-1f, androidx.compose.ui.unit.TextUnitType.Sp),
)

/** Lines that aren't being sung are drawn this much smaller (from their left edge), so the sung one stands out. */
private const val LYRIC_REST_SCALE = 0.8f

private val PlainLyricStyle = androidx.compose.ui.text.TextStyle(
    fontSize = androidx.compose.ui.unit.TextUnit(22f, androidx.compose.ui.unit.TextUnitType.Sp),
    lineHeight = androidx.compose.ui.unit.TextUnit(30f, androidx.compose.ui.unit.TextUnitType.Sp),
    fontWeight = FontWeight.SemiBold,
    letterSpacing = androidx.compose.ui.unit.TextUnit(-0.2f, androidx.compose.ui.unit.TextUnitType.Sp),
)

/** Fades content out at the top and bottom instead of a hard cut. */
private fun Modifier.fadingEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0f to Color.Transparent, 0.12f to Color.Black, 0.80f to Color.Black, 1f to Color.Transparent,
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/** Gentle placeholder lines while lyrics load. */
@Composable
private fun LyricsSkeleton() {
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.08f, 0.16f, androidx.compose.animation.core.infiniteRepeatable(tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "pulse",
    )
    Column(Modifier.fillMaxSize().padding(top = 150.dp, start = 6.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        listOf(0.82f, 0.64f, 0.9f, 0.52f, 0.74f).forEach { w ->
            Box(Modifier.fillMaxWidth(w).height(26.dp).clip(RoundedCornerShape(8.dp)).background(White.copy(alpha = pulse)))
        }
    }
}

/** "• • •" for instrumental breaks; breathes while it's the current line. */
@Composable
private fun InstrumentalDots(active: Boolean, modifier: Modifier) {
    if (!active || !LocalPlayerAwake.current) {
        // Not the current line (or the player is hidden): still dots, no animation running.
        Row(modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) { Box(Modifier.size(10.dp).graphicsLayer { scaleX = 0.905f; scaleY = 0.905f }.clip(CircleShape).background(White.copy(alpha = 0.35f))) }
        }
        return
    }
    val t by androidx.compose.animation.core.rememberInfiniteTransition(label = "dots").animateFloat(
        0f, 1f, androidx.compose.animation.core.infiniteRepeatable(tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "t",
    )
    Row(modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) { i ->
            val phase = ((t * 3f - i) % 3f + 3f) % 3f
            val lit = if (active) (1f - (phase - 0.5f).let { it * it }).coerceIn(0.35f, 1f) else 0.35f
            Box(Modifier.size(10.dp).graphicsLayer { scaleX = 0.8f + 0.3f * lit; scaleY = scaleX }.clip(CircleShape).background(White.copy(alpha = lit)))
        }
    }
}

@Composable
private fun LyricsPill(label: String, icon: Int, onClick: () -> Unit) {
    Row(
        Modifier.glassPill(RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LIcon(icon, null, tint = White, size = 16.dp)
        Spacer(Modifier.width(8.dp))
        Text(label, color = White, style = MaterialTheme.typography.labelLarge)
    }
}

/** Quiet footer: where the lyrics came from, timing adjustment (synced only), and "find other lyrics", in the player's glass. */
@Composable
private fun LyricsFooter(lyrics: Lyrics, synced: Boolean, timing: Boolean, onTiming: () -> Unit, onSearch: () -> Unit, onOffset: ((Long) -> Unit)?, under: UnderState, onEdit: () -> Unit, onShare: () -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (choosing) {
            Row(Modifier.glassPill(RoundedCornerShape(50)), verticalAlignment = Alignment.CenterVertically) {
                under.choices.forEach { (mode, name) ->
                    Text(
                        name, color = White.copy(alpha = if (mode == under.mode) 1f else 0.6f), style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (mode == under.mode) FontWeight.Bold else null, maxLines = 1,
                        modifier = Modifier.clickable { under.onMode(mode); choosing = false }.semantics { selected = mode == under.mode }.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        } else if (timing && onOffset != null) {
            Row(Modifier.glassPill(RoundedCornerShape(50)), verticalAlignment = Alignment.CenterVertically) {
                Text("Earlier", color = White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onOffset(500) }.padding(horizontal = 14.dp, vertical = 9.dp))
                Text("%+.1fs".format(lyrics.offsetMs / 1000f), color = White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                Text("Later", color = White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable { onOffset(-500) }.padding(horizontal = 14.dp, vertical = 9.dp))
                Box(Modifier.width(0.8.dp).height(18.dp).background(White.copy(alpha = 0.25f)))
                Text("Line by line", color = White, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.clickable(onClick = onEdit).padding(horizontal = 14.dp, vertical = 9.dp))
            }
        } else {
            Row(
                Modifier.weight(1f, fill = false).glassPill(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LIcon(
                    if (synced && !lyrics.estimated) L.drawable.lucide_ic_mic_vocal else L.drawable.lucide_ic_file_text, null,
                    tint = White.copy(alpha = 0.75f), size = 14.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    under.status ?: when {
                        lyrics.estimated -> "${lyrics.source}, estimated"
                        synced -> lyrics.source
                        else -> "${lyrics.source} · not synced"
                    },
                    style = MaterialTheme.typography.labelMedium, color = White.copy(alpha = 0.8f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
        // Nothing to choose from for a song already in our letters, without the translator.
        if (!timing && under.choices.size > 1) {
            FooterCircle(L.drawable.lucide_ic_languages, "Show the words another way", active = choosing || under.mode > 0) { choosing = !choosing }
            if (!choosing) Spacer(Modifier.width(8.dp))
        }
        if (choosing) return@Row
        FooterCircle(L.drawable.lucide_ic_timer_reset, "Adjust timing", active = timing, onClick = onTiming)
        if (timing) return@Row
        Spacer(Modifier.width(8.dp))
        FooterCircle(L.drawable.lucide_ic_share_2, "Share lyrics", onClick = onShare)
        Spacer(Modifier.width(8.dp))
        FooterCircle(L.drawable.lucide_ic_search, "Find other lyrics", onClick = onSearch)
    }
}

@Composable
private fun FooterCircle(icon: Int, label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp)
            .then(if (active) Modifier.clip(CircleShape).background(White) else Modifier.glassPill(CircleShape))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { LIcon(icon, label, tint = if (active) Color.Black else White.copy(alpha = 0.85f), size = 17.dp) }
}

/**
 * The current lyric line, filled word by word as it is sung (Apple-Music style). Reads the player position every
 * frame, but only this one line recomposes.
 */
/**
 * Voice-driven words: the live audio shapes each word as it's sung. Its level in the vocal range (~250 Hz-3.5 kHz)
 * swells the word and, for loud words, thickens the letters; a held note slowly stretches and glows; whispers stay
 * thin and a little dim; the whole line nudges up on each beat. Everything eases back once the word is done, so the
 * line settles into the plain lyric look when the next one starts.
 */
private class VoiceFx(n: Int) {
    /** Loudest the voice got while each word was sung, 0..1. */
    val loud = FloatArray(n)
    val scale = FloatArray(n) { 1f }
    val stretch = FloatArray(n)
    val glow = FloatArray(n)
    val bold = FloatArray(n)
    val bounds = arrayOfNulls<androidx.compose.ui.geometry.Rect>(n)
    /** Voice level right now, relative to how loud this song's vocals get (0..1). */
    var voice = 0f
    private var peak = 0.2f
    var kick = 0f
    private var last = 0L

    /** Reads the analyser and returns the seconds since the last frame. */
    fun step(a: com.sonora.player.playback.SpectrumAnalyzer?): Float {
        val now = System.nanoTime()
        val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
        last = now
        if (a == null) return dt
        var sum = 0f
        for (i in VOICE_FROM until VOICE_TO) sum += a.bands[i]
        val raw = sum / (VOICE_TO - VOICE_FROM)
        // Auto-level: compare with this song's recent loudest, so quiet and loud masters both move.
        peak = max(raw, (peak - dt * 0.06f).coerceAtLeast(0.12f))
        val target = ((raw / peak - 0.35f) / 0.65f).coerceIn(0f, 1f)
        voice = ease(voice, target, dt, up = 28f, down = 9f)
        kick = ease(kick, a.beat, dt, up = 40f, down = 6f)
        return dt
    }

    companion object {
        const val VOICE_FROM = 21
        const val VOICE_TO = 49
        fun ease(cur: Float, target: Float, dt: Float, up: Float, down: Float): Float =
            cur + (target - cur) * (1f - kotlin.math.exp(-dt * (if (target > cur) up else down)))
    }
}

@Composable
private fun KaraokeLine(line: com.sonora.player.lyrics.LyricLine, offsetMs: Long, conn: com.sonora.player.playback.PlayerConnection, playing: Boolean, live: LiveAudio?, modifier: Modifier) {
    // Follows the position every frame while playing; paused, the words just hold where they are.
    val awake = LocalPlayerAwake.current
    val pos = produceState(conn.positionMs, line, playing, awake) {
        value = conn.positionMs
        while (playing && awake) {
            androidx.compose.runtime.withFrameNanos { }
            value = conn.positionMs
        }
    }
    // The text is laid out once. Each word is then drawn on its own (its glyphs clipped from the line), so it can
    // brighten, swell, stretch, thicken and glow with the voice without re-measuring the line every frame.
    val plain = remember(line) { line.words.joinToString("") { it.text } }
    val starts = remember(line) { IntArray(line.words.size).also { var o = 0; line.words.forEachIndexed { i, w -> it[i] = o; o += w.text.length } } }
    val layout = remember { arrayOfNulls<androidx.compose.ui.text.TextLayoutResult>(1) }
    val wordPaths = remember(line) { arrayOfNulls<androidx.compose.ui.graphics.Path>(line.words.size) }
    val fx = remember(line) { VoiceFx(line.words.size) }
    // Paint for a loud word's layer, reused every frame (only its alpha changes).
    val layerPaint = remember { androidx.compose.ui.graphics.Paint() }
    Text(
        plain, style = LyricStyle.copy(fontFamily = com.sonora.player.ui.theme.LocalAppFontFamily.current), color = Color.Transparent,
        onTextLayout = { layout[0] = it; wordPaths.fill(null); fx.bounds.fill(null) },
        modifier = modifier.drawWithContent {
            val lay = layout[0] ?: return@drawWithContent
            val t = pos.value + offsetMs
            val dt = fx.step(if (playing) live?.analyzer else null)
            val lift = -fx.kick * 3.dp.toPx()
            line.words.forEachIndexed { i, w ->
                if (w.text.isEmpty()) return@forEachIndexed
                val next = line.words.getOrNull(i + 1)?.startMs ?: line.endMs
                val span = (next - w.startMs).coerceIn(120, 1400)
                val p = ((t - w.startMs).toFloat() / span).coerceIn(0f, 1f)
                val singing = p > 0f && p < 1f
                if (singing) fx.loud[i] = max(fx.loud[i], fx.voice)
                // A held note: a long word, partway through.
                val hold = if (singing && next - w.startMs >= 650) p else 0f
                val v = if (singing) fx.voice else 0f
                fx.scale[i] = VoiceFx.ease(fx.scale[i], 1f + 0.10f * v, dt, up = 22f, down = 5f)
                fx.stretch[i] = VoiceFx.ease(fx.stretch[i], 0.035f * hold * (0.4f + 0.6f * fx.voice), dt, up = 6f, down = 4f)
                fx.glow[i] = VoiceFx.ease(fx.glow[i], if (singing) (0.25f * v + 0.75f * hold * fx.voice) else 0f, dt, up = 10f, down = 2.5f)
                val boldTarget = if (p > 0f) ((fx.loud[i] - 0.6f) / 0.4f).coerceIn(0f, 1f) * (if (singing) 1f else 0f) else 0f
                fx.bold[i] = VoiceFx.ease(fx.bold[i], boldTarget, dt, up = 14f, down = 1.6f)
                // Lit words reach full white; a whispered word (never got loud) tops out a little dimmer.
                val whisper = if (p >= 1f && fx.loud[i] < 0.3f) 0.85f else 1f
                val alpha = 0.34f + (0.66f * whisper) * p
                val path = wordPaths[i] ?: run {
                    val lead = w.text.length - w.text.trimStart().length
                    val trail = w.text.length - w.text.trimEnd().length
                    val a = starts[i] + lead
                    val b = starts[i] + w.text.length - trail
                    lay.getPathForRange(a, if (b > a) b else starts[i] + w.text.length)
                }.also { wordPaths[i] = it }
                val box = fx.bounds[i] ?: path.getBounds().also { fx.bounds[i] = it }
                // A word with no glyphs (only spaces, e.g. from a double space in the line) has nothing to draw, and
                // its empty box would give the glow a zero radius, which crashes the gradient.
                if (box.width <= 0f || box.height <= 0f) return@forEachIndexed
                // Grows mostly upward: full lift in height, only about a third of it in width, so a loud word
                // stands out without closing the gaps to its neighbours.
                val sy = fx.scale[i]
                val sx = 1f + (fx.scale[i] - 1f) * 0.35f + fx.stretch[i]
                withTransform({
                    translate(0f, lift)
                    // Grows up and out from the word's baseline, like it's being lifted by the voice.
                    scale(sx, sy, androidx.compose.ui.geometry.Offset(box.center.x, box.bottom))
                }) {
                    // Glow: a soft oval of light behind the word, shaped to it. A plain gradient, so it costs the GPU
                    // almost nothing and never has to be re-rasterised (a blurred text shadow did, as words changed).
                    val g = fx.glow[i]
                    if (g > 0.03f) {
                        val r = box.height * 0.75f
                        withTransform({ scale((box.width / box.height).coerceAtLeast(1f) * 0.9f, 1f, box.center) }) {
                            drawCircle(
                                androidx.compose.ui.graphics.Brush.radialGradient(
                                    0f to White.copy(alpha = 0.30f * g), 0.55f to White.copy(alpha = 0.12f * g), 1f to Color.Transparent,
                                    center = box.center, radius = r,
                                ),
                                radius = r, center = box.center,
                            )
                        }
                    }
                    // A plain rectangle around the word's letters: the GPU clips that for free, where a clip shaped
                    // like the glyph boxes had to be prepared on the CPU for every word, every frame.
                    clipRect(box.left - 1f, box.top, box.right + 1f, box.bottom) {
                        // The line's text paint is shared and remembers the last style / shadow it was given, so
                        // every draw states its own (solid fill, no shadow).
                        val bw = fx.bold[i]
                        if (bw > 0.03f) {
                            // Loud word: fill and thickening composited together, then faded once, so where they
                            // overlap it doesn't read as an outline.
                            val c = drawContext.canvas
                            layerPaint.alpha = alpha
                            c.saveLayer(box.inflate(4.dp.toPx()), layerPaint)
                            drawText(lay, color = White, shadow = androidx.compose.ui.graphics.Shadow.None, drawStyle = androidx.compose.ui.graphics.drawscope.Fill)
                            drawText(
                                lay, color = White, alpha = bw, shadow = androidx.compose.ui.graphics.Shadow.None,
                                drawStyle = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx() * bw),
                            )
                            c.restore()
                        } else {
                            drawText(
                                lay, color = White, alpha = alpha,
                                shadow = androidx.compose.ui.graphics.Shadow.None,
                                drawStyle = androidx.compose.ui.graphics.drawscope.Fill,
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.LyricsSearchSheet(
    vm: MainViewModel, song: Song, haze: dev.chrisbanes.haze.HazeState, onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(LyricsRepository.cleanTitle(song.title)) }
    var artist by remember { mutableStateOf(song.artist) }
    var results by remember { mutableStateOf<List<LyricsCandidate>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val search = {
        job?.cancel()
        loading = true
        job = scope.launch {
            // A bad answer (no connection, a Wi-Fi login page) just means no results, never a crash or a stuck spinner.
            try {
                results = runCatching { vm.c.lyrics.search(title, artist) }.getOrDefault(emptyList())
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(Unit) { search() }

    GlassSheet(haze, onDone) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Find lyrics", style = MaterialTheme.typography.titleLarge, color = White, modifier = Modifier.weight(1f))
            Text(
                "Clear saved", color = White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { scope.launch { runCatching { vm.c.lyrics.clear(song.id) }; onDone() } }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        GlassField(title, "Title") { title = it }
        Spacer(Modifier.height(8.dp))
        GlassField(artist, "Artist", onSearch = { search() }) { artist = it }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(50)).background(White).clickable { search() },
            contentAlignment = Alignment.Center,
        ) { Text("Search", color = Color.Black, style = MaterialTheme.typography.labelLarge) }
        Spacer(Modifier.height(14.dp))
        val list = results?.filter { it.best != null }.orEmpty()
        when {
            loading -> Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = White, strokeWidth = 2.dp) }
            results != null && list.isEmpty() -> Text(
                "No matches. Try a shorter title or just the artist's main name.",
                style = MaterialTheme.typography.bodySmall, color = White.copy(alpha = 0.6f),
            )
            list.isNotEmpty() -> Column(Modifier.fillMaxWidth().glassGroup()) {
                list.take(12).forEachIndexed { i, c ->
                    val diff = abs(c.durationSec - song.durationMs / 1000.0)
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                vm.c.lyrics.save(song.id, c.best!!, c.source)
                                onDone()
                            }
                        }.padding(horizontal = 14.dp, vertical = 11.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.track, style = MaterialTheme.typography.bodyLarge, color = White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (!c.synced.isNullOrBlank()) {
                                Spacer(Modifier.width(8.dp))
                                Text("SYNCED", color = Color.Black, style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.background(White.copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                            }
                        }
                        Text(
                            listOf(c.source, c.artist, formatDuration((c.durationSec * 1000).toLong()) + (if (diff <= 2) " · same length" else ""))
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        c.best?.lineSequence()?.map { it.replace(Regex("""\[[^]]*]"""), "").trim() }?.firstOrNull { it.isNotBlank() }?.let {
                            Text("“$it”", style = MaterialTheme.typography.bodySmall, color = White.copy(alpha = 0.45f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (i < list.take(12).lastIndex) Box(Modifier.padding(start = 14.dp).fillMaxWidth().height(0.5.dp).background(White.copy(alpha = 0.10f)))
                }
            }
        }
    }
}

@Composable
private fun GlassField(value: String, label: String, onSearch: (() -> Unit)? = null, onChange: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(White.copy(alpha = 0.08f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.55f))
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = White),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(White),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = if (onSearch != null) androidx.compose.ui.text.input.ImeAction.Search else androidx.compose.ui.text.input.ImeAction.Next),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSearch?.invoke() }),
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        )
    }
}

// ------------------------------------------------------------------ sheets

@Composable
private fun androidx.compose.foundation.layout.BoxScope.QueueSheet(vm: MainViewModel, state: PlayerState, haze: dev.chrisbanes.haze.HazeState, onDismiss: () -> Unit) {
    val conn = vm.c.playerConnection
    val queue = remember(state.queue) { mutableStateListOf(*state.queue.toTypedArray()) }
    val canReorder = !state.shuffle
    val currentPos = queue.indexOfFirst { it.index == state.currentIndex }
    val reorder = rememberDragReorder(QueueRowH) { from, to ->
        // Positions are queue-wide; never drop a song above the one that's playing.
        val target = to.coerceAtLeast(currentPos + 1)
        if (target == from) return@rememberDragReorder
        val fromIdx = queue[from].index
        val toIdx = queue[target].index
        val moved = queue.removeAt(from)
        queue.add(target, moved)
        conn.move(fromIdx, toIdx)
    }
    val dim = White.copy(alpha = 0.6f)
    val pastQueues by vm.c.pastQueues.list.collectAsStateWithLifecycle()
    var showPast by remember { mutableStateOf(false) }
    val earlier = if (currentPos > 0) queue.subList(0, currentPos).toList().asReversed() else emptyList()
    val upcoming = if (currentPos >= 0) queue.size - currentPos - 1 else queue.size

    // Scrollable: sideways (or with large text) the header alone can be taller than the screen, which left the
    // up-next list no room at all. The list keeps its own bounded height inside.
    val viewport = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Heights of what stands above the list: heading, playing song, buttons, past queues, earlier.
    val above = remember { mutableStateListOf(0, 0, 0, 0, 0) }
    fun part(i: Int) = Modifier.onSizeChanged { above[i] = it.height }
    GlassSheet(haze, onDismiss, viewport = viewport) {
        // ---- "Up next" in big type with a cut, and how many songs are waiting.
        Row(part(0).padding(bottom = 14.dp), verticalAlignment = Alignment.Bottom) {
            com.sonora.player.ui.screens.BigTitle("Up next", Modifier.weight(1f, fill = false), size = 48f, color = White)
            Spacer(Modifier.width(12.dp))
            Text(
                when (upcoming) { 0 -> "nothing queued"; 1 -> "1 song"; else -> "$upcoming songs" },
                style = MaterialTheme.typography.titleMedium, color = dim, modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        // ---- The song that's playing, big, like Home's cards.
        Row(part(1), verticalAlignment = Alignment.CenterVertically) {
            Artwork(
                state.artUri,
                Modifier.size(96.dp).graphicsLayer { shadowElevation = 14.dp.toPx(); shape = RoundedCornerShape(14.dp); clip = true },
                RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LIcon(L.drawable.lucide_ic_audio_lines, null, tint = White.copy(alpha = 0.8f), size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("NOW PLAYING", style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.75f))
                }
                Text(state.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(state.artist, style = MaterialTheme.typography.bodyMedium, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(part(2).padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.height(38.dp).clip(RoundedCornerShape(50)).background(White).clickable { conn.clearUpcoming() }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LIcon(L.drawable.lucide_ic_list_x, null, tint = Color.Black, size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text("Clear up next", color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
            // A real switch, not a hint: shuffle on or off from right here (reordering by drag works when it's off).
            Row(
                Modifier.height(38.dp).glassPill(RoundedCornerShape(50))
                    .then(if (state.shuffle) Modifier.border(1.dp, White.copy(alpha = 0.7f), RoundedCornerShape(50)) else Modifier)
                    .clickable(onClickLabel = if (state.shuffle) "Turn shuffle off" else "Turn shuffle on") { conn.toggleShuffle() }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LIcon(L.drawable.lucide_ic_shuffle, null, tint = White.copy(alpha = if (state.shuffle) 1f else 0.85f), size = 16.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (state.shuffle) "Shuffle on" else "Shuffle", color = White, style = MaterialTheme.typography.labelLarge)
            }
            // Queues you replaced or cleared, to bring back.
            if (pastQueues.isNotEmpty()) Box(
                Modifier.size(38.dp).glassPill(CircleShape)
                    .then(if (showPast) Modifier.border(1.dp, White.copy(alpha = 0.7f), CircleShape) else Modifier)
                    .clickable(onClickLabel = if (showPast) "Hide past queues" else "Show past queues") { showPast = !showPast },
                contentAlignment = Alignment.Center,
            ) { LIcon(L.drawable.lucide_ic_history, "Past queues", tint = White.copy(alpha = if (showPast) 1f else 0.85f), size = 16.dp) }
        }
        Column(part(3)) { if (showPast && pastQueues.isNotEmpty()) PastQueuesRow(pastQueues, dim) { showPast = false; vm.bringBack(it) } }

        // ---- Earlier: what already played, as a row of small cards (tap to go back to one).
        Column(part(4)) { if (earlier.isNotEmpty()) {
            Text("Earlier", style = MaterialTheme.typography.titleLarge, color = White, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(earlier, key = { _, e -> "e-${e.index}-${e.mediaId}" }) { _, e ->
                    Column(Modifier.width(84.dp).clickable { conn.skipTo(e.index) }) {
                        Artwork(e.artUri, Modifier.size(84.dp), RoundedCornerShape(10.dp))
                        Spacer(Modifier.height(4.dp))
                        Text(e.title, style = MaterialTheme.typography.labelMedium, color = White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } }

        // ---- Up next: each song a strip in its cover's colour, numbered big (drag to reorder, ✕ to remove).
        Spacer(Modifier.height(20.dp))
        if (upcoming == 0) {
            Text(
                "Nothing queued. Autoplay keeps the music going with similar songs.",
                style = MaterialTheme.typography.bodyMedium, color = dim, modifier = Modifier.padding(bottom = 8.dp),
            )
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().layout { m, cons ->
                    val h = queueListHeight(
                        rows = upcoming * QueueRowH.roundToPx(), usual = 440.dp.roundToPx(), viewport = viewport.intValue,
                        above = above, gaps = listOf(0, 0, 14, 20, 20, 20).map { it.dp.roundToPx() }, bottom = 20.dp.roundToPx(), air = 6.dp.roundToPx(),
                    )
                    val p = m.measure(cons.copy(minHeight = 0, maxHeight = h))
                    layout(p.width, p.height) { p.place(0, 0) }
                },
            ) {
                items(upcoming, key = { i -> queue[currentPos + 1 + i].let { "${it.index}-${it.mediaId}" } }) { i ->
                    val pos = currentPos + 1 + i
                    val entry = queue[pos]
                    val c = com.sonora.player.ui.screens.rememberCardColours(entry.artUri?.toString())
                    // One fixed height per row (the strip plus its gap), which dragging to reorder relies on.
                    Box(reorder.rowModifier(pos).height(QueueRowH).fillMaxWidth().padding(vertical = 3.dp)) {
                        Row(
                            Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(c.bg)
                                .clickable(onClickLabel = "Play ${entry.title}") { conn.skipTo(entry.index) }
                                .padding(start = if (canReorder) 0.dp else 12.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (canReorder) {
                                Box(Modifier.width(40.dp).fillMaxHeight().dragHandle(reorder, pos, queue.size), contentAlignment = Alignment.Center) {
                                    LIcon(L.drawable.lucide_ic_grip_vertical, "Drag ${entry.title}", size = 18.dp, tint = c.ink.copy(alpha = 0.6f))
                                }
                            }
                            Text(
                                "${i + 1}", color = c.ink.copy(alpha = 0.55f), maxLines = 1, softWrap = false, modifier = Modifier.width(46.dp),
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontWeight = FontWeight.Black, fontSize = 30.sp, lineHeight = 30.sp, letterSpacing = (-1.2).sp,
                                ),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text(entry.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = c.ink.copy(alpha = 0.7f))
                            }
                            Artwork(entry.artUri, Modifier.size(40.dp), RoundedCornerShape(6.dp))
                            IconButton(onClick = { conn.remove(entry.index) }) { LIcon(L.drawable.lucide_ic_x, "Remove ${entry.title}", size = 18.dp, tint = c.ink.copy(alpha = 0.6f)) }
                        }
                    }
                }
            }
        }
    }
}

/** Queues that were replaced or cleared, newest first: the song each one stopped at, how long it is and when it went. */
@Composable
private fun PastQueuesRow(list: List<com.sonora.player.playback.PastQueue>, dim: Color, onPick: (com.sonora.player.playback.PastQueue) -> Unit) {
    Text("Past queues", style = MaterialTheme.typography.titleLarge, color = White, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp))
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(list, key = { it.savedAt }) { q ->
            Column(Modifier.width(112.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Bring back this queue") { onPick(q) }) {
                Artwork(q.art?.let(android.net.Uri::parse), Modifier.size(112.dp), RoundedCornerShape(10.dp))
                Spacer(Modifier.height(6.dp))
                Text(q.title, style = MaterialTheme.typography.labelLarge, color = White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val at = java.util.Date(q.savedAt)
                val time = if (android.text.format.DateUtils.isToday(q.savedAt)) java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(at)
                else java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(at)
                Text("${q.ids.size} songs · $time", style = MaterialTheme.typography.bodySmall, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * How tall the Up next list is, in px. Usually [usual], but the sheet scrolls by whatever doesn't fit, and it should
 * come to rest at the top of a part [above] the list, not halfway through one. So the list grows a little until it
 * does, or shrinks when there aren't enough [rows]. [gaps] is the space at the top of each part, the list's own last.
 */
internal fun queueListHeight(rows: Int, usual: Int, viewport: Int, above: List<Int>, gaps: List<Int>, bottom: Int, air: Int): Int {
    val natural = minOf(rows, usual)
    val over = above.sum() + gaps.last() + natural + bottom - viewport
    if (viewport <= 0 || over <= 0) return natural
    var top = 0
    val stops = listOf(0) + (1..above.size).mapNotNull { i ->
        top += above[i - 1]
        if (i < above.size && above[i] == 0) null else (top + gaps[i] - air).coerceAtLeast(0)
    }
    val longer = stops.firstOrNull { it >= over }?.let { natural + it - over } ?: return natural
    return if (longer <= rows) longer else natural - (over - stops.last { it <= over })
}

/** Height of one Up next row: a 64 dp strip and the gap under it. */
private val QueueRowH = 70.dp

/** A small glass circle button for the player's top bar. */
@Composable
private fun GlassCircle(icon: Int, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).glassPill(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { LIcon(icon, label, tint = White, size = 22.dp) }
}

/** The player's "More" actions as a glass sheet (instead of a white dropdown), with the song at the top. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.MoreSheet(
    vm: MainViewModel,
    actions: UiActions,
    state: PlayerState,
    localSong: Song?,
    ytSong: com.sonora.player.youtube.YtSong?,
    canMatchLyrics: Boolean,
    haze: dev.chrisbanes.haze.HazeState,
    onCollapse: () -> Unit,
    onOpen: (Sheet) -> Unit,
    onDismiss: () -> Unit,
) {
    data class Action(val label: String, val icon: Int, val run: () -> Unit)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val list = buildList {
        if (localSong != null) {
            add(Action("Add to playlist", L.drawable.lucide_ic_list_plus) { onDismiss(); actions.addToPlaylist(listOf(localSong)) })
            add(Action("Go to album", L.drawable.lucide_ic_disc_3) { onDismiss(); onCollapse(); actions.albumOf(localSong) })
            add(Action("Go to artist", L.drawable.lucide_ic_mic_vocal) { onDismiss(); onCollapse(); actions.artist(localSong.primaryArtist) })
        }
        if (ytSong != null) {
            add(Action("Start radio", L.drawable.lucide_ic_radio) { onDismiss(); vm.startRadio(ytSong) })
            val downloaded = vm.c.downloads.isDownloaded(ytSong.videoId)
            val pending = vm.c.downloads.isPending(ytSong.videoId)
            add(Action(
                when { downloaded -> "Remove download"; pending -> "Cancel download"; else -> "Download" },
                if (pending) L.drawable.lucide_ic_x else L.drawable.lucide_ic_download,
            ) {
                onDismiss()
                when {
                    downloaded -> vm.c.downloads.remove(ytSong.videoId)
                    pending -> vm.c.downloads.cancel(ytSong.videoId)
                    else -> vm.c.downloads.download(listOf(ytSong))
                }
            })
            ytSong.album?.browseId?.let { id -> add(Action("Go to album", L.drawable.lucide_ic_disc_3) { onDismiss(); onCollapse(); actions.yt(id) }) }
            ytSong.artists.firstOrNull { it.browseId != null }?.let { a ->
                add(Action("Go to artist", L.drawable.lucide_ic_mic_vocal) { onDismiss(); onCollapse(); actions.yt(a.browseId!!) })
            }
        }
        add(Action("Share a card", L.drawable.lucide_ic_share_2) {
            onDismiss()
            com.sonora.player.ui.share.ShareCards.open = com.sonora.player.ui.share.ShareContent(state.title, state.artist, state.artUri, note = (localSong?.album ?: ytSong?.album?.name).orEmpty().takeIf { it != state.title && !it.startsWith("<") }.orEmpty())
        })
        if (com.sonora.player.data.Cloud.together) add(Action("Listen together", L.drawable.lucide_ic_users) { onDismiss(); onCollapse(); actions.together() })
        add(Action("Song story", L.drawable.lucide_ic_book_open) { onOpen(Sheet.STORY) })
        if (canMatchLyrics) add(Action("Find lyrics", L.drawable.lucide_ic_search) { onOpen(Sheet.LYRICS_SEARCH) })
        add(Action("Equalizer", L.drawable.lucide_ic_sliders_horizontal) { onDismiss(); onCollapse(); actions.equalizer() })
        add(Action("Driving mode", L.drawable.lucide_ic_car) { onDismiss(); onCollapse(); actions.drive() })
        add(Action("Always-On screen", L.drawable.lucide_ic_clock) { onDismiss(); com.sonora.player.ui.aod.AlwaysOnActivity.open(ctx) })
    }
    GlassSheet(haze, onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(state.artUri, Modifier.size(48.dp), RoundedCornerShape(8.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title, style = MaterialTheme.typography.titleMedium, color = White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.artist, style = MaterialTheme.typography.bodySmall, color = White.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().glassGroup()) {
            list.forEachIndexed { i, a ->
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = a.run).padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LIcon(a.icon, null, tint = White.copy(alpha = 0.85f), size = 20.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(a.label, style = MaterialTheme.typography.bodyLarge, color = White)
                }
                if (i < list.lastIndex) Box(Modifier.padding(start = 50.dp).fillMaxWidth().height(0.5.dp).background(White.copy(alpha = 0.10f)))
            }
        }
    }
}

/** Song Story: your personal history with the song that's playing, laid out like Home (hero, big numbers, moment cards). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.SongStorySheet(
    vm: MainViewModel, state: PlayerState, haze: dev.chrisbanes.haze.HazeState, onDismiss: () -> Unit,
) {
    val story by produceState<com.sonora.player.ui.SongStory?>(null, state.mediaId) {
        value = vm.songStory(state.mediaId, state.title, state.artist)
    }
    val dim = White.copy(alpha = 0.6f)
    GlassSheet(haze, onDismiss) {
        // ---- Hero: the song, big.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(
                state.artUri,
                Modifier.size(96.dp).graphicsLayer { shadowElevation = 14.dp.toPx(); shape = RoundedCornerShape(14.dp); clip = true },
                RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LIcon(L.drawable.lucide_ic_book_open, null, tint = White.copy(alpha = 0.8f), size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("YOUR STORY WITH", style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.75f))
                }
                Text(state.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(state.artist, style = MaterialTheme.typography.bodyMedium, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(18.dp))
        val st = story
        if (st == null) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = White, strokeWidth = 2.dp) }
            return@GlassSheet
        }
        if (st.plays == 0 && st.first == null) {
            Row(Modifier.fillMaxWidth().glassGroup().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                LIcon(L.drawable.lucide_ic_sparkles, null, tint = White.copy(alpha = 0.85f), size = 20.dp)
                Spacer(Modifier.width(14.dp))
                Text("First time hearing this one. Your story with it starts now.", style = MaterialTheme.typography.bodyLarge, color = White)
            }
            return@GlassSheet
        }

        // ---- Big numbers, as three glass tiles (like Home's quick tiles).
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "${st.plays}" to if (st.plays == 1) "play" else "plays",
                "${st.minutes}" to if (st.minutes == 1) "minute" else "minutes",
                (st.rank?.let { "#$it" } ?: "—") to "of ${st.ofSongs} songs",
            ).forEach { (v, l) ->
                Column(Modifier.weight(1f).glassGroup().padding(vertical = 14.dp, horizontal = 12.dp)) {
                    Text(v, color = White, fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold)
                    Text(l, style = MaterialTheme.typography.labelMedium, color = dim, maxLines = 1)
                }
            }
        }

        // ---- Moments as a row of cards.
        val df = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        val moments = buildList {
            st.first?.let { (at, src) -> add(Triple(L.drawable.lucide_ic_sparkles, "First heard", "${df.format(java.util.Date(at))}\n$src")) }
            st.last?.let { add(Triple(L.drawable.lucide_ic_history, "Last played", android.text.format.DateUtils.getRelativeTimeSpanString(it).toString())) }
            st.favouriteTime?.let { add(Triple(L.drawable.lucide_ic_clock, "Usually", it.replaceFirstChar { c -> c.uppercase() })) }
            if (st.sources.size > 1) add(Triple(L.drawable.lucide_ic_link, "Played on", st.sources.joinToString("\n") { "${it.first} · ${it.second}" }))
            if (st.skips > 0) add(Triple(L.drawable.lucide_ic_skip_forward, "Skipped", "${st.skips} time${if (st.skips == 1) "" else "s"}"))
        }
        if (moments.isNotEmpty()) {
            Text("Moments", style = MaterialTheme.typography.titleLarge, color = White, modifier = Modifier.padding(top = 22.dp, bottom = 10.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(moments, key = { _, m -> m.second }) { _, (icon, label, value) ->
                    Column(Modifier.width(156.dp).height(132.dp).glassGroup().padding(14.dp)) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(White.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                            LIcon(icon, null, tint = White, size = 18.dp)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(label, style = MaterialTheme.typography.labelMedium, color = dim)
                        Text(value, style = MaterialTheme.typography.titleSmall, color = White, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.SleepSheet(
    state: PlayerState, haze: dev.chrisbanes.haze.HazeState, onSet: (Int, Boolean) -> Unit, onAdd: (Int) -> Unit, onDismiss: () -> Unit,
) {
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000) } }
    val running = state.sleepEndsAt > now
    val active = running || state.sleepEndOfTrack
    val dim = White.copy(alpha = 0.6f)
    // The choices, as one glass slider: minutes, or 0 for "end of this song".
    val choices = listOf(15, 30, 45, 60, 90, 0)
    // Which one is lit: what you just tapped, else what's running (end of song, or the closest length).
    var picked by remember { mutableStateOf<Int?>(null) }
    val left = if (running) state.sleepEndsAt - now else 0L
    val lit = when {
        !active -> null
        state.sleepEndOfTrack -> 0
        else -> picked?.takeIf { it > 0 } ?: choices.filter { it > 0 }.firstOrNull { it * 60_000L >= left - 1_000 } ?: 90
    }
    // The dial shows time left out of the length you picked (or out of the closest preset when reopened).
    // (Never less than what's left, so after "+10 min" the ring doesn't sit full.)
    val total = maxOf(((lit ?: 0).takeIf { it > 0 } ?: 90) * 60_000L, left)
    val fraction by androidx.compose.animation.core.animateFloatAsState(
        when { state.sleepEndOfTrack -> 1f; running -> (left.toFloat() / total).coerceIn(0f, 1f); else -> 0f },
        androidx.compose.animation.core.tween(600), label = "sleepDial",
    )

    GlassSheet(haze, onDismiss) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Sleep timer", style = MaterialTheme.typography.titleMedium, color = dim)
            Spacer(Modifier.height(18.dp))
            // ---- The dial: a ring of glass that empties as the time runs out, the time left in the middle.
            Box(Modifier.size(196.dp), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val stroke = 10.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                    drawCircle(White.copy(alpha = 0.07f), radius = size.minDimension / 2 - stroke)
                    drawArc(
                        White.copy(alpha = 0.12f), 0f, 360f, false, androidx.compose.ui.geometry.Offset(inset, inset), arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                    )
                    if (fraction > 0f) drawArc(
                        Brush.sweepGradient(listOf(White.copy(alpha = 0.55f), White, White.copy(alpha = 0.55f))),
                        -90f, 360f * fraction, false, androidx.compose.ui.geometry.Offset(inset, inset), arcSize,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LIcon(L.drawable.lucide_ic_moon, null, tint = if (active) White else dim, size = 22.dp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        when {
                            running -> formatDuration(left)
                            state.sleepEndOfTrack -> "This song"
                            else -> "Off"
                        },
                        color = White, fontSize = if (running) 40.sp else 30.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        when {
                            running -> "left"
                            state.sleepEndOfTrack -> "then the music stops"
                            else -> "music keeps playing"
                        },
                        style = MaterialTheme.typography.bodySmall, color = dim,
                    )
                }
            }
            if (running) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Fades out at " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(state.sleepEndsAt)),
                    style = MaterialTheme.typography.bodySmall, color = dim,
                )
            }
            Spacer(Modifier.height(20.dp))

            // ---- One glass slider of choices; the lit one slides over to what you tap.
            val shape = RoundedCornerShape(50)
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxWidth().height(54.dp).clip(shape).background(White.copy(alpha = 0.08f))
                    .border(0.6.dp, White.copy(alpha = 0.14f), shape).padding(4.dp),
            ) {
                val seg = maxWidth / choices.size
                val idx = lit?.let { choices.indexOf(it) } ?: -1
                val x by androidx.compose.animation.core.animateDpAsState(seg * idx.coerceAtLeast(0), androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f), label = "sleepPick")
                if (idx >= 0) Box(Modifier.padding(start = x).width(seg).fillMaxHeight().clip(shape).background(White))
                Row(Modifier.fillMaxSize()) {
                    choices.forEach { m ->
                        val on = m == lit
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(shape)
                                .semantics { selected = on; contentDescription = if (m == 0) "End of this song" else "$m minutes" }
                                .clickable(role = androidx.compose.ui.semantics.Role.Tab) {
                                picked = m
                                if (m == 0) onSet(0, true) else onSet(m, false)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (m == 0) LIcon(L.drawable.lucide_ic_music, "End of this song", tint = if (on) Color.Black else White, size = 18.dp)
                            else Text(
                                if (m < 60) "$m" else if (m == 60) "1h" else "1.5h",
                                color = if (on) Color.Black else White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                            )
                        }
                    }
                }
            }
            Text(
                "Minutes · or the note to stop after this song",
                style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.45f), modifier = Modifier.padding(top = 8.dp),
            )

            // ---- While it's on: add time, or turn it off.
            if (active) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (running) Row(
                        Modifier.height(42.dp).glassPill(shape).clickable { picked = null; onAdd(10) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(L.drawable.lucide_ic_plus, null, tint = White, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("10 min", color = White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                    Row(
                        Modifier.height(42.dp).glassPill(shape).clickable { picked = null; onSet(0, false) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(L.drawable.lucide_ic_x, null, tint = White, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("Turn off", color = White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.AudioSheet(vm: MainViewModel, state: PlayerState, haze: dev.chrisbanes.haze.HazeState, onDismiss: () -> Unit) {
    val output by vm.output.collectAsStateWithLifecycle()
    val song = vm.song(state.songId)
    GlassSheet(haze, onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Song info", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (state.audio.isHiRes) {
                    Surface(shape = CircleShape, color = com.sonora.player.ui.theme.Brand.Gold) {
                        Text("Hi-Res", color = Color.Black, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (song != null) {
                Text(
                    "${song.extension} file · ${"%.1f".format(song.sizeBytes / 1_048_576f)} MB\n${song.path}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }
            SongAbout(vm, state)
            LosslessNote(vm, state)
            OutputCard(output, state.audio)
        }
    }
}

/** Genre, release date and sleeve notes for what's playing: the file's own tags first, Apple's catalogue for the rest. */
@Composable
private fun rememberNowFacts(vm: MainViewModel, state: PlayerState): com.sonora.player.data.MusicFacts? {
    val music = !com.sonora.player.data.RadioIds.isRadio(state.mediaId) && !com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)
    val found by produceState<com.sonora.player.data.MusicFacts?>(null, state.mediaId, state.title) {
        value = null
        if (music && state.title.isNotBlank()) value = vm.c.facts.song(state.title, state.artist)
    }
    val song = vm.song(state.songId)
    if (!music) return null
    val tagYear = song?.year?.takeIf { it > 0 }
    return com.sonora.player.data.MusicFacts(
        genre = song?.genre?.split(';', '/', ',', '|')?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: found?.genre,
        // The file's year wins over the catalogue's date when they disagree (a remaster, a different pressing).
        released = found?.released?.takeIf { tagYear == null || it.year == tagYear } ?: tagYear?.let { java.time.LocalDate.of(it, 1, 1) },
        copyright = found?.copyright,
        album = state.album.takeIf { it.isNotBlank() } ?: found?.album,
    ).takeIf { it.genre != null || it.released != null || it.copyright != null }
}

/** "Alternative · 2018" in small type under the quality badge. */
@Composable
private fun NowFactsLine(vm: MainViewModel, state: PlayerState) {
    val facts = rememberNowFacts(vm, state) ?: return
    val line = listOfNotNull(facts.genre, facts.year?.toString()).joinToString(" · ")
    if (line.isBlank()) return
    Text(
        line, color = White.copy(alpha = 0.55f), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )
}

/** The song's details as a short table: album, genre, release date, format, where it's playing from, who owns it. */
@Composable
private fun SongAbout(vm: MainViewModel, state: PlayerState) {
    val facts = rememberNowFacts(vm, state)
    val song = vm.song(state.songId)
    val source = when {
        com.sonora.player.data.RadioIds.isRadio(state.mediaId) -> "Internet radio"
        com.sonora.player.data.PodcastIds.isPodcast(state.mediaId) -> "Podcast"
        com.sonora.player.youtube.YtIds.isSoundCloud(state.youtubeId) -> "SoundCloud"
        com.sonora.player.youtube.YtIds.videoId(state.mediaId) != null ->
            if (vm.downloadStates.collectAsStateWithLifecycle().value[com.sonora.player.youtube.YtIds.videoId(state.mediaId)] == com.sonora.player.playback.DlState.DONE) "Downloaded from YouTube Music" else "YouTube Music stream"
        song != null -> "File on this phone"
        else -> null
    }
    // A date made from a tag's bare year has no day worth showing.
    val released = facts?.released?.let { if (it.dayOfYear == 1 && song?.year == it.year) it.year.toString() else facts.releasedText }
    val rows = listOfNotNull(
        (facts?.album ?: state.album.takeIf { it.isNotBlank() })?.let { "Album" to it },
        facts?.genre?.let { "Genre" to it },
        released?.let { "Released" to it },
        state.audio.summary?.let { "Format" to it },
        source?.let { "Source" to it },
        facts?.copyright?.let { "Rights" to it },
    )
    if (rows.isEmpty()) return
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            rows.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(84.dp))
                    Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

/**
 * Says plainly whether what's playing is lossless, and why not when it isn't: Radioly never converts anything, and a
 * lossy stream can't be made lossless (re-encoding it as FLAC would only make it bigger).
 */
@Composable
private fun LosslessNote(vm: MainViewModel, state: PlayerState) {
    val a = state.audio
    val s by vm.c.settings.state.collectAsStateWithLifecycle()
    if (a.codec == null) return
    val sc = com.sonora.player.youtube.YtIds.isSoundCloud(state.youtubeId)
    val yt = state.youtubeId != null && !sc
    val radio = com.sonora.player.data.RadioIds.isRadio(state.mediaId)
    val saver = yt && (s.ytDataSaver || s.ytDataSaverWifi) && a.bitrate in 1 until 100_000
    val (title, body) = when {
        a.isLossless && a.isHiRes && !s.hiResOutput ->
            "Lossless, Hi-Res file" to "Turn on Hi-Res output in Settings to keep all ${a.bitDepth}-bit of it: with it off, Android gets 16-bit."
        a.isLossless -> "Lossless" to "This ${a.codec} file carries every bit of the original recording, untouched."
        sc -> "Not lossless: SoundCloud stream" to "SoundCloud sends lossy audio (AAC, up to 160 kbps). Lossless plays from FLAC, ALAC or WAV files on your phone."
        yt -> "Not lossless: YouTube stream" to buildString {
            append("YouTube only sends lossy audio (Opus or AAC, about 128-160 kbps). ")
            append(if (saver) "Data saver is on, so this is its smaller stream. " else "Radioly always plays the best one it offers. ")
            append("Nothing can turn a stream into lossless: what the encoder left out isn't in it, and converting it to FLAC would only make it bigger. ")
            append("Lossless plays from FLAC, ALAC or WAV files on your phone.")
        }
        radio -> "Not lossless: internet radio" to "Stations stream lossy ${a.codec}. Lossless plays from FLAC, ALAC or WAV files on your phone."
        else -> "Not lossless" to "${a.codec} is a lossy format, and a lossy file can't be made lossless. Lossless plays from FLAC, ALAC or WAV files."
    }
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(12.dp))
}

/**
 * Landscape player: the cover and controls on the left, a big live visualizer (or the lyrics) on a dark stage on the
 * right. Swipe down still closes it.
 */
@Composable
private fun LandscapeStage(
    vm: MainViewModel,
    state: PlayerState,
    live: LiveAudio,
    colors: List<Color>,
    position: androidx.compose.runtime.State<Long>,
    vizStyle: VizStyle?,
    nextViz: () -> Unit,
    song: Song?,
    onCollapse: () -> Unit,
    base: () -> Color,
    sheetOpen: Boolean,
    stage: Int,
    onStage: (Int) -> Unit,
    openSheet: (Sheet) -> Unit,
) {
    val showLyrics = stage == STAGE_LYRICS
    val conn = vm.c.playerConnection
    val window = com.sonora.player.ui.LocalWindowLayout.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    // The stage's buttons fade away while music plays and come back on any touch of the stage.
    var controls by remember { mutableStateOf(true) }
    var poke by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(poke, stage, state.isPlaying) {
        controls = true
        if (!state.isPlaying) return@LaunchedEffect
        delay(3500)
        controls = false
    }
    // One page: a single dark wash over the blurred artwork behind both the player and the stage.
    // Lyrics: just a light veil, so the album-colour sky shows across the page behind the words.
    val wash by animateFloatAsState(when (stage) { STAGE_LYRICS -> 0.18f; STAGE_QUEUE -> 0.6f; else -> 0.82f }, tween(400), label = "wash")
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(androidx.compose.ui.graphics.lerp(base(), Color.Black, 0.7f).copy(alpha = wash))
        },
    )
    // Where the stage sits on the page, so the full-page visualizer centres its shape there (across only; it uses
    // the page's full height). Read while drawing, so the player sliding doesn't recompose it.
    val stageAnchor = remember { VizAnchor() }
    // Half folded on a table the stage is the upper half only, so the shape stays above the fold.
    val stageFocus = remember(stageAnchor, window.tabletop) {
        val tabletop = window.tabletop
        { stageAnchor.fractions()?.let { if (tabletop) it else androidx.compose.ui.geometry.Rect(it.left, 0f, it.right, 1f) } }
    }
    val vizAlpha by animateFloatAsState(if (stage == STAGE_VIZ) 1f else 0f, tween(350), label = "viz")
    if (vizAlpha > 0f && vizStyle != null) {
        // The visualizer spans the whole screen behind the player: stars and glow everywhere, the shape on the right.
        Visualizer(
            live, colors, vizStyle, state.artUri,
            Modifier.fillMaxSize().graphicsLayer { alpha = vizAlpha },
            edges = false,
            focus = stageFocus,
        )
    }
    Box(Modifier.fillMaxSize().onPlaced { stageAnchor.page = it })
    // ---- The player's half: cover, title, seek, transport.
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val liked = com.sonora.player.youtube.YtIds.statsId(state.mediaId) in favorites
    val titleRow: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = White,
                    maxLines = 1,
                    modifier = if (LocalPlayerAwake.current) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2500) else Modifier,
                )
                Text(state.artist, style = MaterialTheme.typography.bodyMedium, color = White.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { vm.toggleFavoriteMedia(state.mediaId) }) { com.sonora.player.ui.components.FavoriteHeart(liked, size = 24.dp) }
        }
    }
    val transport: @Composable () -> Unit = {
        SeekBar(position, state.durationMs, state.isPlaying, live, colors, frozen = sheetOpen, isLive = com.sonora.player.data.RadioIds.isRadio(state.mediaId), ruler = vm.c.settings.state.collectAsStateWithLifecycle().value.rulerSeek) { conn.seekTo(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                IconButton(onClick = { conn.seekTo((conn.positionMs - 15_000).coerceAtLeast(0)) }) { SkipGlyph(false, 24.dp) }
            } else IconButton(onClick = { conn.toggleShuffle() }) {
                LIcon(L.drawable.lucide_ic_shuffle, "Shuffle", tint = if (state.shuffle) White else White.copy(alpha = 0.45f), size = 20.dp)
            }
            Box(Modifier.size(52.dp).bounceClick("Previous", White) { conn.previous() }, contentAlignment = Alignment.Center) { LIcon(L.drawable.lucide_ic_skip_back, "Previous", tint = White, size = 28.dp) }
            PlayPauseButton(state.isPlaying, state.isBuffering) { conn.togglePlay() }
            Box(Modifier.size(52.dp).bounceClick("Next", White) { conn.next() }, contentAlignment = Alignment.Center) { LIcon(L.drawable.lucide_ic_skip_forward, "Next", tint = White, size = 28.dp) }
            if (com.sonora.player.data.PodcastIds.isPodcast(state.mediaId)) {
                IconButton(onClick = { conn.seekTo(conn.positionMs + 30_000) }) { SkipGlyph(true, 24.dp) }
            } else IconButton(onClick = { conn.cycleRepeat() }) {
                LIcon(
                    if (state.repeatMode == Player.REPEAT_MODE_ONE) L.drawable.lucide_ic_repeat_1 else L.drawable.lucide_ic_repeat,
                    "Repeat", tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) White else White.copy(alpha = 0.45f), size = 20.dp,
                )
            }
        }
    }
    val cover: @Composable (Modifier) -> Unit = { m ->
        Artwork(state.artUri, m.graphicsLayer { shadowElevation = 20.dp.toPx(); shape = RoundedCornerShape(18.dp); clip = true }, RoundedCornerShape(18.dp))
    }

    // ---- The stage: visualizer, lyrics or up next, with its buttons along the top.
    val stageArea: @Composable (Modifier) -> Unit = { m ->
        androidx.compose.foundation.layout.BoxWithConstraints(
            m.onPlaced { stageAnchor.area = it }
                // Watches every touch (without taking it) to bring the buttons back.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Press) poke++
                        }
                    }
                },
        ) {
            // A narrow stage (an open foldable held upright) puts the switch on a row of its own under the buttons.
            val narrow = maxWidth < 440.dp
            // Narrower still (half of a foldable held like a book): the tabs not chosen show just their icons.
            val compact = maxWidth < 340.dp
            val top = if (narrow) 112.dp else 58.dp
            when (stage) {
                STAGE_LYRICS -> Box(Modifier.fillMaxSize().padding(top = top).padding(horizontal = 20.dp)) {
                    // Lyrics start below the top controls so the first lines aren't hidden behind them.
                    if (song != null) LyricsPanel(vm, song, position, onSearch = { openSheet(Sheet.LYRICS_SEARCH) }, depthBlur = false, live = live)
                    else Text("Lyrics are available for library songs", color = White.copy(alpha = 0.7f), modifier = Modifier.align(Alignment.Center))
                }
                STAGE_QUEUE -> StageQueue(vm, state, Modifier.fillMaxSize().padding(top = top + 4.dp).padding(horizontal = 8.dp))
                else -> {
                    // Style chip at the bottom of the stage, as in portrait.
                    androidx.compose.animation.AnimatedVisibility(
                        controls, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                        enter = androidx.compose.animation.fadeIn(tween(160)), exit = androidx.compose.animation.fadeOut(tween(320)),
                    ) {
                        Text(
                            (vizStyle ?: VizStyle.ORB).label, color = White, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.glassPill(RoundedCornerShape(50)).clickable(onClick = nextViz).padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                    if (!state.isPlaying) {
                        Text(
                            if (state.hasMedia) "Paused · press play to see it move" else "Play something to see it move",
                            color = White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = top),
                        )
                    }
                }
            }
            // Top: close, the Visualizer / Lyrics / Up next switch, cast, queue and more. On the visualizer they fade
            // away while music plays; on lyrics and up next they stay.
            androidx.compose.animation.AnimatedVisibility(
                controls || stage != STAGE_VIZ, Modifier.fillMaxWidth(),
                enter = androidx.compose.animation.fadeIn(tween(160)), exit = androidx.compose.animation.fadeOut(tween(320)),
            ) {
                // Always-visible switch, so there's an obvious way back either way.
                val switch: @Composable () -> Unit = {
                    Row(Modifier.glassPill(RoundedCornerShape(50)).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        StageTab(L.drawable.lucide_ic_audio_lines, "Visualizer", selected = stage == STAGE_VIZ, compact) { onStage(STAGE_VIZ) }
                        StageTab(L.drawable.lucide_ic_mic_vocal, "Lyrics", selected = stage == STAGE_LYRICS, compact) { onStage(STAGE_LYRICS) }
                        StageTab(L.drawable.lucide_ic_list_music, "Up next", selected = stage == STAGE_QUEUE, compact) { onStage(STAGE_QUEUE) }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        GlassCircle(L.drawable.lucide_ic_chevron_down, "Close", onCollapse)
                        Spacer(Modifier.weight(1f))
                        if (!narrow) switch()
                        Spacer(Modifier.weight(1f))
                        GlassCircle(L.drawable.lucide_ic_cast, "Cast and output") { openSheet(Sheet.OUTPUT) }
                        Spacer(Modifier.width(8.dp))
                        GlassCircle(L.drawable.lucide_ic_ellipsis, "More") { openSheet(Sheet.MORE) }
                    }
                    if (narrow) {
                        Spacer(Modifier.height(10.dp))
                        switch()
                    }
                }
            }
        }
    }

    val foldStart = window.foldStartPx?.let { with(density) { it.toDp() } }
    val foldEnd = window.foldEndPx?.let { with(density) { it.toDp() } }
    when {
        // Half folded on a table: the stage stands on the upright half, the controls lie on the flat half.
        window.tabletop && foldStart != null && foldEnd != null -> Column(Modifier.fillMaxSize()) {
            stageArea(Modifier.fillMaxWidth().height(foldStart).statusBarsPadding().displayCutoutPadding().padding(horizontal = 12.dp))
            Spacer(Modifier.height(foldEnd - foldStart))
            Row(
                Modifier.fillMaxWidth().weight(1f).navigationBarsPadding().padding(horizontal = 28.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                cover(Modifier.fillMaxHeight(0.82f).aspectRatio(1f, matchHeightConstraintsFirst = true))
                Spacer(Modifier.width(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    titleRow()
                    transport()
                }
            }
        }
        else -> {
            // Held like a book, the player's half ends at the fold; otherwise it takes a bit under half.
            val tall = window.heightDp > window.widthDp * 0.9f
            val bookWidth = if (window.book && foldStart != null) foldStart - 40.dp else null
            Row(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .displayCutoutPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Column(
                    Modifier.fillMaxHeight()
                        .then(if (bookWidth != null) Modifier.width(bookWidth) else Modifier.fillMaxWidth(if (tall) 0.46f else 0.42f).widthIn(max = if (tall) 460.dp else 380.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = if (tall) Arrangement.Center else Arrangement.Top,
                ) {
                    // Tall windows (an open foldable held upright): a full-width cover with the controls under it,
                    // centred; short ones (a phone sideways): the cover takes whatever height is left.
                    if (tall) cover(Modifier.fillMaxWidth().aspectRatio(1f))
                    else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        cover(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true))
                    }
                    Spacer(Modifier.height(if (tall) 22.dp else 10.dp))
                    titleRow()
                    transport()
                }
                Spacer(Modifier.width(if (bookWidth != null) 60.dp else 20.dp))
                stageArea(Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

/**
 * Up next, right on the stage (wide screens): tap a song to play it, ✕ to take it out. The full queue sheet (reorder,
 * clear, earlier songs) is still in More.
 */
@Composable
private fun StageQueue(vm: MainViewModel, state: PlayerState, modifier: Modifier) {
    val conn = vm.c.playerConnection
    val currentPos = state.queue.indexOfFirst { it.index == state.currentIndex }
    val upcoming = if (currentPos >= 0) state.queue.drop(currentPos + 1) else state.queue
    val dim = White.copy(alpha = 0.6f)
    Column(modifier) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (upcoming.size) { 0 -> "Up next"; 1 -> "Up next · 1 song"; else -> "Up next · ${upcoming.size} songs" },
                style = MaterialTheme.typography.titleLarge, color = White, modifier = Modifier.weight(1f),
            )
            Text(
                if (state.shuffle) "Shuffle on" else "Shuffle", color = White, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.glassPill(RoundedCornerShape(50)).clickable { conn.toggleShuffle() }.padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        if (upcoming.isEmpty()) {
            Text(
                "Nothing queued. Autoplay keeps the music going with similar songs.",
                style = MaterialTheme.typography.bodyMedium, color = dim, modifier = Modifier.padding(horizontal = 12.dp),
            )
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().glassGroup()) {
            items(upcoming, key = { "${it.index}-${it.mediaId}" }) { entry ->
                Row(
                    Modifier.animateItem().height(64.dp).fillMaxWidth().clickable { conn.skipTo(entry.index) }.padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(entry.artUri, Modifier.size(44.dp), RoundedCornerShape(7.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = White, style = MaterialTheme.typography.bodyLarge)
                        Text(entry.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = dim)
                    }
                    IconButton(onClick = { conn.remove(entry.index) }) { LIcon(L.drawable.lucide_ic_x, "Remove", size = 18.dp, tint = White.copy(alpha = 0.5f)) }
                }
            }
        }
    }
}

private const val STAGE_VIZ = 0
private const val STAGE_LYRICS = 1
private const val STAGE_QUEUE = 2

/** One side of the landscape stage's Visualizer / Lyrics switch. */
@Composable
private fun StageTab(icon: Int, label: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val showLabel = selected || !compact
    Row(
        Modifier.clip(RoundedCornerShape(50)).then(if (selected) Modifier.background(White) else Modifier)
            .clickable(onClickLabel = label, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp)
            .then(Modifier.animateContentSize()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (selected) Color.Black else White
        LIcon(icon, if (showLabel) null else label, tint = tint, size = 15.dp)
        if (showLabel) {
            Spacer(Modifier.width(6.dp))
            Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        }
    }
}

/** "Up next · in 2:14": how long until the next song, at the current speed. Ticks on its own, not the whole panel. */
@Composable
private fun UpNextIn(position: androidx.compose.runtime.State<Long>, durationMs: Long, speed: Float) {
    val left = ((durationMs - position.value).coerceAtLeast(0L) / speed.coerceAtLeast(0.25f)).toLong() / 1000
    val text = if (durationMs > 0) "Up next · in %d:%02d".format(left / 60, left % 60) else "Up next"
    Text(text, style = MaterialTheme.typography.labelSmall, color = White.copy(alpha = 0.55f))
}

/** Skip back (a turning arrow with "15") or forward ("30"), for podcasts. */
@Composable
private fun SkipGlyph(forward: Boolean, size: androidx.compose.ui.unit.Dp) {
    Box(contentAlignment = Alignment.Center) {
        LIcon(if (forward) L.drawable.lucide_ic_rotate_cw else L.drawable.lucide_ic_rotate_ccw, null, tint = White, size = size)
        Text(
            if (forward) "30" else "15", color = White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.3f).toSp() },
        )
    }
}

/** The podcast's speed (kept apart from music's): tap to step through the usual speeds. */
@Composable
private fun PodcastSpeedChip(vm: com.sonora.player.ui.MainViewModel) {
    val speed by vm.c.podcasts.speed.collectAsStateWithLifecycle()
    val steps = listOf(0.8f, 1f, 1.2f, 1.5f, 1.75f, 2f, 2.5f)
    val label = (if (speed % 1f == 0f) "%.0f" else if ((speed * 10) % 1f == 0f) "%.1f" else "%.2f").format(speed) + "×"
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(White.copy(alpha = 0.14f))
            .clickable { vm.c.podcasts.setSpeed(steps.firstOrNull { it > speed + 0.01f } ?: steps.first()) }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text("Speed $label", color = White, style = MaterialTheme.typography.labelMedium)
    }
}
