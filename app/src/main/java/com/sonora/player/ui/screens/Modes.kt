package com.sonora.player.ui.screens

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.foundation.layout.fillMaxWidth
import kotlin.math.max
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What you're doing right now. Picking one plays music for it and turns Home over to it: its own colours and motion
 * in the hero, its colour carried down the page, its accent on the buttons. Sky is the exception: it plays whatever
 * the sky outside is doing and leaves the real sky in place.
 */
enum class HomeMode(
    val label: String,
    val line: String,
    /** What to search for (or, without YouTube, the radio mood). Empty: worked out from the sky. */
    val query: String,
    /** The hero, top to bottom; the last colour is carried down the page. */
    val colors: List<Color>,
    val accent: Color,
    val icon: Int,
) {
    SKY("Sky", "Whatever the sky's doing", "", listOf(Color(0xFF2E6FD8), Color(0xFF7FB6F2)), Color(0xFF2E6FD8), L.drawable.lucide_ic_sun),
    GYM("Gym", "Hard and fast, no slow ones", "high energy workout gym songs", listOf(Color(0xFF14080A), Color(0xFF6E0F1C), Color(0xFFE5243B)), Color(0xFFE5243B), L.drawable.lucide_ic_dumbbell),
    OFFICE("Office", "Steady, nothing to sing along to", "focus music for work instrumental", listOf(Color(0xFF0F1B1E), Color(0xFF1F4A4E), Color(0xFF3F7F7A)), Color(0xFF2F8F86), L.drawable.lucide_ic_briefcase),
    TRAVEL("Travel", "Road songs, and Driving mode", "road trip songs", listOf(Color(0xFF241238), Color(0xFFB4235A), Color(0xFFF28A3B)), Color(0xFFE0612F), L.drawable.lucide_ic_car),
    PARTY("Party", "Loud, bright, everyone knows them", "party hits dance songs", listOf(Color(0xFF0B0420), Color(0xFF3B0F6E), Color(0xFFB8239A)), Color(0xFFB8239A), L.drawable.lucide_ic_party_popper),
    CHILL("Chill", "Slow and easy", "chill relaxing songs", listOf(Color(0xFF0D1C33), Color(0xFF1F4F7A), Color(0xFF5E9EC4)), Color(0xFF3C86B8), L.drawable.lucide_ic_coffee),
    LOVE("Love", "Soft voices, for two", "romantic love songs", listOf(Color(0xFF2A0816), Color(0xFF8A1F45), Color(0xFFE86A8E)), Color(0xFFD23C6A), L.drawable.lucide_ic_heart),
    SLEEP("Sleep", "Quiet, and getting quieter", "calm sleep music", listOf(Color(0xFF04060F), Color(0xFF0E1433), Color(0xFF1E2A5C)), Color(0xFF5A6FD8), L.drawable.lucide_ic_moon),
    ;

    /** The colour the page carries on down under the hero. */
    val floor: Color get() = colors.last()

    companion object {
        /** A mode stays on for this long after you pick it (Gym shouldn't still be on tomorrow). */
        const val LASTS_MS = 4 * 3_600_000L

        /** "GYM@1734250000000" → GYM, if it's still on. */
        fun parse(v: String, now: Long = System.currentTimeMillis()): HomeMode? {
            val name = v.substringBefore('@')
            val at = v.substringAfter('@', "").toLongOrNull() ?: return null
            if (now - at > LASTS_MS) return null
            return entries.firstOrNull { it.name == name }
        }
        fun store(m: HomeMode?): String = m?.let { "${it.name}@${System.currentTimeMillis()}" } ?: ""
    }
}

/** What to search YouTube Music's playlists for, per language, for a mode's music. */
fun modePlaylistQueries(m: HomeMode, langs: List<String>): List<String> {
    fun per(lang: String): String? = when (m) {
        HomeMode.PARTY -> when (lang) {
            "Hindi" -> "bollywood party hits"; "Punjabi" -> "punjabi party songs"; "English" -> "english pop party songs"
            "Tamil" -> "tamil kuthu party songs"; "Telugu" -> "telugu mass party songs"; "Marathi" -> "marathi dj songs"
            "Bengali" -> "bengali party songs"; "Urdu" -> "pakistani party songs"; "K-pop" -> "kpop party hits"
            "J-pop" -> "jpop upbeat hits"; "Latin" -> "reggaeton party hits"; else -> "$lang party songs"
        }
        HomeMode.GYM -> when (lang) {
            "Hindi" -> "bollywood workout"; "Punjabi" -> "punjabi gym songs"; "English" -> "english pop workout songs"
            "K-pop" -> "kpop workout"; "Latin" -> "latin workout"; else -> "$lang workout songs"
        }
        HomeMode.TRAVEL -> when (lang) {
            "Hindi" -> "bollywood road trip"; "Punjabi" -> "punjabi road trip songs"; "English" -> "english road trip songs"
            else -> "$lang road trip songs"
        }
        HomeMode.CHILL -> when (lang) {
            "Hindi" -> "bollywood chill"; "English" -> "english chill pop songs"; "Punjabi" -> "punjabi chill songs"
            else -> "$lang chill songs"
        }
        HomeMode.LOVE -> when (lang) {
            "Hindi" -> "bollywood romantic hits"; "Punjabi" -> "punjabi romantic songs"; "English" -> "love songs"
            else -> "$lang romantic songs"
        }
        // Mostly without words: the same everywhere.
        HomeMode.OFFICE, HomeMode.SLEEP, HomeMode.SKY -> null
    }
    val general = when (m) {
        HomeMode.OFFICE -> listOf("deep focus", "lofi beats to study", "instrumental focus")
        HomeMode.SLEEP -> listOf("sleep music", "calm piano for sleep", "ambient sleep")
        else -> emptyList()
    }
    return (langs.mapNotNull(::per) + general).distinct().ifEmpty { listOf(m.query) }
}

/** The row of modes under the greeting: dark glass cards in each mode's colour, the one that's on ringed in white. */
@Composable
fun ModesRow(active: HomeMode?, onPick: (HomeMode) -> Unit, modifier: Modifier = Modifier, onDj: (() -> Unit)? = null, onLeave: (() -> Unit)? = null) {
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // DJ decks (when switched on in Settings): mix by hand.
        if (onDj != null) item(key = "dj") {
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier.width(132.dp).height(128.dp).clip(shape)
                    .background(Brush.linearGradient(listOf(Color(0xFF1F4BFF), Color(0xFF0B1240)), Offset.Zero, Offset(0f, Float.POSITIVE_INFINITY)))
                    .border(1.dp, Color.White.copy(alpha = 0.2f), shape)
                    .bounceClick("Open the DJ decks", bounded = true, scaleDown = 0.95f, shape = shape, onClick = onDj)
                    .padding(12.dp),
            ) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                    LIcon(L.drawable.lucide_ic_disc_3, null, tint = Color.White, size = 15.dp)
                }
                Spacer(Modifier.weight(1f))
                Text("Decks", color = Color.White, maxLines = 1, style = MaterialTheme.typography.titleLarge.copy(fontFamily = com.sonora.player.ui.theme.EditorialSerif, fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 28.sp))
                Text("Mix by hand", color = Color.White.copy(alpha = 0.6f), maxLines = 2, minLines = 2, style = MaterialTheme.typography.labelSmall)
            }
        }
        items(HomeMode.entries, key = { it.name }) { m ->
            val on = m == active
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier.width(132.dp).height(128.dp).clip(shape)
                    .background(Brush.linearGradient(listOf(m.colors[m.colors.size - 2], m.colors.first()), Offset.Zero, Offset(0f, Float.POSITIVE_INFINITY)))
                    .border(if (on) 2.dp else 1.dp, if (on) Color.White else Color.White.copy(alpha = 0.14f), shape)
                    .bounceClick(if (on) "Open ${m.label} mode" else "${m.label} mode", bounded = true, scaleDown = 0.95f, shape = shape) { onPick(m) }
                    .semantics(mergeDescendants = true) { contentDescription = "${m.label} mode. ${m.line}"; selected = on }
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on) 0.95f else 0.12f))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                            // The cross on the mode that's on ends it; the rest of the card opens its screen.
                            .then(if (on && onLeave != null) Modifier.bounceClick("Leave ${m.label} mode", m.accent, onClick = onLeave) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) { LIcon(if (on) L.drawable.lucide_ic_x else m.icon, null, tint = if (on) m.accent else Color.White, size = 15.dp) }
                    Spacer(Modifier.weight(1f))
                    if (on) Text("ON", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    m.label, color = Color.White, maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.titleLarge.copy(fontFamily = com.sonora.player.ui.theme.EditorialSerif, fontWeight = FontWeight.Normal, fontSize = 28.sp, lineHeight = 28.sp),
                )
                Text(m.line, color = Color.White.copy(alpha = 0.6f), maxLines = 2, minLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** How each mode's photo is graded and moves: a colour cast, how dark, film grain, light leaks, motion. */
private class Grade(val cast: Color, val castAmount: Float, val dark: Float, val grain: Float, val leak: List<Color>, val pace: Float, val panX: Float = 0f, val beat: Float = 0f)

private fun gradeOf(m: HomeMode): Grade = when (m) {
    HomeMode.GYM -> Grade(Color(0xFFB0121F), 0.55f, 0.35f, 0.11f, listOf(Color(0xFFFF2D3D), Color(0xFFFF8A3D)), 1.6f, beat = 128f)
    HomeMode.OFFICE -> Grade(Color(0xFF1F5A57), 0.5f, 0.3f, 0.05f, listOf(Color(0xFF8FE3D6)), 0.35f)
    HomeMode.TRAVEL -> Grade(Color(0xFFC0582A), 0.45f, 0.25f, 0.07f, listOf(Color(0xFFFFB25C), Color(0xFFFF5E7A)), 0.6f, panX = 0.06f)
    HomeMode.PARTY -> Grade(Color(0xFF7A1FA2), 0.5f, 0.3f, 0.09f, listOf(Color(0xFFFF3DB8), Color(0xFF3DD6FF), Color(0xFFFFD23D)), 1.2f, beat = 124f)
    HomeMode.CHILL -> Grade(Color(0xFF2A5F8F), 0.5f, 0.3f, 0.06f, listOf(Color(0xFF9FD3F0)), 0.3f)
    HomeMode.LOVE -> Grade(Color(0xFFB03A62), 0.45f, 0.28f, 0.07f, listOf(Color(0xFFFFB3C7), Color(0xFFFFD9B0)), 0.35f)
    HomeMode.SLEEP -> Grade(Color(0xFF1A2560), 0.6f, 0.55f, 0.05f, listOf(Color(0xFF6F84FF)), 0.15f)
    HomeMode.SKY -> Grade(Color.Transparent, 0f, 0f, 0f, emptyList(), 0f)
}

/** A tile of film grain, made once. */
private val grainTile: androidx.compose.ui.graphics.ImageBitmap by lazy {
    val n = 160
    val px = IntArray(n * n)
    var seed = 99
    for (i in px.indices) {
        seed = seed * 1103515245 + 12345
        val v = (seed ushr 16) and 0xFF
        px[i] = android.graphics.Color.argb((v * 0.55f).toInt(), if (v > 128) 255 else 0, if (v > 128) 255 else 0, if (v > 128) 255 else 0)
    }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * The hero while a mode is on: a photo (the cover of what's playing) graded like film in the mode's colours, drifting
 * slowly, with light leaks and grain over it. Without a photo, the same grade over the mode's colours.
 */
@Composable
fun ModeBackdrop(mode: HomeMode, art: android.net.Uri?, modifier: Modifier = Modifier) {
    val g = remember(mode) { gradeOf(mode) }
    val time by produceState(0f, mode) {
        var start = -1L
        while (true) withInfiniteAnimationFrameNanos { n -> if (start < 0) start = n; value = (n - start) / 1e9f }
    }
    val grain = remember { androidx.compose.ui.graphics.ShaderBrush(androidx.compose.ui.graphics.ImageShader(grainTile, androidx.compose.ui.graphics.TileMode.Repeated, androidx.compose.ui.graphics.TileMode.Repeated)) }
    // Clipped: the photo is pushed in past its edges, and must not spill over the page under the hero.
    Box(modifier.clipToBounds().background(Brush.verticalGradient(mode.colors.reversed()))) {
        // The photo: slow push-in and drift (a pan for Travel), graded toward the mode's colour.
        if (art != null) com.sonora.player.ui.components.Artwork(
            art,
            Modifier.fillMaxSize().graphicsLayer {
                val t = time * 0.04f * (0.5f + g.pace * 0.5f)
                val push = 1.12f + 0.06f * sin(t)
                scaleX = push; scaleY = push
                translationX = size.width * (g.panX * sin(t * 0.7f) + 0.015f * cos(t * 1.3f))
                translationY = size.height * 0.015f * sin(t * 0.9f)
                alpha = 0.92f
            },
            androidx.compose.ui.graphics.RectangleShape, mode.icon,
        )
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val t = time
            if (g.castAmount > 0f) {
                drawRect(g.cast, alpha = g.castAmount, blendMode = androidx.compose.ui.graphics.BlendMode.Color)
                drawRect(Color.Black, alpha = g.dark)
            }
            // Light leaks: soft blooms of colour wandering across the frame.
            g.leak.forEachIndexed { i, c ->
                val sp = g.pace * (0.18f + i * 0.07f)
                val cx = w * (0.5f + 0.55f * sin(t * sp + i * 2.1f))
                val cy = h * (0.35f + 0.35f * cos(t * sp * 0.8f + i * 1.3f))
                val r = w * (0.55f + 0.15f * sin(t * sp * 1.7f + i))
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.32f), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy), blendMode = androidx.compose.ui.graphics.BlendMode.Screen)
            }
            // On the beat for Gym and Party: a quick lift of light, the way a club's lights catch you.
            if (g.beat > 0f) {
                val ph = (t * g.beat / 60f) % 1f
                val p = (1f - ph).let { it * it * it * it }
                drawRect(g.leak.first(), alpha = 0.08f * p, blendMode = androidx.compose.ui.graphics.BlendMode.Screen)
            }
            // Vignette, then the page colour rising from the bottom.
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)), Offset(w / 2, h * 0.42f), max(w, h) * 0.75f))
            drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.25f to Color.Transparent, 0.6f to Color.Transparent, 1f to mode.floor))
            // Film grain, jumping every couple of frames like real grain.
            if (g.grain > 0f) {
                val k = (t * 24f).toInt()
                translate(-((k * 37) % 160).toFloat(), -((k * 91) % 160).toFloat()) {
                    drawRect(grain, Offset.Zero, androidx.compose.ui.geometry.Size(w + 160f, h + 160f), alpha = g.grain, blendMode = androidx.compose.ui.graphics.BlendMode.Overlay)
                }
            }
        }
    }
}

