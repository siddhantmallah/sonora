package com.sonora.player.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.HomeLayout
import com.sonora.player.data.HomeSection
import com.sonora.player.data.SettingsRepository.Keys
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.AppButton
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.components.bottomBarSpace
import com.sonora.player.ui.components.dragHandle
import com.sonora.player.ui.components.rememberDragReorder
import com.composables.icons.lucide.R as L

/** Sections this build can show: the Play build has no YouTube, and concerts need a key of their own. */
fun homeSections(): List<HomeSection> = HomeSection.entries.filter { s ->
    (com.sonora.player.BuildConfig.YOUTUBE || !s.online) && (s != HomeSection.CONCERTS || com.sonora.player.data.Concerts.available)
}

/** Put Home in your own order, and leave out what you don't use. */
@Composable
fun HomeLayoutScreen(vm: MainViewModel, actions: UiActions) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val layout = remember(s.homeLayout) { HomeLayout.parse(s.homeLayout) }
    val can = remember { homeSections().toSet() }
    val rows = layout.order.filter { it in can }
    fun save(l: HomeLayout) = vm.c.settings.set(Keys.homeLayout, l.store())
    // Rows are moved among the ones shown here; the others keep their place in the stored order.
    fun move(from: Int, to: Int) { if (to in rows.indices) save(layout.move(layout.order.indexOf(rows[from]), layout.order.indexOf(rows[to]))) }
    val drag = rememberDragReorder(54.dp, ::move)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomBarSpace() + 16.dp)) {
        AmbientHeader(
            vm, actions, "Home", onBack = { actions.back() },
            trailing = if (s.homeLayout.isBlank()) null else ({ AppButton(small = true, solid = false, onClick = { vm.c.settings.set(Keys.homeLayout, "") }) { Text("Reset") } }),
        ) {
            Text(
                "Drag to change the order. Switch off what you don't want to see.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            )
        }
        Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
            rows.forEachIndexed { i, section ->
                key(section) {
                    val on = section !in layout.hidden
                    Row(
                        drag.rowModifier(i).fillMaxWidth().height(54.dp).background(MaterialTheme.colorScheme.surfaceContainer).semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("Move up") { move(i, i - 1); true },
                                CustomAccessibilityAction("Move down") { move(i, i + 1); true },
                            )
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(50.dp, 54.dp).dragHandle(drag, i, rows.size), contentAlignment = Alignment.Center) {
                            LIcon(L.drawable.lucide_ic_grip_vertical, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, size = 20.dp)
                        }
                        Text(
                            section.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                        )
                        Switch(
                            on, { save(layout.toggle(section)) },
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = MaterialTheme.colorScheme.primaryContainer, checkedThumbColor = Color.Black,
                                uncheckedThumbColor = Color.White, uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                uncheckedBorderColor = Color.Transparent,
                            ),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                }
            }
        }
    }
}
