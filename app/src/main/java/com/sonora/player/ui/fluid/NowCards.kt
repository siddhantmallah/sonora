package com.sonora.player.ui.fluid

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.data.NowCard
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.NotchShape
import com.sonora.player.ui.components.bounceClick
import com.sonora.player.ui.components.onPressChange
import com.sonora.player.ui.components.rememberSurfaceTension
import com.sonora.player.ui.theme.Brand
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Home's "Right now": the cards [com.sonora.player.data.ContextEngine] writes for this moment. The best one is the
 * big card; the others wait as drops beneath it, and tapping one pours it up into the big card. As the moment
 * changes (headphones in, rain starts, evening comes) the cards flow in and out on their own.
 */
@Composable
fun NowStack(vm: MainViewModel, modifier: Modifier = Modifier, onRecap: () -> Unit = {}) {
    val all by vm.nowCards.collectAsStateWithLifecycle()
    val recapOnHome = vm.c.settings.state.collectAsStateWithLifecycle().value.recapOnHome
    val cards = remember(all, recapOnHome) { if (recapOnHome) all else all.filterNot { it.action is com.sonora.player.data.NowAction.YearRecap } }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth().animateContentSize(spring(dampingRatio = 0.8f, stiffness = 300f))) {
        if (cards.isEmpty()) return@Column
        val hero = cards.firstOrNull { it.id == chosen } ?: cards.first()
        com.sonora.player.ui.components.SectionHeader("Right now")
        val signals by vm.nowSignals.collectAsStateWithLifecycle()
        ContextSignals(signals, Modifier.padding(bottom = 10.dp))
        AnimatedContent(
            hero,
            contentKey = { it.id },
            transitionSpec = {
                (fadeIn(tween(260, delayMillis = 60)) + scaleIn(spring(dampingRatio = 0.62f, stiffness = 300f), initialScale = 0.88f)) togetherWith
                    (fadeOut(tween(160)) + scaleOut(tween(220), targetScale = 1.06f)) using SizeTransform(clip = false)
            },
            label = "nowHero",
            // A little room below: the round button in the card's bite swells with the music, and the stack's
            // animated size clips anything past its edge (flattening the button when no chips follow).
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        ) { card -> NowHero(card) { vm.runNow(card, onRecap) } }
        val others = cards.filter { it.id != hero.id }
        if (others.isNotEmpty()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            others.forEach { c -> NowChip(c) { chosen = c.id } }
        }
    }
}

@Composable
private fun NowHero(card: NowCard, onPlay: () -> Unit) {
    val pulse = LocalPulse.current
    val fallback = remember(card.id) { fallbackColors(card.id) }
    val palette by com.sonora.player.ui.player.rememberArtPalette(card.art.firstOrNull(), fallback)
    val colors = palette.ifEmpty { fallback }
    // Generated surface: the card's own colours as liquid fields that drift slowly, swelling with the music.
    // The drift asks for frames only while the card can be seen: Home stays built beside Search/Library and under
    // the player, and an endless transition there would redraw the card every frame for nothing.
    val drift = remember { mutableFloatStateOf(0f) }
    val tabActive = LocalTabActive.current
    val playerShowing = com.sonora.player.ui.components.LocalPlayerShowing.current
    LaunchedEffect(tabActive, pulse.enabled) {
        if (!tabActive || !pulse.enabled) return@LaunchedEffect
        snapshotFlow { playerShowing.value }.collectLatest { hidden ->
            if (hidden) return@collectLatest
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (last == 0L) last = now
                    // A slow drift: ~30 updates a second look the same as 60.
                    if (now - last >= 33_000_000L) {
                        // One turn every 22 s; wraps at 20π, where every field's cycle lines up (no jump).
                        drift.floatValue = (drift.floatValue + (now - last) / 22e9f * (2 * PI).toFloat()) % (20 * PI).toFloat()
                        last = now
                    }
                }
            }
        }
    }
    var pressed by remember { mutableStateOf(false) }
    val tension by rememberSurfaceTension(pressed, card.id)
    val bite = (60f - 7f * tension).dp
    val shape = NotchShape(corner = 26.dp, fillet = (16f + 6f * tension).dp, bottomEnd = bite to bite)
    val base = remember(colors) { lerp(colors.minBy { it.luminance() }, Color.Black, 0.45f) }
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 156.dp).clip(shape).background(base)
                .border(0.8.dp, Color.White.copy(alpha = 0.18f), shape)
                .clickable(onClickLabel = card.cta, onClick = onPlay),
        ) {
            Canvas(Modifier.matchParentSize()) {
                val level = pulse.level.floatValue
                val phase = drift.floatValue
                val w = size.width; val h = size.height
                colors.take(3).forEachIndexed { i, c ->
                    val a = phase + i * 2.1f
                    val center = Offset(w * (0.5f + 0.38f * cos(a * (1 + i * 0.5f))), h * (0.5f + 0.42f * sin(a * (1.3f + i * 0.4f))))
                    val r = w * (0.55f - i * 0.08f) * (1f + 0.12f * level)
                    drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.75f), Color.Transparent), center, r), r, center)
                }
                // A veil so white text always reads, darker where the words sit.
                // (The words sit at the start: the right-hand side in a right-to-left layout.)
                val veil = listOf(Color.Black.copy(alpha = 0.45f), Color.Black.copy(alpha = 0.1f))
                drawRect(Brush.horizontalGradient(if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) veil.reversed() else veil))
            }
            Column(Modifier.padding(start = 18.dp, top = 16.dp, end = 18.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LIcon(card.icon, null, tint = Color.White.copy(alpha = 0.85f), size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(card.kicker, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    card.title, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 56.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    card.line, color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 64.dp),
                )
                // The yearly Recap says what the tap does, in words (it opens a page instead of playing).
                if (card.action is com.sonora.player.data.NowAction.YearRecap) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        card.cta, color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 56.dp).clip(RoundedCornerShape(50)).background(Color.White)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            // The artwork it's made of, as overlapping drops in the corner.
            if (card.art.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 14.dp)) {
                card.art.take(3).forEachIndexed { i, uri ->
                    Artwork(
                        uri, Modifier.offset(x = (-22 * i).dp).size(34.dp).clip(CircleShape).border(1.5.dp, base, CircleShape),
                        CircleShape,
                    )
                }
            }
        }
        // The play button, nested in the card's bite, breathing with the music.
        Box(
            Modifier.align(Alignment.BottomEnd).size(50.dp)
                .breathe(pulse, amount = 0.05f, kick = 0.04f)
                .onPressChange { pressed = it }
                .bounceClick(card.cta, shape = CircleShape, onClick = onPlay)
                .background(MaterialTheme.colorScheme.onBackground, CircleShape),
            contentAlignment = Alignment.Center,
            // Named, so TalkBack says what the round button is ("Play", "Resume") instead of "unlabelled".
        ) {
            val icon = if (card.action is com.sonora.player.data.NowAction.YearRecap) L.drawable.lucide_ic_arrow_right else L.drawable.lucide_ic_play
            LIcon(icon, card.cta, tint = MaterialTheme.colorScheme.background, size = 20.dp)
        }
    }
}

/** A waiting card: a glass drop with its icon and title. Tapping pours it up into the big card. */
@Composable
private fun NowChip(card: NowCard, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primaryContainer
    Row(
        // At least 40 dp; taller with large text instead of clipping the title.
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(50))
            .clickable(onClickLabel = "Show", onClick = onClick)
            .padding(start = 6.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
            LIcon(card.icon, null, tint = if (accent.luminance() > 0.5f) Color.Black else Color.White, size = 14.dp)
        }
        Spacer(Modifier.width(8.dp))
        Text(card.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
    }
}

/** Colours for cards with no artwork, picked by what the card is about. */
private fun fallbackColors(id: String): List<Color> = when {
    id == "rain" -> listOf(Color(0xFF3A6EA5), Color(0xFF1B2A4A), Color(0xFF6C8EBF))
    id == "night" -> listOf(Brand.Indigo, Color(0xFF1A1240), Brand.Violet)
    id == "morning" -> listOf(Brand.Gold, Brand.Coral, Color(0xFFFF9E7A))
    id == "recap" -> listOf(Brand.Pink, Brand.Violet, Brand.Gold)
    else -> listOf(Brand.Violet, Brand.Pink, Brand.Coral)
}
