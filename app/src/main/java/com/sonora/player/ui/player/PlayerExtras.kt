package com.sonora.player.ui.player

import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.player.playback.AudioInfo
import com.sonora.player.playback.OutputType
import com.sonora.player.ui.MainViewModel
import com.sonora.player.ui.components.IosColors
import com.sonora.player.ui.components.LIcon
import com.sonora.player.ui.theme.Brand
import com.composables.icons.lucide.R as L

/** System media-volume slider that stays in sync with the hardware buttons. */
@Composable
fun VolumeSlider(
    track: Color = Color.White.copy(alpha = 0.22f),
    fill: Color = Color.White.copy(alpha = 0.85f),
    iconTint: Color = Color.White.copy(alpha = 0.6f),
) {
    val context = LocalContext.current
    val am = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()) }
    var dragging by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (!dragging) level = am.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    // The step last sent to the system. A drag reports every finger move, but the volume only has a few steps, so
    // the system is only told when the step actually changes. Taps and the start of a drag always send.
    val sentStep = remember { intArrayOf(-1) }
    fun set(f: Float, always: Boolean = false) {
        level = f.coerceIn(0f, 1f)
        val step = (level * max).toInt()
        if (always || step != sentStep[0]) {
            sentStep[0] = step
            am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        }
    }

    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        LIcon(L.drawable.lucide_ic_volume, null, tint = iconTint, size = 16.dp)
        Box(
            Modifier.weight(1f).height(28.dp).padding(horizontal = 10.dp)
                // TalkBack: a volume slider it can read and adjust.
                .semantics {
                    contentDescription = "Volume"
                    stateDescription = "${kotlin.math.round(level * 100).toInt()}%"
                    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(level, 0f..1f, steps = (max - 1).coerceAtLeast(0))
                    setProgress { set(it, always = true); true }
                }
                .pointerInput(Unit) { detectTapGestures { set(it.x / size.width, always = true) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true; set(it.x / size.width, always = true) },
                        onDragEnd = { dragging = false; if (sentStep[0] >= 0) level = sentStep[0] / max.toFloat() },
                        onDragCancel = { dragging = false },
                    ) { ch, _ -> ch.consume(); set(ch.position.x / size.width) }
                },
        ) {
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val y = size.height / 2
                val w = (if (dragging) 8.dp else 5.dp).toPx()
                drawLine(track, Offset(0f, y), Offset(size.width, y), w, StrokeCap.Round)
                drawLine(fill, Offset(0f, y), Offset(size.width * level, y), w, StrokeCap.Round)
            }
        }
        LIcon(L.drawable.lucide_ic_volume_2, null, tint = iconTint, size = 16.dp)
    }
}

private fun iconFor(type: OutputType) = when (type) {
    OutputType.BLUETOOTH -> L.drawable.lucide_ic_bluetooth
    OutputType.USB -> L.drawable.lucide_ic_usb
    OutputType.WIRED -> L.drawable.lucide_ic_headphones
    else -> L.drawable.lucide_ic_smartphone
}

/** Shows where audio is playing (e.g. "OnePlus Bullets · AAC"); tapping opens the Connected device sheet. */
@Composable
fun OutputPill(vm: MainViewModel, onClick: () -> Unit) {
    val output by vm.output.collectAsStateWithLifecycle()
    val casting by com.sonora.player.cast.CastState.target.collectAsStateWithLifecycle()
    val label = casting?.name ?: buildString {
        append(if (output.type == OutputType.SPEAKER) "This phone" else output.deviceName ?: output.type.label)
        output.codec?.let { append(" · ").append(it.name) }
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = if (output.type == OutputType.SPEAKER) 0.08f else 0.14f),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp).widthIn(max = 200.dp), verticalAlignment = Alignment.CenterVertically) {
            if (casting != null) LIcon(L.drawable.lucide_ic_cast, null, tint = Brand.Gold, size = 15.dp)
            else LIcon(iconFor(output.type), null, tint = if (output.codec?.isHighQuality == true) Brand.Gold else Color.White, size = 15.dp)
            Spacer(Modifier.width(6.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Radioly's own "Playing on" sheet (liquid glass, inside the player): the device you're listening on, big in the
 * middle with its codec, a thick glass volume bar, then where else the sound can go (phone, Bluetooth, wired, USB,
 * TVs and speakers to cast to).
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.OutputSheet(
    vm: MainViewModel,
    audio: AudioInfo,
    haze: dev.chrisbanes.haze.HazeState,
    onAudioDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    val output by vm.output.collectAsStateWithLifecycle()
    // While casting, the music plays on the TV or speaker, so that's the device at the top (and its own volume rules).
    val casting by com.sonora.player.cast.CastState.target.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var choices by remember { mutableStateOf(vm.c.output.availableOutputs()) }
    var selected by remember { mutableStateOf(vm.c.output.preferredDeviceId) }
    LaunchedEffect(output) { choices = vm.c.output.availableOutputs() }
    val dim = Color.White.copy(alpha = 0.6f)

    GlassSheet(haze, onDismiss) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Playing on", style = MaterialTheme.typography.titleMedium, color = dim)
            Spacer(Modifier.height(16.dp))
            // ---- The device, big and centred, with a soft halo.
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(92.dp).clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.04f)))),
                )
                Box(
                    Modifier.size(70.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { LIcon(if (casting != null) L.drawable.lucide_ic_cast else iconFor(output.type), null, tint = Color.White, size = 32.dp) }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                casting?.name ?: if (output.type == OutputType.SPEAKER) "This phone" else output.deviceName ?: output.type.label,
                style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val codec = output.codec
            val link = when {
                casting != null -> if (casting?.kind == com.sonora.player.cast.CastTarget.Kind.GOOGLE_CAST) "Google Cast" else "DLNA"
                codec != null -> listOfNotNull(codec.name, codec.detail, codec.sampleRateHz.takeIf { it > 0 }?.let { AudioInfo.khz(it) })
                    .joinToString(" · ")
                output.type == OutputType.BLUETOOTH -> "Bluetooth"
                output.type == OutputType.USB -> if (output.bitPerfectActive) "USB DAC · bit-perfect" else "USB DAC"
                else -> output.type.label
            }
            // The song's own format, then how it reaches the device; once when they're the same (AAC over AAC).
            val src = audio.summary
            Text(
                if (src == null || src == link) link else "$src → $link",
                color = dim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .clickable(onClickLabel = "Audio details", role = androidx.compose.ui.semantics.Role.Button, onClick = onAudioDetails)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )

            // ---- Volume: a thick bar of glass that fills with light.
            // The phone's volume; a cast device keeps its own (its remote, or the TV's buttons).
            if (casting == null) {
                Spacer(Modifier.height(18.dp))
                GlassVolumeBar()
            }
        }

        // ---- Where the sound goes.
        Spacer(Modifier.height(20.dp))
        Text("Output", style = MaterialTheme.typography.labelLarge, color = dim, modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
        Column(Modifier.fillMaxWidth().glassGroup()) {
            OutputRow("Automatic", "Bluetooth when connected", L.drawable.lucide_ic_sparkles, selected == -1, divider = choices.isNotEmpty()) {
                selected = -1; vm.c.playerConnection.setOutputDevice(-1)
            }
            choices.forEachIndexed { i, c ->
                OutputRow(c.name, c.type.label, iconFor(c.type), selected == c.id, divider = i < choices.lastIndex) {
                    selected = c.id; vm.c.playerConnection.setOutputDevice(c.id)
                }
            }
            Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.10f)))
            OutputRow("Pair a new device", "Bluetooth settings", L.drawable.lucide_ic_plus, false, divider = false) {
                runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }

        Spacer(Modifier.height(18.dp))
        CastSection(vm)
        Spacer(Modifier.height(6.dp))
    }
}

/** The system media volume as a thick glass bar that fills with light; drag or tap anywhere on it. */
@Composable
private fun GlassVolumeBar() {
    val context = LocalContext.current
    val am = remember { context.getSystemService(AudioManager::class.java) }
    val max = remember { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (!dragging) level = am.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), ContextCompat.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    val sentStep = remember { intArrayOf(-1) }
    fun set(f: Float, always: Boolean = false) {
        level = f.coerceIn(0f, 1f)
        val step = kotlin.math.round(level * max).toInt()
        if (always || step != sentStep[0]) { sentStep[0] = step; am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
    }
    val shown by androidx.compose.animation.core.animateFloatAsState(level, androidx.compose.animation.core.spring(stiffness = if (dragging) 3000f else 400f), label = "vol")
    val shape = RoundedCornerShape(18.dp)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
    // Where the icon and the % sit, as a share of the bar, so each turns dark only once the light actually reaches it.
    val iconEdge = with(androidx.compose.ui.platform.LocalDensity.current) { (16.dp + 10.dp).toPx() / constraints.maxWidth.coerceAtLeast(1) }
    val textEdge = with(androidx.compose.ui.platform.LocalDensity.current) { 1f - (16.dp + 30.dp).toPx() / constraints.maxWidth.coerceAtLeast(1) }
    Box(
        Modifier.fillMaxWidth().height(52.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Volume"
                stateDescription = "${kotlin.math.round(level * 100).toInt()}%"
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(level, 0f..1f, steps = (max - 1).coerceAtLeast(0))
                setProgress { set(it, always = true); true }
            }
            .clip(shape).background(Color.White.copy(alpha = 0.10f))
            .border(0.6.dp, Color.White.copy(alpha = 0.16f), shape)
            .pointerInput(Unit) { detectTapGestures { set(it.x / size.width, always = true) } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; set(it.x / size.width, always = true) },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { ch, _ -> ch.consume(); set(ch.position.x / size.width) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // The lit part.
        Box(Modifier.fillMaxWidth(shown).fillMaxHeight().background(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.78f), Color.White.copy(alpha = 0.95f)))))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            LIcon(
                if (level < 0.01f) L.drawable.lucide_ic_volume_x else if (level < 0.5f) L.drawable.lucide_ic_volume_1 else L.drawable.lucide_ic_volume_2,
                null, tint = if (shown > iconEdge) Color.Black.copy(alpha = 0.75f) else Color.White, size = 20.dp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${kotlin.math.round(level * 100).toInt()}%",
                color = if (shown > textEdge) Color.Black.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            )
        }
    }
    }
}

/**
 * "Cast to": Chromecast / Google TV devices (found by Android's media router) and DLNA TVs and speakers (found on the
 * Wi-Fi), in one list. While casting, the device shows at the top with a Stop button.
 */
@Composable
private fun CastSection(vm: MainViewModel) {
    val context = LocalContext.current
    val dim = Color.White.copy(alpha = 0.62f)
    val casting by com.sonora.player.cast.CastState.target.collectAsStateWithLifecycle()
    val googleCast = com.sonora.player.cast.GoogleCast.rememberRoutes()
    val castRoutes = googleCast.routes
    var dlna by remember { mutableStateOf<List<com.sonora.player.cast.DlnaDevice>>(emptyList()) }
    var searching by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            searching = true
            dlna = com.sonora.player.cast.DlnaDiscovery.discover(context, vm.c.http)
            searching = false
            kotlinx.coroutines.delay(15_000)
        }
    }
    // A TV that speaks both shows once, as Google Cast (smoother hand-over).
    val castNames = castRoutes.map { it.name }.toSet()
    val dlnaShown = dlna.filter { it.name !in castNames }

    Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Cast to", style = MaterialTheme.typography.labelLarge, color = dim, modifier = Modifier.weight(1f))
        if (searching) Text("Searching…", style = MaterialTheme.typography.labelSmall, color = dim)
    }
    Column(Modifier.fillMaxWidth().glassGroup()) {
        val now = casting
        if (now != null) {
            OutputRow(now.name, "Playing here now · tap to stop casting", L.drawable.lucide_ic_cast, true, divider = castRoutes.isNotEmpty() || dlnaShown.isNotEmpty()) {
                vm.c.playerConnection.stopCasting()
                googleCast.stop()
            }
        }
        castRoutes.filter { it.name != now?.name }.forEachIndexed { i, route ->
            OutputRow(route.name, "Google Cast", L.drawable.lucide_ic_cast, false, divider = i < castRoutes.lastIndex || dlnaShown.isNotEmpty()) {
                if (now?.kind == com.sonora.player.cast.CastTarget.Kind.DLNA) vm.c.playerConnection.stopCasting()
                route.select()
            }
        }
        dlnaShown.filter { it.name != now?.name }.forEachIndexed { i, d ->
            OutputRow(d.name, "DLNA · smart TV / speaker", L.drawable.lucide_ic_tv, false, divider = i < dlnaShown.lastIndex) {
                if (now?.kind == com.sonora.player.cast.CastTarget.Kind.GOOGLE_CAST) googleCast.stop()
                vm.c.playerConnection.castToDlna(d)
            }
        }
        // Radioly's TV page can show the song's music video behind it. Only for Google Cast TVs (DLNA TVs draw their own screen).
        if (com.sonora.player.cast.GoogleCast.TV_PAGE && com.sonora.player.BuildConfig.YOUTUBE &&
            (now?.kind == com.sonora.player.cast.CastTarget.Kind.GOOGLE_CAST || (now == null && castRoutes.isNotEmpty()))
        ) {
            val tvVideo = vm.c.settings.state.collectAsStateWithLifecycle().value.tvVideo
            val flip = { on: Boolean ->
                vm.c.settings.set(com.sonora.player.data.SettingsRepository.Keys.tvVideo, on)
                com.sonora.player.cast.GoogleCast.sendTvSettings(context, on)
            }
            Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.10f)))
            Row(
                Modifier.fillMaxWidth().clickable { flip(!tvVideo) }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                    LIcon(L.drawable.lucide_ic_film, null, tint = Color.White.copy(alpha = 0.85f), size = 18.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Music videos on the TV", style = MaterialTheme.typography.bodyLarge, color = Color.White, maxLines = 1)
                    Text("The song's video plays behind it, silently", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.55f), maxLines = 1)
                }
                androidx.compose.material3.Switch(checked = tvVideo, onCheckedChange = { flip(it) })
            }
        }
        if (now == null && castRoutes.isEmpty() && dlnaShown.isEmpty()) {
            // Nothing to cast to: one quiet row instead of a paragraph.
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                    LIcon(L.drawable.lucide_ic_tv, null, tint = Color.White.copy(alpha = 0.7f), size = 18.dp)
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    if (searching) "Looking for TVs and speakers…" else "No TVs on this Wi-Fi",
                    style = MaterialTheme.typography.bodyMedium, color = dim,
                )
            }
        }
    }
}

@Composable
private fun GlassButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(46.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun OutputRow(title: String, subtitle: String, icon: Int, selected: Boolean, divider: Boolean, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(if (selected) Color.White else Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) { LIcon(icon, null, tint = if (selected) Color.Black else Color.White.copy(alpha = 0.85f), size = 18.dp) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.55f), maxLines = 1)
            }
            if (selected) LIcon(L.drawable.lucide_ic_check, "Selected", tint = Color.White, size = 20.dp)
        }
        if (divider) Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(0.5.dp).background(Color.White.copy(alpha = 0.10f)))
    }
}
