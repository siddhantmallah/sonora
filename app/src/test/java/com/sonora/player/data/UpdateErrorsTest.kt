package com.sonora.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class UpdateErrorsTest {
    private val technical = listOf(
        UnknownHostException("Unable to resolve host \"api.github.com\": No address associated with hostname"),
        ConnectException("Failed to connect to /10.0.2.2:443"),
        SocketTimeoutException("timeout"),
        SSLHandshakeException("java.security.cert.CertPathValidatorException: Trust anchor not found"),
        SSLException("Read error: ssl=0x7b: Failure in SSL library, DECRYPTION_FAILED_OR_BAD_RECORD_MAC"),
        IOException("unexpected end of stream"),
        IOException("write failed: ENOSPC (No space left on device)"),
        HttpFailure(403), HttpFailure(404), HttpFailure(503),
        IllegalStateException("No value for tag_name"),
        IOException(null as String?),
    )

    @Test fun technicalTextNeverReachesTheListener() {
        for (t in technical) for (s in listOf(UpdateErrors.check(t), UpdateErrors.download(t), UpdateErrors.start(t))) {
            t.message?.let { assertFalse(s, it in s) }
            assertFalse(s, Regex("null|ssl|exception|http|[0-9(_]", RegexOption.IGNORE_CASE).containsMatchIn(s))
            assertTrue(s, s.endsWith("."))
        }
        for (status in -1..9) assertFalse(Regex("[0-9(_]").containsMatchIn(UpdateErrors.install(status)))
    }

    @Test fun eachCauseGetsItsOwnAdvice() {
        assertTrue("internet connection" in UpdateErrors.check(technical[0]))
        assertTrue("too slow" in UpdateErrors.download(technical[2]))
        assertTrue("date and time" in UpdateErrors.check(technical[3]))
        assertTrue("interrupted" in UpdateErrors.download(technical[4]))
        assertTrue("out of space" in UpdateErrors.download(technical[6]))
        assertTrue("out of space" in UpdateErrors.start(technical[6]))
        assertTrue("an hour" in UpdateErrors.check(technical[7]))
    }

    @Test fun tryAgainIsOnlyOfferedWhenItCouldHelp() {
        // PackageInstaller: 4 is a damaged file, 5 another signature, 6 no space, 7 another kind of phone.
        assertEquals(listOf(5, 7), (1..8).filterNot { UpdateErrors.canRetry(it) })
    }

    @Test fun theRealCauseIsFoundInside() {
        assertEquals(UpdateErrors.download(technical[6]), UpdateErrors.download(IOException("wrapped", technical[6])))
        assertEquals(UpdateErrors.check(technical[0]), UpdateErrors.check(RuntimeException(technical[0])))
    }
}
