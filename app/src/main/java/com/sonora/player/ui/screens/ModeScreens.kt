package com.sonora.player.ui.screens

import android.app.Activity
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.composables.icons.lucide.R as L
import com.sonora.player.lyrics.LrcParser
import com.sonora.player.lyrics.Lyrics
import com.sonora.player.playback.toMediaItem
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.withoutBars
import com.sonora.player.ui.drive.pressable
import com.sonora.player.ui.fluid.IslandHush
import com.sonora.player.youtube.YtSearchFilter
import com.sonora.player.youtube.toMediaItem
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.math.roundToInt

internal fun Modifier.describedAs(label: String) = semantics { contentDescription = label }

/** The time as the phone shows it, without "AM" and "PM" so it can be set large. */
@Composable
private fun rememberTimeText(): (Long) -> String {
    val context = LocalContext.current
    val is24 = remember { DateFormat.is24HourFormat(context) }
    return { ms -> DateFormat.format(if (is24) "HH:mm" else "h:mm", Date(ms)).toString() }
}

/**
 * One line of text as large as the space takes, its size worked out on zeros so it doesn't change as digits do.
 * [ticking]: it changes every second, so its digits are all as wide as each other and stay put.
 */
@Composable
private fun BigNumber(text: String, color: Color, weight: FontWeight, modifier: Modifier = Modifier, align: Alignment = Alignment.CenterStart, ticking: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontWeight = weight, letterSpacing = (-0.055).em, fontFeatureSettings = if (ticking) "tnum" else null, lineHeight = 1.em, fontSize = 100.sp)
    BoxWithConstraints(modifier, contentAlignment = align) {
        val pattern = text.map { if (it.isDigit()) '0' else it }.joinToString("")
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val size = remember(pattern, w, h, style) {
            val m = measurer.measure(pattern, style, softWrap = false, maxLines = 1).size
            100f * minOf(w * 0.97f / m.width.coerceAtLeast(1), if (h < Int.MAX_VALUE) h.toFloat() / m.height.coerceAtLeast(1) else Float.MAX_VALUE)
        }
        Text(text, color = color, style = style.copy(fontSize = size.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Visible)
    }
}

// ================================================================== Gym: the whole screen is the timer

private val LIME = Color(0xFFE6FF00)
private val CHALK = Color(0xFFF1F3F5)
private val PITCH = Color(0xFF0B0C08)

/**
 * The screen fills with colour when a set starts and drains as it runs out: lime to work, white to rest. The number
 * is as big as the screen allows, to read from across the room. Tap it to pause.
 */
@Composable
internal fun GymScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit, onBright: (Boolean) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val clock = ModeClocks.gym
    LaunchedEffect(Unit) { clock.open(System.currentTimeMillis(), 3 * 3_600_000L) }
    val plan = GymPlan.all[ModeClocks.gymPlan]
    val now by rememberNow(50)
    val at = GymPlan.moment(plan, clock.elapsed(now))
    val counting = plan != null && at.phase != GymPhase.DONE
    // A buzz on every change, and on each of the last three seconds.
    LaunchedEffect(at.phase, at.round) { if (plan != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    LaunchedEffect(at.seconds) { if (counting && at.seconds in 1..3) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    // The fill moves every frame, but only drawing reads it.
    val frame = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(clock.running) {
        frame.longValue = System.currentTimeMillis()
        while (clock.running) withFrameNanos { frame.longValue = System.currentTimeMillis() }
    }
    val field by animateColorAsState(if (at.phase == GymPhase.REST || at.phase == GymPhase.READY) CHALK else LIME, tween(250), label = "gymField")
    val fill = { GymPlan.moment(plan, clock.elapsed(frame.longValue)).let { if (it.phase == GymPhase.DONE) 1f else it.fraction } }
    val covered by remember(plan) { derivedStateOf { fill() > 0.97f } }
    LaunchedEffect(covered) { onBright(covered) }

    Box(Modifier.fillMaxSize().background(PITCH)) {
        // The page twice, dark on the fill and coloured off it, so the edge can run straight through the number.
        GymPage(vm, plan, at, clock, field, Modifier.clearAndSetSemantics {}, onClose, onEnd)
        GymPage(
            vm, plan, at, clock, PITCH,
            Modifier.drawWithContent {
                clipRect(top = size.height * (1f - fill())) {
                    drawRect(field)
                    this@drawWithContent.drawContent()
                }
            },
            onClose, onEnd,
        )
    }
}

@Composable
private fun GymPage(vm: MainViewModel, plan: GymPlan?, at: GymMoment, clock: ModeClock, ink: Color, modifier: Modifier, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val elapsedSec = (clock.elapsed(System.currentTimeMillis()) / 1000).toInt()
    Column(modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
        ModeBar(HomeMode.GYM, ink, onClose, onEnd)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val name = when (at.phase) {
                GymPhase.TIME -> "Time"; GymPhase.READY -> "Get ready"; GymPhase.WORK -> "Work"; GymPhase.REST -> "Rest"; GymPhase.DONE -> "Done"
            }
            Text(name, Modifier.weight(1f), color = ink, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp)
            if (plan != null) Text(
                if (plan.rounds > 0) "${at.round} of ${plan.rounds}" else "Set ${at.round}",
                color = ink, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1).sp,
            )
        }
        val number = when (at.phase) {
            GymPhase.TIME -> clockText(elapsedSec)
            GymPhase.DONE -> clockText((plan!!.work + plan.rest) * plan.rounds - plan.rest)
            else -> "%02d".format(at.seconds)
        }
        BigNumber(
            number, ink, FontWeight.ExtraBold,
            Modifier.weight(1f).fillMaxWidth().pressable(if (clock.running) "Pause the timer" else "Carry on") { clock.toggle(System.currentTimeMillis()) },
            Alignment.Center, ticking = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    !clock.running -> "Paused. Tap the number to carry on"
                    at.phase == GymPhase.TIME -> "Tap the number to pause"
                    at.phase == GymPhase.DONE -> "That was all ${plan!!.rounds} sets"
                    at.phase == GymPhase.WORK && at.round == plan!!.rounds -> "Last set"
                    at.phase == GymPhase.WORK -> "Then rest for ${plan!!.rest} seconds"
                    else -> "Then work for ${plan!!.work} seconds"
                },
                Modifier.weight(1f), color = ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
            )
            Text(
                "Restart", color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.offset(x = 12.dp).pressable("Restart the timer") { clock.restart(System.currentTimeMillis()) }.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        // The timers to pick from, as plain words: the one that's on is at full strength.
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 22.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            GymPlan.all.forEachIndexed { i, p ->
                val on = i == ModeClocks.gymPlan
                Text(
                    p?.name ?: "Clock", color = ink.copy(alpha = if (on) 1f else 0.5f), fontSize = 17.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold,
                    modifier = Modifier.pressable("Use this timer") { ModeClocks.gymPlan = i; clock.restart(System.currentTimeMillis()) }
                        .semantics { stateDescription = if (on) "On" else "Off" }.padding(vertical = 12.dp),
                )
            }
        }
        ModeSong(state, vm.c.playerConnection, HomeMode.GYM, ink)
    }
}

// ================================================================== Office: when you'll be done

/** When this stretch of work ends, large, and the day's stretches and breaks in a list under it. Follows the theme. */
@Composable
internal fun OfficeScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit, onBright: (Boolean) -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    LaunchedEffect(dark) { onBright(!dark) }
    val page = if (dark) Color(0xFF0E1013) else Color(0xFFEEF0F3)
    val ink = if (dark) Color(0xFFF2F4F7) else Color(0xFF0D0F12)
    val quiet = if (dark) Color(0xFF9AA3AF) else Color(0xFF5B626D)
    val rule = if (dark) Color(0xFF2A2F36) else Color(0xFFCFD4DB)
    val blue = if (dark) Color(0xFF7FA2FF) else Color(0xFF1557FF)
    val clock = ModeClocks.office
    val starts = ModeClocks.officeStarts
    remember { if (clock.open(System.currentTimeMillis(), 12 * 3_600_000L)) starts.clear(); true }
    val now by rememberNow(500)
    val time = rememberTimeText()
    val spent = clock.elapsed(now)
    val block = FocusBlock.at(spent)
    val left = block.offsetMs + block.lengthMs - spent
    LaunchedEffect(block.index) { starts[block.index] = starts[block.index] ?: (now - (spent - block.offsetMs)) }
    LaunchedEffect(block.index) { if (spent > 1500) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }

    Column(Modifier.fillMaxSize().background(page).statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
        ModeBar(HomeMode.OFFICE, ink, onClose, onEnd)
        Text(
            if (!clock.running) "Paused, with" else if (block.focus) "Focus until" else "Break until",
            color = quiet, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp),
        )
        BigNumber(if (clock.running) time(now + left) else "${minutesLeft(left)} min", ink, FontWeight.Bold, Modifier.fillMaxWidth(0.86f).height(132.dp))
        Text(
            when {
                !clock.running -> if (block.focus) "of this focus session left" else "of this break left"
                block.focus -> "${minutesText(minutesLeft(left))}, then a 5 minute break"
                else -> "${minutesText(minutesLeft(left))}, then back to it"
            },
            color = quiet, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
        )
        Row(Modifier.padding(top = 6.dp)) {
            OfficeAction(if (clock.running) "Pause" else "Carry on", blue) { clock.toggle(System.currentTimeMillis()) }
            Spacer(Modifier.width(28.dp))
            OfficeAction(if (block.focus) "Take the break now" else "Skip the break", blue) { clock.skip(left) }
        }
        // Up to two blocks behind you, this one, and as many after it as fit.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp, bottom = 14.dp).clipToBounds()) {
            val rows = (maxHeight / 58.dp).toInt().coerceIn(1, 7)
            val first = (block.index - minOf(2, rows - 1)).coerceAtLeast(0)
            Column {
                repeat(rows) { i ->
                    val b = FocusBlock(first + i)
                    val current = b.index == block.index
                    val past = b.index < block.index
                    Box(
                        Modifier.fillMaxWidth().height(58.dp).drawBehind {
                            drawRect(rule, size = Size(size.width, 1.dp.toPx()))
                            if (current) drawRect(blue, size = Size(size.width * ((spent - b.offsetMs).toFloat() / b.lengthMs).coerceIn(0f, 1f), 3.dp.toPx()))
                        },
                    ) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            val c = if (past) quiet else ink
                            Text(time(starts[b.index]?.takeIf { b.index <= block.index } ?: (now + b.offsetMs - spent)), Modifier.width(92.dp), color = if (current) blue else c, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(if (b.focus) "Focus" else "Break", Modifier.weight(1f), color = c, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            val whole = (b.lengthMs / 60_000).toInt()
                            Text(if (past) "Done" else if (current) "${((spent - b.offsetMs) / 60_000)} of $whole min" else "$whole min", color = c, fontSize = 17.sp)
                        }
                    }
                }
            }
        }
        ModeSong(state, vm.c.playerConnection, HomeMode.OFFICE, ink)
    }
}

@Composable
private fun OfficeAction(text: String, color: Color, onClick: () -> Unit) =
    Text(text, color = color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.pressable(text, onClick).padding(vertical = 12.dp))

// ================================================================== Party: the cover, and what's next

private val NIGHT = Color(0xFF05060C)

/** The cover across the screen, the song's name large, the next songs' covers to jump to, and a way to add one. */
@Composable
internal fun PartyScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val upNext = remember(state.queue, state.currentIndex) { if (state.currentIndex < 0) emptyList() else state.queue.drop(state.currentIndex + 1).take(30) }
    var adding by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(NIGHT)) {
        Crossfade(bigCover(state.artUri), Modifier.fillMaxWidth().fillMaxHeight(0.66f), tween(600), label = "partyCover") { uri ->
            Cover(uri, Modifier.fillMaxSize())
        }
        // Dark enough at the top for the bar, and into the page at the bottom for the words.
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.662f).background(
                Brush.verticalGradient(0f to NIGHT.copy(alpha = 0.55f), 0.2f to Color.Transparent, 0.45f to Color.Transparent, 0.8f to NIGHT.copy(alpha = 0.75f), 1f to NIGHT),
            ),
        )
        Column(Modifier.fillMaxSize().then(if (adding) Modifier.clearAndSetSemantics {} else Modifier).statusBarsPadding().navigationBarsPadding()) {
            Box(Modifier.padding(horizontal = 24.dp)) { ModeBar(HomeMode.PARTY, Color.White, onClose, onEnd) }
            Spacer(Modifier.weight(1f))
            val title = modeTitle(state, HomeMode.PARTY)
            val size = when { title.length <= 14 -> 62; title.length <= 26 -> 50; title.length <= 44 -> 38; else -> 30 }
            Text(
                title, Modifier.padding(horizontal = 24.dp), color = Color.White, fontSize = size.sp, lineHeight = (size * 0.98f).sp, letterSpacing = (-0.045).em,
                fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Text(state.artist, Modifier.padding(horizontal = 24.dp).padding(top = 10.dp), color = Color.White.copy(alpha = 0.8f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 26.dp).height(92.dp), contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(upNext, key = { "${it.index}-${it.mediaId}" }) { e ->
                    Artwork(e.artUri, Modifier.size(92.dp).pressable("Play now") { conn.skipTo(e.index) }.describedAs("${e.title} by ${e.artist}"), RoundedCornerShape(10.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.pressable("Add a song") { adding = true }.clip(RoundedCornerShape(14.dp)).background(Color.White).padding(horizontal = 20.dp, vertical = 15.dp)) {
                    Text("Add a song", color = NIGHT, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.weight(1f))
                ModeButtons(state.isPlaying, conn, Color.White)
            }
        }
        AnimatedVisibility(adding, enter = slideInVertically { it / 3 } + fadeIn(), exit = slideOutVertically { it / 3 } + fadeOut()) {
            BackHandler { adding = false }
            AddSong(vm) { adding = false }
        }
    }
}

/** A cover filling its space; with none, the page shows through. */
@Composable
private fun Cover(uri: android.net.Uri?, modifier: Modifier) {
    if (uri == null) return
    // A video's still is small, with black bars; most have a large one without, but not all.
    var noLarge by remember(uri) { mutableStateOf(false) }
    val large = remember(uri) { largeStill(uri.toString()) }
    AsyncImage(if (large != null && !noLarge) large else uri, null,
        if (large != null && !noLarge) modifier else modifier.clipToBounds().withoutBars(uri), contentScale = ContentScale.Crop, onError = { if (large != null) noLarge = true })
}

private class Found(val key: String, val title: String, val artist: String, val art: android.net.Uri?, val item: androidx.media3.common.MediaItem)

/** Find a song and put it next, after any others added this way. Your own songs first, then YouTube Music's. */
@Composable
private fun AddSong(vm: MainViewModel, onDone: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val songs by vm.songs.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    var added by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val mine = remember(query, songs) {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) emptyList() else songs.filter { s -> val t = "${s.title} ${s.artist}".lowercase(); words.all { it in t } }.take(8)
            .map { Found(it.id.toString(), it.title, it.artist, it.artUri, it.toMediaItem()) }
    }
    var failed by remember { mutableStateOf(false) }
    // Null while it's still looking.
    val online by produceState<List<Found>?>(emptyList(), query) {
        if (query.isBlank() || !com.sonora.player.BuildConfig.YOUTUBE) { value = emptyList(); return@produceState }
        value = null
        failed = false
        delay(350)
        value = try { vm.yt.search(query.trim(), YtSearchFilter.SONGS).allSongs.take(25).map { Found(it.mediaId, it.title, it.artistNames, it.thumbnail?.let(android.net.Uri::parse), it.toMediaItem()) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { android.util.Log.w("Radioly", "Party search failed", e); failed = true; emptyList() }
    }
    val results = remember(mine, online) { (mine + online.orEmpty()).distinctBy { it.key } }

    Column(Modifier.fillMaxSize().background(NIGHT).pointerInput(Unit) { awaitEachGesture { awaitFirstDown() } }.statusBarsPadding().imePadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val style = LocalTextStyle.current.copy(color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
            BasicTextField(
                query, { query = it }, Modifier.weight(1f).focusRequester(focus), textStyle = style, singleLine = true, cursorBrush = SolidColor(LIME),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                decorationBox = { field -> Box { if (query.isEmpty()) Text("Song or artist", style = style.copy(color = Color.White.copy(alpha = 0.45f))); field() } },
            )
            Text("Done", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.offset(x = 12.dp).pressable("Close", onDone).padding(12.dp))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (query.isNotBlank() && results.isEmpty()) item {
                Text(if (online == null) "Looking…" else if (failed) "Couldn't search online just now. Try again in a moment." else "Nothing found. Try another spelling.", Modifier.padding(24.dp), color = Color.White.copy(alpha = 0.65f), fontSize = 17.sp)
            }
            items(results, key = { it.key }) { f ->
                val done = f.key in added
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !done, onClickLabel = "Play next") {
                        // After the ones already added and still waiting, so guests' songs play in the order they asked.
                        val last = state.queue.filter { it.index > state.currentIndex && it.mediaId in added }.maxOfOrNull { it.index }
                        if (last != null) conn.insertItems(last + 1, listOf(f.item), byYou = true) else conn.playNextItems(listOf(f.item))
                        added = added + f.key
                    }.padding(horizontal = 24.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Artwork(f.art, Modifier.size(52.dp), RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (done) "Plays next" else f.artist, color = if (done) LIME else Color.White.copy(alpha = 0.65f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    LIcon(if (done) L.drawable.lucide_ic_check else L.drawable.lucide_ic_plus, null, tint = if (done) LIME else Color.White, size = 22.dp)
                }
            }
        }
    }
}

// ================================================================== Chill: only the picture

/** The cover over the whole screen, drifting slowly across so all of it is seen. Touch for the controls. */
@Composable
internal fun ChillScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    var touchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val now by rememberNow(500)
    val context = LocalContext.current
    // Someone using a screen reader can't touch to find hidden buttons, so theirs stay.
    val reader = remember { (context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true }
    val shown = reader || !state.isPlaying || now - touchedAt < 4_000
    val drift = rememberInfiniteTransition(label = "chill")
    // From the middle, where a cover's subject usually is, out to each side and back.
    val x = drift.animateFloat(-1f, 1f, infiniteRepeatable(tween(120_000, easing = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)), RepeatMode.Reverse, StartOffset(60_000, StartOffsetType.FastForward)), label = "chillDrift")

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF12161B)).clipToBounds().pointerInput(Unit) {
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false); touchedAt = System.currentTimeMillis() }
        },
    ) {
        val w = constraints.maxWidth
        val side = maxOf(maxWidth, maxHeight)
        Crossfade(bigCover(state.artUri), Modifier.fillMaxSize(), tween(1800), label = "chillCover") { uri ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Cover(uri, Modifier.requiredSize(side).graphicsLayer { translationX = x.value * (size.width - w).coerceAtLeast(0f) / 2f })
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.4f), 0.09f to Color.Transparent, 0.68f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))))
        AnimatedVisibility(shown, enter = fadeIn(tween(200)), exit = fadeOut(tween(900))) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.5f), 0.22f to Color.Transparent))) {
                Box(Modifier.statusBarsPadding().padding(horizontal = 24.dp)) { ModeBar(HomeMode.CHILL, Color.White, onClose, onEnd) }
            }
        }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(modeTitle(state, HomeMode.CHILL), color = Color.White, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(state.artist, color = Color.White.copy(alpha = 0.8f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Their space is kept while they're hidden, so the title doesn't move.
            Box(Modifier.size(162.dp, 54.dp)) {
                // The row's own visibility scope isn't wanted here: they only fade.
                androidx.compose.animation.AnimatedVisibility(shown, enter = fadeIn(tween(200)), exit = fadeOut(tween(900))) { ModeButtons(state.isPlaying, vm.c.playerConnection, Color.White, previous = true) }
            }
        }
    }
}

// ================================================================== Love: the words

private val WINE = Color(0xFF4A0F1F)
private val BLUSH = Color(0xFFFFDFE0)

/** The song's lyrics, large, moving line by line. A song without any shows its cover instead. */
@Composable
internal fun LoveScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val version by vm.c.lyrics.version.collectAsStateWithLifecycle()
    val song = remember(state.mediaId, state.durationMs) { vm.song(state.songId) ?: vm.nowPlayingAsSong() }
    // Which song the answer is for, whether it's in, and the lyrics.
    val found by produceState(Triple<Long?, Boolean, Lyrics?>(null, false, null), song?.id, version, (song?.durationMs ?: 0) > 0) {
        val s = song ?: return@produceState
        if (value.first != s.id) value = Triple(s.id, false, null)
        val l = vm.c.lyrics.load(s)
        // Untimed words get estimated timings, so the page can still follow along.
        val timed = if (l != null && !l.synced && s.durationMs > 0) LrcParser.estimate(l, s.durationMs) else l
        value = Triple(s.id, true, timed?.copy(lines = timed.lines.filter { it.text.isNotBlank() }))
    }
    val lyrics = found.third?.takeIf { found.first == song?.id && it.lines.isNotEmpty() }

    Column(Modifier.fillMaxSize().background(WINE).statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(horizontal = 24.dp)) { ModeBar(HomeMode.LOVE, BLUSH, onClose, onEnd) }
        Crossfade(if (found.second || lyrics != null) lyrics else null, Modifier.weight(1f).fillMaxWidth(), tween(500), label = "love") { l ->
            if (l != null) LoveLines(l, conn, state.isPlaying)
            else BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                val side = Modifier.size(minOf(maxWidth, maxHeight * 0.9f))
                if (state.artUri == null) Artwork(null, side, RoundedCornerShape(14.dp)) else Cover(bigCover(state.artUri), side.clip(RoundedCornerShape(14.dp)))
            }
        }
        Box(Modifier.padding(horizontal = 24.dp).padding(top = 14.dp)) { ModeSong(state, conn, HomeMode.LOVE, BLUSH, cover = lyrics != null) }
    }
}

@Composable
private fun LoveLines(lyrics: Lyrics, conn: com.sonora.player.playback.PlayerConnection, playing: Boolean) {
    val current by produceState(lyrics.indexAt(conn.positionMs), lyrics, playing) {
        while (true) { value = lyrics.indexAt(conn.positionMs + 150); delay(if (playing) 120 else 500) }
    }
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    // Follows the song, but leaves the page alone for a few seconds after you move it yourself.
    var movedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { if (dragged) movedAt = Long.MAX_VALUE else if (movedAt != 0L) movedAt = System.currentTimeMillis() }
    LaunchedEffect(current, movedAt) {
        if (movedAt == Long.MAX_VALUE) return@LaunchedEffect
        delay((movedAt + 4_000 - System.currentTimeMillis()).coerceAtLeast(0))
        list.animateScrollToItem(current.coerceAtLeast(0))
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().clipToBounds(), list,
            contentPadding = PaddingValues(start = 24.dp, end = 20.dp, top = maxHeight * 0.26f, bottom = maxHeight * 0.6f),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            itemsIndexed(lyrics.lines) { i, line ->
                val color by animateColorAsState(
                    if (i == current) Color.White else BLUSH.copy(alpha = if (i == current + 1) 0.55f else 0.32f), tween(350), label = "loveLine",
                )
                Text(
                    line.text, color = color, fontSize = 38.sp, lineHeight = 44.sp, letterSpacing = (-0.03).em, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().clickable(null, null, enabled = lyrics.synced && !lyrics.estimated, onClickLabel = "Play from here") {
                        conn.seekTo((line.timeMs - lyrics.offsetMs).coerceAtLeast(0)); movedAt = 0L
                    },
                )
            }
        }
    }
}

// ================================================================== Sleep: a clock and a line

private val EMBER = Color(0xFFC9793F)
private val EMBER_LOW = Color(0xFF1D0F06)

/**
 * The time on black, and one line: drag it up to choose when the music stops, and it sinks as the time runs out.
 * The screen dims itself after a few seconds; touch it to see.
 */
@Composable
internal fun SleepScreen(vm: MainViewModel, onClose: () -> Unit, onEnd: () -> Unit) {
    val state by vm.player.collectAsStateWithLifecycle()
    val conn = vm.c.playerConnection
    val haptic = LocalHapticFeedback.current
    val window = (LocalContext.current as? Activity)?.window
    val now by rememberNow(1000)
    val time = rememberTimeText()
    var touchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val awake = now - touchedAt < 8_000
    LaunchedEffect(awake) {
        window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = if (awake) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else 0.01f } }
    }
    DisposableEffect(Unit) {
        IslandHush.sleepPage = true
        onDispose { IslandHush.sleepPage = false; window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } } }
    }
    val dim by animateFloatAsState(if (awake) 1f else 0.5f, tween(1500), label = "sleepDim")
    // The clock moves a few pixels each minute, so it never burns in.
    val minute = now / 60_000
    val drift = IntOffset(((minute * 37) % 17).toInt(), ((minute * 53) % 31 - 15).toInt())

    val running = state.sleepEndsAt > now
    val leftMin = if (running) (state.sleepEndsAt - now) / 60_000f else 0f
    // While a finger is on the line, and until the player has taken the new time.
    var chosen by remember { mutableStateOf<Int?>(null) }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(held, state.sleepEndsAt) { if (!held) { if (chosen != null) delay(600); chosen = null } }
    val shownMin = chosen?.toFloat() ?: leftMin
    val latest = rememberUpdatedState(leftMin)
    val lineAt by animateFloatAsState(SleepLine.yOf(shownMin), if (held) snap() else tween(500), label = "sleepLine")
    fun set(min: Int) { conn.setSleepTimer(min); touchedAt = System.currentTimeMillis() }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); touchedAt = System.currentTimeMillis() } }
            // Anywhere on the page: no need to find the line in the dark.
            .pointerInput(Unit) {
                var from = 0f
                var by = 0f
                detectVerticalDragGestures(
                    onDragStart = { from = chosen?.toFloat() ?: latest.value; by = 0f; held = true },
                    onDragEnd = { chosen?.let(::set); held = false },
                    onDragCancel = { chosen = null; held = false },
                ) { change, dy ->
                    change.consume()
                    by += dy
                    touchedAt = System.currentTimeMillis()
                    val m = SleepLine.drag(from, by / size.height)
                    if (m != chosen) { chosen = m; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
            }
            .semantics {
                contentDescription = "Sleep timer"
                stateDescription = if (shownMin > 0) minutesText(kotlin.math.ceil(shownMin).toInt()) else "Off"
                progressBarRangeInfo = ProgressBarRangeInfo(shownMin.coerceAtMost(SleepLine.MAX_MIN.toFloat()), 0f..SleepLine.MAX_MIN.toFloat(), SleepLine.MAX_MIN / 5 - 1)
                setProgress { v -> set((v / 5f).roundToInt() * 5); true }
            }
            .graphicsLayer { alpha = dim }
            .drawBehind {
                val y = size.height * lineAt
                drawRect(EMBER_LOW, Offset(0f, y), Size(size.width, size.height - y))
                drawRect(EMBER, Offset(0f, y), Size(size.width, 2.dp.toPx()))
            },
    ) {
        val tall = maxHeight
        val h = constraints.maxHeight
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 24.dp)) {
            ModeBar(HomeMode.SLEEP, EMBER, onClose, onEnd)
            BigNumber(time(now), EMBER, FontWeight.Medium, Modifier.padding(top = 20.dp).fillMaxWidth(0.88f).height(tall * 0.18f).offset { drift })
        }
        Row(Modifier.fillMaxWidth().offset { IntOffset(0, (h * lineAt).roundToInt()) }.padding(horizontal = 24.dp).padding(top = 14.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val shown = kotlin.math.ceil(shownMin).toInt()
                Text(
                    when {
                        shown > 0 -> "Music stops at ${time(now + if (chosen != null) shown * 60_000L else state.sleepEndsAt - now)}"
                        state.sleepEndOfTrack && chosen == null -> "Music stops after this song"
                        else -> "Music keeps playing"
                    },
                    color = EMBER, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (shown > 0) "${minutesText(shown)}. Drag up or down to change it" else "Drag up to set a time",
                    color = EMBER.copy(alpha = 0.75f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (state.sleepEndOfTrack) "Keep playing" else "Stop after this song", color = EMBER, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.pressable("Sleep timer") { if (state.sleepEndOfTrack) conn.setSleepTimer(0) else conn.setSleepTimer(0, endOfTrack = true) }.padding(vertical = 10.dp),
                )
            }
        }
        Column(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(horizontal = 24.dp)) {
            ModeSong(state, conn, HomeMode.SLEEP, EMBER, cover = false)
        }
    }
}
