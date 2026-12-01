package com.sonora.player.ui.fluid

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.sonora.player.ui.components.onPressChange
import kotlinx.coroutines.launch

/*
 * Goo: pieces of glass drawn as one liquid. The pieces are painted together, blurred, then cut back to a hard edge
 * (the metaball trick), so pieces near each other run together through soft necks, a piece pressed swells and
 * reaches for its neighbours, and pieces pulled apart stretch a neck that thins and snaps. Icons and text sit on top,
 * crisp. Needs Android 12 (RenderEffect); older phones simply get the pieces without the goo.
 */

/** One piece of a [GooGroup]: where it is (in the group), how round, and how much it's swelling or travelling. */
@Stable
class GooBlob internal constructor(val corner: Float) {
    /** A colour that floods in from the piece's start edge and fades into the glass ([tintReach] px solid, then fading). */
    internal var tint: Color? = null
    internal var tintSolid = 0f
    internal var tintFade = 0f
    /** Paints the whole piece in its own colours (a diagonal gradient) instead of the group's glass. */
    internal var fill: List<Color>? = null
    internal var bounds by androidx.compose.runtime.mutableStateOf(Rect.Zero)
    /** Swells the piece (0 at rest, 1 pressed). */
    val swell = Animatable(0f)
    /** How far the piece is from its place (px), e.g. while it pours out of a neighbour. */
    val travel = Animatable(Offset.Zero, Offset.VectorConverter)
}

@Stable
class GooState {
    internal val blobs = mutableStateMapOf<Any, GooBlob>()
    internal var origin: LayoutCoordinates? = null
}

/**
 * A group of glass pieces that behave like one liquid. Put [gooPiece] on each piece (a button, a pill, a card) and
 * give the pieces no background of their own: the group paints the glass.
 *
 * [color] is the glass (painted at [alpha]), [softness] how far pieces reach for each other (about half the gap
 * that still joins them), [bleed] room around the group for the goo to spill into.
 */
@Composable
fun GooGroup(
    state: GooState,
    color: Color,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    softness: Dp = 9.dp,
    bleed: Dp = 24.dp,
    /**
     * Light on the glass (0..1, Android 13+): a bright rim along the liquid's top edge, a fainter one all round and a
     * soft sheen inside it, so the pieces read as lit glass rather than flat shapes. 0 keeps them flat.
     */
    rim: Float = 0f,
    /** How much a hand over the proximity sensor swells the pieces (see AirGestureHost). */
    handReach: Float = 0.45f,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val bleedPx = with(density) { bleed.toPx() }
    val blurPx = with(density) { softness.toPx() }
    val hand = LocalHandNear.current
    val lit = rim > 0f && Build.VERSION.SDK_INT >= 33
    val effect = remember(blurPx, lit, rim, alpha, density.density) {
        if (Build.VERSION.SDK_INT < 31 || blurPx <= 0f) null
        else if (lit) litGooEffect(blurPx, with(density) { 1.4.dp.toPx() }, with(density) { 7.dp.toPx() }, alpha, rim)
        else gooEffect(blurPx)
    }
    Box(modifier.onGloballyPositioned { state.origin = it }) {
        // The liquid layer, a little larger than the group so the goo can spill past its edge.
        Canvas(
            Modifier
                .matchParentSize()
                .layout { m, c ->
                    val b = bleedPx.toInt()
                    val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth + 2 * b, c.maxHeight + 2 * b))
                    layout(c.maxWidth, c.maxHeight) { p.place(-b, -b) }
                }
                .graphicsLayer {
                    // Lit glass carries its own transparency (the shader applies it, so the rim stays bright).
                    this.alpha = if (lit) 1f else alpha
                    renderEffect = effect
                },
        ) {
            val near = hand.value * handReach
            for (b in state.blobs.values) {
                val r = b.bounds
                if (r.width <= 0f) continue
                val grow = (b.swell.value + near) * 6.dp.toPx()
                val t = b.travel.value
                val left = r.left - grow + bleedPx + t.x
                val top = r.top - grow + bleedPx + t.y
                val w = r.width + 2 * grow
                val h = r.height + 2 * grow
                val cr = (b.corner + grow).coerceAtMost(minOf(w, h) / 2f)
                val own = b.fill
                if (own != null && own.size >= 2) drawRoundRect(
                    androidx.compose.ui.graphics.Brush.linearGradient(own, Offset(left, top), Offset(left + w, top + h)),
                    Offset(left, top), Size(w, h), CornerRadius(cr),
                ) else drawRoundRect(own?.firstOrNull() ?: color, Offset(left, top), Size(w, h), CornerRadius(cr))
                // The piece's own colour, part of the liquid: solid at its start, melting into the glass.
                b.tint?.let { t ->
                    val solid = (b.tintSolid / w).coerceIn(0f, 1f)
                    val fade = ((b.tintSolid + b.tintFade) / w).coerceIn(solid, 1f)
                    drawRoundRect(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            0f to t, solid to t, fade to t.copy(alpha = 0f), startX = left, endX = left + w,
                        ),
                        Offset(left, top), Size(w, h), CornerRadius(cr),
                    )
                }
            }
        }
        content()
    }
}

/** Blur, then cut the edge back hard: overlapping blurs become one shape with soft necks between pieces. */
private fun gooEffect(blur: Float): androidx.compose.ui.graphics.RenderEffect {
    val blurFx = android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.DECAL)
    // Alpha × 20 − 9: everything under ~45% coverage vanishes, everything over is solid. Colour passes through.
    val cut = android.graphics.ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 20f, -9f * 255f,
        ),
    )
    return android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(cut), blurFx).asComposeRenderEffect()
}

/**
 * The goo cut, then light: a rim where the liquid meets the air (brightest along the top, where the light falls),
 * and a soft sheen just inside the top edge. [fillAlpha] is the glass's own transparency; the rim stays bright.
 */
private fun litGooEffect(blur: Float, rimPx: Float, sheenPx: Float, fillAlpha: Float, rim: Float): androidx.compose.ui.graphics.RenderEffect {
    if (Build.VERSION.SDK_INT < 33) return gooEffect(blur)
    val shader = android.graphics.RuntimeShader(RIM_SHADER)
    shader.setFloatUniform("d", rimPx)
    shader.setFloatUniform("sheen", sheenPx)
    shader.setFloatUniform("fillA", fillAlpha)
    shader.setFloatUniform("rimA", rim)
    val blurFx = android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.DECAL)
    val cut = android.graphics.ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 20f, -9f * 255f,
        ),
    )
    val goo = android.graphics.RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(cut), blurFx)
    val light = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content")
    return android.graphics.RenderEffect.createChainEffect(light, goo).asComposeRenderEffect()
}

private const val RIM_SHADER = """
uniform shader content;
uniform float d;
uniform float sheen;
uniform float fillA;
uniform float rimA;
half4 main(float2 p) {
    half4 c = content.eval(p);
    if (c.a < 0.004) return half4(0.0);
    half3 rgb = c.rgb / c.a;
    float up = content.eval(p + float2(0.0, -d)).a;
    float dn = content.eval(p + float2(0.0, d)).a;
    float lf = content.eval(p + float2(-d, 0.0)).a;
    float rt = content.eval(p + float2(d, 0.0)).a;
    float far = content.eval(p + float2(0.0, -sheen)).a;
    float edge = clamp(c.a * 4.0 - (up + dn + lf + rt), 0.0, 1.0);
    float top = clamp(c.a - up, 0.0, 1.0);
    float glow = clamp(c.a - far, 0.0, 1.0);
    float lit = clamp(edge * 0.45 + top * 0.85, 0.0, 1.0) * rimA;
    float a = fillA;
    half3 col = rgb * a;
    // The sheen: a faint brightening just under the top edge.
    float sh = glow * 0.16 * rimA;
    col = col * (1.0 - sh) + half3(sh);
    a = a * (1.0 - sh) + sh;
    col = col * (1.0 - lit) + half3(lit);
    a = a * (1.0 - lit) + lit;
    // Edge pixels keep their soft coverage.
    return half4(col * c.a, a * c.a);
}
"""

/**
 * Makes this element a piece of the group's liquid: the group paints glass under it, it swells while pressed (and
 * runs into its neighbours), and it moves with its [GooBlob.travel]. [pourFrom] (a key of another piece) makes it
 * pour out of that piece the first time it appears, [delayMs] after the group does.
 */
fun Modifier.gooPiece(
    state: GooState,
    key: Any,
    corner: Dp,
    pourFrom: Any? = null,
    delayMs: Long = 0,
    pressable: Boolean = true,
    /** A colour that floods in from the piece's start edge: solid for [tintSolid], then melting over [tintFade]. */
    tint: Color? = null,
    tintSolid: Dp = 0.dp,
    tintFade: Dp = 0.dp,
    /** Paints this piece in its own colours (2+ make a diagonal gradient) instead of the group's glass. */
    fill: List<Color>? = null,
): Modifier = composed {
    val density = LocalDensity.current
    val blob = remember(key) { GooBlob(with(density) { corner.toPx() }) }
    blob.tint = tint
    blob.fill = fill
    blob.tintSolid = with(density) { tintSolid.toPx() }
    blob.tintFade = with(density) { tintFade.toPx() }
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.DisposableEffect(key) {
        state.blobs[key] = blob
        onDispose { state.blobs.remove(key) }
    }
    // Pouring out: start on top of the piece it comes from and flow to its own place, stretching a neck that snaps.
    LaunchedEffect(key, pourFrom) {
        if (pourFrom == null) return@LaunchedEffect
        // Wait until both pieces know where they are.
        var tries = 0
        while ((blob.bounds.width <= 0f || state.blobs[pourFrom]?.bounds?.width ?: 0f <= 0f) && tries++ < 60) delay(16)
        val from = state.blobs[pourFrom]?.bounds ?: return@LaunchedEffect
        val me = blob.bounds
        if (me.width <= 0f) return@LaunchedEffect
        // From just inside the source's nearest edge.
        val start = Offset(
            (if (me.center.x > from.center.x) from.right - me.width else from.left) - me.left,
            from.center.y - me.center.y,
        )
        blob.travel.snapTo(start)
        delay(delayMs)
        blob.travel.animateTo(Offset.Zero, spring(dampingRatio = 0.55f, stiffness = 160f))
    }
    this
        .onGloballyPositioned { c ->
            val o = state.origin ?: return@onGloballyPositioned
            if (o.isAttached && c.isAttached) blob.bounds = o.localBoundingBoxOf(c, clipBounds = false)
        }
        .graphicsLayer {
            // The content rides along with its piece of liquid, and gives a little while the liquid swells.
            translationX = blob.travel.value.x
            translationY = blob.travel.value.y
            val s = 1f - 0.04f * blob.swell.value
            scaleX = s; scaleY = s
        }
        .then(
            if (!pressable) Modifier else Modifier.onPressChange { down ->
                scope.launch {
                    if (down) blob.swell.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 700f))
                    else blob.swell.animateTo(0f, spring(dampingRatio = 0.32f, stiffness = 260f))
                }
            },
        )
}

/** Remembers a [GooState] for one group. */
@Composable
fun rememberGoo(): GooState = remember { GooState() }
