package com.sonora.player.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.player.data.Concert
import com.sonora.player.data.Release
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.fluid.Island
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What the artists you've hearted just put out. */
@Composable
internal fun NewReleasesShelf(releases: List<Release>, vm: MainViewModel, actions: UiActions) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    Column {
        HomeHeader("New from your artists")
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(releases, key = { it.id }) { r ->
                Column(Modifier.width(140.dp).clickable(onClickLabel = "Open ${r.title}") {
                    scope.launch { vm.findRelease(r)?.let(actions::yt) ?: Island.say(context, "This one can't be played here yet") }
                }) {
                    Artwork(r.art?.let(Uri::parse), Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(12.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(r.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(ago(r.date), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun ago(d: LocalDate): String = when (val n = ChronoUnit.DAYS.between(d, LocalDate.now()).toInt()) {
    in Int.MIN_VALUE..0 -> "Today"
    1 -> "Yesterday"
    in 2..6 -> "$n days ago"
    else -> d.format(DateTimeFormatter.ofPattern("d MMM"))
}

/** Concerts by your artists within a drive of here; a tap opens the tickets. */
@Composable
internal fun ConcertsShelf(concerts: List<Concert>) {
    val context = LocalContext.current
    Column {
        HomeHeader("Concerts near you")
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(concerts, key = { it.id }) { c ->
                Row(
                    Modifier.width(300.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(enabled = c.url != null, onClickLabel = "See tickets") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(c.url))) } }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(c.at.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${c.at.dayOfMonth}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.artist, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.venue, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${c.city} · ${c.km} km", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (c.art != null) { Spacer(Modifier.width(12.dp)); Artwork(Uri.parse(c.art), Modifier.size(52.dp), RoundedCornerShape(50)) }
                }
            }
        }
    }
}
