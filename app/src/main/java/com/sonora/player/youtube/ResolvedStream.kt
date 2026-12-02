package com.sonora.player.youtube

/** A direct, playable stream URL for a YouTube video (see the flavor's StreamResolver). */
data class ResolvedStream(val url: String, val mimeType: String?, val bitrate: Int, val codec: String?, val expiresAt: Long)
