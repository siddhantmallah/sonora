package com.sonora.player.ui.fluid

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.sonora.player.ui.components.Artwork

/**
 * The mini player and the full player are one piece of glass: as you drag it up (or tap), the dock's glass grows
 * into the player and the little cover flies up and swells into the big one; drag down and it all flows back into
 * the dock. This holds where the dock and its cover are on screen, so the player knows where to grow from.
 */
object MorphGeom {
    /** The dock's glass (the mini player part), in root pixels. */
    @Volatile var dock: Rect = Rect.Zero
    /** The mini player's cover, in root pixels. */
    @Volatile var art: Rect = Rect.Zero
    /** How round the dock's corners are, px. */
    @Volatile var dockRadius: Float = 0f
}

/** Remembers where this element (the dock's glass) is, for [MorphGeom]. */
fun Modifier.morphDock(radiusPx: Float): Modifier = onGloballyPositioned { c ->
    MorphGeom.dock = c.boundsInRoot(); MorphGeom.dockRadius = radiusPx
}

/** Remembers where the mini player's cover is, for [MorphGeom]. */
fun Modifier.morphArt(): Modifier = onGloballyPositioned { c -> MorphGeom.art = c.boundsInRoot() }

/** 0..1 eased so the glass leaves the dock gently and lands softly. */
fun morphEase(p: Float): Float {
    val t = p.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** The rectangle the player occupies at morph progress [p]: the dock's glass at 0, the whole screen at 1. */
fun morphRect(p: Float, full: Size): Rect {
    val d = MorphGeom.dock.takeIf { it.width > 0f } ?: Rect(0f, full.height * 0.86f, full.width, full.height)
    val e = morphEase(p)
    return Rect(lerp(d.left, 0f, e), lerp(d.top, 0f, e), lerp(d.right, full.width, e), lerp(d.bottom, full.height, e))
}

/** A rounded rectangle anywhere inside the layer, for clipping the player to the growing glass. */
class InsetRoundShape(private val rect: Rect, private val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rect, CornerRadius(radius)))
}

/**
 * The cover in flight between the mini player and the big cover, drawn over both while the morph runs. It's laid
 * out at the big cover's size (so it's sharp when it lands) and scaled down to start from the mini player's cover.
 * [target] is where the big cover sits in the player (root pixels).
 */
@Composable
fun FlyingCover(uri: android.net.Uri?, progress: () -> Float, target: () -> Rect) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tw = maxWidth
        Box(
            Modifier.size(tw, tw / 0.92f).graphicsLayer {
                val p = progress()
                val from = MorphGeom.art
                val to = target()
                if (p <= 0.001f || p >= 0.999f || from.width <= 0f || to.width <= 0f) { alpha = 0f; return@graphicsLayer }
                val e = morphEase(p)
                // Rises a little faster than it grows, like something lifted rather than slid.
                val ey = morphEase((p * 1.15f).coerceAtMost(1f))
                val w = lerp(from.width, to.width, e)
                val h = lerp(from.height, to.height, e)
                val sx = w / size.width.coerceAtLeast(1f)
                val sy = h / size.height.coerceAtLeast(1f)
                scaleX = sx; scaleY = sy
                translationX = lerp(from.left, to.left, e)
                translationY = lerp(from.top, to.top, ey)
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                // Rounded like the mini cover at the start (corner radius in unscaled pixels), square on arrival.
                shape = androidx.compose.foundation.shape.RoundedCornerShape(lerp(8.dp.toPx(), 0f, e) / sx.coerceAtLeast(0.01f))
                clip = true
                // Hands over to the real cover at the very end.
                alpha = 1f - ((p - 0.93f) / 0.07f).coerceIn(0f, 1f)
            },
        ) {
            Artwork(uri, Modifier.fillMaxSize(), androidx.compose.ui.graphics.RectangleShape)
        }
    }
}

/** Dragging the mini player up drives the player's morph directly (see [MorphGeom]); set by the app shell. */
class SheetDrag(val drag: (dy: Float) -> Unit, val end: (velocityY: Float) -> Unit)

val LocalSheetDrag = androidx.compose.runtime.staticCompositionLocalOf<SheetDrag?> { null }
