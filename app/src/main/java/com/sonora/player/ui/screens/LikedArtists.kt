package com.sonora.player.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.data.db.LikedArtistEntity
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.components.SmallHeart
import com.sonora.player.ui.components.bounceClick

/** Opens a liked artist: their YouTube Music page when we know it (GitHub build), otherwise their page on the phone. */
fun UiActions.likedArtist(a: LikedArtistEntity) {
    val id = a.browseId
    if (id != null && com.sonora.player.BuildConfig.YOUTUBE) yt(id) else artist(a.name)
}

/** The artists you like, as round pictures with a small heart, newest first. Tap one to open their page. */
@Composable
fun LikedArtistsRow(
    vm: MainViewModel,
    actions: UiActions,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    size: Dp = 104.dp,
) {
    val liked by vm.likedArtists.collectAsStateWithLifecycle()
    val onPhone by vm.artists.collectAsStateWithLifecycle()
    LazyRow(contentPadding = contentPadding, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        items(liked, key = { "liked-artist-" + it.key }) { a ->
            val local = onPhone.firstOrNull { it.name.equals(a.name, ignoreCase = true) }
            val art = a.artUri?.let(Uri::parse) ?: local?.artUri
            Column(
                Modifier.width(size).bounceClick(a.name, bounded = true, onClick = { actions.likedArtist(a) }),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Artwork(art, Modifier.size(size), CircleShape, L.drawable.lucide_ic_mic_vocal)
                    // The heart sits on the picture's edge, like a badge.
                    Box(
                        Modifier.align(Alignment.BottomEnd).offset((-4).dp, (-4).dp).size(28.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.background)
                            .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { SmallHeart(size = 14.dp) }
                }
                Spacer(Modifier.height(8.dp))
                Text(a.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    local?.songs?.size?.let { if (it == 1) "1 song" else "$it songs" } ?: "Artist",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
        }
    }
}
