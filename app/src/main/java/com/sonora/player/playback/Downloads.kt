package com.sonora.player.playback

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.sonora.player.R
import com.sonora.player.container
import com.sonora.player.youtube.YtIds
import com.sonora.player.youtube.InnerTube
import com.sonora.player.youtube.YouTubeRepository
import com.sonora.player.youtube.YtSong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

enum class DlState { QUEUED, DOWNLOADING, DONE, FAILED }

/**
 * Offline downloads for YouTube Music tracks. Files live in their own never-evicted cache keyed "yt:<videoId>",
 * so playback finds them first and works with no connection at all.
 */
@OptIn(UnstableApi::class)
class Downloads(
    private val context: Context,
    http: OkHttpClient,
    databaseProvider: DatabaseProvider,
    private val yt: YouTubeRepository,
) {
    val cache = SimpleCache(File(context.filesDir, "downloads"), NoOpCacheEvictor(), databaseProvider)

    /** Cache key used by both the downloader and the player for YouTube streams. */
    val keyFactory = CacheKeyFactory { spec: DataSpec ->
        if (spec.uri.scheme == "ytm") "yt:${spec.uri.schemeSpecificPart}" else spec.key ?: spec.uri.toString()
    }

    /**
     * Key the player reads the offline store with. A download that's still running or failed has only part of the
     * file, and the rest would come from a freshly resolved stream that may be a different encoding: splicing the two
     * corrupts playback, so those are skipped (the song streams instead). Finished downloads, and songs with no known
     * download state, use the same key as [keyFactory], so everything already downloaded keeps playing offline.
     */
    val playbackKeyFactory = CacheKeyFactory { spec: DataSpec ->
        val key = keyFactory.buildCacheKey(spec)
        if (spec.uri.scheme != "ytm") return@CacheKeyFactory key
        when (_states.value[spec.uri.schemeSpecificPart]) {
            DlState.QUEUED, DlState.DOWNLOADING, DlState.FAILED -> "$key#incomplete"
            else -> key
        }
    }

    private val resolving = ResolvingDataSource.Factory(YouTubeDataSource.Factory(OkHttpDataSource.Factory(http).setUserAgent(InnerTube.USER_AGENT)) { yt.resolver.forget(it) }) { spec ->
        if (spec.uri.scheme != "ytm") return@Factory spec
        val id = spec.uri.schemeSpecificPart
        val stream = try { yt.resolver.resolve(id, dataSaver = false) } catch (e: Exception) { throw IOException("Couldn't resolve $id", e) }
        spec.buildUpon().setUri(Uri.parse(stream.url)).setKey("yt:$id").build()
    }

    val manager: DownloadManager = DownloadManager(
        context, databaseProvider, cache,
        CacheDataSource.Factory().setCache(cache).setCacheKeyFactory(keyFactory).setUpstreamDataSourceFactory(resolving),
        Executors.newFixedThreadPool(2),
    ).apply { maxParallelDownloads = 2 }

    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    /** videoId → state. */
    val states: StateFlow<Map<String, DlState>> = _states.asStateFlow()

    init {
        manager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(dm: DownloadManager, download: Download, finalException: Exception?) {
                val before = _states.value[download.request.id]
                refresh()
                announce(download, before)
            }
            override fun onDownloadRemoved(dm: DownloadManager, download: Download) = refresh()
            override fun onInitialized(dm: DownloadManager) = refresh()
        })
        refresh()
    }

    private fun refresh() {
        val out = HashMap<String, DlState>()
        runCatching {
            manager.downloadIndex.getDownloads().use { c ->
                while (c.moveToNext()) {
                    val d = c.download
                    out[d.request.id] = when (d.state) {
                        Download.STATE_COMPLETED -> DlState.DONE
                        Download.STATE_DOWNLOADING -> DlState.DOWNLOADING
                        Download.STATE_FAILED -> DlState.FAILED
                        else -> DlState.QUEUED
                    }
                }
            }
        }
        _states.value = out
    }

    fun isDownloaded(videoId: String) = _states.value[videoId] == DlState.DONE

    /** Songs started from one tap that are still on their way, so a batch gets one "all done" message. */
    private val batch = LinkedHashSet<String>()
    private var batchSize = 0

    private fun toast(text: String) =
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            com.sonora.player.ui.fluid.Island.say(context, text)
        }

    private fun titleOf(d: Download) = runCatching { String(d.request.data) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "song"

    /** Tells you when a download finishes or fails (one message for a whole album or playlist). */
    private fun announce(d: Download, before: DlState?) {
        val id = d.request.id
        when (d.state) {
            Download.STATE_COMPLETED -> if (before != DlState.DONE && id in batch) {
                batch.remove(id)
                batchDone++
                if (batchSize <= 1) toast("Downloaded “${titleOf(d)}”") else if (batch.isEmpty()) batchSummary()
            }
            Download.STATE_FAILED -> if (before != DlState.FAILED && id in batch) {
                batch.remove(id)
                batchFailed++
                if (batchSize <= 1) toast("Couldn't download “${titleOf(d)}”. Check your connection.")
                else if (batch.isEmpty()) batchSummary()
            }
        }
    }

    private var batchDone = 0
    private var batchFailed = 0

    /** One message when an album or playlist finishes: all of it, or how much made it. */
    private fun batchSummary() {
        toast(
            when {
                batchFailed == 0 -> "All $batchDone songs downloaded"
                batchDone == 0 -> "Couldn't download these songs. Check your connection."
                else -> "Downloaded $batchDone of ${batchDone + batchFailed} songs. $batchFailed couldn't download."
            },
        )
    }

    /** Starts downloading [songs] and says what's happening (new, already saved, or already on its way). */
    fun download(songs: List<YtSong>) {
        // SoundCloud only streams: its songs stay online.
        val here = songs.filterNot { YtIds.isSoundCloud(it.videoId) }
        if (here.size < songs.size) { if (here.isEmpty()) toast("SoundCloud songs can't be downloaded") else download(here); return }
        val states = _states.value
        val fresh = songs.filter { states[it.videoId] != DlState.DONE && states[it.videoId] != DlState.DOWNLOADING && states[it.videoId] != DlState.QUEUED }
        when {
            songs.isEmpty() -> return
            fresh.isEmpty() && songs.all { states[it.videoId] == DlState.DONE } ->
                toast(if (songs.size == 1) "Already downloaded" else "All ${songs.size} songs are already downloaded")
            fresh.isEmpty() -> toast(if (songs.size == 1) "Already downloading" else "These songs are already downloading")
            fresh.size == 1 -> toast("Downloading “${fresh[0].title}”")
            else -> {
                val saved = songs.count { states[it.videoId] == DlState.DONE }
                val going = songs.size - fresh.size - saved
                val notes = listOfNotNull(saved.takeIf { it > 0 }?.let { "$it already downloaded" }, going.takeIf { it > 0 }?.let { "$it already on the way" })
                toast("Downloading ${fresh.size} songs" + if (notes.isEmpty()) "" else " (${notes.joinToString(", ")})")
            }
        }
        if (fresh.isNotEmpty()) {
            if (batch.isEmpty()) { batchSize = 0; batchDone = 0; batchFailed = 0 }
            batch += fresh.map { it.videoId }
            batchSize += fresh.size
        }
        yt.remember(songs)
        for (s in fresh) {
            val req = DownloadRequest.Builder(s.videoId, Uri.parse("ytm:${s.videoId}"))
                .setCustomCacheKey("yt:${s.videoId}")
                .setData(s.title.toByteArray())
                .build()
            DownloadService.sendAddDownload(context, SonoraDownloadService::class.java, req, false)
        }
    }

    fun remove(videoId: String) {
        batch.remove(videoId)
        DownloadService.sendRemoveDownload(context, SonoraDownloadService::class.java, videoId, false)
        toast("Removed from downloads")
    }

    /** Whether [videoId] is waiting or downloading right now (so its menu offers Cancel instead of Download). */
    fun isPending(videoId: String) = _states.value[videoId].let { it == DlState.QUEUED || it == DlState.DOWNLOADING }

    /** Stops a song that's waiting or downloading and throws away what was fetched so far. */
    fun cancel(videoId: String) {
        // A cancelled song no longer counts toward the batch's "all done" message.
        if (batch.remove(videoId)) batchSize = (batchSize - 1).coerceAtLeast(0)
        DownloadService.sendRemoveDownload(context, SonoraDownloadService::class.java, videoId, false)
        toast("Download cancelled")
    }

    /** Stops every download that hasn't finished (finished ones stay). */
    fun cancelAll() {
        val pending = _states.value.filter { it.value != DlState.DONE }.keys
        if (pending.isEmpty()) return
        batch.clear()
        pending.forEach { DownloadService.sendRemoveDownload(context, SonoraDownloadService::class.java, it, false) }
        toast(if (pending.size == 1) "Download cancelled" else "Cancelled ${pending.size} downloads")
    }

    /** Approximate space used by downloads. */
    fun bytesUsed(): Long = runCatching { cache.cacheSpace }.getOrDefault(0L)
}

/** Foreground service that runs downloads with a progress notification, even with the app closed. */
@OptIn(UnstableApi::class)
class SonoraDownloadService : DownloadService(
    FOREGROUND_ID, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, CHANNEL_ID, R.string.downloads_channel, 0,
) {
    override fun getDownloadManager(): DownloadManager = container.downloads.manager

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val left = downloads.count { it.state != Download.STATE_COMPLETED }
        val base = DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this, R.drawable.ic_stat_sonora, openApp(),
            if (left == 1) "Downloading 1 song" else "Downloading $left songs",
            downloads, notMetRequirements,
        )
        // Same notification, plus a Cancel button that stops everything still downloading.
        val cancel = android.app.PendingIntent.getService(
            this, 1, Intent(this, SonoraDownloadService::class.java).setAction(ACTION_CANCEL_ALL),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder.recoverBuilder(this, base)
            .setActions(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    private fun openApp(): android.app.PendingIntent = android.app.PendingIntent.getActivity(
        this, 0, Intent(this, com.sonora.player.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        android.app.PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) container.downloads.cancelAll()
        return super.onStartCommand(intent, flags, startId)
    }

    companion object {
        private const val FOREGROUND_ID = 2001
        private const val CHANNEL_ID = "downloads"
        private const val ACTION_CANCEL_ALL = "com.sonora.player.CANCEL_ALL_DOWNLOADS"
    }
}
