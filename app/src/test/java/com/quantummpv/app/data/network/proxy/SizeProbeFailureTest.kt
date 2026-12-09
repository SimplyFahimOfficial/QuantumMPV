package com.quantummpv.app.data.network.proxy

import com.quantummpv.app.data.network.client.DlnaProbeHttpException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

class SizeProbeFailureTest {
  @Test
  fun stallsAndCancellationAreRetried() {
    assertTrue(isTransientProbeFailure(InterruptedIOException("Upstream proxy operation timed out")))
    assertTrue(isTransientProbeFailure(SocketTimeoutException()))
    assertTrue(isTransientProbeFailure(CancellationException()))
    assertTrue(isTransientProbeFailure(InterruptedException()))
    assertTrue(isTransientProbeFailure(java.net.ConnectException()))
    assertTrue(isTransientProbeFailure(java.net.SocketException("Connection reset")))
    assertTrue(isTransientProbeFailure(java.net.UnknownHostException()))
    // SmbClient wraps every failure; a dropped socket underneath is still transient.
    assertTrue(isTransientProbeFailure(java.io.IOException("Failed to get SMB file size", java.net.SocketException("reset"))))
    org.junit.Assert.assertFalse(isTransientProbeFailure(java.io.IOException("Failed to get SMB file size", java.io.FileNotFoundException())))
  }

  @Test
  fun aBusyServerIsRetried() {
    listOf(408, 429, 500, 502, 503, 504).forEach { assertTrue("$it", isTransientProbeFailure(DlnaProbeHttpException(it))) }
  }

  @Test
  fun aRejectionIsRemembered() {
    assertFalse(isTransientProbeFailure(DlnaProbeHttpException(501)))
    assertFalse(isTransientProbeFailure(DlnaProbeHttpException(404)))
    assertFalse(isTransientProbeFailure(DlnaProbeHttpException(403)))
    assertFalse(isTransientProbeFailure(IOException("other")))
    assertFalse(isTransientProbeFailure(null))
  }
}
