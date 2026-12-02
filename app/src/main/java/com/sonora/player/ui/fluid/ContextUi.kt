package com.sonora.player.ui.fluid

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.composables.icons.lucide.R as L
import com.sonora.player.data.NowCard
import com.sonora.player.data.SearchIdea
import com.sonora.player.data.Signal
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick

/*
 * Context, everywhere: the small pieces of UI through which each part of Radioly adapts to the moment. Home shows what
 * Radioly noticed (the time, the weather, your headphones, the connection, your habit at this hour); Search suggests
 * searches for right now; Library, Liked songs and Downloads each get a card written for this moment. All of it
 * comes from ContextEngine and changes by itself as the moment does.
 */

/** A small "sensing" mark: a dot with a ring spreading from it, like something listening. */
@Composable
fun SensingDot(color: Color, modifier: Modifier = Modifier) {
    val t by rememberLiveClock(2200, "sensing")
    Canvas(modifier.size(14.dp)) {
        val c = center
        val r = size.minDimension / 2f
        drawCircle(color.copy(alpha = 0.45f * (1f - t)), r * (0.35f + 0.65f * t), c)
        drawCircle(color, r * 0.34f, c)
    }
}

/**
 * What Radioly noticed about this moment, as a line of chips. Each chip keeps its place and rolls over to its new
 * wording when the moment changes ("Tuesday afternoon" → "Tuesday evening").
 */
@Composable
fun ContextSignals(signals: List<Signal>, modifier: Modifier = Modifier) {
    if (signals.isEmpty()) return
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SensingDot(accent)
        Spacer(Modifier.width(2.dp))
        signals.forEach { s ->
            key(s.id) {
                AnimatedContent(
                    s, contentKey = { it.label },
                    transitionSpec = {
                        (slideInVertically(spring(dampingRatio = 0.7f, stiffness = 380f)) { it } + fadeIn()) togetherWith
                            (slideOutVertically(tween(180)) { -it } + fadeOut(tween(140)))
                    },
                    label = "signal",
                ) { sig ->
                    Row(
                        Modifier.heightIn(min = 30.dp).clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(start = 9.dp, end = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LIcon(sig.icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(sig.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 170.dp))
                    }
                }
            }
        }
    }
}

/** Searches for right now, each saying why it's suggested. */
@Composable
fun ContextIdeas(ideas: List<SearchIdea>, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    if (ideas.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SensingDot(MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("For right now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ideas.forEachIndexed { i, idea ->
                val tint = ideaColors[i % ideaColors.size]
                Row(
                    Modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(tint.first, tint.second)))
                        .clickable(onClickLabel = "Search ${idea.label}") { onQuery(idea.query) }
                        .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LIcon(idea.icon, null, tint = Color.White, size = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(idea.label, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(idea.why, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}

private val ideaColors = listOf(
    Color(0xFF6A5CFF) to Color(0xFF3B2BC4),
    Color(0xFFFF6A88) to Color(0xFFD62C5B),
    Color(0xFF22B8A6) to Color(0xFF0C7F76),
    Color(0xFFFFA24C) to Color(0xFFE4612A),
    Color(0xFF3FA2F7) to Color(0xFF1C64C8),
    Color(0xFF9B59D0) to Color(0xFF63318F),
)

/**
 * A part of the app's card for this moment ("Your evening songs", "You're offline…"). It pours open when there's
 * something to say, rolls over when the moment changes, and can be put away for as long as it stays the same.
 */
@Composable
fun ContextHint(card: NowCard?, onPlay: (NowCard) -> Unit, modifier: Modifier = Modifier) {
    var dismissed by rememberSaveable { mutableStateOf(setOf<String>()) }
    val shown = card?.takeIf { it.id !in dismissed }
    AnimatedVisibility(
        shown != null,
        enter = expandVertically(spring(dampingRatio = 0.75f, stiffness = 320f)) + fadeIn(tween(220, 80)),
        exit = shrinkVertically(tween(240)) + fadeOut(tween(160)),
        modifier = modifier,
    ) {
        // Keep the last card while closing.
        var last by androidx.compose.runtime.remember { mutableStateOf(shown) }
        if (shown != null) last = shown
        val c = last ?: return@AnimatedVisibility
        AnimatedContent(
            c, contentKey = { it.id },
            transitionSpec = { (fadeIn(tween(240, 60)) + slideInVertically { it / 3 }) togetherWith fadeOut(tween(160)) },
            label = "hint",
        ) { h -> HintCard(h, { onPlay(h) }, { dismissed = dismissed + h.id }) }
    }
}

@Composable
private fun HintCard(card: NowCard, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(22.dp)
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.16f), MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surfaceContainerHigh),
                ),
            )
            .border(0.6.dp, accent.copy(alpha = 0.22f), shape)
            .clickable(onClickLabel = card.cta, onClick = onPlay),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            // The covers it's made of, as overlapping drops; or its icon in a sensing drop.
            Box(Modifier.size(width = 64.dp, height = 46.dp), contentAlignment = Alignment.CenterStart) {
                if (card.art.isNotEmpty()) card.art.take(3).forEachIndexed { i, uri ->
                    Artwork(
                        uri, Modifier.offset(x = (14 * i).dp).size(36.dp).clip(CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                        CircleShape,
                    )
                } else Box(Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    LIcon(card.icon, null, tint = accent, size = 20.dp)
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SensingDot(accent, Modifier.size(10.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(card.kicker, color = accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(card.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(card.line, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            val on = MaterialTheme.colorScheme.onBackground
            Box(
                Modifier.size(42.dp).bounceClick(card.cta, shape = CircleShape, onClick = onPlay).background(on, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                LIcon(if (card.cta == "Shuffle") L.drawable.lucide_ic_shuffle else L.drawable.lucide_ic_play, card.cta, tint = if (on.luminance() > 0.5f) Color.Black else Color.White, size = 18.dp)
            }
            Box(Modifier.size(32.dp).clip(CircleShape).clickable(onClickLabel = "Hide", onClick = onDismiss), contentAlignment = Alignment.Center) {
                LIcon(L.drawable.lucide_ic_x, "Hide", tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 15.dp)
            }
        }
    }
}
