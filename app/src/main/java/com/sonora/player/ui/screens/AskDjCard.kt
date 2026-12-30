package com.sonora.player.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.data.OCCASIONS
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bounceClick

/**
 * "What's it for?" on Home: pick an occasion (a haldi, a road trip, a birthday) or type one, and the DJ makes the
 * playlist and plays it. While it works the card says so; once it's playing it shows the DJ's title and line, with
 * Save to keep it in Library.
 */
@Composable
fun AskDjCard(vm: MainViewModel, modifier: Modifier = Modifier) {
    val st by vm.dj.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val ink = MaterialTheme.colorScheme.onSurface
    // The sky shows through the card, so its quieter text is the main ink thinned, not the theme's grey.
    val soft = ink.copy(alpha = 0.72f)
    val shape = RoundedCornerShape(26.dp)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f))
            .border(1.dp, ink.copy(alpha = 0.06f), shape)
            .padding(vertical = 18.dp),
    ) {
        Column(Modifier.padding(horizontal = 18.dp)) {
            Text(
                "What's it for?", color = ink,
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = com.sonora.player.ui.theme.EditorialSerif),
            )
            Text("Pick one or say it your way. The DJ makes the playlist.", color = soft, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(OCCASIONS, key = { it.label }) { o ->
                val on = (st as? MainViewModel.DjState.Working)?.label == o.label || (st as? MainViewModel.DjState.Playing)?.label == o.label
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (on) ink else ink.copy(alpha = 0.07f))
                        .bounceClick(o.label, bounded = true, scaleDown = 0.94f, shape = RoundedCornerShape(50)) { focus.clearFocus(); vm.askDj(o.label, o.ask) }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Text(o.label, color = if (on) MaterialTheme.colorScheme.surface else ink, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Or in your own words.
        Row(
            Modifier.padding(horizontal = 18.dp).fillMaxWidth().clip(RoundedCornerShape(50)).background(ink.copy(alpha = 0.06f)).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val send = { if (text.isNotBlank()) { focus.clearFocus(); vm.askDj(text.trim().take(40), text.trim()) } }
            Box(Modifier.weight(1f).padding(top = 12.dp, bottom = 12.dp, end = 10.dp)) {
                if (text.isEmpty()) Text("Goa with the gang…", color = ink.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    text, { text = it.take(200) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
                    cursorBrush = SolidColor(ink),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { send() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (text.isBlank()) ink.copy(alpha = 0.12f) else ink)
                    .bounceClick("Make the playlist", onClick = send),
                contentAlignment = Alignment.Center,
            ) { LIcon(L.drawable.lucide_ic_arrow_up, null, tint = if (text.isBlank()) soft else MaterialTheme.colorScheme.surface, size = 18.dp) }
        }
        AnimatedContent(st, transitionSpec = { fadeIn() togetherWith fadeOut() }, contentKey = { it::class }, label = "dj") { s ->
            when (s) {
                is MainViewModel.DjState.Working -> Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Thinking(ink)
                    Spacer(Modifier.width(10.dp))
                    Text(if (s.label == "Right now") "Making a playlist for right now…" else "Making your ${s.label} playlist…", color = soft, style = MaterialTheme.typography.bodyMedium)
                }
                is MainViewModel.DjState.Playing -> Row(Modifier.padding(start = 18.dp, end = 12.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(s.songs.firstOrNull()?.thumbnail?.let(Uri::parse), Modifier.size(52.dp), RoundedCornerShape(12.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.mix.title, color = ink, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.mix.line.ifBlank { "${s.songs.size} songs" }, color = soft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (s.saved) ink.copy(alpha = 0.1f) else ink)
                            .bounceClick(if (s.saved) "Saved. Tap to remove" else "Save to Library", bounded = true, shape = RoundedCornerShape(50)) { vm.toggleSaveDj() }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LIcon(if (s.saved) L.drawable.lucide_ic_check else L.drawable.lucide_ic_bookmark_plus, null, tint = if (s.saved) ink else MaterialTheme.colorScheme.surface, size = 15.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(if (s.saved) "Saved" else "Save", color = if (s.saved) ink else MaterialTheme.colorScheme.surface, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                is MainViewModel.DjState.Failed -> Text(
                    s.message, color = soft, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp),
                )
                MainViewModel.DjState.Idle -> Spacer(Modifier.height(0.dp))
            }
        }
    }
}

/** Three dots breathing in turn, while the DJ thinks. */
@Composable
private fun Thinking(color: Color) {
    val t = rememberInfiniteTransition(label = "think")
    val p by t.animateFloat(0f, 3f, infiniteRepeatable(tween(1200)), label = "p")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            val k = (1f - kotlin.math.abs(((p - i + 3f) % 3f) - 0.5f) * 1.2f).coerceIn(0.25f, 1f)
            Box(Modifier.size(7.dp).clip(CircleShape).background(color.copy(alpha = k)))
        }
    }
}
