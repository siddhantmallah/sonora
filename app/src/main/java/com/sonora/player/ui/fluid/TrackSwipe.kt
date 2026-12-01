package com.sonora.player.ui.fluid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.sonora.player.playback.PlayerConnection
import com.sonora.player.playback.PlayerState
import com.sonora.player.playback.QueueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Songs as a deck you push with your finger: the current one slides with the drag and the next (or previous) one
 * comes in beside it; let go past a third of the way (or flick) and it carries on and plays, otherwise it springs
 * back. At either end of the queue the drag gives like rubber instead.
 */
@Stable
class TrackSwipe internal constructor(private val scope: CoroutineScope, private val conn: PlayerConnection) {
    /** How far the deck is pushed, px: negative toward the next song, positive toward the previous. */
    val offset = Animatable(0f)
    var width = 1f
    internal var prev: QueueEntry? = null
    internal var next: QueueEntry? = null
    /** The playing song's mediaId, once the deck has caught up with it (the offset belongs to this song). */
    internal var current: String? = null
    /** The playing song's place in the queue (timeline index): tells two copies of the same song apart. */
    /** The queue position the deck is drawn for (a leftover push from the song before counts as none). */
    var currentIndex: Int = -1

    val prevEntry: QueueEntry? get() = prev
    val nextEntry: QueueEntry? get() = next

    fun drag(dx: Float) {
        val o = offset.value
        // Nothing that way: resist, like stretching a drop.
        val k = if ((o + dx < 0 && next == null) || (o + dx > 0 && prev == null)) 0.3f else 1f
        scope.launch { offset.snapTo(o + dx * k) }
    }

    fun end(velocity: Float) {
        val o = offset.value
        // Only toward the side the deck is actually pushed: a flick left while it's pulled right (e.g. rubber at the
        // start of the queue) must not send it sliding across the current song to the next one.
        val target = when {
            next != null && o < 0f && (o < -width * 0.3f || velocity < -900f) -> next
            prev != null && o > 0f && (o > width * 0.3f || velocity > 900f) -> prev
            else -> null
        }
        scope.launch {
            if (target == null) {
                offset.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 420f))
                return@launch
            }
            // From the side it's pushed (a target is only ever on that side), not `target === next`: with repeat all
            // and two songs, prev and next are the same entry.
            val dir = if (o < 0f) -1f else 1f
            // By place in the queue, not mediaId: the same song twice in a row is still a move.
            val from = currentIndex
            offset.animateTo(dir * width, spring(dampingRatio = 1f, stiffness = 520f), initialVelocity = velocity)
            conn.skipTo(target.index)
            // The new song takes the middle as soon as it's current (see rememberTrackSwipe); if it never becomes
            // current (an error), come back.
            delay(900)
            if (currentIndex == from) offset.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 380f))
        }
    }
}

@Composable
fun rememberTrackSwipe(state: PlayerState, conn: PlayerConnection): TrackSwipe {
    val scope = rememberCoroutineScope()
    val swipe = remember(conn) { TrackSwipe(scope, conn) }
    val pos = state.queue.indexOfFirst { it.index == state.currentIndex }
    // Repeat all: like the Next/Previous buttons, the ends of the queue wrap round instead of giving like rubber.
    val wrap = state.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ALL && state.queue.size > 1
    swipe.prev = if (pos < 0) null else state.queue.getOrNull(pos - 1) ?: state.queue.lastOrNull()?.takeIf { wrap }
    swipe.next = if (pos < 0) null else state.queue.getOrNull(pos + 1) ?: state.queue.firstOrNull()?.takeIf { wrap }
    LaunchedEffect(state.mediaId, state.currentIndex) {
        swipe.current = state.mediaId
        swipe.currentIndex = state.currentIndex
        // The song that slid in is now the current one, sitting exactly where the drag left it: recentre seamlessly.
        if (swipe.offset.value != 0f) swipe.offset.snapTo(0f)
    }
    return swipe
}

/** The finger side of [TrackSwipe]: horizontal drags push the deck. */
fun Modifier.trackSwipe(swipe: TrackSwipe, widthPx: Float = 0f): Modifier = pointerInput(swipe, widthPx) {
    val tracker = VelocityTracker()
    var x = 0f
    // How far a whole song is: the width of what slides (the cover in the player, the row in the dock).
    swipe.width = (if (widthPx > 0f) widthPx else size.width.toFloat()).coerceAtLeast(1f)
    detectHorizontalDragGestures(
        onDragStart = { tracker.resetTracking(); x = 0f },
        onDragEnd = { swipe.end(tracker.calculateVelocity().x) },
        onDragCancel = { swipe.end(0f) },
    ) { ch, dx ->
        ch.consume()
        x += dx
        tracker.addPosition(ch.uptimeMillis, androidx.compose.ui.geometry.Offset(x, 0f))
        swipe.drag(dx)
    }
}
