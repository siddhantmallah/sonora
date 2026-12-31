package com.sonora.player.alarm

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.sonora.player.container
import com.sonora.player.ui.components.Artwork
import com.sonora.player.ui.theme.appFontFamily
import kotlinx.coroutines.delay
import java.util.Date

/** The ringing alarm, over the lock screen: the time, what's playing, Snooze and Stop. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        setContent {
            val now by Ringing.state.collectAsState()
            // Stopped here, from the notification or by pausing the music.
            LaunchedEffect(now == null) { if (now == null) finish() }
            // Dark whatever the app's theme: a song without a cover must not light up the bedroom.
            MaterialTheme(darkColorScheme(surfaceContainerHighest = Color(0xFF1C1C1E), surfaceContainerHigh = Color(0xFF1C1C1E), surfaceContainer = Color(0xFF1C1C1E))) {
                // Without the theme's wider letter spacing.
                CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) { now?.let { AlarmFace(it) { what -> AlarmService.tell(this, what) } } }
            }
        }
    }

    companion object {
        fun open(context: Context) {
            // Behind a lock its notification opens it instead.
            if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return
            context.startActivity(Intent(context, AlarmActivity::class.java))
        }
    }
}

@Composable
private fun AlarmFace(now: Ringing.Now, tell: (String) -> Unit) {
    val context = LocalContext.current
    val c = remember { context.container }
    val state by c.playerConnection.state.collectAsState()
    val font = appFontFamily(c.settings.state.collectAsState().value.fontStyle)
    val clock by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(1000L - value % 1000L) } }
    val is24 = remember { DateFormat.is24HourFormat(context) }
    val dim = Color.White.copy(alpha = 0.62f)
    // Its cover and title once it's really playing; until then what's loaded can still be last night's song.
    val playing = !now.tone && state.isPlaying

    val top: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                DateFormat.format(if (is24) "HH:mm" else "h:mm", Date(clock)).toString(), color = Color.White, fontSize = 92.sp, lineHeight = 100.sp,
                fontWeight = FontWeight.Light, fontFamily = font, letterSpacing = (-2).sp, maxLines = 1,
            )
            Text(DateFormat.format("EEEE, d MMMM", Date(clock)).toString(), color = dim, fontSize = 17.sp, fontFamily = font)
        }
    }
    val song: @Composable (Boolean) -> Unit = { wide ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (!now.tone && !wide) {
                Artwork(if (playing) state.artUri else null, Modifier.size(168.dp), RoundedCornerShape(22.dp))
                Spacer(Modifier.height(20.dp))
            }
            Text(
                if (playing) state.title else now.name, color = Color.White, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, fontFamily = font,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            val line = when {
                now.tone -> "Couldn't play, so this is your phone's alarm sound"
                playing && state.title != now.name -> now.name
                playing -> state.artist
                else -> "Starting"
            }
            Text(line, color = dim, fontSize = 15.sp, lineHeight = 20.sp, fontFamily = font, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
    val buttons: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Pill("Snooze ${AlarmService.SNOOZE_MINUTES} min", Color(0xFFEFFF1A), Color.Black, font) { tell(AlarmService.SNOOZE) }
            Pill("Stop", Color.White.copy(alpha = 0.14f), Color.White, font) { tell(AlarmService.STOP) }
            if (!now.tone) Text(
                "Stop alarm, keep the music", color = dim, fontSize = 15.sp, fontFamily = font,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(role = Role.Button) { tell(AlarmService.KEEP) }.padding(horizontal = 18.dp, vertical = 14.dp),
            )
        }
    }
    val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { top(); Spacer(Modifier.height(16.dp)); song(true) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { buttons() }
        } else Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.5f))
            top()
            Spacer(Modifier.weight(0.6f))
            song(false)
            Spacer(Modifier.weight(1f))
            buttons()
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Pill(text: String, back: Color, ink: Color, font: androidx.compose.ui.text.font.FontFamily?, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(50)).background(back).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, fontFamily = font) }
}
