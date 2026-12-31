package com.sonora.player.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.data.SettingsRepository.Keys
import com.sonora.player.playback.SafeListening
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.IosColors
import com.sonora.player.ui.components.IosGroup
import com.sonora.player.ui.components.IosToggleRow
import com.sonora.player.ui.components.bottomBarSpace
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import com.composables.icons.lucide.R as L

/** This week on headphones, against the World Health Organization's safe amount. */
@Composable
fun HearingScreen(vm: MainViewModel, actions: UiActions) {
    val days by vm.c.hearing.days.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val today = remember(days) { LocalDate.now() }
    val week = remember(days) { SafeListening.week(days, today) }
    val dose = week.sumOf { it.second.dose.toDouble() }
    val percent = Math.round(dose * 100).toInt()
    val minutes = week.sumOf { it.second.minutes.toDouble() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomBarSpace() + 16.dp)) {
        AmbientHeader(vm, actions, "Volume", onBack = { actions.back() })
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        ) {
            Text(
                if (minutes < 1) "No headphone listening this week" else "$percent% of a safe week", style = MaterialTheme.typography.titleLarge,
                color = if (dose >= 1) IosColors.Orange else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    minutes < 1 -> "Play something on headphones and it's counted here."
                    dose >= 1 -> "${time(minutes)} on headphones in the last 7 days. Turn it down a little to rest your ears."
                    else -> "${time(minutes)} on headphones in the last 7 days."
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 18.dp),
            )
            // A day's bar is full at a seventh of the week's amount, or at the loudest day when that's more.
            val top = maxOf(1f / 7f, week.maxOf { it.second.dose })
            Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                week.forEach { (date, day) ->
                    val name = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clearAndSetSemantics {
                            contentDescription = "$name, ${time(day.minutes.toDouble())}, ${Math.round(day.dose * 100)}% of a safe week"
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            if (day.dose > 0f) Box(
                                Modifier.fillMaxWidth().fillMaxHeight((day.dose / top).coerceIn(0.04f, 1f)).clip(RoundedCornerShape(8.dp))
                                    .background(if (day.dose > 1f / 7f) IosColors.Orange else MaterialTheme.colorScheme.primaryContainer),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            name, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
                            color = if (date == today) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        IosGroup(footer = "The World Health Organization's safe amount is 40 hours a week at 80 decibels, and half the time for every 3 decibels more. Radioly works out how loud it is from the volume you've set, so it's an estimate. It's kept on this phone.") {
            row {
                IosToggleRow("Tell me when it's too much", L.drawable.lucide_ic_ear, IosColors.Gray, s.hearingWarning, subtitle = "One notification a week at most") {
                    vm.c.settings.set(Keys.hearingWarning, it)
                }
            }
        }
    }
}

private fun time(minutes: Double): String {
    val m = Math.round(minutes).toInt()
    return if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60} min"
}
