package com.sonora.player.ui.fluid

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * The most colourful shade of [uri]'s artwork, for the app to take on while it plays; null for no artwork or
 * artwork that's all greys (Radioly keeps its own volt then).
 */
@Composable
fun rememberMusicAccent(uri: Uri?): Color? {
    val palette by com.sonora.player.ui.player.rememberArtPalette(uri, emptyList())
    return remember(palette) {
        if (uri == null) return@remember null
        val hsv = FloatArray(3)
        palette.maxByOrNull { c ->
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            // Vivid and not too dark wins; a hint of preference for warmer, lighter tones reads better as an accent.
            hsv[1] * (0.4f + hsv[2])
        }?.takeIf { c ->
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[1] > 0.22f && hsv[2] > 0.16f
        }
    }
}
