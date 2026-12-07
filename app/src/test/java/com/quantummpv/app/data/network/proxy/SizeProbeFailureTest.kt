package com.quantummpv.app.data.network.proxy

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
  }

  @Test
  fun aRejectionIsRemembered() {
    assertFalse(isTransientProbeFailure(IOException("DLNA size probe failed with HTTP 501")))
    assertFalse(isTransientProbeFailure(null))
  }
}
