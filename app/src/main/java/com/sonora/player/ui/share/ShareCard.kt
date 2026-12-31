package com.sonora.player.ui.share

import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.recap.SonoraLogo
import com.sonora.player.ui.recap.shareImage
import com.sonora.player.ui.screens.rememberTone
import kotlinx.coroutines.launch
import com.composables.icons.lucide.R as L

/** What goes on a card: a song or an album, or with [lines] some of a song's words, starting at [from]. */
data class ShareContent(
    val title: String, val artist: String, val art: Uri?,
    /** A quiet last line, like "2013 · 12 songs". */
    val note: String = "",
    val lines: List<String> = emptyList(), val from: Int = 0,
)

/** Opens the share card from anywhere; [ShareCardHost] draws it. */
object ShareCards {
    var open by mutableStateOf<ShareContent?>(null)
}

private const val MOST_LINES = 5

/** For a card with no colour to take from its cover: not a second black. */
private val GREY = Color(0xFF2C2C2E)

/** A cover's own colour, only as deep as white type needs. Album pages go nearly black; a card is there to be seen. */
internal fun cardColour(accent: Color): Color {
    val top = maxOf(accent.red, accent.green, accent.blue)
    val low = minOf(accent.red, accent.green, accent.blue)
    if (top - low < 0.1f) return GREY
    // Richer than the accent, which is lightened to be read as type.
    fun rich(v: Float) = (v - low * 0.45f) / (top - low * 0.45f)
    var k = 1f
    var c = accent
    while (k > 0.05f) {
        c = Color(rich(accent.red) * k, rich(accent.green) * k, rich(accent.blue) * k)
        if (c.luminance() <= 0.15f) break
        k -= 0.02f
    }
    return c
}

@Composable
fun ShareCardHost() {
    val c = ShareCards.open ?: return
    Dialog({ ShareCards.open = null }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { ShareCardPage(c) { ShareCards.open = null } }
}

@Composable
private fun ShareCardPage(c: ShareContent, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }
    val lyrics = c.lines.isNotEmpty()
    var first by remember(c) { mutableIntStateOf(c.from.coerceIn(0, (c.lines.size - 1).coerceAtLeast(0))) }
    var last by remember(c) { mutableIntStateOf((first + 1).coerceAtMost((c.lines.size - 1).coerceAtLeast(0))) }
    val tone by rememberTone(c.art)
    val looks = listOf(
        tone.let { t -> if (c.art == null || t == null || t.plain) Triple("Cover colour", GREY, Color.White) else if (!t.dark) Triple("Cover colour", t.bg, t.ink) else Triple("Cover colour", cardColour(t.accent), Color.White) },
        Triple("Black", Color.Black, Color.White), Triple("White", Color.White, Color(0xFF111111)),
    )
    var look by remember { mutableIntStateOf(0) }
    // The cover's colour can take a moment to arrive the first time: it fades in.
    val bg by animateColorAsState(looks[look].second, tween(250), label = "cardBg")
    val ink by animateColorAsState(looks[look].third, tween(250), label = "cardInk")

    Column(Modifier.fillMaxSize().background(Color(0xFF101012)).statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Round(L.drawable.lucide_ic_x, "Close", onClose)
            Text(
                if (lyrics) "Share lyrics" else "Share", color = Color.White, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            )
            Text(
                "Share", color = Color.Black, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).clickable(enabled = !busy, role = Role.Button) {
                    busy = true
                    scope.launch { try { shareImage(context, layer, "radioly-card.png", "Share") } finally { busy = false } }
                }.padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
        Column(
            Modifier.weight(if (lyrics) 1.5f else 1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) },
            ) { if (lyrics) LyricsCard(c, c.lines.subList(first, last + 1), bg, ink) else CoverCard(c, bg, ink) }
        }
        Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            looks.forEachIndexed { i, (name, colour, _) ->
                Box(
                    Modifier.size(40.dp).clip(CircleShape).border(2.dp, if (i == look) Color.White else Color.White.copy(alpha = 0.25f), CircleShape)
                        .clickable(onClickLabel = name, role = Role.RadioButton) { look = i }.semantics { selected = i == look }.padding(5.dp).clip(CircleShape).background(colour),
                )
            }
        }
        if (lyrics) {
            Text(
                "Choose up to $MOST_LINES lines", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = rememberLazyListState((first - 1).coerceAtLeast(0))) {
                itemsIndexed(c.lines) { i, line ->
                    val on = i in first..last
                    Row(
                        Modifier.fillMaxWidth().background(if (on) Color.White.copy(alpha = 0.10f) else Color.Transparent)
                            .clickable(role = Role.Checkbox) { pick(i, first, last).let { (a, b) -> first = a; last = b } }
                            .semantics { selected = on }.padding(horizontal = 24.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(line, color = Color.White.copy(alpha = if (on) 1f else 0.6f), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (on) LIcon(L.drawable.lucide_ic_check, null, tint = Color.White, size = 18.dp)
                    }
                }
            }
        }
    }
}

/**
 * Tapping line [i] with [first]..[last] chosen: the end lines come off, a line beside them joins, and any other starts
 * a new choice. The lines always run on, and are never none or more than fit.
 */
internal fun pick(i: Int, first: Int, last: Int): Pair<Int, Int> = when {
    first == last && i == first -> first to last
    i == last && last > first -> first to last - 1
    i == first && last > first -> first + 1 to last
    i == last + 1 && last - first + 1 < MOST_LINES -> first to i
    i == first - 1 && last - first + 1 < MOST_LINES -> i to last
    else -> i to i
}

@Composable
private fun CoverCard(c: ShareContent, bg: Color, ink: Color) {
    Column(Modifier.fillMaxWidth().background(bg).padding(18.dp)) {
        Cover(c.art, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)), ink)
        Spacer(Modifier.height(16.dp))
        Text(c.title, color = ink, fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(c.artist, color = ink.copy(alpha = 0.75f), fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.note, color = ink.copy(alpha = 0.6f), fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Mark(ink)
        }
    }
}

@Composable
private fun LyricsCard(c: ShareContent, lines: List<String>, bg: Color, ink: Color) {
    Column(Modifier.fillMaxWidth().background(bg).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Cover(c.art, Modifier.size(46.dp).clip(RoundedCornerShape(8.dp)), ink)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.artist, color = ink.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(22.dp))
        lines.forEachIndexed { i, l ->
            if (i > 0) Spacer(Modifier.height(9.dp))
            Text(l, color = ink, fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp)
        }
        Spacer(Modifier.height(24.dp))
        Mark(ink)
    }
}

@Composable
private fun Mark(ink: Color) = Row(verticalAlignment = Alignment.CenterVertically) {
    SonoraLogo(20.dp)
    Spacer(Modifier.width(6.dp))
    Text("Radioly", color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
}

/** Drawn from a software bitmap, so the card can be turned into a picture on every Android version. */
@Composable
private fun Cover(art: Uri?, modifier: Modifier, ink: Color) {
    val context = LocalContext.current
    Box(modifier.background(ink.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
        LIcon(L.drawable.lucide_ic_music, null, tint = ink.copy(alpha = 0.5f), size = 28.dp)
        if (art != null) AsyncImage(
            remember(art) { ImageRequest.Builder(context).data(art).allowHardware(false).build() }, null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun Round(icon: Int, label: String, onClick: () -> Unit) = Box(
    Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center,
) { LIcon(icon, label, tint = Color.White, size = 20.dp) }
