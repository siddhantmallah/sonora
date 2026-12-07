package com.radioly.autotest

import android.app.Activity
import android.content.ComponentName
import android.support.v4.media.MediaBrowserCompat as MediaBrowser
import android.support.v4.media.session.MediaControllerCompat as MediaController
import android.support.v4.media.session.PlaybackStateCompat as PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Walks a media app's browse tree the way Android Auto does (MediaBrowserCompat, as Auto uses), and logs it (tag AutoTest).
 *
 *   adb shell am start -n <this app>/com.radioly.autotest.Main --es pkg com.sonora.player --es cmd tree
 *   cmd: tree (default) | children <id> | play <mediaId> | search <query> | voice <query> | state
 */
class Main : Activity() {
    private lateinit var browser: MediaBrowser
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra("pkg") ?: "com.sonora.player"
        val cmd = intent.getStringExtra("cmd") ?: "tree"
        val arg = intent.getStringExtra("arg").orEmpty()
        val hints = Bundle().apply {
            putInt("androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_LIMIT", 4)
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
        }
        browser = MediaBrowser(this, ComponentName(pkg, "com.sonora.player.playback.PlaybackService"), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                log("CONNECTED root=${browser.root} extras=${dump(browser.extras)}")
                val controller = MediaController(this@Main, browser.sessionToken)
                when (cmd) {
                    "tree" -> walk(browser.root, 0, 2)
                    "children" -> walk(arg, 0, 0)
                    "play" -> { controller.transportControls.playFromMediaId(arg, null); main.postDelayed({ state(controller) }, 4000) }
                    "voice" -> { controller.transportControls.playFromSearch(arg, Bundle()); main.postDelayed({ state(controller) }, 6000) }
                    "search" -> browser.search(arg, Bundle(), object : MediaBrowser.SearchCallback() {
                        override fun onSearchResult(query: String, extras: Bundle?, items: MutableList<MediaBrowser.MediaItem>) {
                            log("SEARCH '$query' -> ${items.size}")
                            items.forEach { log("  " + line(it)) }
                            log("DONE")
                        }
                        override fun onError(query: String, extras: Bundle?) = log("SEARCH ERROR '$query'")
                    })
                    "state" -> state(controller)
                }
            }
            override fun onConnectionFailed() = log("CONNECTION FAILED")
            override fun onConnectionSuspended() = log("SUSPENDED")
        }, hints)
        browser.connect()
    }

    private var pending = 0

    private fun walk(id: String, depth: Int, maxDepth: Int) {
        pending++
        browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                browser.unsubscribe(parentId)
                val pad = "  ".repeat(depth)
                log("${pad}CHILDREN of '$parentId': ${children.size}")
                children.take(12).forEach { log("$pad  " + line(it)) }
                // Proves the car can open the covers it's given.
                children.firstOrNull { it.description.iconUri?.scheme == "content" }?.description?.iconUri?.let { u ->
                    val n = runCatching { contentResolver.openInputStream(u)?.use { it.readBytes().size } }
                    log("$pad  ICON ${u} -> ${n.getOrNull()?.let { "$it bytes" } ?: "FAILED ${n.exceptionOrNull()}"}")
                }
                if (depth < maxDepth) children.filter { it.isBrowsable }.take(6).forEach { walk(it.mediaId!!, depth + 1, maxDepth) }
                if (--pending == 0) log("DONE")
            }
            override fun onError(parentId: String) { log("ERROR '$parentId'"); if (--pending == 0) log("DONE") }
        })
    }

    private fun state(c: MediaController) {
        val md = c.metadata
        log("STATE ${c.playbackState?.state} title=${md?.description?.title} sub=${md?.description?.subtitle} hasArt=${md?.description?.iconBitmap != null}")
        log("QUEUE ${c.queue?.size}: " + c.queue.orEmpty().take(6).joinToString(" | ") { it.description.title.toString() })
        c.playbackState?.customActions?.forEach { a: PlaybackState.CustomAction -> log("ACTION ${a.action} '${a.name}'") }
        log("DONE")
    }

    private fun line(i: MediaBrowser.MediaItem): String {
        val d = i.description
        val kind = (if (i.isBrowsable) "B" else "") + (if (i.isPlayable) "P" else "")
        return "[$kind] ${i.mediaId} | ${d.title} | ${d.subtitle} | icon=${d.iconUri} | ${dump(d.extras)}"
    }

    private fun dump(b: Bundle?): String = b?.keySet()?.filter { "STYLE" in it || "SEARCH" in it || "GROUP" in it }
        ?.joinToString(",") { "${it.substringAfterLast('.')}=${b.get(it)}" }.orEmpty()

    private fun log(s: String) { Log.i("AutoTest", s) }
}
