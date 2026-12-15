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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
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

/** The row of modes under the greeting: flat colour cards, the one that's on stands out with a ring. */
@Composable
fun ModesRow(active: HomeMode?, onPick: (HomeMode) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(HomeMode.entries, key = { it.name }) { m ->
            val on = m == active
            val shape = RoundedCornerShape(16.dp)
            Column(
                Modifier.width(96.dp).height(112.dp).clip(shape)
                    .background(Brush.verticalGradient(m.colors.takeLast(2).reversed()))
                    .then(if (on) Modifier.border(2.5.dp, Color.White, shape) else Modifier)
                    .bounceClick(if (on) "Leave ${m.label} mode" else "${m.label} mode", bounded = true, scaleDown = 0.94f, shape = shape) { onPick(m) }
                    .semantics(mergeDescendants = true) { contentDescription = "${m.label} mode. ${m.line}"; selected = on }
                    .padding(10.dp),
            ) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on) 0.95f else 0.2f)), contentAlignment = Alignment.Center) {
                    LIcon(if (on) L.drawable.lucide_ic_x else m.icon, null, tint = if (on) m.accent else Color.White, size = 18.dp)
                }
                Spacer(Modifier.weight(1f))
                val base = remember { mutableFloatStateOf(-1f) }
                Text(
                    m.label, color = Color.White, maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black, fontSize = 24.sp, lineHeight = 24.sp, letterSpacing = (-0.8).sp),
                    onTextLayout = { base.floatValue = it.getLineBaseline(0) },
                    modifier = Modifier.bigCut(24f) { base.floatValue },
                )
            }
        }
    }
}

/** The hero's backdrop while a mode is on, drawn over the sky: each mode moves in its own way. */
@Composable
fun ModeBackdrop(mode: HomeMode, modifier: Modifier = Modifier) {
    val time by produceState(0f, mode) {
        var start = -1L
        while (true) withInfiniteAnimationFrameNanos { n -> if (start < 0) start = n; value = (n - start) / 1e9f }
    }
    val path = remember { Path() }
    Canvas(modifier.background(Brush.verticalGradient(mode.colors))) {
        val t = time
        when (mode) {
            HomeMode.GYM -> gym(t, mode)
            HomeMode.OFFICE -> office(t)
            HomeMode.TRAVEL -> road(t, path)
            HomeMode.PARTY -> party(t)
            HomeMode.CHILL -> waves(t, path, Color(0xFF9FD3F0))
            HomeMode.LOVE -> hearts(t, path)
            HomeMode.SLEEP -> sleep(t)
            HomeMode.SKY -> Unit
        }
    }
}

private fun pulse(t: Float, bpm: Float): Float {
    val ph = (t * bpm / 60f) % 1f
    return (1f - ph).let { it * it * it }
}

/** Gym: slanted bars racing past and a hard pulse at 128 BPM. */
private fun DrawScope.gym(t: Float, m: HomeMode) {
    val w = size.width; val h = size.height
    val p = pulse(t, 128f)
    drawRect(Brush.radialGradient(listOf(m.accent.copy(alpha = 0.25f + 0.35f * p), Color.Transparent), Offset(w * 0.8f, h * 0.35f), w * (0.7f + 0.1f * p)))
    rotate(-18f, Offset(w / 2, h / 2)) {
        val gap = w * 0.16f
        val shift = (t * w * 0.9f) % gap
        var x = -w + shift
        var i = 0
        while (x < w * 2) {
            val a = if (i % 3 == 0) 0.16f + 0.18f * p else 0.06f
            drawRect(Color.White.copy(alpha = a), Offset(x, -h), androidx.compose.ui.geometry.Size(gap * 0.28f, h * 3f))
            x += gap; i++
        }
    }
}

/** Office: a calm grid of dots, a slow light passing over it. */
private fun DrawScope.office(t: Float) {
    val w = size.width; val h = size.height
    val step = 22.dp.toPx()
    val lx = (t * 0.06f % 1.4f - 0.2f) * w
    var y = step
    while (y < h) {
        var x = step / 2
        while (x < w) {
            val near = (1f - abs(x - lx) / (w * 0.35f)).coerceIn(0f, 1f)
            drawCircle(Color.White.copy(alpha = 0.08f + 0.22f * near), 1.6.dp.toPx() + near * 1.2.dp.toPx(), Offset(x, y))
            x += step
        }
        y += step
    }
}

/** Travel: a road running to a sunset, its lines rushing toward you. */
private fun DrawScope.road(t: Float, path: Path) {
    val w = size.width; val h = size.height
    val hy = h * 0.52f
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFD27A), Color(0xFFF28A3B).copy(alpha = 0.3f), Color.Transparent), Offset(w * 0.5f, hy), w * 0.45f), w * 0.45f, Offset(w * 0.5f, hy))
    drawCircle(Color(0xFFFFC266), w * 0.12f, Offset(w * 0.5f, hy))
    path.reset()
    path.moveTo(w * 0.47f, hy); path.lineTo(w * 0.53f, hy); path.lineTo(w * 1.1f, h); path.lineTo(-w * 0.1f, h); path.close()
    drawRect(Color(0xFF1A0B26), Offset(0f, hy), androidx.compose.ui.geometry.Size(w, h - hy))
    drawPath(path, Color(0xFF2B1638))
    // Centre dashes: spaced in depth, sliding forward.
    for (k in 0 until 10) {
        val z = ((k + (t * 1.4f) % 1f) / 10f)
        val d = z * z
        val y0 = hy + (h - hy) * d
        val y1 = hy + (h - hy) * (z + 0.04f).let { it * it }.coerceAtMost(1f)
        drawLine(Color(0xFFFFE2A8).copy(alpha = 0.3f + 0.6f * z), Offset(w / 2, y0), Offset(w / 2, y1), strokeWidth = (1f + 7f * d) * density)
    }
    drawLine(Color(0xFFFFE2A8).copy(alpha = 0.35f), Offset(w * 0.47f, hy), Offset(-w * 0.1f, h), strokeWidth = 2f * density)
    drawLine(Color(0xFFFFE2A8).copy(alpha = 0.35f), Offset(w * 0.53f, hy), Offset(w * 1.1f, h), strokeWidth = 2f * density)
}

/** Party: sweeping coloured spotlights and glitter, on the beat. */
private fun DrawScope.party(t: Float) {
    val w = size.width; val h = size.height
    val p = pulse(t, 124f)
    val cols = listOf(Color(0xFFFF3DA8), Color(0xFF3DD6FF), Color(0xFFFFE03D), Color(0xFF8A5CFF))
    for (i in cols.indices) {
        val a = sin(t * (0.6f + i * 0.17f) + i * 1.7f) * 0.6f
        val from = Offset(w * (0.15f + i * 0.23f), -h * 0.05f)
        val len = h * 1.4f
        val to = Offset(from.x + sin(a) * len, from.y + cos(a) * len)
        drawLine(
            Brush.linearGradient(listOf(cols[i].copy(alpha = 0.55f + 0.3f * p), Color.Transparent), from, to),
            from, to, strokeWidth = w * 0.16f, blendMode = androidx.compose.ui.graphics.BlendMode.Plus,
        )
    }
    // Glitter: fixed seeds, twinkling.
    for (i in 0 until 60) {
        val sx = ((i * 7919) % 1000) / 1000f * w
        val sy = ((i * 104729) % 1000) / 1000f * h
        val tw = (sin(t * (2f + i % 5) + i) * 0.5f + 0.5f)
        drawCircle(cols[i % cols.size].copy(alpha = 0.2f + 0.7f * tw * (0.5f + 0.5f * p)), (1f + 2f * tw) * density, Offset(sx, sy))
    }
}

/** Chill: slow layered waves. */
private fun DrawScope.waves(t: Float, path: Path, c: Color) {
    val w = size.width; val h = size.height
    for (k in 0 until 4) {
        path.reset()
        val base = h * (0.5f + k * 0.12f)
        val amp = h * (0.05f - k * 0.008f)
        path.moveTo(0f, h)
        var x = 0f
        while (x <= w + 8f) {
            val y = base + sin(x / w * 2f * PI.toFloat() * (1.2f + k * 0.3f) + t * (0.35f + k * 0.1f) + k) * amp
            path.lineTo(x, y); x += 8f
        }
        path.lineTo(w, h); path.close()
        drawPath(path, c.copy(alpha = 0.08f + k * 0.05f))
    }
}

/** Love: soft hearts drifting up through a pink haze. */
private fun DrawScope.hearts(t: Float, path: Path) {
    val w = size.width; val h = size.height
    for (i in 0 until 14) {
        val speed = 0.03f + (i % 4) * 0.012f
        val y = h * (1.1f - ((t * speed + i * 0.137f) % 1.2f))
        val x = w * (((i * 0.618f) % 1f)) + sin(t * 0.8f + i) * 14f * density
        val s = (10f + (i % 5) * 7f) * density
        path.reset()
        path.moveTo(x, y + s * 0.35f)
        path.cubicTo(x - s, y - s * 0.3f, x - s * 0.45f, y - s, x, y - s * 0.45f)
        path.cubicTo(x + s * 0.45f, y - s, x + s, y - s * 0.3f, x, y + s * 0.35f)
        path.close()
        drawPath(path, Color(0xFFFFB3C7).copy(alpha = 0.12f + (i % 3) * 0.08f))
    }
}

/** Sleep: still stars, a few slowly breathing, and a moon. */
private fun DrawScope.sleep(t: Float) {
    val w = size.width; val h = size.height
    for (i in 0 until 90) {
        val sx = ((i * 7919) % 1000) / 1000f * w
        val sy = ((i * 104729) % 1000) / 1000f * h * 0.8f
        val tw = if (i % 6 == 0) sin(t * 0.7f + i) * 0.5f + 0.5f else 0.6f
        drawCircle(Color.White.copy(alpha = 0.15f + 0.6f * tw), (0.6f + (i % 3) * 0.5f) * density, Offset(sx, sy))
    }
    val c = Offset(w * 0.78f, h * 0.3f)
    val r = w * 0.09f
    drawCircle(Brush.radialGradient(listOf(Color(0x33DDE4FF), Color.Transparent), c, r * 4f), r * 4f, c)
    drawCircle(Color(0xFFE9ECFF), r, c)
    // The dark of the sky there, as a crescent's shadow.
    drawCircle(Color(0xFF080B1D), r, c + Offset(r * 0.45f, -r * 0.2f))
}
