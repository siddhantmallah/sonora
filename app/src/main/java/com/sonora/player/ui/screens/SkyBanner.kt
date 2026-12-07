package com.sonora.player.ui.screens

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.sonora.player.ui.fluid.gooPiece
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.player.R
import com.sonora.player.data.Sky
import com.sonora.player.data.Weather
import com.sonora.player.data.aqiLabel
import com.sonora.player.ui.components.Artwork
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import com.composables.icons.lucide.R as L

// ------------------------------------------------------------------ astronomy (good enough for a banner)

private const val DAY = 86_400_000L
private const val SYNODIC = 29.530588853
/** A known new moon: 2000-01-06 18:14 UTC. */
private const val NEW_MOON_EPOCH = 947_182_440_000L

/** The moon right now: age in days, illuminated fraction, and how far it lags the sun (rise/set offset). */
private class MoonState(now: Long) {
    val age = (((now - NEW_MOON_EPOCH) / DAY.toDouble()) % SYNODIC + SYNODIC) % SYNODIC
    val elongation = 2 * PI * age / SYNODIC
    val illumination = (1 - cos(elongation)) / 2
    val phase = when {
        age < 1.0 || age > 28.5 -> "New moon"
        age < 6.4 -> "Waxing crescent"
        age < 8.4 -> "First quarter"
        age < 13.8 -> "Waxing gibbous"
        age < 15.8 -> "Full moon"
        age < 21.1 -> "Waning gibbous"
        age < 23.1 -> "Last quarter"
        else -> "Waning crescent"
    }
    /** The moon rises and sets about this much later than the sun. */
    val lagMs = (age / SYNODIC * DAY).toLong()
}

internal fun todayAt(h: Int, m: Int) = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0)
}.timeInMillis

/** Progress 0..1 across today's (or the adjacent day's) [rise, set] window, or null when below the horizon. */
private fun arcProgress(now: Long, rise: Long, set: Long): Float? {
    for (k in -1..1) {
        val r = rise + k * DAY
        val s = set + k * DAY
        if (now in r..s) return ((now - r).toFloat() / (s - r)).coerceIn(0f, 1f)
    }
    return null
}

/** Sun altitude as a fraction of 90° (negative below the horizon), with a peak of ~55°. */
internal fun sunAltitude(now: Long, rise: Long, set: Long): Pair<Float, Float> {
    arcProgress(now, rise, set)?.let { p -> return p to (sin(PI * p).toFloat() * 0.62f) }
    // Below the horizon: how long since sunset / until sunrise, ~ -18° (end of twilight) after 80 min.
    val sinceSet = listOf(now - set, now - (set - DAY)).filter { it >= 0 }.minOrNull() ?: 0L
    val toRise = listOf(rise - now, rise + DAY - now).filter { it >= 0 }.minOrNull() ?: 0L
    val nearest = minOf(sinceSet, toRise)
    val p = if (sinceSet < toRise) 1f + nearest / DAY.toFloat() else -nearest / DAY.toFloat()
    return p to -(nearest / 60_000f / 80f * 0.2f).coerceAtMost(1f)
}

// ------------------------------------------------------------------ the sky shader

/**
 * A photographic sky driven by the real weather: zenith→horizon light from the real sun altitude (blue day, golden
 * hour, blue hour, night), the actual cloud cover (Open-Meteo, %) as lit, volumetric-looking clouds that drift with
 * the real wind and squash towards the horizon in perspective, overcast skies that turn grey with the sun only a
 * bright patch behind them, haze from the air quality and visibility (the brown-white band over a polluted city),
 * thin high cirrus on fair days, stars, and the Moon rendered from NASA's LRO colour map, lit for its actual phase.
 */
private const val SKY_SHADER = """
uniform float2 res;
uniform float2 sun;
uniform float sunAlt;
uniform float2 moon;
uniform float moonR;
uniform float3 moonL;
uniform float t;
uniform float cloud;
uniform float haze;
uniform float wind;
uniform float2 texSize;
uniform shader moonTex;

float hash(float2 p) { p = fract(p * float2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
// Value noise on a lattice that repeats every 289 cells. Hashing the raw cell number breaks down once clouds have
// drifted far (big coordinates lose precision and the noise turns into blocks and streaks), so the cell is wrapped
// first: the hash always sees small numbers, however long the sky has been moving.
float cell(float2 i) { return hash(mod(i, 289.0)); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = fract(p);
    float a = cell(i); float b = cell(i + float2(1, 0)); float c = cell(i + float2(0, 1)); float d = cell(i + float2(1, 1));
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
float fbm(float2 p) {
    float v = 0.0; float a = 0.5;
    for (int i = 0; i < 4; i++) { v += a * noise(p); p = p * 2.03 + float2(17.1, 9.2); a *= 0.5; }
    return v;
}
float fbm3(float2 p) {
    float v = 0.0; float a = 0.5;
    for (int i = 0; i < 3; i++) { v += a * noise(p); p = p * 2.03 + float2(17.1, 9.2); a *= 0.5; }
    return v;
}
float fbm2(float2 p) { return 0.5 * noise(p) + 0.25 * noise(p * 2.03 + float2(17.1, 9.2)); }

half4 main(float2 fc) {
    float2 uv = fc / res;
    float h = 1.0 - uv.y;
    float hh = clamp(h, 0.0, 1.0);
    float day = smoothstep(-0.10, 0.12, sunAlt);
    float low = (1.0 - smoothstep(0.0, 0.30, abs(sunAlt - 0.02))) * smoothstep(-0.14, -0.02, sunAlt);
    float blue = (1.0 - smoothstep(-0.02, 0.06, sunAlt)) * smoothstep(-0.24, -0.08, sunAlt);

    // Clear-sky light in three bands.
    float3 zen = mix(float3(0.006, 0.010, 0.030), float3(0.10, 0.30, 0.68), day);
    float3 mid = mix(float3(0.016, 0.028, 0.072), float3(0.30, 0.55, 0.86), day);
    float3 hor = mix(float3(0.060, 0.070, 0.115), float3(0.72, 0.83, 0.94), day);
    zen = mix(zen, float3(0.13, 0.15, 0.36), low * 0.65);
    mid = mix(mid, float3(0.55, 0.38, 0.55), low * 0.70);
    hor = mix(hor, mix(float3(0.36, 0.14, 0.30), float3(1.00, 0.58, 0.30), day), low * 0.85);
    zen = mix(zen, float3(0.035, 0.06, 0.20), blue * 0.7);
    mid = mix(mid, float3(0.09, 0.15, 0.38), blue * 0.7);
    float3 col = mix(hor, mid, smoothstep(0.0, 0.42, hh));
    col = mix(col, zen, smoothstep(0.30, 1.0, hh));
    float side = exp(-abs(uv.x - sun.x / res.x) * 2.6);
    col += float3(1.0, 0.45, 0.18) * pow(1.0 - hh, 3.0) * side * low * 0.55;

    // Overcast: the whole sky goes a flat, slightly blue grey (darker under heavy cloud).
    float over = smoothstep(0.45, 1.0, cloud);
    float lum = dot(col, float3(0.299, 0.587, 0.114));
    float3 greyDay = mix(float3(0.64, 0.67, 0.72), float3(0.46, 0.49, 0.54), smoothstep(0.85, 1.0, cloud));
    float3 grey = mix(float3(0.045, 0.05, 0.065), greyDay, day);
    grey = mix(grey, float3(0.62, 0.50, 0.50), low * 0.45);
    col = mix(col, mix(float3(lum), grey, 0.7), over * 0.85);

    // Haze (pollution, humidity, dust): a pale band at the horizon, thinning upwards, and dulled colour overall.
    float3 hazeCol = mix(float3(0.14, 0.11, 0.10), float3(0.76, 0.72, 0.65), day);
    hazeCol = mix(hazeCol, float3(0.96, 0.66, 0.42), low * 0.6);
    col = mix(col, hazeCol, haze * (0.12 + 0.70 * pow(1.0 - hh, 1.8)));

    // The sun: how much direct light gets through the cloud and haze.
    float d = distance(fc, sun) / res.y;
    float3 sunCol = mix(float3(1.0, 0.55, 0.25), float3(1.0, 0.98, 0.93), smoothstep(0.0, 0.35, sunAlt));
    float vis = smoothstep(-0.12, 0.0, sunAlt);
    float clear = (1.0 - smoothstep(0.25, 0.92, cloud) * 0.94) * (1.0 - haze * 0.45);
    col += sunCol * exp(-d * mix(2.8, 5.5, day)) * 0.28 * vis * clear;
    col += sunCol * exp(-d * 16.0) * 0.55 * vis * clear;
    float disc = (1.0 - smoothstep(0.026, 0.034, d)) * smoothstep(-0.03, 0.01, sunAlt);
    col = mix(col, float3(1.0, 0.99, 0.95), disc * clear);
    // Behind thick cloud the sun is just a brighter, softer patch.
    col += float3(1.0, 0.97, 0.92) * exp(-d * 3.2) * 0.16 * vis * (1.0 - clear) * day;

    // Clouds on a sky plane: further away (lower down) they shrink and flatten.
    float aspect = res.x / res.y;
    float z = 1.0 / (hh + 0.20);
    float2 cp = float2((uv.x - 0.5) * aspect * z * 0.9 + t * wind, z * 1.25);
    float2 q = float2(fbm2(cp * 1.1 + float2(0.0, t * 0.002)), fbm2(cp * 1.1 + float2(5.2, 1.3))) * 1.33;
    float c = fbm(cp * 1.5 + q * 0.85);
    float thresh = mix(0.66, 0.30, cloud);
    float dens = smoothstep(thresh, thresh + 0.26, c) * smoothstep(0.02, 0.18, hh);
    // Light from the sun's side: a point is in shadow where the cloud between it and the sun is thicker.
    float2 toSun = normalize(sun / res - uv + float2(0.0001, 0.0001));
    float c2 = fbm2(cp * 1.5 + q * 0.85 + toSun * 0.10) * 1.33;
    float shade = clamp(0.62 - (c2 - c) * 5.0, 0.0, 1.0);
    float3 lit = mix(float3(0.10, 0.11, 0.14), float3(1.0, 0.99, 0.97), day);
    lit = mix(lit, float3(1.0, 0.72, 0.52), low * 0.7);
    lit *= 1.0 - over * 0.25;
    float3 dark = mix(float3(0.035, 0.04, 0.055), float3(0.56, 0.59, 0.66), day) * (1.0 - over * 0.30);
    dark = mix(dark, float3(0.42, 0.30, 0.38), low * 0.5);
    float3 cloudCol = mix(dark, lit, shade);
    // Thin edges near the sun light up (silver lining).
    cloudCol += sunCol * exp(-d * 6.0) * (1.0 - dens) * 0.7 * vis * clear;
    cloudCol = mix(cloudCol, hazeCol, haze * 0.35 * (1.0 - hh));

    // High, thin cirrus streaks on fair days.
    if (hh > 0.35 && over < 0.95 && day > 0.0) {
        float ci = fbm3(float2(uv.x * aspect * 0.9 + t * wind * 0.4, uv.y * 7.0) * float2(1.0, 0.35) + float2(3.1, 0.0));
        float cirrus = smoothstep(0.52, 0.80, ci) * (0.30 - 0.30 * over) * smoothstep(0.35, 0.95, hh);
        col = mix(col, lit, cirrus * day);
    }

    // Stars.
    float night = 1.0 - smoothstep(-0.20, -0.03, sunAlt);
    if (night > 0.0) {
        float scale = res.y / 140.0;
        float2 g = fc / (3.2 * scale);
        float2 starCell = floor(g);
        float r = hash(starCell);
        if (r > 0.965) {
            float2 sp = starCell + float2(hash(starCell + 7.1), hash(starCell + 3.3));
            float dd = length(g - sp) * 3.2;
            float b = pow(hash(starCell + 11.0), 4.0) * 0.9 + 0.1;
            float tw = 0.75 + 0.25 * sin(t * (1.5 + r * 3.0) + r * 40.0);
            col += float3(0.9, 0.93, 1.0) * b * tw * exp(-dd * dd * 1.6) * night * smoothstep(0.08, 0.35, h)
                * (1.0 - dens) * (1.0 - over) * (1.0 - haze * 0.7);
        }
    }

    // Moon.
    if (moonR > 0.0) {
        float2 p = (fc - moon) / moonR;
        float rr = dot(p, p);
        float lightAmt = clamp(moonL.z * 0.5 + 0.5, 0.0, 1.0);
        col += float3(0.55, 0.62, 0.78) * exp(-sqrt(rr) * 1.8) * 0.10 * lightAmt * (1.0 - day * 0.8) * (1.0 - over);
        if (rr < 1.0) {
            float zz = sqrt(1.0 - rr);
            float3 n = float3(p.x, -p.y, zz);
            float lon = atan(n.x, n.z);
            float lat = asin(clamp(n.y, -1.0, 1.0));
            float2 tuv = float2(0.5 + lon / 6.2831853, 0.5 - lat / 3.1415926) * texSize;
            float3 alb = moonTex.eval(tuv).rgb;
            float l2 = dot(alb, float3(0.299, 0.587, 0.114));
            alb = pow(mix(float3(l2), alb, 0.3), float3(1.9));
            float ndl = dot(n, moonL);
            float litM = smoothstep(-0.04, 0.10, ndl);
            float3 shaded = alb * (1.30 * litM * (0.78 + 0.22 * clamp(ndl, 0.0, 1.0))) + alb * 0.035;
            float edge = 1.0 - smoothstep(0.965, 1.0, sqrt(rr));
            float3 nightMoon = mix(col, shaded, edge * (1.0 - over * 0.9));
            float3 dayMoon = col + alb * litM * 0.45 * edge * (1.0 - over);
            col = mix(nightMoon, dayMoon, day);
        }
    }

    col = mix(col, cloudCol, dens * 0.94);
    col *= 0.86 + 0.14 * smoothstep(0.0, 0.55, h);
    col = clamp(col, 0.0, 1.0);
    col += (hash(fc + fract(t)) + hash(fc * 1.37 + 7.1) - 1.0) * (1.6 / 255.0);
    return half4(half3(col), 1.0);
}
"""

/** Where the sun sits inside a banner of size [w]×[h] (same mapping as the shader). */
private fun sunPoint(w: Float, h: Float, p: Float, alt: Float) =
    androidx.compose.ui.geometry.Offset(w * (0.08f + 0.84f * p.coerceIn(-0.2f, 1.2f)), h * 0.88f - alt * h * 1.15f)

/**
 * One steady clock for the whole sky (clouds, stars and the sun's breathing), ticking at ~60 fps. A single even
 * beat looks smoother than separate timers running at different rates. Stands still while the player covers the
 * screen, and carries on from there after.
 */
@Composable
private fun rememberSkyClock(fast: Boolean): androidx.compose.runtime.State<Float> {
    // Rests while the player is open or sliding over it (the sky barely moves; the slide gets the whole frame).
    val covered = com.sonora.player.ui.components.LocalPlayerShowing.current
    // Home stays built beside Search in the tabs pager: off-screen there, the sky doesn't need to move either.
    val tabActive = com.sonora.player.ui.fluid.LocalTabActive.current
    val time = remember { mutableFloatStateOf(0f) }
    // Clouds drift a pixel or two a second, so 15 updates a second look the same as 60 and cost a quarter.
    val step = if (fast) 15_000_000L else 66_000_000L
    LaunchedEffect(covered, step, tabActive) {
        if (!tabActive) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { covered.value }.collectLatest { hidden ->
            if (hidden) return@collectLatest
            var last = 0L
            while (true) {
                androidx.compose.runtime.withFrameNanos { now ->
                    if (last == 0L) last = now
                    if (now - last >= step) {
                        time.floatValue += ((now - last) / 1e9f).coerceAtMost(0.1f)
                        last = now
                    }
                }
            }
        }
    }
    return time
}

@RequiresApi(33)
@Composable
private fun RealSky(now: Long, rise: Long, set: Long, weather: Weather?, time: androidx.compose.runtime.State<Float>, modifier: Modifier) {
    val context = LocalContext.current
    // Compiling the shader and decoding the moon photo take tens of milliseconds, so they're done once per app run
    // and reused; coming back to Home no longer stalls a frame on them.
    val shader = remember { SkyAssets.shader(context) }
    val moonTex = SkyAssets.moonSize
    val moonState = remember(now / 600_000) { MoonState(now) }
    val (sunP, sunAlt) = remember(now / 60_000, rise, set) { sunAltitude(now, rise, set) }
    val moonP = remember(now / 60_000, rise, set) { arcProgress(now, rise + moonState.lagMs, set + moonState.lagMs) }
    val cloud = weather?.cloudFraction ?: 0.04f
    val haze = weather?.hazeFraction ?: 0f
    // Clouds drift with the real wind (and always a little, as they do).
    val wind = remember(weather?.windKmh, weather?.windFromDeg) {
        val w = weather ?: return@remember 0.004f
        val toward = Math.toRadians(w.windFromDeg + 180.0)
        val push = sin(toward).toFloat()
        (if (push >= 0f) 1f else -1f) * (0.004f + (kotlin.math.abs(push) * (w.windKmh / 40.0)).toFloat().coerceAtMost(1f) * 0.02f)
    }

    val showing = com.sonora.player.ui.components.LocalPlayerShowing.current
    val still = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val skyLayer = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.graphics.layer.GraphicsLayer?>(null) }
    // The moment the player starts to cover Home, the current sky is captured once (on the GPU) for the slide.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { showing.value }.collect { on ->
            still.value = if (on) runCatching { skyLayer.value?.toImageBitmap() }.getOrNull() else null
        }
    }

    // The sky is soft light and gradients, so it's rendered at half resolution into an offscreen layer and scaled
    // up: a quarter of the pixels for the shader to work out each frame, and it looks the same.
    // The small layer gets a few spare pixels on every side (clipped off), so the scaled-up edges never show a
    // seam where the smoothing blends with the empty space outside the layer.
    Box(modifier.clipToBounds()) {
    androidx.compose.foundation.layout.Spacer(
        Modifier.layout { m, c ->
            val k = 1f / SKY_SCALE
            val p = m.measure(
                androidx.compose.ui.unit.Constraints.fixed(
                    (c.maxWidth * SKY_SCALE).toInt() + 2 * SKY_BLEED, (c.maxHeight * SKY_SCALE).toInt() + 2 * SKY_BLEED,
                ),
            )
            layout(c.maxWidth, c.maxHeight) { p.place((-SKY_BLEED * k).toInt(), (-SKY_BLEED * k).toInt()) }
        }.graphicsLayer {
            scaleX = 1f / SKY_SCALE; scaleY = 1f / SKY_SCALE
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
        }.drawWithCache {
            // Sky coordinates start SKY_BLEED pixels into the layer.
            val w = size.width - 2 * SKY_BLEED
            val h = size.height - 2 * SKY_BLEED
            val horizon = h * 0.88f
            fun x(p: Float) = w * (0.08f + 0.84f * p)
            // Altitude fraction (of 90°) -> height above the horizon.
            fun y(alt: Float) = horizon - alt * h * 1.15f
            val brush = ShaderBrush(shader)
            val live = obtainGraphicsLayer()
            onDrawBehind {
                // While the player is open or sliding over Home, show a still photo of the sky (a plain image, almost
                // free to draw) instead of running the cloud shader again for every frame of the slide.
                val photo = still.value
                if (photo != null && showing.value) {
                    drawImage(photo)
                    return@onDrawBehind
                }
                shader.setFloatUniform("res", w, h)
                shader.setFloatUniform("sun", x(sunP.coerceIn(-0.2f, 1.2f)), y(sunAlt))
                shader.setFloatUniform("sunAlt", sunAlt)
                if (moonP != null) {
                    // Real arc, but kept in the clear band between the greeting and the weather line.
                    val mAlt = (sin(PI * moonP).toFloat() * 0.58f).coerceAtLeast(0.36f)
                    shader.setFloatUniform("moon", x(moonP).coerceIn(w * 0.30f, w * 0.90f), y(mAlt).coerceAtLeast(h * 0.26f))
                    shader.setFloatUniform("moonR", 22.dp.toPx() * SKY_SCALE)
                } else {
                    shader.setFloatUniform("moon", -999f, -999f)
                    shader.setFloatUniform("moonR", 0f)
                }
                val e = moonState.elongation
                shader.setFloatUniform("moonL", sin(e).toFloat(), 0f, -cos(e).toFloat())
                val t = time.value
                shader.setFloatUniform("t", t)
                shader.setFloatUniform("cloud", cloud)
                shader.setFloatUniform("haze", haze)
                shader.setFloatUniform("wind", wind)
                shader.setFloatUniform("texSize", moonTex[0], moonTex[1])
                live.record {
                    translate(SKY_BLEED.toFloat(), SKY_BLEED.toFloat()) {
                        drawRect(brush, topLeft = androidx.compose.ui.geometry.Offset(-SKY_BLEED.toFloat(), -SKY_BLEED.toFloat()), size = this@onDrawBehind.size)
                    }
                }
                drawLayer(live)
                skyLayer.value = live
            }
        },
    )
    }
}

/** The sky shader with the moon texture bound, built once and shared (only one Home sky is on screen at a time). */
@RequiresApi(33)
private object SkyAssets {
    private var cached: RuntimeShader? = null
    var moonSize = floatArrayOf(1f, 1f)
        private set

    @Synchronized
    fun shader(context: android.content.Context): RuntimeShader = cached ?: RuntimeShader(SKY_SHADER).also { sh ->
        val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.moon_lroc, BitmapFactory.Options().apply { inSampleSize = 2 })
        sh.setInputShader("moonTex", BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP))
        moonSize = floatArrayOf(bmp.width.toFloat(), bmp.height.toFloat())
        cached = sh
    }

    /** Warm up off the main thread at app start, so even the first Home doesn't wait. */
    fun preload(context: android.content.Context) { runCatching { shader(context) } }
}

/** Height of the sky hero below the status bar. */
val SKY_HERO_HEIGHT = 284.dp

/** The hero sideways (phones held sideways, open foldables): one row of glass under the greeting. */
val SKY_HERO_HEIGHT_WIDE = 176.dp

/** The colour the sky settles into at its bottom: the page carries it on from there. */
fun skyFloor(now: Long, weather: Weather?): Color = skyWash(now, weather)

/**
 * The sky carried on below the hero: from its base colour down to the page, lightening over a long stretch (mixed in
 * Oklab so it stays clean, never grey or brown), with the tiles floating on top. [top] is where the hero ends.
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSkyCarry(top: Float, floor: Color, page: Color) {
    val len = 560.dp.toPx()
    if (top + len < 0f) return
    fun mix(f: Float) = androidx.compose.ui.graphics.lerp(floor, page, f)
    drawRect(
        Brush.verticalGradient(
            0.00f to floor, 0.10f to mix(0.22f), 0.22f to mix(0.48f), 0.36f to mix(0.72f),
            0.52f to mix(0.88f), 0.72f to mix(0.97f), 1.00f to page,
            startY = top, endY = top + len,
        ),
        topLeft = androidx.compose.ui.geometry.Offset(0f, top - 1f),
        size = androidx.compose.ui.geometry.Size(size.width, len + 1f),
    )
}

/** Builds the sky ahead of time (call from a background thread). */
fun preloadSky(context: android.content.Context) { if (Build.VERSION.SDK_INT >= 33) SkyAssets.preload(context) }

/** Resolution the sky is rendered at (then scaled up to fill the banner). */
private const val SKY_SCALE = 0.5f
private const val SKY_BLEED = 3

/** Older Android: a calm photographic-style gradient for the time of day. */
@Composable
private fun SimpleSky(now: Long, rise: Long, set: Long, modifier: Modifier) {
    val (_, alt) = sunAltitude(now, rise, set)
    val day = ((alt + 0.1f) / 0.22f).coerceIn(0f, 1f)
    val top = androidx.compose.ui.graphics.lerp(Color(0xFF02040C), Color(0xFF1A4FB8), day)
    val bottom = androidx.compose.ui.graphics.lerp(Color(0xFF0A1226), Color(0xFF8DBCEB), day)
    Box(modifier.background(Brush.verticalGradient(listOf(top, bottom))))
}

// ------------------------------------------------------------------ banner

private enum class Phase(val greeting: String, val emoji: String) {
    NIGHT("Good night", "🌙"), DAWN("Good morning", "🌅"), MORNING("Good morning", "☀️"),
    AFTERNOON("Good afternoon", "😎"), DUSK("Good evening", "🌇"), EVENING("Good evening", "✨"),
}

@Composable
fun SkyBanner(
    weather: Weather?,
    firstName: String?,
    avatar: String?,
    hasLocation: Boolean,
    onAvatar: () -> Unit,
    onEnableWeather: () -> Unit,
    /** Plays music matched to the sky right now: (label, search query). */
    onSkyMix: (String, String) -> Unit = { _, _ -> },
    /** Round glass shortcuts beside Sky Mix: your liked songs, and Driving mode (null hides it). */
    onLiked: (() -> Unit)? = null,
    onDrive: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val realNow by produceState(System.currentTimeMillis()) {
        while (true) { delay(20_000); value = System.currentTimeMillis() }
    }
    // Long-press previews the sky later in the day (+3 h per press, back to now after a full day).
    var previewSteps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val now = realNow + previewSteps * 3 * 3_600_000L
    val rise = weather?.sunrise ?: todayAt(6, 30)
    val set = weather?.sunset ?: todayAt(18, 15)
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val (_, alt) = sunAltitude(now, rise, set)
    val phase = when {
        alt < -0.05f -> if (hour in 0..4 || hour >= 22) Phase.NIGHT else Phase.EVENING
        now < rise + 60 * 60_000L && now >= rise - 40 * 60_000L -> Phase.DAWN
        now > set - 50 * 60_000L -> Phase.DUSK
        hour < 12 -> Phase.MORNING
        else -> Phase.AFTERNOON
    }
    val moon = remember(now / 600_000) { MoonState(now) }
    val isNight = alt < -0.03f
    val precip = weather?.kind.let { it == Sky.RAIN || it == Sky.DRIZZLE || it == Sky.STORM || it == Sky.SNOW }
    val skyTime = rememberSkyClock(fast = precip)
    val (sunP, _) = remember(now / 60_000, rise, set) { sunAltitude(now, rise, set) }
    val cloud = weather?.cloudFraction ?: 0.04f
    // How strongly the sky lights up the page: full sun at midday, golden at sunset, a faint cool glow at night.
    val sunStrength = (alt / 0.25f).coerceIn(0f, 1f) * (1f - ((cloud - 0.2f) / 0.7f).coerceIn(0f, 1f) * 0.95f) *
        (1f - (weather?.hazeFraction ?: 0f) * 0.5f)
    val goldness = (1f - (alt / 0.22f)).coerceIn(0f, 1f)
    val lightColor = androidx.compose.ui.graphics.lerp(Color(0xFFFFF4DA), Color(0xFFFFB066), goldness)

    // Sky Mix: what this sky sounds like.
    val part = when (phase) {
        Phase.DAWN, Phase.MORNING -> "morning"
        Phase.AFTERNOON -> "afternoon"
        Phase.DUSK -> "sunset"
        Phase.EVENING -> "evening"
        Phase.NIGHT -> "night"
    }
    val skyLabel = when (weather?.kind) {
        Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> "Rainy $part"
        Sky.CLOUDY, Sky.FOG -> "Cloudy $part"
        Sky.SNOW -> "Snowy $part"
        Sky.PARTLY -> if (isNight) "Cloudy night" else if ((weather.cloudFraction) >= 0.6f) "Cloudy $part" else "Bright $part"
        else -> if (isNight) (if (moon.illumination > 0.9) "Full-moon night" else "Starry night") else "Clear $part"
    }
    val skyQuery = when (weather?.kind) {
        Sky.RAIN, Sky.DRIZZLE, Sky.STORM -> "rainy day songs"
        Sky.CLOUDY, Sky.FOG -> "mellow cloudy day songs"
        Sky.SNOW -> "cozy winter songs"
        else -> when (phase) {
            Phase.DAWN, Phase.MORNING -> "fresh morning songs"
            Phase.AFTERNOON -> "feel good afternoon songs"
            Phase.DUSK -> "sunset golden hour songs"
            Phase.EVENING -> "evening chill songs"
            Phase.NIGHT -> "late night songs"
        }
    }
    val topInset = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val pageColor = MaterialTheme.colorScheme.background
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

    Box(
        modifier.fillMaxWidth().height(topInset + if (wide) SKY_HERO_HEIGHT_WIDE else SKY_HERO_HEIGHT)
            .drawWithContent {
                drawContent()
                if (Build.VERSION.SDK_INT < 33) return@drawWithContent
                if (sunStrength > 0.02f) {
                    val c = sunPoint(size.width, size.height, sunP, alt)
                    val reach = size.width * 1.55f
                    // Sunlight washing over the page under the banner: a warm glow that breathes with the sun.
                    val warm = androidx.compose.ui.graphics.lerp(Color(0xFFFFC46B), Color(0xFFFF8A3D), goldness)
                    drawCircle(
                        Brush.radialGradient(
                            listOf(warm.copy(alpha = 0.22f * sunStrength), warm.copy(alpha = 0.08f * sunStrength), Color.Transparent),
                            center = c, radius = reach,
                        ),
                        radius = reach, center = c,
                    )
                } else if (isNight) {
                    // Moonlight: a faint cool glow below the banner. It fades in from nothing (no hard top edge) and out again.
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Transparent, 0.35f to Color(0x1A8FB4FF), 1f to Color.Transparent,
                            startY = size.height * 0.5f, endY = size.height * 2.2f,
                        ),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, size.height * 0.5f),
                        size = androidx.compose.ui.geometry.Size(size.width, size.height * 1.7f),
                        blendMode = androidx.compose.ui.graphics.BlendMode.Screen,
                    )
                }
            }
            .pointerInput(Unit) { detectTapGestures(onLongPress = { previewSteps = (previewSteps + 1) % 8 }) },
    ) {
        if (Build.VERSION.SDK_INT >= 33) RealSky(now, rise, set, weather, skyTime, Modifier.fillMaxSize())
        else SimpleSky(now, rise, set, Modifier.fillMaxSize())
        // The weather that's actually happening outside.
        val dayPart = when (phase) {
            Phase.DAWN -> DayPart.DAWN
            Phase.MORNING, Phase.AFTERNOON -> DayPart.DAY
            Phase.DUSK -> DayPart.DUSK
            Phase.EVENING -> if (now < set + 75 * 60_000L) DayPart.DUSK else DayPart.NIGHT
            Phase.NIGHT -> DayPart.NIGHT
        }
        // The sky only changes ~60 times a second; asking for 60 Hz here (scrolling still asks for more) gives
        // each frame the full 16 ms instead of racing a 120 Hz deadline it doesn't need.
        SkyLife(weather, dayPart, skyTime, Modifier.fillMaxSize().preferredFrameRate(60f))
        // The sky doesn't end here: its last stretch settles into its own base colour, which the page then carries on
        // down behind the tiles (see skyFloor + HomeScreen), lightening slowly. No edge, no fog band.
        val floor = remember(now / 60_000, weather) { skyFloor(now, weather) }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(120.dp).background(
                Brush.verticalGradient(
                    0f to floor.copy(alpha = 0f), 0.3f to floor.copy(alpha = 0.25f), 0.6f to floor.copy(alpha = 0.65f),
                    0.85f to floor.copy(alpha = 0.92f), 1f to floor,
                ),
            ),
        )

        // A soft shade behind the greeting and the weather line, so white text reads on a bright grey or hazy sky
        // (stronger the paler the sky).
        val pale = ((weather?.cloudFraction ?: 0f) * 0.6f + (weather?.hazeFraction ?: 0f) * 0.6f).coerceIn(0f, 1f) * (if (isNight) 0f else 1f)
        if (pale > 0.05f) Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.22f * pale), 0.32f to Color.Black.copy(alpha = 0.04f * pale),
                    0.55f to Color.Transparent, 0.78f to Color.Black.copy(alpha = 0.14f * pale), 1f to Color.Transparent,
                ),
            ),
        )
        Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 16.dp, top = topInset + 14.dp, bottom = if (wide) 22.dp else 44.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${phase.greeting}${firstName?.let { ", $it" } ?: ""}",
                            color = Color.White, style = MaterialTheme.typography.headlineSmall.copy(shadow = SkyTextShadow),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(10.dp))
                        PhaseGlyph(phase, (weather?.cloudFraction ?: 0f) >= 0.6f, Modifier.size(26.dp))
                    }
                    Text(
                        (if (previewSteps > 0) "Preview · " else "") +
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(now)) + " · " +
                            java.text.SimpleDateFormat("EEEE, d MMMM", java.util.Locale.getDefault()).format(Date(now)),
                        color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.bodySmall.copy(shadow = SkyTextShadow),
                    )
                }
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)).clickable(onClick = onAvatar),
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatar != null) Artwork(Uri.parse(avatar), Modifier.fillMaxSize(), CircleShape, L.drawable.lucide_ic_circle_user)
                    else com.sonora.player.ui.components.LIcon(L.drawable.lucide_ic_settings, "Settings", tint = Color.White)
                }
            }
            Spacer(Modifier.weight(1f))
            val weatherBlock: @Composable (Modifier) -> Unit = { m ->
                // Weather and air quality: lit glass on the sky, one liquid. The air-quality bubble pours out of the
                // weather capsule when Home appears, and both lean towards a hand held over the phone.
                val weatherGoo = com.sonora.player.ui.fluid.rememberGoo()
                com.sonora.player.ui.fluid.GooGroup(weatherGoo, Color.White, m, alpha = 0.16f, softness = 9.dp, rim = 0.55f) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        if (weather != null) {
                            Row(
                                Modifier.weight(1f, fill = false).gooPiece(weatherGoo, "weather", 26.dp).padding(start = 10.dp, end = 16.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WeatherGlyph(weather.kind, isNight, Modifier.size(34.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${weather.tempC.toInt()}°", color = Color.White,
                                    style = MaterialTheme.typography.headlineLarge.copy(shadow = SkyTextShadow), fontWeight = FontWeight.Light,
                                    maxLines = 1, softWrap = false,
                                )
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(weather.kind.label, color = Color.White, style = MaterialTheme.typography.labelLarge.copy(shadow = SkyTextShadow), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val second = listOfNotNull(
                                        weather.place?.substringBefore(','),
                                        if (isNight) "${(moon.illumination * 100).toInt()}% moon" else null,
                                    ).joinToString(" · ")
                                    if (second.isNotBlank()) Text(second, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium.copy(shadow = SkyTextShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else if (!hasLocation) {
                            Row(
                                Modifier.gooPiece(weatherGoo, "weather", 22.dp).clip(RoundedCornerShape(50)).clickable(onClick = onEnableWeather)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                com.sonora.player.ui.components.LIcon(L.drawable.lucide_ic_map_pin, null, tint = Color.White, size = 16.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Show local weather", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        weather?.aqi?.let {
                            AqiBubble(it, Modifier.padding(start = 10.dp).gooPiece(weatherGoo, "aqi", 26.dp, pourFrom = "weather", delayMs = 250, pressable = false))
                        }
                    }
                }
            }
            val mixBlock: @Composable (Modifier) -> Unit = { m ->
                // Sky Mix (one tap for music that fits this exact moment), your liked songs (a heart that beats) and
                // Driving mode (a car on the road): one piece of lit liquid glass. The round buttons pour out of the
                // Sky Mix pill when Home appears, and a pressed piece swells into its neighbours.
                val mixGoo = com.sonora.player.ui.fluid.rememberGoo()
                com.sonora.player.ui.fluid.GooGroup(mixGoo, Color.White, m, alpha = 0.18f, softness = 8.dp, rim = 0.6f) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f, fill = false).gooPiece(mixGoo, "mix", 26.dp).clip(RoundedCornerShape(50))
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
                                onClickLabel = "Play Sky Mix",
                            ) { onSkyMix(skyLabel, skyQuery) }.padding(start = 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                            com.sonora.player.ui.components.LIcon(L.drawable.lucide_ic_play, null, tint = Color.Black, size = 16.dp, modifier = Modifier.padding(start = 2.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Sky Mix", color = Color.White, style = MaterialTheme.typography.labelLarge.copy(shadow = SkyTextShadow), fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(skyLabel, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium.copy(shadow = SkyTextShadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        onLiked?.let {
                            SkyRoundButton("Liked songs", it, Modifier.gooPiece(mixGoo, "liked", 26.dp, pourFrom = "mix", delayMs = 150)) {
                                com.sonora.player.ui.fluid.BeatingHeart(40.dp)
                            }
                        }
                        onDrive?.let {
                            SkyRoundButton("Driving mode", it, Modifier.gooPiece(mixGoo, "drive", 26.dp, pourFrom = if (onLiked != null) "liked" else "mix", delayMs = 330)) {
                                com.sonora.player.ui.fluid.DrivingCar(52.dp)
                            }
                        }
                    }
                }
                }
            }
            if (wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                weatherBlock(Modifier.weight(1f))
                Spacer(Modifier.width(16.dp))
                mixBlock(Modifier.weight(1f))
            } else {
                weatherBlock(Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                mixBlock(Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * The weather as a small living picture: the sun's rays turning slowly, clouds drifting, rain or snow falling, fog
 * sliding past, the moon with a twinkling star at night. Still when it can't be seen.
 */
@Composable
private fun WeatherGlyph(kind: Sky, night: Boolean, modifier: Modifier) {
    val t by com.sonora.player.ui.fluid.rememberLiveClock(6000, "weatherGlyph")
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val tau = (2 * PI).toFloat()
        fun sun(c: androidx.compose.ui.geometry.Offset, r: Float) {
            drawCircle(Brush.radialGradient(listOf(Color(0x66FFE7A3), Color.Transparent), c, r * 2.2f), r * 2.2f, c)
            for (i in 0 until 8) {
                val a = i * (PI / 4).toFloat() + t * tau / 4f
                val d = androidx.compose.ui.geometry.Offset(cos(a), sin(a))
                drawLine(Color(0xFFFFE6A6), c + d * (r * 1.35f), c + d * (r * 1.85f), r * 0.26f, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFFFD970)), c, r), r, c)
        }
        fun moon(c: androidx.compose.ui.geometry.Offset, r: Float) {
            val m = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
            val bite = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(c + androidx.compose.ui.geometry.Offset(r * 0.55f, -r * 0.35f), r * 0.9f)) }
            drawCircle(Brush.radialGradient(listOf(Color(0x40CFE0FF), Color.Transparent), c, r * 2f), r * 2f, c)
            drawPath(androidx.compose.ui.graphics.Path().apply { op(m, bite, androidx.compose.ui.graphics.PathOperation.Difference) }, Color(0xFFEFF3FF))
            val tw = 0.5f + 0.5f * sin(t * tau * 3f)
            val st = androidx.compose.ui.geometry.Offset(c.x + r * 1.25f, c.y + r * 0.7f)
            val k = r * (0.22f + 0.12f * tw)
            drawLine(Color.White.copy(alpha = 0.6f + 0.4f * tw), st.copy(x = st.x - k), st.copy(x = st.x + k), r * 0.12f, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.6f + 0.4f * tw), st.copy(y = st.y - k), st.copy(y = st.y + k), r * 0.12f, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        fun cloud(cx: Float, cy: Float, r: Float, color: Color) {
            drawCircle(color, r * 0.62f, androidx.compose.ui.geometry.Offset(cx - r * 0.55f, cy + r * 0.1f))
            drawCircle(color, r * 0.82f, androidx.compose.ui.geometry.Offset(cx + r * 0.05f, cy - r * 0.25f))
            drawCircle(color, r * 0.58f, androidx.compose.ui.geometry.Offset(cx + r * 0.68f, cy + r * 0.12f))
            drawRoundRect(
                color, topLeft = androidx.compose.ui.geometry.Offset(cx - r * 0.95f, cy + r * 0.05f),
                size = androidx.compose.ui.geometry.Size(r * 2.05f, r * 0.68f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r * 0.34f),
            )
        }
        val drift = sin(t * tau) * w * 0.04f
        when (kind) {
            Sky.CLEAR -> if (night) moon(androidx.compose.ui.geometry.Offset(w * 0.45f, h * 0.48f), w * 0.26f) else sun(androidx.compose.ui.geometry.Offset(w / 2, h / 2), w * 0.2f)
            Sky.PARTLY -> {
                if (night) moon(androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.36f), w * 0.2f) else sun(androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.36f), w * 0.15f)
                cloud(w * 0.56f + drift, h * 0.62f, w * 0.26f, Color(0xFFF4F6FA))
            }
            Sky.CLOUDY -> {
                cloud(w * 0.40f - drift, h * 0.42f, w * 0.20f, Color(0xFFC9D1DE))
                cloud(w * 0.54f + drift, h * 0.60f, w * 0.27f, Color(0xFFF4F6FA))
            }
            Sky.FOG -> for (i in 0 until 3) {
                val y = h * (0.32f + i * 0.18f)
                val off = sin(t * tau + i * 1.7f) * w * 0.08f
                drawLine(Color.White.copy(alpha = 0.9f - i * 0.2f), androidx.compose.ui.geometry.Offset(w * 0.16f + off, y), androidx.compose.ui.geometry.Offset(w * 0.84f + off, y), h * 0.07f, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Sky.DRIZZLE, Sky.RAIN, Sky.STORM, Sky.SNOW -> {
                val n = if (kind == Sky.DRIZZLE) 2 else 3
                for (i in 0 until n) {
                    val ph = ((t * 6f) + i / n.toFloat()) % 1f
                    val x = w * (0.32f + i * (0.36f / (n - 1).coerceAtLeast(1)))
                    val y = h * (0.58f + ph * 0.36f)
                    val a = (1f - ph).coerceIn(0f, 1f)
                    if (kind == Sky.SNOW) drawCircle(Color.White.copy(alpha = a), h * 0.045f, androidx.compose.ui.geometry.Offset(x - ph * w * 0.05f, y))
                    else drawLine(Color(0xFFBFE3FF).copy(alpha = a), androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Offset(x - w * 0.04f, y + h * 0.12f), h * 0.05f, androidx.compose.ui.graphics.StrokeCap.Round)
                }
                if (kind == Sky.STORM && (t * 6f % 1f) in 0.05f..0.12f) {
                    val bolt = androidx.compose.ui.graphics.Path().apply {
                        moveTo(w * 0.52f, h * 0.55f); lineTo(w * 0.44f, h * 0.74f); lineTo(w * 0.52f, h * 0.74f); lineTo(w * 0.46f, h * 0.92f)
                    }
                    drawPath(bolt, Color(0xFFFFE27A), style = androidx.compose.ui.graphics.drawscope.Stroke(h * 0.05f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                cloud(w * 0.5f + drift * 0.5f, h * 0.40f, w * 0.27f, if (kind == Sky.STORM) Color(0xFFAEB6C4) else Color(0xFFE9EDF3))
            }
        }
    }
}

/**
 * A small drawn mark for the time of day, in the sky's own light instead of an emoji: a glowing sun by day, the sun
 * resting on the horizon at dawn and dusk, a crescent moon with a star at night.
 */
@Composable
private fun PhaseGlyph(phase: Phase, cloudy: Boolean, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        when (phase) {
            Phase.MORNING, Phase.AFTERNOON -> {
                drawCircle(Brush.radialGradient(listOf(Color(0x66FFE7A3), Color.Transparent), c, r), r, c)
                for (i in 0 until 8) {
                    val a = i * (PI / 4).toFloat()
                    val d = androidx.compose.ui.geometry.Offset(cos(a), sin(a))
                    drawLine(Color(0xFFFFE6A6), c + d * (r * 0.58f), c + d * (r * 0.86f), r * 0.11f, androidx.compose.ui.graphics.StrokeCap.Round)
                }
                drawCircle(Brush.radialGradient(listOf(Color.White, Color(0xFFFFD970)), c, r * 0.42f), r * 0.40f, c)
                if (cloudy) {
                    // Overcast: the sun peeks out from behind a cloud.
                    val base = androidx.compose.ui.geometry.Offset(c.x + r * 0.15f, c.y + r * 0.42f)
                    val cloudColor = Color(0xFFF2F4F8)
                    drawCircle(cloudColor, r * 0.34f, base + androidx.compose.ui.geometry.Offset(-r * 0.30f, 0f))
                    drawCircle(cloudColor, r * 0.44f, base + androidx.compose.ui.geometry.Offset(r * 0.08f, -r * 0.22f))
                    drawCircle(cloudColor, r * 0.30f, base + androidx.compose.ui.geometry.Offset(r * 0.48f, 0.02f * r))
                    drawRect(
                        cloudColor, topLeft = base + androidx.compose.ui.geometry.Offset(-r * 0.30f, -r * 0.02f),
                        size = androidx.compose.ui.geometry.Size(r * 0.78f, r * 0.34f),
                    )
                }
            }
            Phase.DAWN, Phase.DUSK -> {
                val hy = size.height * 0.68f
                val sun = androidx.compose.ui.geometry.Offset(c.x, hy)
                drawCircle(Brush.radialGradient(listOf(Color(0x66FFB36B), Color.Transparent), sun, r), r, sun)
                for (i in 0 until 5) {
                    val a = (PI + (i + 1) * PI / 6).toFloat()
                    val d = androidx.compose.ui.geometry.Offset(cos(a), sin(a))
                    drawLine(Color(0xFFFFC98A), sun + d * (r * 0.55f), sun + d * (r * 0.82f), r * 0.10f, androidx.compose.ui.graphics.StrokeCap.Round)
                }
                clipRect(bottom = hy) {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF1D6), Color(0xFFFF9F5A)), sun, r * 0.42f), r * 0.40f, sun)
                }
                drawLine(Color.White.copy(alpha = 0.9f), androidx.compose.ui.geometry.Offset(r * 0.12f, hy), androidx.compose.ui.geometry.Offset(size.width - r * 0.12f, hy), r * 0.09f, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Phase.EVENING, Phase.NIGHT -> {
                val moon = androidx.compose.ui.graphics.Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(c.copy(x = c.x - r * 0.12f), r * 0.62f))
                }
                val bite = androidx.compose.ui.graphics.Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset(c.x + r * 0.2f, c.y - r * 0.22f), r * 0.55f))
                }
                val crescent = androidx.compose.ui.graphics.Path().apply { op(moon, bite, androidx.compose.ui.graphics.PathOperation.Difference) }
                drawCircle(Brush.radialGradient(listOf(Color(0x40CFE0FF), Color.Transparent), c, r), r, c)
                drawPath(crescent, Brush.linearGradient(listOf(Color.White, Color(0xFFDCE6FF)), c.copy(x = c.x - r), c.copy(x = c.x + r)))
                // A tiny four-point star.
                val st = androidx.compose.ui.geometry.Offset(c.x + r * 0.62f, c.y + r * 0.42f)
                val k = r * 0.2f
                drawLine(Color.White, st.copy(x = st.x - k), st.copy(x = st.x + k), r * 0.07f, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(Color.White, st.copy(y = st.y - k), st.copy(y = st.y + k), r * 0.07f, androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
    }
}

/** A faint shadow under the sky's white text, like iOS weather. */
private val SkyTextShadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.28f), androidx.compose.ui.geometry.Offset(0f, 1.5f), 6f)

/** A round button on the sky, holding a live icon; its glass is painted by the liquid group it sits in (see GooGroup). */
@Composable
private fun SkyRoundButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.size(52.dp).clip(CircleShape).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick,
        ).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * Air quality as a small gauge: a ring that fills (in the colour of the band the air is in) as the AQI climbs,
 * the number in the middle and what it means beside it. Its glass is painted by the weather's liquid group.
 */
@Composable
private fun AqiBubble(aqi: Int, modifier: Modifier) {
    val dot = when {
        aqi <= 50 -> Color(0xFF34C759)
        aqi <= 100 -> Color(0xFFFFCC00)
        aqi <= 150 -> Color(0xFFFF9500)
        aqi <= 200 -> Color(0xFFFF3B30)
        aqi <= 300 -> Color(0xFFAF52DE)
        else -> Color(0xFF8E2C48)
    }
    val fill = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(aqi) { fill.animateTo((aqi / 300f).coerceIn(0.04f, 1f), androidx.compose.animation.core.tween(1100, 300, androidx.compose.animation.core.FastOutSlowInEasing)) }
    Row(
        modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Air quality $aqi, ${aqiLabel(aqi)}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(38.dp)) {
                val st = 3.5.dp.toPx()
                val inset = st / 2f
                val arcSize = androidx.compose.ui.geometry.Size(size.width - st, size.height - st)
                val tl = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(Color.White.copy(alpha = 0.22f), 135f, 270f, false, tl, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(st, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                drawArc(dot, 135f, 270f * fill.value, false, tl, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(st, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Text("$aqi", color = Color.White, style = MaterialTheme.typography.labelMedium.copy(shadow = SkyTextShadow), fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text("Air quality", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall.copy(shadow = SkyTextShadow), maxLines = 1)
            Text(aqiLabel(aqi), color = Color.White, style = MaterialTheme.typography.labelLarge.copy(shadow = SkyTextShadow), fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
