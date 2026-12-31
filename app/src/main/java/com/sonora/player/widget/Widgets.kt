package com.sonora.player.widget

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import com.sonora.player.playback.Artwork
import com.sonora.player.playback.Commands
import com.sonora.player.playback.PlaybackService
import com.sonora.player.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import com.composables.icons.lucide.R as L

data class WidgetData(
    val title: String? = null,
    val artist: String? = null,
    val artUri: Uri? = null,
    val art: Bitmap? = null,
    val isPlaying: Boolean = false,
    val upNext: String? = null,
    /** The song after next, for the big widget. */
    val later: String? = null,
    val album: String? = null,
    val liked: Boolean = false,
    /** A soft gradient in the album's own colours, behind everything. */
    val backdrop: Bitmap? = null,
    val accent: Int = 0xFFEFFF1A.toInt(),
    /** The next few songs ("Title · Artist"), so a big widget can list what's coming. */
    val queue: List<String> = emptyList(),
)

/** Feeds now-playing state from the service to every widget, and survives process restarts. */
object WidgetBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(WidgetData())
    val state: StateFlow<WidgetData> = _state.asStateFlow()
    private var restored = false

    fun push(
        context: Context, title: String?, artist: String?, artUri: Uri?, isPlaying: Boolean,
        upNext: String? = null, liked: Boolean = false, later: String? = null, album: String? = null,
        queue: List<String> = emptyList(),
    ) {
        val app = context.applicationContext
        val mine = pushSeq.incrementAndGet()
        scope.launch {
            // One push at a time, and only the newest: a track change fires several pushes, and an older one whose
            // artwork loaded slowly must not land last and show the previous song (or the wrong play state).
            pushLock.withLock {
                if (mine != pushSeq.get()) return@withLock
                val prev = _state.value
                val look = if (artUri == prev.artUri && prev.art != null) Look(artUri, prev.art, prev.backdrop, prev.accent)
                // A cover that just failed (or timed out) is taken as missing for a little while, so the pushes queued
                // behind it don't each wait out the same slow load before the new song's title shows.
                else lastLook?.takeIf { it.uri == artUri && (it.art != null || android.os.SystemClock.elapsedRealtime() - it.at < FAILED_ART_REUSE_MS) }
                    ?: loadLook(app, artUri)
                if (mine != pushSeq.get()) return@withLock // a newer push came in meanwhile; it reuses the artwork
                val next = WidgetData(title, artist, artUri, look.art, isPlaying, upNext, later, album, liked, look.backdrop, look.accent, queue)
                if (next == prev) return@withLock
                _state.value = next
                saveAndUpdate(app, title, artist, artUri, upNext, queue)
            }
        }
    }

    private data class Look(
        val uri: Uri?, val art: Bitmap?, val backdrop: Bitmap?, val accent: Int,
        val at: Long = android.os.SystemClock.elapsedRealtime(),
    )

    private const val FAILED_ART_REUSE_MS = 15_000L

    private val pushLock = Mutex()
    private val pushSeq = AtomicLong()
    @Volatile private var lastLook: Look? = null

    /**
     * The cover and its colours. Loaded on the IO pool (artwork can come over the network) and given up after a
     * while, so a stalled image host can't hold the widget back or tie up the app's compute threads.
     */
    private suspend fun loadLook(app: Context, uri: Uri?): Look {
        val art = withTimeoutOrNull(ART_TIMEOUT_MS) {
            scope.async(Dispatchers.IO) { runCatching { crisp(Artwork.load(app, uri, ART_PX)) }.getOrNull() }.await()
        }
        val (backdrop, accent) = colours(art)
        return Look(uri, art, backdrop, accent).also { lastLook = it }
    }

    private const val ART_TIMEOUT_MS = 12_000L

    private suspend fun saveAndUpdate(app: Context, title: String?, artist: String?, artUri: Uri?, upNext: String?, queue: List<String>) {
        app.getSharedPreferences("widget", Context.MODE_PRIVATE).edit()
            .putString("title", title).putString("artist", artist).putString("art", artUri?.toString())
            .putString("next", upNext).putString("queue", queue.joinToString(QUEUE_SEP)).apply()
        PlayerWidget().updateAll(app)
        CoverWidget().updateAll(app)
    }

    /** What's playing, or what was when Radioly last ran: known at once, before [ensureRestored] has loaded the cover. */
    fun lastTitle(context: Context): String? =
        _state.value.title ?: context.applicationContext.getSharedPreferences("widget", Context.MODE_PRIVATE).getString("title", null)

    suspend fun ensureRestored(context: Context) {
        if (restored || _state.value.title != null) return
        restored = true
        val app = context.applicationContext
        val p = app.getSharedPreferences("widget", Context.MODE_PRIVATE)
        val uri = p.getString("art", null)?.let(Uri::parse)
        val look = loadLook(app, uri)
        pushLock.withLock {
            // The service may have pushed the live state while the cover loaded: never replace it with the saved one.
            if (_state.value.title != null) return
            _state.value = WidgetData(
                p.getString("title", null), p.getString("artist", null), uri, look.art, false, p.getString("next", null),
                backdrop = look.backdrop, accent = look.accent,
                queue = p.getString("queue", null)?.split(QUEUE_SEP)?.filter { it.isNotBlank() }.orEmpty(),
            )
        }
    }

    /** Separates the saved queue's songs (a character no title contains). */
    private const val QUEUE_SEP = "\u001F"

    /** Connects a short-lived controller to the service and runs [block] on it. */
    suspend fun control(context: Context, block: (MediaController) -> Unit) = withContext(Dispatchers.Main) {
        // A widget tap runs inside a broadcast receiver, which Android doesn't allow to bind services: connect
        // through the app's context instead.
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val controller = MediaController.Builder(app, token).buildAsync().await()
        try {
            // The service restores the last queue on start; give it a moment when cold-starting.
            var waited = 0
            while (controller.mediaItemCount == 0 && waited < 2000) { delay(100); waited += 100 }
            block(controller)
            delay(800)
        } finally {
            controller.release()
        }
    }

    /** Clear at the top, dark at the bottom: the shade under text laid over artwork (shared, tiny, scaled up). */
    val shade: Bitmap? by lazy {
        runCatching {
            Bitmap.createBitmap(8, 64, Bitmap.Config.ARGB_8888).also { bmp ->
                Canvas(bmp).drawPaint(Paint().apply {
                    shader = LinearGradient(
                        0f, 0f, 0f, 64f, intArrayOf(0x00000000, 0x1A000000, 0x9E000000.toInt(), 0xCC000000.toInt(), 0xE6000000.toInt()),
                        floatArrayOf(0f, 0.28f, 0.55f, 0.78f, 1f), Shader.TileMode.CLAMP,
                    )
                })
            }
        }.getOrNull()
    }

    // Widgets travel to the launcher in one parcel (one copy per size), so the images stay modest: 480 px artwork
    // without alpha (rounded by the widget itself) and a tiny gradient that scales up smoothly.
    private const val ART_PX = 480

    private fun crisp(b: Bitmap?): Bitmap? = b?.let {
        val s = minOf(it.width, it.height, ART_PX)
        val sq = Bitmap.createScaledBitmap(it, s, s, true)
        sq.copy(Bitmap.Config.RGB_565, false)
    }

    /** The album's deep colours as a diagonal gradient, plus a bright accent for the play button. */
    private fun colours(art: Bitmap?): Pair<Bitmap?, Int> {
        val p = art?.let { runCatching { Palette.from(it).maximumColorCount(16).generate() }.getOrNull() }
        val dark = p?.darkMutedSwatch?.rgb ?: p?.darkVibrantSwatch?.rgb ?: p?.dominantSwatch?.rgb ?: 0xFF1C2033.toInt()
        val deep = p?.darkVibrantSwatch?.rgb ?: p?.mutedSwatch?.rgb ?: dark
        val accent = p?.lightVibrantSwatch?.rgb ?: p?.vibrantSwatch?.rgb ?: 0xFFEFFF1A.toInt()
        fun darken(c: Int, f: Float) = android.graphics.Color.rgb(
            (android.graphics.Color.red(c) * f).toInt(), (android.graphics.Color.green(c) * f).toInt(), (android.graphics.Color.blue(c) * f).toInt(),
        )
        val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.RGB_565)
        Canvas(bmp).drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, 48f, 48f, darken(deep, 0.78f), darken(dark, 0.42f), Shader.TileMode.CLAMP)
        })
        return bmp to accent
    }
}

class PlayPauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        WidgetBridge.control(context) {
            if (it.isPlaying) it.pause() else {
                if (it.playbackState == Player.STATE_IDLE) it.prepare()
                it.play()
            }
        }
}

class NextAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        WidgetBridge.control(context) { it.seekToNextMediaItem() }
}

class PreviousAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        WidgetBridge.control(context) { it.seekToPrevious() }
}

class LikeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        WidgetBridge.control(context) { it.sendCustomCommand(SessionCommand(Commands.TOGGLE_FAVORITE, Bundle.EMPTY), Bundle.EMPTY) }
}

/**
 * The player widget, drawn for the size it really has on your home screen and always filling it: artwork, text and
 * buttons grow with the widget, and the bigger it gets the more it shows (the album, then more and more of what's
 * coming up). Small sizes keep just what fits, still edge to edge, with nothing cut off.
 */
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        WidgetBridge.ensureRestored(context)
        provideContent {
            val data by WidgetBridge.state.collectAsState()
            val m = metrics()
            when {
                m.h < 92f && m.w < 130f || maxOf(m.w, m.h) < 110f -> TinyLayout(data, m)
                // Short and narrow: the cover across the whole bar with the song and play on it (no room beside it).
                m.h < 100f -> if (m.w < 210f) PosterLayout(data, m) else BarLayout(data, m)
                // Narrow: very tall ones stack cover, song, queue and controls; shorter ones put it all on the cover.
                m.w < 190f -> if (m.h >= m.w * 1.6f && m.h >= 300f) TallLayout(data, m) else PosterLayout(data, m)
                m.h < 200f -> MediumLayout(data, m)
                m.h >= m.w * 1.15f -> TallLayout(data, m)
                else -> LargeLayout(data, m)
            }
        }
    }
}

/** The artwork tile: the cover edge to edge at any size, with as much on top as the size allows. */
class CoverWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        WidgetBridge.ensureRestored(context)
        provideContent {
            val data by WidgetBridge.state.collectAsState()
            val m = metrics()
            if (minOf(m.w, m.h) < 110f) TinyLayout(data, m) else PosterLayout(data, m)
        }
    }
}

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlayerWidget()
}

class CoverWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CoverWidget()
}

// ------------------------------------------------------------------ sizing

/**
 * The widget's size as you actually see it, and a converter from that to what to draw. Samsung's One UI tells the
 * widget a bigger size than it shows and then shrinks the whole thing to fit (its `hsResizeRatio`, about 0.7):
 * without undoing that, every font, button and gap ends up ~30% smaller than designed. So layouts are planned in
 * visible dp ([w], [h]) and every measurement goes through [dp] / [sp], which scale it back up.
 */
private class Metrics(val w: Float, val h: Float, private val unit: Float) {
    fun dp(v: Float) = (v * unit).dp
    fun sp(v: Float) = (v * unit).sp
    /** For the button helpers, which take whole dp. */
    fun px(v: Float) = (v * unit).toInt()
    val min get() = minOf(w, h)
}

@Composable
private fun metrics(): Metrics {
    val size = LocalSize.current
    @Suppress("DEPRECATION")
    val ratio = (LocalAppWidgetOptions.current.get("hsResizeRatio") as? Number)?.toFloat()?.takeIf { it in 0.3f..1f } ?: 1f
    return Metrics(size.width.value * ratio, size.height.value * ratio, 1f / ratio)
}

// ------------------------------------------------------------------ layouts

private val White = ColorProvider(Color.White)
private val Soft = ColorProvider(Color(0xCCFFFFFF))
private val Faint = ColorProvider(Color(0x99FFFFFF))

/** Corner radius matching the launcher's own widget corners. */
private fun Metrics.radius() = dp((min * 0.14f).coerceIn(16f, 28f))

/** Inner padding that grows a little with the widget. */
private fun Metrics.pad() = (min * 0.065f).coerceIn(8f, 18f)

/** What's coming up (the next few songs, or at least the next one or two). */
private fun upcoming(data: WidgetData): List<String> = data.queue.ifEmpty { listOfNotNull(data.upNext, data.later) }

/** The album-coloured gradient behind a widget (dark enough for white text, whatever the cover). */
@Composable
private fun Backdrop(data: WidgetData) {
    val b = data.backdrop
    if (b != null) Image(ImageProvider(b), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    else Box(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFF1C2033)))) {}
}

/** 1x1 and other tiny sizes: the cover edge to edge with a play button in the corner. */
@Composable
private fun TinyLayout(data: WidgetData, m: Metrics) {
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius()).clickable(actionStartActivity<MainActivity>())) {
        Backdrop(data)
        data.art?.let { Image(ImageProvider(it), "Album art", GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(GlanceModifier.fillMaxSize().padding(m.dp(m.min * 0.08f)), contentAlignment = Alignment.BottomEnd) {
            PlayButton(data, m.px((m.min * 0.40f).coerceIn(26f, 48f)))
        }
    }
}

/**
 * One row (2x1 to 5x1): artwork as tall as the widget, the song, and as many controls as still leave the title room
 * (play, then next, previous and like).
 */
@Composable
private fun BarLayout(data: WidgetData, m: Metrics) {
    val p = (m.h * 0.13f).coerceIn(6f, 14f)
    val art = m.h - 2 * p
    val play = (m.h * 0.52f).coerceIn(28f, 52f)
    val icon = play * 0.86f
    // Play always shows; the song's name next if there's room for it; then next, previous and like while the title
    // keeps a readable width.
    var room = m.w - 2 * p - art - p - play
    val showText = room >= 56f
    val extras = listOf("next" to icon, "prev" to icon, "like" to icon)
    val shown = mutableSetOf("play")
    if (showText) for ((k, s) in extras) { if (room - s >= 96f) { shown += k; room -= s } else break }
    val title = (m.h * 0.2f).coerceIn(12f, 18f)
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius())) {
        Backdrop(data)
        Row(GlanceModifier.fillMaxSize().padding(m.dp(p)), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(data, GlanceModifier.size(m.dp(art)).cornerRadius(m.dp(art * 0.22f)).clickable(actionStartActivity<MainActivity>()))
            Spacer(GlanceModifier.width(m.dp(p)))
            if (showText) Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                Text(data.title ?: "Radioly", maxLines = 1, style = TextStyle(color = White, fontSize = m.sp(title), fontWeight = FontWeight.Bold))
                Text(data.artist ?: "Tap play for your music", maxLines = 1, style = TextStyle(color = Soft, fontSize = m.sp(title * 0.8f)))
            } else Spacer(GlanceModifier.defaultWeight())
            if ("like" in shown && data.title != null) LikeButton(data, m.px(icon))
            if ("prev" in shown) IconAction(L.drawable.lucide_ic_skip_back, "Previous", m.px(icon), actionRunCallback<PreviousAction>())
            if ("play" in shown) PlayButton(data, m.px(play))
            if ("next" in shown) IconAction(L.drawable.lucide_ic_skip_forward, "Next", m.px(icon), actionRunCallback<NextAction>())
        }
    }
}

/**
 * Narrow and tall sizes (2x2, 2x3, 2x4) and the artwork widget: the cover edge to edge, the song over a soft shade at
 * the bottom, then controls and what's next as the height allows. Everything is sized so it always fits.
 */
@Composable
private fun PosterLayout(data: WidgetData, m: Metrics) {
    val p = m.pad()
    val fs = (m.w * 0.085f).coerceIn(12f, 22f)
    val play = (m.w * 0.27f).coerceIn(34f, 64f)
    val line = fs * 1.32f
    // Room at the bottom for text and controls, leaving the top of the cover clear.
    val room = m.h * 0.62f - 2 * p
    val full = room >= line + line * 0.8f + p * 0.6f + play
    val next = full && room >= line * 1.8f + p + play + line * 0.75f && m.h >= 240f
    val twoLines = full && m.h >= 330f
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius())) {
        Backdrop(data)
        data.art?.let { Image(ImageProvider(it), "Album art", GlanceModifier.fillMaxSize().clickable(actionStartActivity<MainActivity>()), contentScale = ContentScale.Crop) }
        WidgetBridge.shade?.let { Image(ImageProvider(it), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        Column(GlanceModifier.fillMaxSize().padding(m.dp(p))) {
            Spacer(GlanceModifier.defaultWeight())
            if (full) {
                Text(data.title ?: "Radioly", maxLines = if (twoLines) 2 else 1, style = TextStyle(color = White, fontSize = m.sp(fs), fontWeight = FontWeight.Bold))
                Text(data.artist ?: "Tap play for your music", maxLines = 1, style = TextStyle(color = Soft, fontSize = m.sp(fs * 0.78f)))
                if (next) upcoming(data).firstOrNull()?.let {
                    Text("Next · $it", maxLines = 1, modifier = GlanceModifier.padding(top = m.dp(3f)), style = TextStyle(color = Faint, fontSize = m.sp(fs * 0.66f)))
                }
                Row(GlanceModifier.fillMaxWidth().padding(top = m.dp(p * 0.6f)), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(L.drawable.lucide_ic_skip_back, "Previous", m.px(play * 0.8f), actionRunCallback<PreviousAction>())
                    Spacer(GlanceModifier.defaultWeight())
                    PlayButton(data, m.px(play))
                    Spacer(GlanceModifier.defaultWeight())
                    IconAction(L.drawable.lucide_ic_skip_forward, "Next", m.px(play * 0.8f), actionRunCallback<NextAction>())
                }
            } else {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                        Text(data.title ?: "Radioly", maxLines = 1, style = TextStyle(color = White, fontSize = m.sp(fs), fontWeight = FontWeight.Bold))
                        Text(data.artist ?: "Tap play", maxLines = 1, style = TextStyle(color = Soft, fontSize = m.sp(fs * 0.78f)))
                    }
                    Spacer(GlanceModifier.width(m.dp(6f)))
                    PlayButton(data, m.px((m.min * 0.3f).coerceIn(30f, 50f)))
                }
            }
        }
    }
}

/**
 * Medium (3x2 to 5x2): artwork as tall as the widget, and beside it the song, what's next and the controls, sized to
 * fill the height exactly.
 */
@Composable
private fun MediumLayout(data: WidgetData, m: Metrics) {
    val p = m.pad()
    val art = minOf(m.h - 2 * p, m.w * 0.42f)
    val colW = m.w - 2 * p - art - p
    val play = minOf((m.h * 0.30f).coerceIn(34f, 58f), colW / 3.2f)
    val icon = play * 0.8f
    val fs = (m.h * 0.115f).coerceIn(13f, 21f)
    val line = fs * 1.32f
    val textRoom = m.h - 2 * p - play - p * 0.5f
    val titleLines = if (textRoom >= line * 2 + line * 0.8f) 2 else 1
    val showNext = textRoom >= line * titleLines + line * 0.8f + line * 0.75f + 4f && colW >= 170f
    val showLike = data.title != null && colW >= play + 3 * icon + 40f
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius())) {
        Backdrop(data)
        Row(GlanceModifier.fillMaxSize().padding(m.dp(p)), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(data, GlanceModifier.size(m.dp(art)).cornerRadius(m.dp(art * 0.14f)).clickable(actionStartActivity<MainActivity>()))
            Spacer(GlanceModifier.width(m.dp(p)))
            Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                Column(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity<MainActivity>()), verticalAlignment = Alignment.CenterVertically) {
                    Text(data.title ?: "Radioly", maxLines = titleLines, style = TextStyle(color = White, fontSize = m.sp(fs), fontWeight = FontWeight.Bold))
                    Text(data.artist ?: "Tap play for your music", maxLines = 1, style = TextStyle(color = Soft, fontSize = m.sp(fs * 0.8f)))
                    if (showNext) upcoming(data).firstOrNull()?.let {
                        Text("Up next · $it", maxLines = 1, modifier = GlanceModifier.padding(top = m.dp(4f)), style = TextStyle(color = Faint, fontSize = m.sp(fs * 0.68f)))
                    }
                }
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (showLike) { LikeButton(data, m.px(icon)); Spacer(GlanceModifier.defaultWeight()) }
                    IconAction(L.drawable.lucide_ic_skip_back, "Previous", m.px(icon), actionRunCallback<PreviousAction>())
                    Spacer(GlanceModifier.defaultWeight())
                    PlayButton(data, m.px(play))
                    Spacer(GlanceModifier.defaultWeight())
                    IconAction(L.drawable.lucide_ic_skip_forward, "Next", m.px(icon), actionRunCallback<NextAction>())
                }
            }
        }
    }
}

/**
 * Large (3x3 and up): big artwork beside the song, artist and album, then the queue, then big controls. The queue
 * takes as many songs as fit (up to six) and its rows grow to fill the height, so there's no empty band anywhere.
 */
@Composable
private fun LargeLayout(data: WidgetData, m: Metrics) {
    val p = (m.min * 0.06f).coerceIn(12f, 20f)
    val header = 26f
    val play = (m.min * 0.2f).coerceIn(48f, 84f)
    val icon = play * 0.74f
    val gaps = 8f + 12f + 10f
    val fixed = 2 * p + header + play + gaps
    val all = upcoming(data)
    // Rows at their smallest; as many as fit beside a reasonable artwork.
    val rowMin = (m.h * 0.075f).coerceIn(32f, 44f)
    val artFloor = minOf(m.w * 0.34f, m.h * 0.28f)
    val label = 18f
    val fit = ((m.h - fixed - artFloor - label) / (rowMin + 5f)).toInt().coerceAtLeast(0)
    val n = minOf(all.size, fit, 6)
    val queueMin = if (n > 0) label + n * (rowMin + 5f) else 0f
    // The artwork takes what's left (up to almost half the width); anything beyond that makes the rows taller.
    val art = (m.h - fixed - queueMin).coerceAtMost(m.w * 0.46f).coerceAtLeast(56f)
    val spare = m.h - fixed - queueMin - art
    val rowH = if (n > 0) (rowMin + spare / n).coerceAtMost(64f) else rowMin
    val rowFs = minOf(rowH * 0.36f, m.w * 0.075f).coerceIn(11f, 17f)
    val title = (art * 0.15f).coerceIn(15f, 28f)
    val titleLines = ((art - title * 1.3f * 0.75f - (if (art >= 110f) title * 0.95f else 0f)) / (title * 1.3f)).toInt().coerceIn(1, 3)
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius())) {
        Backdrop(data)
        Column(GlanceModifier.fillMaxSize().padding(m.dp(p))) {
            Row(GlanceModifier.fillMaxWidth().height(m.dp(header)), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (data.isPlaying) "NOW PLAYING" else if (data.title != null) "PAUSED" else "SONORA",
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(color = ColorProvider(Color(data.accent)), fontSize = m.sp(12f), fontWeight = FontWeight.Bold),
                )
                if (data.title != null) LikeButton(data, m.px(header))
            }
            Row(GlanceModifier.fillMaxWidth().padding(top = m.dp(8f)), verticalAlignment = Alignment.CenterVertically) {
                ArtImage(data, GlanceModifier.size(m.dp(art)).cornerRadius(m.dp(art * 0.12f)).clickable(actionStartActivity<MainActivity>()))
                Spacer(GlanceModifier.width(m.dp(p)))
                Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                    Text(data.title ?: "Nothing playing", maxLines = titleLines, style = TextStyle(color = White, fontSize = m.sp(title), fontWeight = FontWeight.Bold))
                    Text(data.artist ?: "Tap play for your music", maxLines = 1, modifier = GlanceModifier.padding(top = m.dp(3f)), style = TextStyle(color = Soft, fontSize = m.sp(title * 0.72f)))
                    data.album?.takeIf { it != data.title && art >= 110f }?.let {
                        Text(it, maxLines = 1, modifier = GlanceModifier.padding(top = m.dp(2f)), style = TextStyle(color = Faint, fontSize = m.sp(title * 0.6f)))
                    }
                }
            }
            // The queue: label and rows as siblings with padding (a Glance column holds at most ten children).
            Column(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = m.dp(12f)), verticalAlignment = Alignment.CenterVertically) {
                if (n > 0) {
                    Text("UP NEXT", modifier = GlanceModifier.height(m.dp(label)), style = TextStyle(color = Faint, fontSize = m.sp(11f), fontWeight = FontWeight.Bold))
                    all.take(n).forEach { NextRow(it, m, rowH, rowFs) }
                }
            }
            Row(GlanceModifier.fillMaxWidth().padding(top = m.dp(10f)), verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.defaultWeight())
                IconAction(L.drawable.lucide_ic_skip_back, "Previous", m.px(icon), actionRunCallback<PreviousAction>())
                Spacer(GlanceModifier.defaultWeight())
                PlayButton(data, m.px(play))
                Spacer(GlanceModifier.defaultWeight())
                IconAction(L.drawable.lucide_ic_skip_forward, "Next", m.px(icon), actionRunCallback<NextAction>())
                Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

/**
 * Tall sizes (taller than wide, 3x4 and up): the artwork across the top as big as it can be, the song under it, then
 * the queue and the controls. Whatever height is left over makes the artwork and then the queue rows bigger.
 */
@Composable
private fun TallLayout(data: WidgetData, m: Metrics) {
    val p = (m.min * 0.06f).coerceIn(12f, 20f)
    val play = (m.w * 0.2f).coerceIn(48f, 84f)
    val icon = play * 0.74f
    val title = (m.w * 0.07f).coerceIn(15f, 26f)
    val textH = title * 1.32f + title * 0.75f * 1.32f + 4f
    val base = 2 * p + 26f + 8f + 10f + textH + 12f + play + 10f
    val artMax = m.w - 2 * p
    val all = upcoming(data)
    val rowMin = (m.h * 0.06f).coerceIn(32f, 44f)
    val label = 18f
    fun queueH(n: Int) = if (n > 0) label + n * (rowMin + 5f) else 0f
    // Room for the artwork with up to two songs of queue under it, then as many more songs as still fit.
    var art = (m.h - base - queueH(minOf(all.size, 2))).coerceIn(56f, artMax)
    val n = minOf(all.size, 6, ((m.h - base - art - label) / (rowMin + 5f)).toInt().coerceAtLeast(0))
    var spare = m.h - base - art - queueH(n)
    // Leftover height: first a bigger cover, then taller rows.
    val grow = minOf(spare, artMax - art).coerceAtLeast(0f)
    art += grow; spare -= grow
    val rowH = if (n > 0) (rowMin + spare / n).coerceAtMost(54f) else rowMin
    val rowFs = minOf(rowH * 0.36f, m.w * 0.075f).coerceIn(11f, 17f)
    Box(GlanceModifier.fillMaxSize().cornerRadius(m.radius())) {
        Backdrop(data)
        Column(GlanceModifier.fillMaxSize().padding(m.dp(p)), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(GlanceModifier.fillMaxWidth().height(m.dp(26f)), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (data.isPlaying) "NOW PLAYING" else if (data.title != null) "PAUSED" else "SONORA",
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(color = ColorProvider(Color(data.accent)), fontSize = m.sp(12f), fontWeight = FontWeight.Bold),
                )
                if (data.title != null) LikeButton(data, m.px(26f))
            }
            Box(GlanceModifier.fillMaxWidth().padding(top = m.dp(8f)), contentAlignment = Alignment.Center) {
                ArtImage(data, GlanceModifier.size(m.dp(art)).cornerRadius(m.dp(art * 0.08f)).clickable(actionStartActivity<MainActivity>()))
            }
            Column(GlanceModifier.fillMaxWidth().padding(top = m.dp(10f)).clickable(actionStartActivity<MainActivity>())) {
                Text(data.title ?: "Nothing playing", maxLines = 1, style = TextStyle(color = White, fontSize = m.sp(title), fontWeight = FontWeight.Bold))
                Text(data.artist ?: "Tap play for your music", maxLines = 1, modifier = GlanceModifier.padding(top = m.dp(2f)), style = TextStyle(color = Soft, fontSize = m.sp(title * 0.75f)))
            }
            Column(GlanceModifier.fillMaxWidth().defaultWeight().padding(top = m.dp(12f)), verticalAlignment = Alignment.CenterVertically) {
                if (n > 0) {
                    Text("UP NEXT", modifier = GlanceModifier.height(m.dp(label)), style = TextStyle(color = Faint, fontSize = m.sp(11f), fontWeight = FontWeight.Bold))
                    all.take(n).forEach { NextRow(it, m, rowH, rowFs) }
                }
            }
            Row(GlanceModifier.fillMaxWidth().padding(top = m.dp(10f)), verticalAlignment = Alignment.CenterVertically) {
                Spacer(GlanceModifier.defaultWeight())
                IconAction(L.drawable.lucide_ic_skip_back, "Previous", m.px(icon), actionRunCallback<PreviousAction>())
                Spacer(GlanceModifier.defaultWeight())
                PlayButton(data, m.px(play))
                Spacer(GlanceModifier.defaultWeight())
                IconAction(L.drawable.lucide_ic_skip_forward, "Next", m.px(icon), actionRunCallback<NextAction>())
                Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun NextRow(text: String, m: Metrics, height: Float, fs: Float) {
    Box(GlanceModifier.fillMaxWidth().padding(top = m.dp(5f))) {
        Row(
            GlanceModifier.fillMaxWidth().height(m.dp(height)).cornerRadius(m.dp((height * 0.32f).coerceAtMost(14f)))
                .background(ColorProvider(Color(0x1FFFFFFF))).padding(horizontal = m.dp(10f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The note icon only where the width can spare it.
            if (m.w >= 200f) {
                Image(ImageProvider(L.drawable.lucide_ic_music), null, GlanceModifier.size(m.dp(fs * 1.05f)), colorFilter = ColorFilter.tint(Faint))
                Spacer(GlanceModifier.width(m.dp(8f)))
            }
            Text(text, maxLines = 1, style = TextStyle(color = Soft, fontSize = m.sp(fs)))
        }
    }
}

@Composable
private fun ArtImage(data: WidgetData, modifier: GlanceModifier) {
    val art = data.art
    if (art != null) {
        Image(ImageProvider(art), contentDescription = "Album art", modifier = modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(ColorProvider(Color(0x26FFFFFF))), contentAlignment = Alignment.Center) {
            Image(
                ImageProvider(L.drawable.lucide_ic_music), contentDescription = null, modifier = GlanceModifier.size(24.dp),
                colorFilter = ColorFilter.tint(White),
            )
        }
    }
}

/** A solid circle in the album's bright colour (Radioly's volt when there's no cover), black icon on top. */
@Composable
private fun PlayButton(data: WidgetData, size: Int) {
    Box(
        GlanceModifier.size(size.dp).cornerRadius((size / 2).dp).background(ColorProvider(Color(data.accent)))
            .clickable(actionRunCallback<PlayPauseAction>()),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(if (data.isPlaying) L.drawable.lucide_ic_pause else L.drawable.lucide_ic_play),
            contentDescription = if (data.isPlaying) "Pause" else "Play",
            modifier = GlanceModifier.size((size * 0.44f).dp),
            colorFilter = ColorFilter.tint(ColorProvider(Color.Black)),
        )
    }
}

@Composable
private fun LikeButton(data: WidgetData, size: Int) = IconAction(
    L.drawable.lucide_ic_heart, if (data.liked) "Unlike" else "Like", size, actionRunCallback<LikeAction>(),
    tint = if (data.liked) Color(0xFFFF2D55) else Color(0xB3FFFFFF),
)

@Composable
private fun IconAction(res: Int, desc: String, size: Int, action: androidx.glance.action.Action, tint: Color = Color.White) {
    Box(GlanceModifier.size(size.dp).cornerRadius((size / 2).dp).clickable(action), contentAlignment = Alignment.Center) {
        Image(
            ImageProvider(res), contentDescription = desc, modifier = GlanceModifier.size((size * 0.5f).dp),
            colorFilter = ColorFilter.tint(ColorProvider(tint)),
        )
    }
}
