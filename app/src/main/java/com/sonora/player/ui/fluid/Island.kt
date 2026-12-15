package com.sonora.player.ui.fluid

import android.content.Context
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The liquid island: one living drop at the top of Radioly that swells to say what just happened (headphones
 * connected, offline, a download done, the sleep timer…) and draws back into a dot when it's done. It replaces
 * Android's toasts inside the app; with Radioly in the background, [say] falls back to a toast.
 */
object Island {
    data class Msg(
        val text: String,
        @DrawableRes val icon: Int? = null,
        val art: Uri? = null,
        val action: Pair<String, () -> Unit>? = null,
        val ms: Long = 2800,
        val id: Long = System.nanoTime(),
    )

    private val _queue = MutableStateFlow<List<Msg>>(emptyList())
    val queue: StateFlow<List<Msg>> = _queue.asStateFlow()

    /** True while an island can be seen (the app is on screen). */
    @Volatile internal var hostVisible = false

    /** Shows [text] in the island (or as a toast when Radioly isn't on screen). Safe from any thread. */
    fun show(
        text: String,
        @DrawableRes icon: Int? = null,
        art: Uri? = null,
        action: Pair<String, () -> Unit>? = null,
        ms: Long = if (action != null) 5000 else 2800,
    ) {
        _queue.update { q ->
            // The same news twice in a row is said once; a long backlog keeps only the newest few.
            if (q.lastOrNull()?.text == text) q else (q + Msg(text, icon, art, action, ms)).takeLast(4)
        }
    }

    /** Drop-in for `Toast.makeText(context, text, …).show()`. */
    fun say(context: Context, text: CharSequence) {
        if (hostVisible) show(text.toString())
        else android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context.applicationContext, text, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    internal fun done(id: Long) = _queue.update { q -> q.filterNot { it.id == id } }
}

@Composable
fun BoxScope.LiquidIsland(modifier: Modifier = Modifier) {
    val queue by Island.queue.collectAsStateWithLifecycle()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            Island.hostVisible = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); Island.hostVisible = false }
    }
    // One island stays put while there's news: the next message changes the words in place instead of the drop
    // closing and pouring out again.
    IslandHost(queue, modifier.align(Alignment.TopCenter))
}

@Composable
private fun IslandHost(queue: List<Island.Msg>, modifier: Modifier) {
    val head = queue.firstOrNull()
    val open = remember { Animatable(0f) }
    val drop = remember { Animatable(0f) }
    var current by remember { mutableStateOf<Island.Msg?>(null) }
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primaryContainer
    // With TalkBack (or a longer "time to take action" set), messages stay up as long as Android recommends, so
    // there's time to hear one and reach its button.
    val a11y = androidx.compose.ui.platform.LocalAccessibilityManager.current
    val more by androidx.compose.runtime.rememberUpdatedState(queue.size > 1)
    suspend fun close(id: Long) {
        open.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 420f))
        drop.animateTo(0f, tween(150))
        current = null
        Island.done(id)
    }
    LaunchedEffect(head?.id) {
        val msg = head ?: return@LaunchedEffect
        val wasOpen = current != null && open.value > 0.5f
        current = msg
        if (!wasOpen) {
            // A drop falls from the top edge, then pours out sideways with a little overshoot.
            open.snapTo(0f)
            drop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 520f))
            open.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 300f))
        }
        delay(a11y?.calculateRecommendedTimeoutMillis(msg.ms, containsIcons = msg.icon != null || msg.art != null, containsText = true, containsControls = msg.action != null) ?: msg.ms)
        // More to say: hand straight over to it (the words change in place). Otherwise draw back into the edge.
        if (more) Island.done(msg.id) else close(msg.id)
    }
    val msg = current ?: return
    val ink = Color(0xFF0D0D0F)
    val edge = Color.White.copy(alpha = 0.12f)
    Box(
        modifier
            .statusBarsPadding()
            .padding(top = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .pointerInput(Unit) {
                var dy = 0f
                detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = { if (dy < -20f) current?.let { m -> scope.launch { close(m.id) } } }) { ch, d -> ch.consume(); dy += d }
            }
            // Everything that moves happens while drawing: the island keeps its size, and what you see of it is a pill
            // that grows out of a round drop (as tall as the island) to the full width. No re-measuring per frame.
            .graphicsLayer {
                val d = drop.value
                val o = open.value
                translationY = (1f - d) * -40f
                alpha = d.coerceIn(0f, 1f)
                // Squash as it lands, stretch as it pours.
                scaleY = 1f + (1f - o.coerceIn(0f, 1f)) * 0.1f * d
                transformOrigin = TransformOrigin(0.5f, 0f)
                shape = PillReveal(o)
                clip = true
                shadowElevation = 12.dp.toPx() * d
                ambientShadowColor = Color.Black
                spotShadowColor = Color.Black
            }
            .drawBehind {
                val w = revealWidth(size.width, size.height, open.value)
                val left = (size.width - w) / 2f
                val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                drawRoundRect(ink, androidx.compose.ui.geometry.Offset(left, 0f), androidx.compose.ui.geometry.Size(w, size.height), r)
                drawRoundRect(
                    edge, androidx.compose.ui.geometry.Offset(left, 0f), androidx.compose.ui.geometry.Size(w, size.height), r,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(0.6.dp.toPx()),
                )
            },
    ) {
        androidx.compose.animation.AnimatedContent(
            msg, contentKey = { it.id }, label = "island",
            transitionSpec = {
                (androidx.compose.animation.fadeIn(tween(200, 90)) + androidx.compose.animation.slideInVertically(tween(260)) { it / 3 }) togetherWith
                    (androidx.compose.animation.fadeOut(tween(110)) + androidx.compose.animation.slideOutVertically(tween(200)) { -it / 3 }) using
                    androidx.compose.animation.SizeTransform(clip = false) { _, _ -> spring(dampingRatio = 0.8f, stiffness = 380f) }
            },
        ) { m ->
            IslandContent(m, accent, Modifier.graphicsLayer { alpha = ((open.value - 0.55f) / 0.45f).coerceIn(0f, 1f) }) {
                scope.launch { close(m.id) }
            }
        }
    }
}

/** How wide the pill is drawn at [p] (0 = a round drop as tall as the island, 1 = full width; overshoot allowed). */
private fun revealWidth(full: Float, height: Float, p: Float): Float = (height + (full - height) * p).coerceIn(height * 0.6f, full * 1.04f)

/** The visible part of the island: a centred pill [revealWidth] wide. */
private class PillReveal(val p: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val w = revealWidth(size.width, size.height, p)
        val left = (size.width - w) / 2f
        return androidx.compose.ui.graphics.Outline.Rounded(
            androidx.compose.ui.geometry.RoundRect(left, 0f, left + w, size.height, androidx.compose.ui.geometry.CornerRadius(size.height / 2f)),
        )
    }
}

@Composable
private fun IslandContent(msg: Island.Msg, accent: Color, modifier: Modifier, onAction: () -> Unit) {
    Row(
        modifier.heightIn(min = 36.dp).widthIn(max = 340.dp)
            .padding(start = if (msg.art != null || msg.icon != null) 6.dp else 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            msg.art != null -> Artwork(msg.art, Modifier.size(26.dp), CircleShape)
            msg.icon != null -> Box(Modifier.size(26.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                LIcon(msg.icon, null, tint = accent, size = 15.dp)
            }
        }
        if (msg.art != null || msg.icon != null) Spacer(Modifier.width(10.dp))
        Text(
            msg.text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
        )
        msg.action?.let { (label, run) ->
            Box(
                // At least 28 dp; taller with large text rather than clipping the label.
                Modifier.heightIn(min = 28.dp).clip(RoundedCornerShape(50)).background(accent)
                    .clickable(onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button) { run(); onAction() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (accent.luminance() > 0.5f) Color.Black else Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
        }
    }
}
