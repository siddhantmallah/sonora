package com.sonora.player.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.composables.icons.lucide.R as L
import com.sonora.player.alarm.Alarm
import com.sonora.player.alarm.AlarmService
import com.sonora.player.alarm.AlarmSound
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.UiActions
import com.sonora.player.ui.components.IosColors
import com.sonora.player.ui.components.IosGroup
import com.sonora.player.ui.components.IosRow
import com.sonora.player.ui.components.IosToggleRow
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.fluid.Island
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** "7:00 AM" or "07:00", as the phone shows the time. */
internal fun alarmTime(context: Context, hour: Int, minute: Int): String =
    LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))

/** The music alarm: when, which days, what plays, and how slowly it comes up. */
@Composable
fun AlarmScreen(vm: MainViewModel, actions: UiActions) {
    val context = LocalContext.current
    val store = vm.c.alarms
    val alarm by store.alarm.collectAsStateWithLifecycle()
    val snoozed by store.snoozedUntil.collectAsStateWithLifecycle()
    val playlists by remember { vm.c.playlists.summaries }.collectAsStateWithLifecycle(emptyList())
    val liked by vm.favorites.collectAsStateWithLifecycle()
    val stations by vm.c.radio.favorites.collectAsStateWithLifecycle()
    val recent by vm.c.radio.recent.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(10_000); value = System.currentTimeMillis() } }

    // What Android still has to allow; looked at again when you come back from its settings.
    var exact by remember { mutableStateOf(store.allowed()) }
    var notices by remember { mutableStateOf(true) }
    var screen by remember { mutableStateOf(true) }
    val nm = remember { context.getSystemService(NotificationManager::class.java) }
    fun look() {
        exact = store.allowed()
        notices = nm.areNotificationsEnabled()
        // The Play edition doesn't ask for this one: there it rings with a notification.
        screen = com.sonora.player.BuildConfig.PLAY || Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent()
    }
    LifecycleResumeEffect(Unit) { look(); store.schedule(); onPauseOrDispose { } }
    val askNotices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { look() }
    fun settings(action: String) {
        runCatching { context.startActivity(Intent(action, Uri.parse("package:${context.packageName}"))) }
            .recoverCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
    }

    fun left(a: Alarm) = a.next(ZonedDateTime.now())?.let { Alarm.span(it.toInstant().toEpochMilli() - System.currentTimeMillis()) }
    fun turn(on: Boolean) {
        if (on && alarm.sound == null) return Island.say(context, "Choose a playlist or station first")
        val a = alarm.copy(on = on)
        store.save(a)
        if (!on) return
        if (Build.VERSION.SDK_INT >= 33 && !nm.areNotificationsEnabled()) askNotices.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (store.allowed()) Island.say(context, "Rings in ${left(a)}")
    }

    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 120 } }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = com.sonora.player.ui.components.bottomBarSpace() + 16.dp)) {
        item { AmbientHeader(vm, actions, "Music alarm", onBack = { actions.back() }) { } }
        item { TimeWheels(alarm.hour, alarm.minute) { h, m -> if (h != alarm.hour || m != alarm.minute) store.save(alarm.copy(hour = h, minute = m)) } }
        item {
            IosGroup {
                row {
                    val line = when {
                        snoozed > now -> "Snoozed, rings in ${Alarm.span(snoozed - now)}"
                        alarm.on && exact -> remember(alarm, now) { "Rings in ${left(alarm)}" }
                        alarm.on -> "Can't ring until you allow it below"
                        else -> "Off"
                    }
                    IosToggleRow("Alarm", L.drawable.lucide_ic_alarm_clock, IosColors.Orange, alarm.on || snoozed > now, subtitle = line) { turn(it) }
                }
                row { Days(alarm.days) { store.save(alarm.copy(days = it)) } }
            }
        }
        if (!exact || !notices || !screen) item {
            IosGroup("Needs your OK") {
                if (!exact) row {
                    IosRow("Allow alarms", L.drawable.lucide_ic_clock, IosColors.Orange, subtitle = "Without this it can't ring") {
                        if (Build.VERSION.SDK_INT >= 31) settings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                    }
                }
                if (!notices) row {
                    IosRow("Allow notifications", L.drawable.lucide_ic_bell, IosColors.Orange, subtitle = "For Snooze and Stop on the lock screen") {
                        runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                    }
                }
                if (!screen) row {
                    IosRow("Allow the full-screen alarm", L.drawable.lucide_ic_smartphone, IosColors.Orange, subtitle = "Opens over the lock screen when it rings") {
                        if (Build.VERSION.SDK_INT >= 34) settings(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                    }
                }
            }
        }
        item {
            IosGroup("Loudness", largeTitle = true, footer = "It starts almost silent and reaches this volume at the end of the fade. Your own volume comes back when you stop it.") {
                row { Fade(alarm.fadeMinutes) { store.save(alarm.copy(fadeMinutes = it)) } }
                row { Volume(alarm.volume) { store.save(alarm.copy(volume = it)) } }
            }
        }
        val lists = playlists.filter { it.songCount > 0 }
        // The one you chose stays in the list, even after you stop following it.
        val picked = (alarm.sound as? AlarmSound.Radio)?.station
        val radio = (stations + recent.take(6) + listOfNotNull(picked)).distinctBy { it.uuid }
        fun pick(s: AlarmSound) = store.save(alarm.copy(sound = s))
        if (lists.isNotEmpty() || liked.isNotEmpty()) item {
            IosGroup("Playlists", largeTitle = true) {
                if (liked.isNotEmpty()) row { Choice("Liked songs", count(liked.size), L.drawable.lucide_ic_heart, alarm.sound == AlarmSound.Liked) { pick(AlarmSound.Liked) } }
                lists.forEach { p ->
                    row { Choice(p.name, count(p.songCount), L.drawable.lucide_ic_list_music, (alarm.sound as? AlarmSound.Playlist)?.id == p.id) { pick(AlarmSound.Playlist(p.id, p.name)) } }
                }
            }
        }
        if (radio.isNotEmpty()) item {
            IosGroup("Stations", largeTitle = true) {
                radio.forEach { s -> row { Choice(s.name, s.subtitle, L.drawable.lucide_ic_radio, picked?.uuid == s.uuid) { pick(AlarmSound.Radio(s)) } } }
            }
        }
        item {
            Text(
                (if (lists.isEmpty() && liked.isEmpty() && radio.isEmpty()) "Make a playlist, or play a station once, and it appears here to choose.\n\n" else "") +
                    "If the music can't play, for example without internet, your phone's own alarm sound rings instead. " +
                    "After a restart, unlock the phone once so the alarm can ring.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 20.dp),
            )
        }
    }
    StatusBarScrim(scrolled)
}

private fun count(n: Int) = if (n == 1) "1 song" else "$n songs"

@Composable
private fun Choice(name: String, line: String, icon: Int, on: Boolean, onClick: () -> Unit) = Box(Modifier.semantics { selected = on }) {
    IosRow(
        name, icon, IosColors.Gray, subtitle = line, chevron = false,
        trailing = { Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { if (on) LIcon(L.drawable.lucide_ic_check, "Chosen", tint = MaterialTheme.colorScheme.primary, size = 20.dp) } },
        onClick = onClick,
    )
}

@Composable
private fun Days(days: Set<Int>, onChange: (Set<Int>) -> Unit) {
    val names = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(Alarm.daysLine(days), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            names.forEachIndexed { i, n ->
                val on = i + 1 in days
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable(role = Role.Checkbox) { onChange(if (on) days - (i + 1) else days + (i + 1)) }
                        .semantics { selected = on; contentDescription = n },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        n.take(1), Modifier.clearAndSetSemantics { }, color = if (on) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun Fade(minutes: Int, onPick: (Int) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
    Text("Fade in over", style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(10.dp))
    val shape = RoundedCornerShape(50)
    Row(Modifier.fillMaxWidth().height(44.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(4.dp)) {
        listOf(1, 5, 10, 15).forEach { m ->
            val on = m == minutes
            Box(
                Modifier.weight(1f).height(36.dp).clip(shape).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onPick(m) }.semantics { selected = on },
                contentAlignment = Alignment.Center,
            ) { Text("$m min", color = if (on) Color.Black else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun Volume(percent: Int, onSet: (Int) -> Unit) {
    var at by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
        Row {
            Text("Volume", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("${at.toInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ThinSlider(at.toInt(), 10..100, Modifier.padding(vertical = 6.dp), label = "Alarm volume", onChange = { at = it.toFloat() }, onDone = { onSet(at.toInt()) })
    }
}

private val ROW = 46.dp

/** The hour and minute as two wheels, like the iPhone's clock. */
@Composable
private fun TimeWheels(hour: Int, minute: Int, onChange: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val is24 = remember { DateFormat.is24HourFormat(context) }
    var h by remember(hour) { mutableIntStateOf(hour) }
    var m by remember(minute) { mutableIntStateOf(minute) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(ROW).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (is24) Wheel(24, h, "Hour", { "%02d".format(it) }) { h = it; onChange(h, m) }
            else Wheel(12, h % 12, "Hour", { if (it == 0) "12" else "$it" }) { h = it + if (h >= 12) 12 else 0; onChange(h, m) }
            Text(":", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            Wheel(60, m, "Minute", { "%02d".format(it) }) { m = it; onChange(h, m) }
            if (!is24) Row(
                Modifier.padding(start = 4.dp).height(34.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(2.dp),
            ) {
                listOf("AM" to 0, "PM" to 12).forEach { (name, add) ->
                    val on = (h >= 12) == (add == 12)
                    Box(
                        Modifier.size(46.dp, 30.dp).clip(RoundedCornerShape(50)).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable(role = Role.RadioButton) { h = h % 12 + add; onChange(h, m) }.semantics { selected = on },
                        contentAlignment = Alignment.Center,
                    ) { Text(name, color = if (on) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

/** An endless wheel of [count] values, five in view, that settles with one in the middle. */
@Composable
private fun Wheel(count: Int, value: Int, name: String, label: (Int) -> String, onPick: (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = count * 100 + value - 2)
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onPick)
    val middle by remember { derivedStateOf { list.firstVisibleItemIndex + 2 + if (list.firstVisibleItemScrollOffset * 2 > (list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: Int.MAX_VALUE)) 1 else 0 } }
    // Saved once it has come to rest.
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.drop(1).collect { if (!it) pick(middle % count) } }
    LazyColumn(
        Modifier.size(84.dp, ROW * 5).semantics { contentDescription = "$name, ${label(middle % count)}" }, state = list,
        flingBehavior = rememberSnapFlingBehavior(list), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count * 200) { i ->
            val away = kotlin.math.abs(i - middle)
            Box(
                Modifier.size(84.dp, ROW).graphicsLayer { alpha = when (away) { 0 -> 1f; 1 -> 0.45f; else -> 0.2f } }
                    .clickable(interactionSource = null, indication = null) { scope.launch { list.animateScrollToItem(i - 2) } },
                contentAlignment = Alignment.Center,
            ) { Text(label(i % count), fontSize = 28.sp, fontWeight = if (away == 0) FontWeight.SemiBold else FontWeight.Normal, color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}
