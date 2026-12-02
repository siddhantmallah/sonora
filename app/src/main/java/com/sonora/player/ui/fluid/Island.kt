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
    val msg = queue.firstOrNull() ?: return
    // Keyed to the message: each one pours out of a dot, holds, and draws back in.
    androidx.compose.runtime.key(msg.id) { IslandDrop(msg, modifier.align(Alignment.TopCenter)) }
}

@Composable
private fun IslandDrop(msg: Island.Msg, modifier: Modifier) {
    val open = remember { Animatable(0f) }
    val drop = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primaryContainer
    // With TalkBack (or a longer "time to take action" set), messages stay up as long as Android recommends, so
    // there's time to hear one and reach its button.
    val a11y = androidx.compose.ui.platform.LocalAccessibilityManager.current
    suspend fun close() {
        open.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 500f))
        drop.animateTo(0f, tween(160))
        Island.done(msg.id)
    }
    LaunchedEffect(Unit) {
        // A drop falls from the top edge, then pours out sideways with a little overshoot.
        drop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 500f))
        open.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 260f))
        delay(a11y?.calculateRecommendedTimeoutMillis(msg.ms, containsIcons = msg.icon != null || msg.art != null, containsText = true, containsControls = msg.action != null) ?: msg.ms)
        close()
    }
    val ink = Color(0xFF0D0D0F)
    Box(
        modifier
            .statusBarsPadding()
            .padding(top = 6.dp)
            .graphicsLayer {
                val d = drop.value
                translationY = (1f - d) * -40f
                alpha = d.coerceIn(0f, 1f)
                // Squash as it lands, stretch as it pours.
                val o = open.value
                scaleY = 1f + (1f - o.coerceIn(0f, 1f)) * 0.12f * d
                transformOrigin = TransformOrigin(0.5f, 0f)
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .pointerInput(msg.id) {
                var dy = 0f
                detectVerticalDragGestures(onDragEnd = { if (dy < -20f) scope.launch { close() } }) { ch, d -> ch.consume(); dy += d }
            }
            // Measured at full width, shown at the poured share of it (a 36 dp drop at rest).
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0))
                val dot = 36.dp.roundToPx()
                val w = lerp(dot.toFloat(), p.width.toFloat(), open.value.coerceAtLeast(0f)).roundToInt().coerceAtLeast(1)
                layout(w, p.height) { p.placeRelative((w - p.width) / 2, 0) }
            }
            .shadow(14.dp, RoundedCornerShape(50), ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
            .clip(RoundedCornerShape(50))
            .background(ink)
            .border(0.6.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)),
    ) {
        Row(
            Modifier.heightIn(min = 36.dp).widthIn(max = 340.dp)
                .padding(start = if (msg.art != null || msg.icon != null) 6.dp else 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                .graphicsLayer { alpha = ((open.value - 0.55f) / 0.45f).coerceIn(0f, 1f) },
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
                        .clickable(onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button) { run(); scope.launch { close() } }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (accent.luminance() > 0.5f) Color.Black else Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
            }
        }
    }
}
