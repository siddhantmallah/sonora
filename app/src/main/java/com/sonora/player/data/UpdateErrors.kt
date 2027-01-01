package com.sonora.player.data

import android.content.pm.PackageInstaller
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** GitHub answered, but not with what was asked for. */
internal class HttpFailure(val code: Int) : IOException("HTTP $code")

/** What to tell the listener when an update fails: what happened and what to do. The technical text goes to the log. */
internal object UpdateErrors {
    fun check(t: Throwable) = "Couldn't check for updates. " + reason(t)
    fun download(t: Throwable) = "The update didn't download. " + reason(t)
    fun start(t: Throwable) = "The update couldn't be installed. " + (if (isFull(t)) FULL else AGAIN)

    /** [status] is one of PackageInstaller's STATUS_FAILURE values. */
    fun install(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The update was cancelled. Radioly hasn't changed."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Your phone blocked the update. A security app or a phone setting may not allow it."
        PackageInstaller.STATUS_FAILURE_CONFLICT ->
            "This update doesn't match the Radioly on your phone. If you got Radioly from somewhere else, update it from there."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update doesn't work on your phone. You can keep using the version you have."
        PackageInstaller.STATUS_FAILURE_INVALID -> "The downloaded update was damaged. Try again to download a fresh copy."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "The update couldn't be installed. $FULL"
        else -> "The update couldn't be installed. $AGAIN"
    }

    /** Android would refuse the same file again: it is for other phones, or for a Radioly signed by someone else. */
    fun canRetry(status: Int) = status != PackageInstaller.STATUS_FAILURE_INCOMPATIBLE && status != PackageInstaller.STATUS_FAILURE_CONFLICT

    private const val AGAIN = "Try again in a moment."
    private const val FULL = "Your phone is out of space. Free some up, then try again."

    private fun reason(t: Throwable): String {
        val all = causes(t)
        val code = all.filterIsInstance<HttpFailure>().firstOrNull()?.code
        return when {
            isFull(t) -> FULL
            code == 403 || code == 429 -> "Too many requests came from your network. Try again in an hour."
            code == 404 -> "The update isn't there right now. Try again later."
            code != null -> "GitHub, where updates come from, isn't answering properly. Try again later."
            all.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } ->
                "Check your internet connection, then try again."
            all.any { it is SocketTimeoutException } -> "The connection is too slow or was lost. Try again, or use another network."
            all.any { it is SSLHandshakeException || it is SSLPeerUnverifiedException } ->
                "A secure connection wasn't possible. Check your phone's date and time, or use another network."
            // Not a network fault: the phone wouldn't let the file be written.
            all.any { it is FileNotFoundException } -> AGAIN
            all.any { it is IOException } -> "The connection was interrupted. Try again, or use another network."
            else -> AGAIN
        }
    }

    private fun isFull(t: Throwable) = causes(t).any {
        val m = it.message.orEmpty()
        "ENOSPC" in m || "No space left" in m || "not enough space" in m.lowercase()
    }

    private fun causes(t: Throwable): List<Throwable> = generateSequence(t) { it.cause }.take(8).toList()
}
