package com.sonora.player.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.sonora.player.ui.theme.LocalHeadingFontFamily
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

/** Whether headings are colourful and move (Settings); off, they are plain text. */
val LocalLiveHeadings = staticCompositionLocalOf { true }

/** The colours headings use where a page has its own (an album page: its cover's); null = the app's bright set. */
val LocalHeadingColors = compositionLocalOf<List<Color>?> { null }

// Neighbours differ clearly, as each word takes the next one. Deeper on light pages, so every one of them reads.
private val OnLight = listOf(0xFFE3203C, 0xFF00857A, 0xFF0A6CFF, 0xFFD25400, 0xFF7A45F0, 0xFF16853A, 0xFFD8126B, 0xFF007FA6).map(::Color)
private val OnDark = listOf(0xFFFF4B55, 0xFF00DAC3, 0xFF2E9BFF, 0xFFFF9230, 0xFF8C86FF, 0xFF30D158, 0xFFFF4F8B, 0xFF3CD3FE, 0xFFFFD60A).map(::Color)

/** For words over the sky on Home: pale enough to read on a blue afternoon and on a night alike. */
val SkyHeadingColors = listOf(0xFFFFFFFF, 0xFFFFE06B, 0xFFFFC2D3, 0xFFA6F7E3, 0xFFFFCF9E, 0xFFDCD4FF).map(::Color)

/** The weights each letter's shape is taken at; those in between are blended from the two around them. */
private val Weights = intArrayOf(200, 400, 700, 900)
private const val EM = 200f

/** A letter's outline at each of [Weights]: which strokes it's made of, their points, and how wide it is. */
private class Glyph(val kinds: List<IntArray>, val points: List<FloatArray>, val advances: FloatArray) {
    /** Draws the letter at [weight] into [out]; returns how wide it is there (both at [EM] size). */
    fun at(weight: Float, out: Path): Float {
        var i = 0
        while (i < Weights.size - 2 && weight > Weights[i + 1]) i++
        val f = ((weight - Weights[i]) / (Weights[i + 1] - Weights[i])).coerceIn(0f, 1f)
        // Two weights of a font are nearly always the same strokes with the points moved. Where they aren't, take
        // the nearer one as it is.
        val blend = kinds[i].contentEquals(kinds[i + 1]) && points[i].size == points[i + 1].size
        val a = if (blend || f < 0.5f) points[i] else points[i + 1]
        val b = if (blend) points[i + 1] else a
        val k = if (blend || f < 0.5f) kinds[i] else kinds[i + 1]
        out.rewind()
        var p = 0
        fun next(): Float { val v = a[p] + (b[p] - a[p]) * f; p++; return v }
        for (kind in k) when (kind) {
            MOVE -> out.moveTo(next(), next())
            LINE -> out.lineTo(next(), next())
            QUAD -> out.quadraticTo(next(), next(), next(), next())
            CUBIC -> out.cubicTo(next(), next(), next(), next(), next(), next())
            CLOSE -> out.close()
        }
        return width(weight)
    }

    fun width(weight: Float): Float {
        var i = 0
        while (i < Weights.size - 2 && weight > Weights[i + 1]) i++
        val f = ((weight - Weights[i]) / (Weights[i + 1] - Weights[i])).coerceIn(0f, 1f)
        return advances[i] + (advances[i + 1] - advances[i]) * f
    }

    companion object {
        const val MOVE = 0; const val LINE = 1; const val QUAD = 2; const val CUBIC = 3; const val CLOSE = 4
    }
}

/** Letters already outlined, by font; a page's headings share most of theirs. Main thread only. */
private object Glyphs {
    private val cache = object : LinkedHashMap<Pair<List<Typeface>, Char>, Glyph>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<List<Typeface>, Char>, Glyph>?) = size > 400
    }

    fun get(faces: List<Typeface>, c: Char): Glyph = cache.getOrPut(faces to c) {
        val kinds = ArrayList<IntArray>()
        val points = ArrayList<FloatArray>()
        val advances = FloatArray(faces.size)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { textSize = EM }
        val s = c.toString()
        faces.forEachIndexed { i, face ->
            paint.typeface = face
            advances[i] = paint.measureText(s)
            val path = android.graphics.Path()
            paint.getTextPath(s, 0, 1, 0f, 0f, path)
            val k = ArrayList<Int>()
            val p = ArrayList<Float>()
            for (seg in path.asComposePath()) {
                // Each stroke's points begin with where the last one ended; only its own are kept.
                val (kind, from) = when (seg.type) {
                    PathSegment.Type.Move -> Glyph.MOVE to 0
                    PathSegment.Type.Line -> Glyph.LINE to 2
                    PathSegment.Type.Quadratic -> Glyph.QUAD to 2
                    PathSegment.Type.Cubic -> Glyph.CUBIC to 2
                    PathSegment.Type.Close -> Glyph.CLOSE to seg.points.size
                    else -> continue
                }
                k += kind
                for (n in from until seg.points.size) p += seg.points[n]
            }
            kinds += k.toIntArray()
            points += p.toFloatArray()
        }
        Glyph(kinds, points, advances)
    }
}

/** One letter in place: which word it's in, where along the heading (0..1), and its line. */
private class Placed(val glyph: Glyph, val word: Int, val at: Float, val line: Int, val space: Boolean)

/** Letters drawn one at a time only suit scripts that don't join or stack theirs. */
private fun simple(text: String) = text.isNotEmpty() && text.length <= 60 && text.all { it == '\n' || it in ' '..'\u024f' || it in '\u2010'..'\u2026' }

/**
 * A heading with each word in its own bright colour. Every so often a wave runs through it: letter by letter the
 * strokes thin out and swell back, and come back in the next colour. The letters are the app's own font, blended
 * between its light and heavy cuts, so it works with any font picked in Settings.
 *
 * Only drawing reads the wave, so it never recomposes or moves anything around it. It rests between waves, while the
 * player covers the page, and always when the phone's animations are off. Scripts whose letters join, and headings
 * too long for the space, are plain text.
 */
@Composable
fun LiveHeading(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    /** How heavy it is at rest. */
    weight: Float = 800f,
    /** Seconds of rest between waves, at least. */
    rest: Float = 8f,
    /** Overrides the page's heading colours. */
    colors: List<Color>? = null,
    /** Whether the wave may run now (a tab title off to the side stays still). */
    active: () -> Boolean = { true },
) {
    if (!LocalLiveHeadings.current || !simple(text)) {
        Text(text, modifier.semantics { heading() }, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        return
    }
    val resolver = LocalFontFamilyResolver.current
    val family = LocalHeadingFontFamily.current
    // States: a downloaded font replaces the stand-in when it arrives.
    val states = remember(resolver, family) { Weights.map { resolver.resolve(family, FontWeight(it), FontStyle.Normal, FontSynthesis.None) } }
    val faces = states.map { it.value as? Typeface ?: Typeface.DEFAULT }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = colors ?: LocalHeadingColors.current ?: if (dark) OnDark else OnLight
    val start = remember(text) { (text.hashCode() and 0x7fffffff) % 8 }

    val phase = remember { mutableFloatStateOf(0f) }
    val turn = remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val covered = LocalPlayerShowing.current
    val mayRun = androidx.compose.runtime.rememberUpdatedState(active)
    LaunchedEffect(text) {
        phase.floatValue = 0f
        val speed = android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        if (speed <= 0f) return@LaunchedEffect
        val rnd = kotlin.random.Random(System.nanoTime())
        delay(rnd.nextLong(250, 900))
        while (true) {
            if (!covered.value && mayRun.value()) {
                val ms = 1100f + 45f * text.length
                val t0 = androidx.compose.runtime.withFrameNanos { it }
                var p = 0f
                while (p < 1f) {
                    p = androidx.compose.runtime.withFrameNanos { (it - t0) / 1_000_000f / ms }.coerceAtMost(1f)
                    phase.floatValue = p
                }
                // The next colour is what each letter ended the wave in.
                turn.intValue++
                phase.floatValue = 0f
            }
            delay((rest * 1000 * (1f + rnd.nextFloat() * 0.6f)).toLong())
        }
    }

    val density = LocalDensity.current
    val ink = if (style.color != Color.Unspecified) style.color else LocalContentColor.current
    val px = with(density) { style.fontSize.toPx() }
    val spacing = if (style.letterSpacing.isSp) with(density) { style.letterSpacing.toPx() } else 0f
    val lineH = if (style.lineHeight.isSp) with(density) { style.lineHeight.toPx() } else px * 1.2f
    val metrics = remember(faces) { Paint().apply { textSize = EM; typeface = faces[2] }.fontMetrics }
    val brush = remember { Path() }

    Spacer(
        modifier
            .semantics { this.text = AnnotatedString(text); heading() }
            .liveText(faces, text, px, spacing, lineH, maxLines, weight) { letters ->
                val scale = px / EM
                val base = (lineH - (metrics.descent - metrics.ascent) * scale) / 2f - metrics.ascent * scale
                val p = phase.floatValue
                val k = start + turn.intValue
                var line = 0
                var x = 0f
                for (l in letters) {
                    if (l.line != line) { line = l.line; x = 0f }
                    // Each letter's own stretch of the wave, starting later the further along it is.
                    val t = ((p - l.at * 0.5f) / 0.5f).coerceIn(0f, 1f)
                    val dip = sin(PI.toFloat() * t).let { it * it }
                    val w = weight + (Weights[0] - weight) * dip
                    if (l.space) { x += l.glyph.width(w) * scale + spacing; continue }
                    val from = palette[(k + l.word) % palette.size]
                    val to = palette[(k + 1 + l.word) % palette.size]
                    val c = lerp(from, to, ((t - 0.3f) / 0.4f).coerceIn(0f, 1f))
                    val adv = l.glyph.at(w, brush)
                    if (style.shadow != null) translate(x, base + line * lineH + px * 0.035f) { scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero) { drawPath(brush, Color.Black.copy(alpha = 0.16f)) } }
                    translate(x, base + line * lineH) { scale(scale, scale, androidx.compose.ui.geometry.Offset.Zero) { drawPath(brush, c.copy(alpha = c.alpha * ink.alpha)) } }
                    x += adv * scale + spacing
                }
            },
    )
}

/** Lays [text] out in words over at most [maxLines] lines, sized for its widest, and draws it with [draw]. */
private fun Modifier.liveText(
    faces: List<Typeface>, text: String, px: Float, spacing: Float, lineH: Float, maxLines: Int, weight: Float,
    draw: androidx.compose.ui.graphics.drawscope.DrawScope.(List<Placed>) -> Unit,
): Modifier {
    var letters: List<Placed> = emptyList()
    return this
        .drawBehind { draw(letters) }
        .layout { inner, constraints ->
            val scale = px / EM
            val room = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.MAX_VALUE
            fun width(s: String): Float { var w = 0f; for (c in s) w += Glyphs.get(faces, c).width(weight) * scale + spacing; return w }
            val space = Glyphs.get(faces, ' ')
            val out = ArrayList<Placed>()
            var x = 0f
            var line = 0
            var n = 0
            val total = text.length.coerceAtLeast(2) - 1
            var cut = false
            var widest = 0f
            // A line break in the text starts a new line; otherwise words wrap where they have to.
            val words = text.split('\n').flatMap { l -> l.split(' ').filter { it.isNotEmpty() }.mapIndexed { j, w -> w to (j == 0) } }
            words.forEachIndexed { i, (word, fresh) ->
                if (cut) return@forEachIndexed
                if (fresh && i > 0 && line < maxLines - 1) { line++; x = 0f; n++ }
                val w = width(word)
                val gap = if (x > 0f) space.width(weight) * scale + spacing else 0f
                if (x > 0f && x + gap + w > room && line < maxLines - 1) { line++; x = 0f }
                else if (x > 0f) { out += Placed(space, i, n / total.toFloat(), line, true); x += gap; n++ }
                for ((j, c) in word.withIndex()) {
                    val g = Glyphs.get(faces, c)
                    val a = g.width(weight) * scale + spacing
                    // Out of room: end in "…", taking back letters until it fits.
                    val dots = Glyphs.get(faces, '\u2026')
                    val last = line == maxLines - 1
                    val more = j < word.length - 1 || text.trimEnd().length > n + 1
                    if (last && x + a + (if (more && x + width(word.substring(j)) > room) dots.width(weight) * scale else 0f) > room) {
                        out += Placed(dots, i, 1f, line, false)
                        x += dots.width(weight) * scale
                        cut = true
                        break
                    }
                    out += Placed(g, i, (n / total.toFloat()).coerceAtMost(1f), line, false)
                    x += a; n++
                }
                widest = maxOf(widest, x)
            }
            letters = out
            val width = ceil(widest).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth.coerceAtLeast(constraints.minWidth))
            val height = ceil(lineH * (line + 1)).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
            // The empty inside has to be placed too, or none of this is ever drawn.
            val inside = inner.measure(androidx.compose.ui.unit.Constraints.fixed(width, height))
            layout(width, height) { inside.place(0, 0) }
        }
}
