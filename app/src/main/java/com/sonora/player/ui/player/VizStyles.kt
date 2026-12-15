package com.sonora.player.ui.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TWO_PI = (2 * PI).toFloat()

/** The song's colours, pushed toward neon so they glow on black. */
internal fun pal(colors: List<Color>, f: Float): Color {
    if (colors.isEmpty()) return neon(f)
    val x = ((f % 1f) + 1f) % 1f * colors.size
    val i = x.toInt() % colors.size
    val c = lerp(colors[i], colors[(i + 1) % colors.size], x - x.toInt())
    return lerp(lerp(c, neon(f), 0.35f), Color.White, 0.1f)
}

/** Everything Pulse, Spectrum, Galaxy and Tunnel remember between frames. */
class StyleState {
    private var seed = 7
    fun rnd(): Float { seed = seed * 1103515245 + 12345; return ((seed ushr 8) and 0xFFFF) / 65535f }
    private fun gauss(): Float {
        val u = rnd().coerceAtLeast(1e-4f); val v = rnd()
        return sqrt(-2f * ln(u)) * cos(TWO_PI * v)
    }

    // ---- Pulse
    val ringBorn = FloatArray(14) { -10f }
    val ringStr = FloatArray(14)
    val ringHue = FloatArray(14)
    private var ringNext = 0
    val spark = 360
    val pX = FloatArray(spark); val pY = FloatArray(spark)
    val pVX = FloatArray(spark); val pVY = FloatArray(spark)
    val pLife = FloatArray(spark); val pHue = FloatArray(spark)
    private var pNext = 0
    var core = 1f; var coreV = 0f

    // ---- Spectrum
    var spec = FloatArray(0); var specPeak = FloatArray(0); var specFall = FloatArray(0); var specTmp = FloatArray(0)

    // ---- Galaxy
    val gN = 2800
    val gR = FloatArray(gN); val gA = FloatArray(gN); val gMag = FloatArray(gN)
    val gCol = IntArray(gN); val gBand = IntArray(gN)
    val fieldN = 260
    val fX = FloatArray(fieldN); val fY = FloatArray(fieldN); val fMag = FloatArray(fieldN)
    var galaxyReady = false
    var gAngle = 0f
    var flare = 0f
    val arms = Array(2) { Path() }
    val dust = Array(2) { Path() }
    val buckets = Array(GALAXY_COLORS.size * 3) { FloatArray(gN * 2) }
    val bucketN = IntArray(GALAXY_COLORS.size * 3)
    val paints = Array(GALAXY_COLORS.size * 3) { k ->
        android.graphics.Paint().apply {
            isAntiAlias = true; strokeCap = android.graphics.Paint.Cap.ROUND
            val c = GALAXY_COLORS[k / 3]
            color = android.graphics.Color.argb(arrayOf(120, 190, 255)[k % 3], (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())
        }
    }

    fun initGalaxy() {
        val pitch = 1f / kotlin.math.tan(0.30f) // how tightly the arms wind
        for (i in 0 until gN) {
            val u = rnd()
            when {
                u < 0.22f -> { // The bulge: old, warm stars packed round the middle.
                    gR[i] = abs(gauss()) * 0.10f
                    gA[i] = rnd() * TWO_PI
                    gCol[i] = if (rnd() < 0.6f) 0 else 1
                    gMag[i] = 0.5f + rnd() * 0.5f
                }
                u < 0.9f -> { // Two arms on a logarithmic spiral, scattered more the further out.
                    val arm = i % 2
                    val r = (0.08f + (-ln(1f - rnd() * 0.95f)) * 0.24f).coerceAtMost(1.05f)
                    gR[i] = r
                    gA[i] = arm * PI.toFloat() + ln(r / 0.08f) * pitch + gauss() * 0.22f * (0.4f + r)
                    gCol[i] = when {
                        rnd() < 0.04f -> 4 // star-forming knots
                        r < 0.28f -> 1
                        rnd() < 0.55f -> 3
                        else -> 2
                    }
                    gMag[i] = 0.3f + rnd().pow(2f) * 0.7f
                }
                else -> { // The faint disc between the arms.
                    gR[i] = rnd().pow(0.6f)
                    gA[i] = rnd() * TWO_PI
                    gCol[i] = 2
                    gMag[i] = 0.12f + rnd() * 0.25f
                }
            }
            gBand[i] = (gR[i] * 50f).toInt().coerceIn(0, 60)
        }
        for (i in 0 until fieldN) { fX[i] = rnd(); fY[i] = rnd(); fMag[i] = rnd().pow(3f) }
        for (arm in 0..1) {
            val a = arms[arm]; val d = dust[arm]
            var r = 0.09f
            var first = true
            while (r <= 1.0f) {
                val th = arm * PI.toFloat() + ln(r / 0.08f) * pitch
                val x = r * cos(th); val y = r * sin(th)
                // Dust runs along the inside edge of each arm.
                val td = th - 0.22f
                val dx = r * cos(td); val dy = r * sin(td)
                if (first) { a.moveTo(x, y); d.moveTo(dx, dy); first = false } else { a.lineTo(x, y); d.lineTo(dx, dy) }
                r += 0.02f
            }
        }
        galaxyReady = true
    }

    // ---- Tunnel
    val tK = 44
    val tM = 40
    val tShape = Array(tK) { FloatArray(tM) }
    val tHue = FloatArray(tK)
    val tFlash = FloatArray(tK)
    /** How far we've travelled, in ring spacings; ring j sits at (head + j) spacings from the start. */
    var travel = 0f
    var tHead = 0L
    var pendingFlash = 0f
    var tFilled = false
    val ringPath = Path()
    val ribPath = Path()
    val tX = Array(2) { FloatArray(tM) }
    val tY = Array(2) { FloatArray(tM) }

    fun onBeat(style: VizStyle, e: VizEngine, down: Boolean) {
        when (style) {
            VizStyle.RINGS -> {
                val str = (0.5f + e.beatStrength * 0.5f + if (down) 0.35f else 0f).coerceAtMost(1.3f)
                ringBorn[ringNext] = e.clock; ringStr[ringNext] = str; ringHue[ringNext] = (e.beatCount % 8) / 8f
                ringNext = (ringNext + 1) % ringBorn.size
                coreV += 5f * str
                repeat(if (down) 44 else 22) {
                    val a = rnd() * TWO_PI
                    val sp = 0.35f + rnd() * 0.75f * str
                    pX[pNext] = cos(a); pY[pNext] = sin(a)
                    pVX[pNext] = cos(a) * sp; pVY[pNext] = sin(a) * sp
                    pLife[pNext] = 0.7f + rnd() * 0.3f; pHue[pNext] = rnd()
                    pNext = (pNext + 1) % spark
                }
            }
            VizStyle.TUNNEL -> pendingFlash = if (down) 1f else 0.55f
            VizStyle.GALAXY -> flare = max(flare, 0.5f + e.beatStrength * 0.5f + if (down) 0.3f else 0f)
            else -> Unit
        }
    }
}

private val GALAXY_COLORS = listOf(
    Color(0xFFFFD7A3), // warm bulge
    Color(0xFFFFF1D6), // yellow-white
    Color(0xFFDCE6FF), // white
    Color(0xFF9DBBFF), // young blue
    Color(0xFFFF8FB4), // glowing gas
)

// ---------------------------------------------------------------- Pulse

/**
 * A glass heart ringed by its own spectrum. Every beat throws a shockwave across the whole screen (a soft glow with a
 * thin, slightly split rim) and a spray of sparks; the first beat of a bar, a bigger one.
 */
internal fun DrawScope.drawPulse(e: VizEngine, st: StyleState, paths: Array<Path>, colors: List<Color>) {
    val w = size.width; val h = size.height
    val c = Offset(w * e.focusX, h * e.focusY)
    val far = hypot(max(c.x, w - c.x), max(c.y, h - c.y))
    val m = min(w, h)
    val a = pal(colors, 0f); val b = pal(colors, 0.5f)
    val dt = e.dt
    drawRect(Brush.radialGradient(listOf(a.copy(alpha = 0.10f + 0.12f * e.energy), Color.Transparent), c, far))
    if (e.down > 0.01f) drawRect(Brush.radialGradient(listOf(b.copy(alpha = 0.16f * e.down), Color.Transparent), c, far * 0.95f))

    // The heart springs out on a beat and settles.
    st.coreV += (-190f * (st.core - 1f) - 15f * st.coreV) * dt
    st.core = (st.core + st.coreV * dt).coerceIn(0.85f, 1.45f)
    val core = m * 0.13f * st.core

    // Shockwaves, oldest first.
    val life = 1.9f
    for (k in st.ringBorn.indices) {
        val age = e.clock - st.ringBorn[k]
        if (age < 0f || age > life) continue
        val t = age / life
        val str = st.ringStr[k]
        val r = core * 1.2f + (far * 1.08f - core * 1.2f) * (1f - (1f - t).pow(3f))
        val fade = (1f - t).pow(1.5f) * str.coerceAtMost(1f)
        val col = pal(colors, st.ringHue[k])
        val band = m * 0.07f * str * (1f - t * 0.6f)
        val outer = r + band
        drawCircle(
            Brush.radialGradient(
                0f to Color.Transparent, ((r - band) / outer).coerceAtLeast(0f) to Color.Transparent,
                (r / outer) to col.copy(alpha = 0.5f * fade), 1f to Color.Transparent, center = c, radius = outer,
            ),
            outer, c, blendMode = BlendMode.Plus,
        )
        val sw = (1f + 2.2f * str * (1f - t)) * density
        val split = (1.5f + 5f * str) * density * (1f - t)
        drawCircle(lerp(col, Color(0xFFFF3D7F), 0.5f).copy(alpha = 0.6f * fade), r + split, c, style = Stroke(sw), blendMode = BlendMode.Plus)
        drawCircle(lerp(col, Color(0xFF3DE1FF), 0.5f).copy(alpha = 0.6f * fade), r - split, c, style = Stroke(sw), blendMode = BlendMode.Plus)
        drawCircle(Color.White.copy(alpha = 0.8f * fade), r, c, style = Stroke(sw * 0.7f))
    }

    // Sparks: thrown out from the heart's edge, slowing, leaving short streaks.
    val drag = exp(-dt * 1.6f)
    for (i in 0 until st.spark) {
        if (st.pLife[i] <= 0f) continue
        st.pLife[i] -= dt * 1.1f
        st.pVX[i] *= drag; st.pVY[i] *= drag
        st.pX[i] += st.pVX[i] * dt * 3.2f; st.pY[i] += st.pVY[i] * dt * 3.2f
        val life01 = st.pLife[i].coerceIn(0f, 1f)
        val x = c.x + st.pX[i] * core * 1.15f
        val y = c.y + st.pY[i] * core * 1.15f
        val tail = 0.09f * m
        drawLine(
            pal(colors, st.pHue[i]).copy(alpha = life01 * 0.9f),
            Offset(x, y), Offset(x - st.pVX[i] * tail, y - st.pVY[i] * tail),
            strokeWidth = (1f + life01 * 1.6f) * density, cap = StrokeCap.Round, blendMode = BlendMode.Plus,
        )
    }

    // The heart's own spectrum, as fine ticks round it.
    val ticks = paths[0]
    ticks.reset()
    val n = 120
    for (i in 0 until n) {
        val f = i.toFloat() / n
        val g = if (f < 0.5f) f * 2f else (1f - f) * 2f
        val v = e.soft(g, 0, 56)
        val ang = f * TWO_PI - PI.toFloat() / 2 + e.spin * 0.15f
        val r0 = core * 1.14f
        val r1 = r0 + m * (0.008f + v.pow(1.25f) * 0.17f)
        ticks.moveTo(c.x + cos(ang) * r0, c.y + sin(ang) * r0)
        ticks.lineTo(c.x + cos(ang) * r1, c.y + sin(ang) * r1)
    }
    val sweep = Brush.sweepGradient(listOf(a, b, pal(colors, 0.25f), pal(colors, 0.75f), a), c)
    drawPath(ticks, sweep, alpha = 0.3f, style = Stroke(5.5f * density, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
    drawPath(ticks, sweep, style = Stroke(1.8f * density, cap = StrokeCap.Round))

    // The heart: dark glass lit from inside, a rim of colour, a highlight.
    drawCircle(Brush.radialGradient(listOf(lerp(a, Color.Black, 0.35f), Color(0xFF05060C)), c + Offset(-core * 0.3f, -core * 0.35f), core * 1.6f), core, c)
    drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to b.copy(alpha = 0.55f + 0.45f * e.hit), center = c, radius = core), core, c)
    val hl = c + Offset(-core * 0.32f, -core * 0.42f)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.45f), Color.Transparent), hl, core * 0.45f), core * 0.45f, hl)
    drawCircle(Color.White.copy(alpha = 0.35f + 0.5f * e.hit), core, c, style = Stroke(1.4f * density))
}

// ---------------------------------------------------------------- Spectrum

/**
 * Fine capsules across the whole width, mirrored up and down a bright centre line, bass in the middle: the shape of
 * the sound, smoothed so neighbours move together. Little caps hang where each bar last peaked and fall slowly.
 */
internal fun DrawScope.drawSpectrum(e: VizEngine, st: StyleState, paths: Array<Path>, colors: List<Color>) {
    val w = size.width; val h = size.height
    val cy = h * e.focusY
    val tall = min(h * e.spanY * 0.34f, w * 0.62f)
    val bw = 3.4f * density
    val gap = 2.6f * density
    var count = ((w - gap * 2) / (bw + gap)).toInt()
    if (count % 2 == 0) count--
    if (st.spec.size != count) {
        st.spec = FloatArray(count); st.specPeak = FloatArray(count); st.specFall = FloatArray(count); st.specTmp = FloatArray(count)
    }
    val x0 = (w - (count * (bw + gap) - gap)) / 2f
    val half = (count - 1) / 2f
    val up = 1f - exp(-e.dt * 38f)
    val dn = 1f - exp(-e.dt * 10f)
    for (i in 0 until count) {
        val m = abs(i - half) / half
        val fb = m.pow(0.9f) * 54f
        val lo = fb.toInt().coerceIn(0, 62)
        val v = (e.level[lo] * (1f - (fb - lo)) + e.level[lo + 1] * (fb - lo)).pow(0.85f) * (1f + 0.12f * e.hit)
        st.specTmp[i] = v
    }
    for (i in 0 until count) {
        val v = (st.specTmp[max(0, i - 1)] + 2f * st.specTmp[i] + st.specTmp[min(count - 1, i + 1)]) * 0.25f
        st.spec[i] += (v - st.spec[i]) * (if (v > st.spec[i]) up else dn)
        if (st.spec[i] >= st.specPeak[i]) { st.specPeak[i] = st.spec[i]; st.specFall[i] = 0f }
        else { st.specFall[i] += e.dt * 1.8f; st.specPeak[i] = max(st.spec[i], st.specPeak[i] - st.specFall[i] * e.dt) }
    }

    val c0 = pal(colors, 0.05f); val c1 = pal(colors, 0.35f); val c2 = pal(colors, 0.65f)
    // A haze along the line, brighter with the bass.
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, c0.copy(alpha = 0.06f + 0.14f * e.low + 0.08f * e.hit), Color.Transparent), cy - tall * 1.5f, cy + tall * 1.5f))

    val bars = paths[0]; val caps = paths[1]; val edge = paths[2]
    bars.reset(); caps.reset(); edge.reset()
    val r = CornerRadius(bw / 2f)
    var px = 0f; var py = 0f
    for (i in 0 until count) {
        val x = x0 + i * (bw + gap)
        val hh = max(bw * 0.5f, st.spec[i] * tall)
        bars.addRoundRect(RoundRect(x, cy - hh, x + bw, cy + hh, r))
        val pk = st.specPeak[i] * tall + bw * 1.6f
        if (st.specPeak[i] > 0.04f) {
            caps.addOval(androidx.compose.ui.geometry.Rect(x, cy - pk - bw, x + bw, cy - pk))
            caps.addOval(androidx.compose.ui.geometry.Rect(x, cy + pk, x + bw, cy + pk + bw))
        }
        val ex = x + bw / 2; val ey = cy - hh - 3f * density
        when (i) {
            0 -> edge.moveTo(ex, ey)
            else -> edge.quadraticTo(px, py, (px + ex) / 2, (py + ey) / 2)
        }
        px = ex; py = ey
    }
    val across = Brush.horizontalGradient(listOf(c2, c1, c0, Color.White, c0, c1, c2), x0, w - x0)
    drawPath(bars, across, alpha = 0.28f, style = Stroke(bw * 1.4f), blendMode = BlendMode.Plus)
    drawPath(bars, across)
    // Brighter toward the centre line, as if lit from it.
    drawPath(bars, Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.35f), Color.Transparent), cy - tall * 0.5f, cy + tall * 0.5f), blendMode = BlendMode.Plus)
    drawPath(caps, Color.White, alpha = 0.75f)
    drawPath(edge, Color.White.copy(alpha = 0.28f), style = Stroke(1f * density, join = StrokeJoin.Round))
    drawLine(Color.White.copy(alpha = 0.12f + 0.45f * e.hit), Offset(0f, cy), Offset(w, cy), strokeWidth = (0.8f + e.hit * 1.4f) * density, blendMode = BlendMode.Plus)
}

// ---------------------------------------------------------------- Galaxy

/**
 * A spiral galaxy seen at a slant: a warm bulge, two blue arms with dark dust lanes along their inside edge, glowing
 * knots of new stars, a few thousand stars in all, turning slowly. The music brightens the arms ring by ring (bass in
 * the middle, highs at the rim) and the core flares on the beat.
 */
internal fun DrawScope.drawGalaxy(e: VizEngine, st: StyleState, colors: List<Color>) {
    if (!st.galaxyReady) st.initGalaxy()
    val w = size.width; val h = size.height
    val c = Offset(w * e.focusX, h * e.focusY)
    val dt = e.dt
    st.gAngle += dt * (0.035f + e.energy * 0.09f + e.hit * 0.05f)
    st.flare = max(0f, st.flare - dt * 2.2f)
    val tilt = -0.48f
    val ci = 0.44f
    val S = max(w * 0.66f, h * 0.36f) * (1f + 0.012f * e.hit)
    val ct = cos(tilt); val stt = sin(tilt)

    // Deep space: faint field stars and two far nebulae in the song's colours.
    drawCircle(Brush.radialGradient(listOf(pal(colors, 0.6f).copy(alpha = 0.07f), Color.Transparent), Offset(w * 0.2f, h * 0.18f), w * 0.6f), w * 0.6f, Offset(w * 0.2f, h * 0.18f))
    drawCircle(Brush.radialGradient(listOf(pal(colors, 0.1f).copy(alpha = 0.06f), Color.Transparent), Offset(w * 0.85f, h * 0.85f), w * 0.7f), w * 0.7f, Offset(w * 0.85f, h * 0.85f))
    for (i in 0 until st.fieldN) {
        val tw = 0.6f + 0.4f * sin(e.clock * (0.8f + (i % 7) * 0.3f) + i)
        drawCircle(Color.White.copy(alpha = (0.12f + st.fMag[i] * 0.7f) * tw), (0.5f + st.fMag[i] * 1.3f) * density, Offset(st.fX[i] * w, st.fY[i] * h))
    }

    val deg = (tilt * 180f / PI).toFloat()
    val spinDeg = (st.gAngle * 180f / PI).toFloat()
    withTransform({
        translate(c.x, c.y)
        rotate(deg, Offset.Zero)
        scale(S, S * ci, Offset.Zero)
        rotate(spinDeg, Offset.Zero)
    }) {
        // The disc's diffuse light.
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xFFFFE9C8).copy(alpha = 0.55f), 0.18f to Color(0xFFFFD9A8).copy(alpha = 0.22f),
                0.55f to Color(0xFF8FAAFF).copy(alpha = 0.07f), 1f to Color.Transparent, center = Offset.Zero, radius = 1.15f,
            ),
            1.15f, Offset.Zero,
        )
        // The arms' glow, brighter with the mids.
        val armGlow = 0.05f + 0.06f * e.mid + 0.04f * e.hit
        for (p in st.arms) {
            drawPath(p, Color(0xFF9DBBFF), alpha = armGlow, style = Stroke(0.2f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
            drawPath(p, Color(0xFFDCE6FF), alpha = armGlow * 1.4f, style = Stroke(0.07f, cap = StrokeCap.Round), blendMode = BlendMode.Plus)
        }
        // Dust lanes.
        for (p in st.dust) {
            drawPath(p, Color(0xFF080503), alpha = 0.32f, style = Stroke(0.07f, cap = StrokeCap.Round))
            drawPath(p, Color(0xFF080503), alpha = 0.45f, style = Stroke(0.03f, cap = StrokeCap.Round))
        }
    }

    // Stars, sorted into colour and brightness buckets so the whole galaxy is fifteen draw calls.
    st.bucketN.fill(0)
    val ga = st.gAngle
    val grow = 1f + 0.015f * e.hit
    for (i in 0 until st.gN) {
        val r = st.gR[i] * grow
        val a = st.gA[i] + ga
        val px = r * cos(a); val py = r * sin(a) * ci
        val sx = c.x + S * (px * ct - py * stt)
        val sy = c.y + S * (px * stt + py * ct)
        if (sx < -4 || sy < -4 || sx > w + 4 || sy > h + 4) continue
        val lit = st.gMag[i] * (0.65f + 0.7f * e.level[st.gBand[i]])
        val lvl = when { lit > 0.75f -> 2; lit > 0.4f -> 1; else -> 0 }
        val b = st.gCol[i] * 3 + lvl
        val k = st.bucketN[b] * 2
        st.buckets[b][k] = sx; st.buckets[b][k + 1] = sy
        st.bucketN[b]++
    }
    drawIntoCanvas { cv ->
        for (b in st.paints.indices) {
            if (st.bucketN[b] == 0) continue
            val p = st.paints[b]
            p.strokeWidth = arrayOf(1.1f, 1.6f, 2.4f)[b % 3] * density
            cv.nativeCanvas.drawPoints(st.buckets[b], 0, st.bucketN[b] * 2, p)
        }
    }

    // The bulge: a white-hot core in warm light, flaring on the beat.
    val bulge = S * 0.2f * (1f + 0.35f * st.flare)
    drawCircle(
        Brush.radialGradient(
            0f to Color.White.copy(alpha = 0.95f), 0.12f to Color(0xFFFFF3DC).copy(alpha = 0.8f),
            0.4f to Color(0xFFFFCF8A).copy(alpha = 0.28f + 0.2f * st.flare), 1f to Color.Transparent, center = c, radius = bulge,
        ),
        bulge, c, blendMode = BlendMode.Plus,
    )
}

// ---------------------------------------------------------------- Tunnel

/**
 * Flying down a winding tube. Each ring carries the spectrum from the moment it appeared at the far end, so the
 * shape of the music comes at you; each beat lights one ring at the far end, and you watch it rush past.
 */
internal fun DrawScope.drawTube(e: VizEngine, st: StyleState, paths: Array<Path>, colors: List<Color>) {
    val w = size.width; val h = size.height
    val c = Offset(w * e.focusX, h * e.focusY)
    val f = min(w, h) * 0.62f
    val K = st.tK; val M = st.tM
    val spacing = 0.42f
    fun capture(j: Int) {
        for (k in 0 until M) {
            val g = k.toFloat() / M
            val m = if (g < 0.5f) g * 2f else (1f - g) * 2f
            st.tShape[j][k] = e.soft(m, 0, 56)
        }
        st.tHue[j] = (st.tHead * 0.035f) % 1f
        st.tFlash[j] = st.pendingFlash
        st.pendingFlash = 0f
    }
    if (!st.tFilled) { for (j in 0 until K) capture(j); st.tFilled = true }

    // Faster with the music; a kick of speed on the beat.
    st.travel += e.dt * (1.6f + e.energy * 4.5f + e.hit * 2.5f)
    while (st.travel >= 1f) {
        st.travel -= 1f
        st.tHead++
        // The nearest ring has passed: it becomes the farthest, with the sound of now.
        capture(((st.tHead + K - 1) % K).toInt())
    }
    val camZ = (st.tHead + st.travel) * spacing
    fun bend(z: Float) = Offset(sin(z * 0.22f) * 1.1f + sin(z * 0.07f) * 0.8f, cos(z * 0.17f) * 0.9f)
    val cam = bend(camZ)
    val vanish = bend(camZ + K * spacing) - cam

    // The light at the end.
    val zf = K * spacing
    val vx = c.x + vanish.x * f / zf; val vy = c.y + vanish.y * f / zf
    val glowR = min(w, h) * (0.18f + 0.06f * e.hit)
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), pal(colors, 0.3f).copy(alpha = 0.25f), Color.Transparent), Offset(vx, vy), glowR), glowR, Offset(vx, vy), blendMode = BlendMode.Plus)

    var prev = -1
    for (d in K - 1 downTo 0) {
        val j = ((st.tHead + d) % K).toInt()
        val z = (d + 1 - st.travel) * spacing
        if (z < 0.12f) continue
        val zAbs = camZ + z
        val center = bend(zAbs) - cam
        val twist = zAbs * 0.12f
        val cur = d % 2
        val xs = st.tX[cur]; val ys = st.tY[cur]
        val ring = st.ringPath
        ring.reset()
        for (k in 0 until M) {
            val ang = k * TWO_PI / M + twist
            val rr = 1f + st.tShape[j][k] * 0.55f
            xs[k] = c.x + (center.x + cos(ang) * rr) * f / z
            ys[k] = c.y + (center.y + sin(ang) * rr) * f / z
            if (k == 0) ring.moveTo(xs[k], ys[k]) else ring.lineTo(xs[k], ys[k])
        }
        ring.close()
        val fog = (1f - d.toFloat() / K).pow(1.4f)
        val nearFade = ((z - 0.12f) / 0.5f).coerceIn(0f, 1f)
        val flash = st.tFlash[j]
        val col = lerp(pal(colors, st.tHue[j] + d * 0.01f), Color.White, flash * 0.7f)
        val a = (fog * nearFade * (0.55f + 0.45f * flash + 0.25f * e.hit)).coerceIn(0f, 1f)
        val sw = ((0.5f + 1.1f / z) * (1f + flash * 1.5f)).coerceIn(0.5f, 7f) * density
        if (flash > 0.05f) drawPath(ring, col, alpha = a * 0.35f, style = Stroke(sw * 4f), blendMode = BlendMode.Plus)
        drawPath(ring, col, alpha = a, style = Stroke(sw, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
        // Long lines down the tube, joining this ring to the one behind it.
        if (prev >= 0) {
            val px = st.tX[1 - cur]; val py = st.tY[1 - cur]
            val rib = st.ribPath
            rib.reset()
            for (k in 0 until M step 4) { rib.moveTo(xs[k], ys[k]); rib.lineTo(px[k], py[k]) }
            drawPath(rib, col, alpha = a * 0.45f, style = Stroke(sw * 0.6f), blendMode = BlendMode.Plus)
        }
        prev = j
    }
}
