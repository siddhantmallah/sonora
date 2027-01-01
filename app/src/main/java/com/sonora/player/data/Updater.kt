package com.sonora.player.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.sonora.player.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** A newer Radioly on GitHub Releases. */
data class UpdateInfo(val version: String, val notes: String, val apkUrl: String, val sizeBytes: Long, val pageUrl: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateState
    /** Downloaded; Android's installer takes it from here (and asks the user to confirm). */
    data class Installing(val info: UpdateInfo) : UpdateState
    /** Android needs "Install unknown apps" allowed for Radioly first. */
    data class NeedsPermission(val info: UpdateInfo) : UpdateState
    /** [retry]: whether trying the same update again could go any better. */
    data class Failed(val message: String, val info: UpdateInfo? = null, val retry: Boolean = true) : UpdateState
}

/**
 * Radioly updates itself from its GitHub Releases: checks the latest release, downloads the APK and hands it to
 * Android's package installer. Android only accepts it as an update when it's signed with the same key as the
 * installed app, so a tampered APK can't replace Radioly.
 */
class Updater(private val context: Context, private val http: OkHttpClient) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Checks GitHub (at most every [minIntervalMs] unless [force]). */
    suspend fun check(force: Boolean = false, minIntervalMs: Long = 6 * 3600_000L): UpdateState {
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_check", 0) < minIntervalMs && _state.value !is UpdateState.Idle) return _state.value
        // A download in progress keeps its progress on screen (a check would flip it back to "Available" mid-way).
        (_state.value as? UpdateState.Downloading)?.let { return it }
        _state.value = UpdateState.Checking
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(API_LATEST).header("Accept", "application/vnd.github+json").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw HttpFailure(r.code)
                    val o = JSONObject(r.body.string())
                    val tag = o.getString("tag_name").removePrefix("v")
                    val assets = o.optJSONArray("assets")
                    var url: String? = null
                    var size = 0L
                    // Radioly.apk is this (GitHub) build. A release may also carry other APKs (the free-software
                    // build for IzzyOnDroid), so take that one by name, else the first APK as older releases had.
                    val apks = if (assets == null) emptyList()
                        else (0 until assets.length()).map { assets.getJSONObject(it) }
                            .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
                    (apks.firstOrNull { it.optString("name").equals("Radioly.apk", ignoreCase = true) } ?: apks.firstOrNull())?.let {
                        url = it.getString("browser_download_url"); size = it.optLong("size")
                    }
                    if (url == null || !isNewer(tag, currentVersion)) UpdateState.UpToDate
                    else UpdateState.Available(UpdateInfo(tag, o.optString("body"), url, size, o.optString("html_url")))
                }
            }.getOrElse {
                Log.w("SonoraUpdate", "check failed", it)
                UpdateState.Failed(UpdateErrors.check(it))
            }
        }
        prefs.edit().putLong("last_check", now).apply()
        _state.value = result
        return result
    }

    /** Was this version's "later" already chosen (so the start-up prompt doesn't nag)? */
    fun isSnoozed(version: String) = prefs.getString("snoozed", null) == version
    fun snooze(version: String) { prefs.edit().putString("snoozed", version).apply() }

    fun canInstall(): Boolean = Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Opens Android's "Install unknown apps" switch for Radioly. */
    fun openInstallPermission() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    // Downloads run here, not in the calling screen's scope: leaving Settings mid-download must not strand the
    // update at "Downloading 100%" with the install never started.
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)

    /** Downloads the APK (with progress) and starts the install. Only one runs at a time. */
    suspend fun downloadAndInstall(info: UpdateInfo) {
        if (!canInstall()) { _state.value = UpdateState.NeedsPermission(info); return }
        // Settings and the start-up prompt can both start it (e.g. both on resume).
        val s = _state.value
        if (s is UpdateState.Downloading || s is UpdateState.Installing) return
        if (!busy.compareAndSet(false, true)) return
        _state.value = UpdateState.Downloading(info, 0f)
        // The caller may stop waiting (screen closed); the download and install carry on regardless.
        work.launch {
            try { downloadThenInstall(info) } finally { busy.set(false) }
        }.join()
    }

    private suspend fun downloadThenInstall(info: UpdateInfo) {
        val dir = File(context.cacheDir, "updates")
        val out = File(dir, "Radioly-${info.version}.apk")
        val file = withContext(Dispatchers.IO) {
            runCatching {
                dir.apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
                    if (!r.isSuccessful) throw HttpFailure(r.code)
                    val total = r.body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
                    r.body.byteStream().use { input ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct) { lastPct = pct; _state.value = UpdateState.Downloading(info, if (total > 0) done.toFloat() / total else 0f) }
                            }
                        }
                    }
                }
                out
            }.getOrElse {
                // A cut-off download (no connection, disk full) is useless: don't leave tens of MB of it in the cache.
                out.delete()
                Log.w("SonoraUpdate", "download failed", it)
                _state.value = UpdateState.Failed(UpdateErrors.download(it), info)
                null
            }
        } ?: return
        try {
            install(info, file)
        } finally {
            // The installer has its own copy once the session is written (or the install never started).
            file.delete()
        }
    }

    private suspend fun install(info: UpdateInfo, apk: File) = withContext(Dispatchers.IO) {
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            // Remembered so the new version knows it came from here and can say so once it's in.
            prefs.edit().putString(UpdatedReceiver.KEY_UPDATING_TO, info.version).apply()
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("sonora.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pi = PendingIntent.getBroadcast(context, id, Intent(context, InstallResultReceiver::class.java), flags)
                    session.commit(pi.intentSender)
                }
            } catch (t: Throwable) {
                // Never committed: drop the session so its staged copy of the APK doesn't linger in the installer.
                runCatching { installer.abandonSession(id) }
                throw t
            }
            _state.value = UpdateState.Installing(info)
        }.onFailure {
            prefs.edit().remove(UpdatedReceiver.KEY_UPDATING_TO).apply()
            Log.w("SonoraUpdate", "install not started", it)
            _state.value = UpdateState.Failed(UpdateErrors.start(it), info)
        }
    }

    internal fun onInstallFailed(message: String, retry: Boolean = true) {
        prefs.edit().remove(UpdatedReceiver.KEY_UPDATING_TO).apply()
        val info = (_state.value as? UpdateState.Installing)?.info
        _state.value = UpdateState.Failed(message, info, retry)
    }

    companion object {
        const val REPO = "siddhantmallah/sonora"
        private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"

        /** "1.10.0" > "1.9.2"; ignores anything after a "-" (pre-release tags). */
        fun isNewer(remote: String, local: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(remote); val b = parts(local)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}

/** Receives the package installer's result: shows Android's confirm screen, or reports a failure. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ?: return failed(context, "Android didn't ask to confirm the update. Try again in a moment.")
                // Android blocks activity starts from the background (silently), so when Radioly isn't on screen the
                // confirm screen waits behind a notification instead.
                val shown = appOnScreen() && runCatching { context.startActivity(confirm) }.isSuccess
                // With notifications off too, nothing would ever ask: let Settings offer "Try again" instead of
                // sitting at "Installing…" for good.
                if (!shown && !UpdatedReceiver.notifyConfirm(context, confirm)) {
                    failed(context, "The update is ready. Tap Try again to install it.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Log.d("SonoraUpdate", "installed")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                Log.w("SonoraUpdate", "install failed ($status): $msg")
                failed(context, UpdateErrors.install(status), UpdateErrors.canRetry(status))
            }
        }
    }

    private fun failed(context: Context, message: String, retry: Boolean = true) {
        runCatching { (context.applicationContext as com.sonora.player.SonoraApp).container.updater.onInstallFailed(message, retry) }
    }

    /** Whether one of Radioly's screens is in front (a playback service alone doesn't count). */
    private fun appOnScreen(): Boolean = runCatching {
        val info = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(info)
        info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)
}

/**
 * Radioly just replaced itself. When the update came from the in-app updater (which installs quietly and closes the
 * app), a notification says it's done and opens the new version, where What's new is waiting.
 */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val to = prefs.getString(KEY_UPDATING_TO, null) ?: return
        prefs.edit().remove(KEY_UPDATING_TO).apply()
        if (to != BuildConfig.VERSION_NAME) return
        if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        ensureChannel(nm)
        val open = PendingIntent.getActivity(
            context, 7, Intent(context, com.sonora.player.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.sonora.player.R.drawable.ic_stat_sonora)
            .setContentTitle("Radioly updated to ${BuildConfig.VERSION_NAME}")
            .setContentText("Tap to open it and see what's new")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    companion object {
        const val KEY_UPDATING_TO = "updating_to"
        private const val CHANNEL = "sonora_updates"
        private const val NOTIFICATION_ID = 7301
        private const val CONFIRM_ID = 7302

        private fun ensureChannel(nm: android.app.NotificationManager) {
            nm.createNotificationChannel(
                android.app.NotificationChannel(CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "When Radioly has updated itself" },
            )
        }

        /**
         * The update is ready but Android wants a confirm tap: a notification that opens its confirm screen.
         * Returns false when it couldn't be shown (notifications off).
         */
        internal fun notifyConfirm(context: Context, confirm: Intent): Boolean {
            if (!androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return false
            ensureChannel(nm)
            val pi = PendingIntent.getActivity(context, 8, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(com.sonora.player.R.drawable.ic_stat_sonora)
                .setContentTitle("Radioly update ready")
                .setContentText("Tap to finish installing it")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            return runCatching { nm.notify(CONFIRM_ID, n) }.isSuccess
        }
    }
}
