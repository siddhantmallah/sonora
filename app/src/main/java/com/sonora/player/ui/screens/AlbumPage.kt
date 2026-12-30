package com.sonora.player.ui.screens

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.fluid.sharedCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * A page's colours, taken from one cover: the whole page turns the cover's colour, and its text and buttons are
 * chosen to read on it (a cream cover gives a cream page with dark olive type; a red one goes fully red).
 */
@Immutable
data class Tone(
    /** The colour of the cover's bottom edge, which the cover dissolves into. */
    val top: Color,
    /** The page itself: [top], deepened where needed so type reads. */
    val bg: Color,
    val ink: Color,
    val soft: Color,
    /** The playing song, links. */
    val accent: Color,
    val dark: Boolean,
    /** The cover's bottom edge is one calm colour, so the cover can run edge to edge and melt into the page. */
    val bleed: Boolean,
    /** No cover to take colours from: this is just the app's theme, and the page stays plain. */
    val plain: Boolean = false,
)

private val toneCache = android.util.LruCache<String, Tone>(60)

/** Forgets covers' colours, for when a cover itself has changed. */
fun forgetTones() = toneCache.evictAll()

/** The page as the app's theme has it, for covers that are missing or still loading. */
@Composable
fun themeTone(): Tone {
    val c = MaterialTheme.colorScheme
    return Tone(c.background, c.background, c.onSurface, c.onSurfaceVariant, c.primary, c.background.luminance() < 0.5f, false, plain = true)
}

/** [art]'s tone; null until it has been worked out (a few milliseconds for covers on the phone or seen before). */
@Composable
fun rememberTone(art: Uri?): State<Tone?> {
    val context = LocalContext.current
    val base = themeTone()
    return produceState(art?.let { toneCache.get(it.toString()) }, art, base.bg) {
        if (art == null) { value = base; return@produceState }
        toneCache.get(art.toString())?.let { value = it; return@produceState }
        value = withContext(Dispatchers.Default) {
            val bmp = com.sonora.player.playback.Artwork.load(context, art, 160) ?: return@withContext null
            runCatching { toneOf(bmp) }.getOrNull()?.also { toneCache.put(art.toString(), it) }
        } ?: base
    }
}

private fun toneOf(bmp: android.graphics.Bitmap): Tone {
    val w = bmp.width
    val h = bmp.height
    // The bottom strip: its average colour, and how far its pixels stray from it.
    val y0 = (h * 0.87f).toInt().coerceAtMost(h - 1)
    val px = IntArray(w * (h - y0))
    bmp.getPixels(px, 0, w, 0, y0, w, h - y0)
    var r = 0L; var g = 0L; var b = 0L
    for (p in px) { r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF }
    val n = px.size.coerceAtLeast(1)
    val mr = (r / n).toInt(); val mg = (g / n).toInt(); val mb = (b / n).toInt()
    var dev = 0.0
    for (p in px) {
        val dr = ((p shr 16) and 0xFF) - mr; val dg = ((p shr 8) and 0xFF) - mg; val db = (p and 0xFF) - mb
        dev += sqrt((dr * dr + dg * dg + db * db).toDouble())
    }
    val bleed = dev / n / 441.7 < 0.085
    val palette = Palette.from(bmp).maximumColorCount(16).generate()
    val edge = Color(0xFF000000.toInt() or (mr shl 16) or (mg shl 8) or mb)
    val top = if (bleed) edge else Color(palette.dominantSwatch?.rgb ?: edge.toArgb())

    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(top.toArgb(), hsv)
    // Light covers keep a light page; everything else deepens until white type reads on it, keeping its hue.
    val light = top.luminance() > 0.6f
    var bg = top
    if (!light) {
        if (hsv[1] > 0.1f) hsv[1] = (hsv[1] * 1.15f).coerceAtMost(0.92f)
        var guard = 0
        // Nearly black, with the cover's hue still in it: the cover and the accent do the colouring.
        while (Color.hsv(hsv[0], hsv[1], hsv[2]).luminance() > 0.018f && guard++ < 80) hsv[2] *= 0.93f
        bg = Color.hsv(hsv[0], hsv[1], hsv[2])
    }
    val dark = !light
    val ink = if (dark) Color.White else Color.hsv(hsv[0], hsv[1].coerceIn(0.2f, 0.6f), 0.10f)

    val vivid = (palette.vibrantSwatch ?: palette.lightVibrantSwatch ?: palette.darkVibrantSwatch ?: palette.mutedSwatch)?.rgb
    val a = FloatArray(3)
    android.graphics.Color.colorToHSV(vivid ?: top.toArgb(), a)
    val accent = when {
        a[1] < 0.1f -> ink
        dark -> Color.hsv(a[0], a[1].coerceIn(0.28f, 0.6f), 1f)
        else -> Color.hsv(a[0], a[1].coerceAtLeast(0.5f), a[2].coerceAtMost(0.42f))
    }
    return Tone(if (bleed) top else bg, bg, ink, ink.copy(alpha = if (dark) 0.66f else 0.6f), accent, dark, bleed)
}

/**
 * Paints the page in [tone] and hands everything inside the same colours through the theme, so rows, headers, menus
 * and the status-bar scrim follow the cover without knowing about it.
 */
@Composable
fun TonedPage(tone: Tone, accentTitles: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val bg by animateColorAsState(tone.bg, tween(350), label = "toneBg")
    val ink by animateColorAsState(tone.ink, tween(350), label = "toneInk")
    val soft by animateColorAsState(tone.soft, tween(350), label = "toneSoft")
    val accent by animateColorAsState(tone.accent, tween(350), label = "toneAccent")
    val raised = lerp(bg, ink, 0.08f)
    val scheme = MaterialTheme.colorScheme.copy(
        background = bg, surface = bg, onBackground = ink, onSurface = ink, onSurfaceVariant = soft,
        primary = accent, onPrimary = bg,
        secondaryContainer = ink.copy(alpha = 0.10f).compositeOver(bg), onSecondaryContainer = ink,
        surfaceContainerLowest = bg, surfaceContainerLow = raised, surfaceContainer = raised,
        surfaceContainerHigh = lerp(bg, ink, 0.12f), surfaceContainerHighest = lerp(bg, ink, 0.16f),
        surfaceVariant = raised, outlineVariant = ink.copy(alpha = 0.14f),
    )
    ToneStatusBar(tone.dark)
    MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        // An album's track titles in the cover's accent (the playing one stays in plain ink), when the accent is a
        // colour of its own and not just the ink again.
        val titles = if (accentTitles && tone.accent != tone.ink && !tone.plain) accent else Color.Unspecified
        CompositionLocalProvider(
            LocalContentColor provides ink, com.sonora.player.ui.components.LocalTrackTitleColor provides titles,
            // Headings keep to the cover too: its accent and the ink, turn about.
            com.sonora.player.ui.components.LocalHeadingColors provides (if (tone.plain) null else listOf(ink, accent)),
        ) {
            Box(Modifier.fillMaxSize().background(bg), content = content)
        }
    }
}

/** Status-bar icons that read on a toned page; the theme's own again when the page closes. */
@Composable
private fun ToneStatusBar(dark: Boolean) {
    val view = LocalView.current
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val playerShowing = com.sonora.player.ui.components.LocalPlayerShowing.current
    fun set(light: Boolean) = (view.context as? android.app.Activity)?.window?.let { w ->
        androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = light
    }
    // Read as the page closes: the theme may have been switched since it opened (Settings).
    val darkNow by androidx.compose.runtime.rememberUpdatedState(darkTheme)
    DisposableEffect(Unit) { onDispose { set(!darkNow) } }
    LaunchedEffect(dark) {
        // Again after the page transition (the screen we came from resets the icons as it closes), and whenever the
        // open player, which owns the status bar, goes away.
        kotlinx.coroutines.coroutineScope {
            launch { repeat(4) { delay(500); if (!playerShowing.value) set(!dark) } }
            snapshotFlow { playerShowing.value }.collect { showing -> if (!showing) set(!dark) }
        }
    }
}

/** One round button in the page's own colours. */
@Composable
fun ToneCircle(icon: Int, label: String, tone: Tone, size: Dp = 52.dp, filled: Boolean = false, over: Boolean = false, onClick: () -> Unit) {
    val back = when {
        filled -> tone.ink
        // Over the cover itself: a disc of the page colour, so the icon reads whatever is behind it.
        over -> tone.bg.copy(alpha = 0.5f)
        else -> tone.ink.copy(alpha = 0.10f)
    }
    Box(
        Modifier.size(size).bounceClick(label, tone.ink, bounded = true, scaleDown = 0.9f, shape = CircleShape, onClick = onClick).background(back),
        contentAlignment = Alignment.Center,
    ) { LIcon(icon, label, tint = if (filled) tone.bg else tone.ink, size = size * 0.42f) }
}

/**
 * The head of an album or playlist page. Covers whose bottom edge is one calm colour run edge to edge and dissolve
 * into the page, with the title on the left and round buttons under it; busier covers sit as a card with the title
 * centred and a wide Play.
 */
@Composable
fun AlbumHero(
    tone: Tone,
    cover: Uri?,
    coverKey: String?,
    title: String,
    artist: String,
    meta: String,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onArtist: (() -> Unit)? = null,
    /** Saved or not, and what a tap does. */
    like: Pair<Boolean, () -> Unit>? = null,
    onDownload: (() -> Unit)? = null,
    canPlay: Boolean = true,
    fallback: Int = L.drawable.lucide_ic_disc_3,
    /** What kind of release this is and its genre, as small outlined labels under the artist ("Album", "Pop"). */
    tags: List<String> = emptyList(),
    /** The cover and title jump out of place in short bursts (see [glitch]). */
    glitch: Boolean = false,
    /** Round buttons at the top right (radio, add to playlist…). */
    topActions: @Composable RowScope.() -> Unit = {},
) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bleed = tone.bleed && cover != null
    val burst = rememberGlitch(glitch && cover != null)
    Box(Modifier.fillMaxWidth()) {
        if (bleed) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to tone.top, 0.6f to tone.top, 1f to tone.bg)))
            Artwork(
                cover,
                Modifier.fillMaxWidth().aspectRatio(1f).sharedCover(coverKey)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black, 0.62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    }
                    .glitch { burst.intValue },
                RectangleShape, fallback,
            )
        }
        Column(Modifier.fillMaxWidth()) {
            if (bleed) {
                // The words start a little before the cover ends, in the part that has already dissolved.
                Spacer(Modifier.fillMaxWidth().aspectRatio(1.07f))
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    HeroWords(tone, title, artist, meta, onArtist, TextAlign.Start, tags) { burst.intValue }
                    Spacer(Modifier.height(22.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (like != null) LikeCircle(like, title, tone)
                        if (onDownload != null) ToneCircle(L.drawable.lucide_ic_arrow_down, "Download all", tone, onClick = onDownload)
                        Spacer(Modifier.weight(1f))
                        if (canPlay) {
                            ToneCircle(L.drawable.lucide_ic_shuffle, "Shuffle", tone, onClick = onShuffle)
                            ToneCircle(L.drawable.lucide_ic_play, "Play", tone, size = 68.dp, filled = true, onClick = onPlay)
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(topInset + 62.dp))
                Artwork(
                    cover,
                    Modifier.padding(horizontal = 28.dp).fillMaxWidth().aspectRatio(1f).sharedCover(coverKey)
                        .graphicsLayer { shadowElevation = 22.dp.toPx(); shape = RoundedCornerShape(16.dp); clip = true }
                        .glitch { burst.intValue },
                    RoundedCornerShape(16.dp), fallback,
                )
                Spacer(Modifier.height(22.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    // No artwork, no labels: the genre goes back on the plain line with the year.
                    if (!tone.plain) HeroWords(tone, title, artist, meta, onArtist, TextAlign.Center, tags) { burst.intValue }
                    else HeroWords(tone, title, artist, (tags.drop(1) + meta).filter { it.isNotBlank() }.joinToString(" \u00b7 "), onArtist, TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (canPlay) {
                            ToneCircle(L.drawable.lucide_ic_shuffle, "Shuffle", tone, onClick = onShuffle)
                            Row(
                                Modifier.height(52.dp).width(176.dp)
                                    .bounceClick("Play", tone.bg, bounded = true, scaleDown = 0.95f, shape = RoundedCornerShape(50), onClick = onPlay)
                                    .background(tone.ink),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                            ) {
                                LIcon(L.drawable.lucide_ic_play, null, tint = tone.bg, size = 18.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Play", color = tone.bg, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (onDownload != null) ToneCircle(L.drawable.lucide_ic_arrow_down, "Download all", tone, onClick = onDownload)
                        else if (like != null) LikeCircle(like, title, tone)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        // Back and the page's own actions, over the cover.
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = topInset + 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToneCircle(L.drawable.lucide_ic_chevron_left, "Back", tone, size = 42.dp, over = bleed, onClick = onBack)
            Spacer(Modifier.weight(1f))
            // The card layout has one slot beside Play: when Download takes it, saving moves up here.
            if (!bleed && onDownload != null && like != null) LikeCircle(like, title, tone, 42.dp)
            topActions()
        }
    }
}

@Composable
private fun LikeCircle(like: Pair<Boolean, () -> Unit>, title: String, tone: Tone, size: Dp = 52.dp) {
    Box(
        Modifier.size(size)
            .bounceClick(if (like.first) "Remove $title from Library" else "Save $title to Library", tone.ink, bounded = true, scaleDown = 0.9f, shape = CircleShape, onClick = like.second)
            .background(tone.ink.copy(alpha = 0.10f)),
        contentAlignment = Alignment.Center,
    ) { com.sonora.player.ui.components.FavoriteHeart(like.first, size = size * 0.42f, offTint = tone.ink) }
}

@Composable
private fun HeroWords(tone: Tone, title: String, artist: String, meta: String, onArtist: (() -> Unit)?, align: TextAlign, tags: List<String> = emptyList(), burst: () -> Int = { 0 }) {
    Text(
        title, color = tone.ink, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.glitch(0.5f, burst).semantics { heading() },
        style = MaterialTheme.typography.headlineMedium.copy(
            fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp,
            fontSize = if (title.length > 28) 24.sp else 30.sp, lineHeight = if (title.length > 28) 29.sp else 35.sp,
        ),
    )
    if (artist.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
            artist, color = tone.ink, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal, fontSize = 22.sp, lineHeight = 27.sp),
            modifier = if (onArtist != null) Modifier.clickable(onClickLabel = "Go to artist", onClick = onArtist) else Modifier,
        )
    }
    if (tags.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.take(3).forEach { tag ->
                Text(
                    tag, color = tone.accent, maxLines = 1, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.border(1.dp, tone.accent.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
    if (meta.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        Text(
            meta, color = tone.soft, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
        )
    }
}

/** An album row's number, two digits wide; a dot in the margin and the accent colour while that song plays. */
@Composable
fun TrackNumber(number: Int, current: Boolean) {
    Box(Modifier.width(34.dp), contentAlignment = Alignment.CenterStart) {
        if (current) Box(Modifier.offset(x = (-11).dp).size(5.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        Text(
            if (number > 0) "%02d".format(number) else "–", maxLines = 1, softWrap = false,
            style = MaterialTheme.typography.bodyLarge,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The clock for [glitch]: 0 while everything sits still, and for a short burst every few seconds a new number each
 * frame or two (the seed that burst's slices are cut from). Stays 0 when [enabled] is off or the phone has
 * animations turned off.
 */
@Composable
fun rememberGlitch(enabled: Boolean): androidx.compose.runtime.MutableIntState {
    val seed = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(enabled) {
        seed.intValue = 0
        val moves = android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        if (!enabled || !moves) return@LaunchedEffect
        val rnd = kotlin.random.Random(System.nanoTime())
        delay(1100)
        while (true) {
            repeat(rnd.nextInt(4, 9)) { seed.intValue = rnd.nextInt(1, Int.MAX_VALUE); delay(rnd.nextLong(45, 95)) }
            seed.intValue = 0
            delay(rnd.nextLong(2800, 6400))
        }
    }
    return seed
}

/**
 * A signal glitch over whatever this draws: while [seed] isn't 0, a few thin bands of it are redrawn knocked
 * sideways, each trailing a red and a cyan ghost. Read only while drawing, so a burst never recomposes the page.
 */
fun Modifier.glitch(strength: Float = 1f, seed: () -> Int): Modifier = drawWithContent {
    drawContent()
    val s = seed()
    if (s == 0) return@drawWithContent
    val rnd = kotlin.random.Random(s)
    val content = this
    repeat(rnd.nextInt(2, 6)) {
        val h = size.height * (0.025f + rnd.nextFloat() * 0.10f)
        val y = rnd.nextFloat() * (size.height - h)
        val dx = (rnd.nextFloat() - 0.5f) * size.width * 0.18f * strength
        val split = 5.dp.toPx() * strength * if (dx < 0) -1f else 1f
        clipRect(0f, y, size.width, y + h) {
            translate(dx, 0f) { content.drawContent() }
            for ((tint, off) in listOf(Color(0xFFFF1744) to dx + split, Color(0xFF00E5FF) to dx - split)) {
                val paint = androidx.compose.ui.graphics.Paint().apply {
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint, BlendMode.Modulate)
                    blendMode = BlendMode.Screen
                    alpha = 0.34f
                }
                drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, y, size.width, y + h), paint)
                translate(off, 0f) { content.drawContent() }
                drawContext.canvas.restore()
            }
        }
    }
}

/** The sleeve's small print under an album's songs: how much music, its quality, the release date, who owns it. */
@Composable
fun AlbumFooter(songs: Int, durationMs: Long, quality: String?, released: String?, copyright: String?, barcode: String? = null) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(if (songs == 1) "1 song" else "$songs songs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
            if (durationMs > 0) Text(if (durationMs < 3_600_000) com.sonora.player.data.formatDuration(durationMs) else com.sonora.player.data.formatLongDuration(durationMs), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
        }
        val small = MaterialTheme.typography.bodySmall
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        if (quality != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LIcon(L.drawable.lucide_ic_audio_lines, null, tint = soft, size = 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(quality.uppercase(), style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.sp), color = soft)
            }
        }
        if (released != null) { Spacer(Modifier.height(8.dp)); Text(released, style = small, color = soft) }
        if (copyright != null) { Spacer(Modifier.height(4.dp)); Text(copyright, style = small, color = soft) }
        if (barcode != null) { Spacer(Modifier.height(18.dp)); Barcode(barcode, soft) }
    }
}

/** The album's barcode from MusicBrainz, once found; null until then, and when there's none. */
@Composable
fun rememberBarcode(vm: com.sonora.player.ui.MainViewModel, title: String, artist: String): String? {
    val code by androidx.compose.runtime.produceState<String?>(null, title, artist) {
        value = if (title.isBlank()) null else runCatching { vm.c.facts.barcode(title, artist) }.getOrNull()
    }
    return code
}

/** A UPC / EAN-13 barcode drawn as the bars it would have on the sleeve, its digits under it. */
@Composable
private fun Barcode(code: String, color: Color) {
    val bars = remember(code) { ean13Bars(code) } ?: return
    Column(Modifier.semantics { contentDescription = "Barcode ${code.toList().joinToString(" ")}" }) {
        Box(
            Modifier.width(152.dp).height(34.dp).drawBehind {
                val w = size.width / bars.size
                var i = 0
                // Runs of dark modules as one rectangle each, so there are no hairline seams between them.
                while (i < bars.size) {
                    if (!bars[i]) { i++; continue }
                    var j = i
                    while (j < bars.size && bars[j]) j++
                    drawRect(color, androidx.compose.ui.geometry.Offset(i * w, 0f), androidx.compose.ui.geometry.Size((j - i) * w, size.height))
                    i = j
                }
            },
        )
        Spacer(Modifier.height(4.dp))
        Text(code, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.4.sp), color = color)
    }
}

private val EAN_L = listOf("0001101", "0011001", "0010011", "0111101", "0100011", "0110001", "0101111", "0111011", "0110111", "0001011")
private val EAN_PARITY = listOf("LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG", "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL")

/** The 95 modules of an EAN-13 barcode (true = dark); a 12-digit UPC is the same code with a leading zero. Null if [code] isn't one. */
internal fun ean13Bars(code: String): BooleanArray? {
    val digits = (if (code.length == 12) "0$code" else code).takeIf { it.length == 13 && it.all(Char::isDigit) }?.map { it - '0' } ?: return null
    val out = StringBuilder("101")
    val parity = EAN_PARITY[digits[0]]
    for (i in 1..6) {
        val l = EAN_L[digits[i]]
        // The "G" set is the right-hand set read backwards; the right-hand set is "L" with its bars and gaps swapped.
        out.append(if (parity[i - 1] == 'L') l else l.map { if (it == '0') '1' else '0' }.joinToString("").reversed())
    }
    out.append("01010")
    for (i in 7..12) out.append(EAN_L[digits[i]].map { if (it == '0') '1' else '0' }.joinToString(""))
    out.append("101")
    return BooleanArray(out.length) { out[it] == '1' }
}

/**
 * [art]'s tone once it's known, or the theme's after a short wait, so a slow cover never holds the page back; null
 * while still inside that wait. The layout a page first shows is the one it keeps.
 */
@Composable
fun rememberSettledTone(art: Uri?): Tone? {
    val found by rememberTone(art)
    val base = themeTone()
    var waited by remember(art) { mutableStateOf(false) }
    val first = remember(art) { arrayOfNulls<Boolean>(1) }
    LaunchedEffect(art) { delay(280); waited = true }
    val tone = found ?: if (waited) base else return null
    val bleed = first[0] ?: tone.bleed.also { first[0] = it }
    return if (tone.bleed == bleed) tone else tone.copy(bleed = bleed, top = if (bleed) tone.top else tone.bg)
}
