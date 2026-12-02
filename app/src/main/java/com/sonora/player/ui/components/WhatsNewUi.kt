package com.sonora.player.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.R as L
import com.sonora.player.data.WhatsNew
import kotlinx.coroutines.delay
import kotlin.math.hypot

/** Whether What's new is open, and whether Home's bubble is offering it. */
object WhatsNewUi {
    var open by mutableStateOf(false)
    var bubble by mutableStateOf(false)
    /** Where the page pours out from, as a share of the screen (the bubble's spot, by default). */
    var origin by mutableStateOf(Offset(1f, 0.2f))

    fun show(from: Offset = Offset(1f, 0.2f)) { origin = from; bubble = false; open = true }
}

private val Ink = Color(0xFF0B0C10)

/**
 * Hosts What's new above the whole app: checks once whether Radioly was just updated (Home then offers the bubble),
 * and pours the page out of its origin as a growing drop when opened.
 */
@Composable
fun WhatsNewHost() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { if (WhatsNew.justUpdated(context)) WhatsNewUi.bubble = true }
    val reveal = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(WhatsNewUi.open) {
        if (WhatsNewUi.open) {
            shown = true
            WhatsNew.markSeen(context)
            reveal.animateTo(1f, tween(640, easing = FastOutSlowInEasing))
        } else if (shown) {
            reveal.animateTo(0f, tween(360, easing = FastOutSlowInEasing))
            shown = false
        }
    }
    if (!shown) return
    BackHandler { WhatsNewUi.open = false }
    val origin = WhatsNewUi.origin
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer {
                clip = true
                shape = DropRevealShape(origin, reveal.value)
            }
            .background(Ink)
            .pointerInput(Unit) { /* the page under it doesn't get touches */ awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            // The content settles in a beat after the drop has spread.
            val v = ((reveal.value - 0.25f) / 0.75f).coerceIn(0f, 1f)
            alpha = v
            scaleX = 0.94f + 0.06f * v; scaleY = scaleX
        }) {
            WhatsNewPage(onClose = { WhatsNewUi.open = false })
        }
    }
}

/** A drop spreading from [origin] (share of the size) to cover everything; slightly squashed while small. */
private class DropRevealShape(private val origin: Offset, private val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = Offset(origin.x * size.width, origin.y * size.height)
        val far = listOf(Offset.Zero, Offset(size.width, 0f), Offset(0f, size.height), Offset(size.width, size.height))
            .maxOf { hypot(it.x - c.x, it.y - c.y) }
        val r = far * t
        // Wider than tall early on, like a drop landing; round by the time it fills the screen.
        val squash = 1f + 0.25f * (1f - t)
        return Outline.Generic(Path().apply {
            addOval(androidx.compose.ui.geometry.Rect(c.x - r * squash, c.y - r / squash, c.x + r * squash, c.y + r / squash))
        })
    }
}

@Composable
private fun WhatsNewPage(onClose: () -> Unit) {
    val releases = WhatsNew.releases
    var index by remember { mutableIntStateOf(releases.indexOf(WhatsNew.current).coerceAtLeast(0)) }
    val release = releases[index]
    Box(Modifier.fillMaxSize()) {
        FluidBackdrop()
        key(release.version) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 18.dp, end = 18.dp,
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 18.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 120.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { TopChips(release, latest = index == 0) { index = (index + 1) % releases.size } }
                item { HeroCard(release) }
                if (release.new.isNotEmpty()) {
                    item { SectionLabel("New", Modifier.fluidEnter(2)) }
                    itemsIndexed(release.new) { i, it -> NewRow(i, it, Modifier.fluidEnter(3 + i)) }
                }
                if (release.fixed.isNotEmpty()) {
                    item { SectionLabel("Fixed", Modifier.fluidEnter(3 + release.new.size)) }
                    itemsIndexed(release.fixed) { i, it -> FixedRow(it, Modifier.fluidEnter(4 + release.new.size + i)) }
                }
            }
        }
        // ---- Got it, on a soft fade so the list slides under it.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Ink.copy(alpha = 0.7f), Ink, Ink)))
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 18.dp, end = 18.dp, top = 64.dp, bottom = 14.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().height(58.dp).bounceClick("Close what's new", shape = RoundedCornerShape(50), onClick = onClose)
                    .background(Color.White, RoundedCornerShape(50)),
                contentAlignment = Alignment.Center,
            ) { Text("Got it", color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Big soft pools of colour drifting slowly behind the glass, like light through frosted water. */
@Composable
private fun FluidBackdrop() {
    val drift = rememberInfiniteTransition(label = "fluid")
    val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Reverse), label = "fluidT")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        fun pool(color: Color, x: Float, y: Float, r: Float) = drawCircle(
            Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * 0.45f), Color.Transparent), Offset(x, y), r), r, Offset(x, y),
        )
        pool(Color(0xFFFF7A3D).copy(alpha = 0.85f), w * (0.85f - 0.25f * t), h * (0.12f + 0.08f * t), w * 0.95f)
        pool(Color(0xFF1E6A8C).copy(alpha = 0.9f), w * (0.05f + 0.2f * t), h * (0.30f - 0.06f * t), w * 0.9f)
        pool(Color(0xFF6B4CFF).copy(alpha = 0.55f), w * (0.6f + 0.15f * t), h * (0.62f + 0.05f * t), w * 0.85f)
        pool(Color(0xFFFF4F7B).copy(alpha = 0.35f), w * (0.15f + 0.1f * t), h * (0.85f - 0.05f * t), w * 0.7f)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Ink.copy(alpha = 0.55f)), startY = h * 0.35f))
    }
}

/** Each row flows in from the side with a little overshoot, one after another. */
@Composable
private fun Modifier.fluidEnter(order: Int): Modifier {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(260L + order.coerceAtMost(9) * 55L)
        a.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 240f))
    }
    return graphicsLayer {
        val v = a.value
        alpha = v.coerceIn(0f, 1f)
        translationX = (1f - v) * 70.dp.toPx()
        scaleX = 0.92f + 0.08f * v; scaleY = scaleX
        transformOrigin = TransformOrigin(1f, 0.5f)
    }
}

@Composable
private fun TopChips(release: WhatsNew.Release, latest: Boolean, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth().fluidEnter(0), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        // Solid white pill: which version this is.
        Column(
            // At least 60 dp, taller with large text instead of clipping its two lines.
            Modifier.heightIn(min = 60.dp).background(Color.White, RoundedCornerShape(50)).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(if (latest) "Updated to" else "Earlier update", color = Color.Black.copy(alpha = 0.55f), fontSize = 12.sp)
            Text("Radioly ${release.version}", color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        // Glass pill: how much changed, and the way to earlier updates.
        Row(
            Modifier.weight(1f).heightIn(min = 60.dp).clip50().background(Color.White.copy(alpha = 0.16f))
                .border(0.8.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(50))
                .clickable(onClickLabel = if (latest) "Earlier updates" else "Next update", role = Role.Button, onClick = onNext)
                .padding(start = 18.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val counts = listOfNotNull(
                    release.new.size.takeIf { it > 0 }?.let { "$it new" },
                    release.fixed.size.takeIf { it > 0 }?.let { "$it fixed" },
                ).joinToString(" · ")
                Text(counts, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("Earlier updates", color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1)
            }
            Box(Modifier.size(44.dp).background(Color.White.copy(alpha = 0.2f), CircleShape), contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_arrow_right, null, tint = Color.White, size = 20.dp)
            }
        }
    }
}

private fun Modifier.clip50() = this.clip(RoundedCornerShape(50))

/** The release's headline on a card of light, with a soft bite out of its corner where Radioly's name sits. */
@Composable
private fun HeroCard(release: WhatsNew.Release) {
    val shape = NotchShape(corner = 30.dp, fillet = 16.dp, topEnd = 112.dp to 46.dp)
    Box(Modifier.fillMaxWidth().fluidEnter(1)) {
        Column(
            Modifier.fillMaxWidth()
                .background(
                    Brush.linearGradient(listOf(Color(0xFF2B7BA0), Color(0xFFE8834E), Color(0xFFFF5E7E)), start = Offset.Zero, end = Offset.Infinite),
                    shape,
                )
                .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent), radius = 700f), shape)
                .border(0.8.dp, Color.White.copy(alpha = 0.35f), shape)
                .padding(start = 22.dp, end = 22.dp, top = 58.dp, bottom = 24.dp),
        ) {
            Text(
                release.headline, color = Color.White, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(10.dp))
            Text("${release.date} · what's new and what's fixed", color = Color.White.copy(alpha = 0.82f), fontSize = 14.sp)
        }
        // In the bite: the name, like a label tucked into the glass.
        Row(
            Modifier.align(Alignment.TopEnd).width(112.dp).height(46.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            LIcon(L.drawable.lucide_ic_sparkles, null, tint = Color.White, size = 16.dp)
            Spacer(Modifier.width(6.dp))
            Text("Radioly", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier) {
    Text(
        text, color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        modifier = modifier.padding(start = 6.dp, top = 14.dp, bottom = 2.dp).semantics { heading() },
    )
}

private val dots = listOf(
    listOf(Color(0xFFFF7A3D), Color(0xFFFF4F7B)),
    listOf(Color(0xFF2B7BA0), Color(0xFF6B4CFF)),
    listOf(Color(0xFF7C4DFF), Color(0xFFFF2D6F)),
    listOf(Color(0xFF16A085), Color(0xFF2B7BA0)),
)

/** Something new: a bright white card. */
@Composable
private fun NewRow(i: Int, item: WhatsNew.Item, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(26.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(46.dp).background(Brush.linearGradient(dots[i % dots.size]), CircleShape), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_sparkles, null, tint = Color.White, size = 20.dp)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(item.detail, color = Color.Black.copy(alpha = 0.62f), fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}

/** Something fixed: a quiet glass card. */
@Composable
private fun FixedRow(item: WhatsNew.Item, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(22.dp))
            .border(0.8.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(22.dp)).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(28.dp).background(com.sonora.player.ui.theme.Brand.Volt, CircleShape), contentAlignment = Alignment.Center) {
            LIcon(L.drawable.lucide_ic_check, null, tint = Color.Black, size = 16.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(item.detail, color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp, lineHeight = 19.sp)
        }
    }
}
