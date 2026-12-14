package com.sonora.player.cast

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.cast.DefaultCastOptionsProvider
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/**
 * The Cast options: Media3's own, except that the TV opens Radioly's TV page when it has an app ID
 * ([GoogleCast.RECEIVER_APP_ID]). Without one, exactly Media3's defaults.
 */
@OptIn(UnstableApi::class)
class RadiolyCastOptions : OptionsProvider {
    private val media3 = DefaultCastOptionsProvider()

    override fun getCastOptions(context: Context): CastOptions {
        if (!GoogleCast.TV_PAGE) return media3.getCastOptions(context)
        // Media3's options (as of 1.11), with Radioly's receiver.
        return CastOptions.Builder()
            .setResumeSavedSession(false)
            .setEnableReconnectionService(false)
            .setStopReceiverApplicationWhenEndingSession(true)
            .setReceiverApplicationId(GoogleCast.RECEIVER_APP_ID)
            .setRemoteToLocalEnabled(true)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? =
        media3.getAdditionalSessionProviders(context)
}
