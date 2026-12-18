package com.sonora.player.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import com.sonora.player.ui.components.TextInputDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.EmptyState
import com.sonora.player.ui.components.LIcon
import com.sonora.player.youtube.hiResThumb

/** A playlist, album or DJ mix you saved from online: play it, shuffle it, rename it or let it go. */
@Composable
fun SavedListScreen(vm: MainViewModel, actions: UiActions, id: String) {
    val all by vm.c.savedLists.lists.collectAsStateWithLifecycle()
    val l = all.firstOrNull { it.id == id }
    if (l == null) {
        Box(Modifier.fillMaxSize()) { EmptyState(L.drawable.lucide_ic_list_music, "Not saved any more", "It was removed from your library.") }
        return
    }
    var renaming by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val tracks = remember(l.songs) { l.songs.map { com.sonora.player.data.Track.Online(it) } }
    val cover = l.art?.let { hiResThumb(it, 720) ?: it }?.let(Uri::parse)
    HeroStatusBar(list)
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace())) {
        item(key = "hero") {
            CollectionHero(
                tracks, l.title, listOf(if (l.fromDj) "Made by the DJ" else l.subtitle, "${l.songs.size} songs").filter { it.isNotBlank() }.joinToString(" · "),
                heroColors(cover, listOf(Color(0xFF3B2F8F), Color(0xFFB4235A))), actions,
                badge = { LIcon(L.drawable.lucide_ic_list_music, null, tint = Color.White, size = 22.dp) },
                cover = cover, coverShape = RoundedCornerShape(14.dp),
                topActions = {
                    HeroCircle(L.drawable.lucide_ic_pencil, "Rename") { renaming = true }
                    HeroCircle(L.drawable.lucide_ic_download, "Download all") { vm.downloads.download(l.songs) }
                },
                like = true to { vm.c.savedLists.remove(l.id); actions.back() },
                onPlay = { vm.playYt(l.songs) }, onShuffle = { vm.smartShuffle(tracks) },
            )
        }
        if (l.fromDj && l.subtitle.isNotBlank()) item {
            Text(
                l.subtitle, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        item { com.sonora.player.ui.components.SectionHeader("Songs") }
        itemsIndexed(l.songs, key = { i, s -> "s$i-${s.videoId}" }) { i, s ->
            com.sonora.player.ui.youtube.YtSongRow(s, vm, actions) { vm.playYt(l.songs, i) }
        }
    }
    if (renaming) TextInputDialog("Rename", l.title, "Save", { renaming = false }) { vm.c.savedLists.rename(l.id, it); renaming = false }
}

