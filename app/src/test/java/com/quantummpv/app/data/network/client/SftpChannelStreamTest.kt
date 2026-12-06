package com.quantummpv.app.data.network.client

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class SftpChannelStreamTest {
  @Test
  fun closingEndsTheChannelOnceAndNeverClosesTheBlockingStream() {
    var disconnects = 0
    var releases = 0
    var rawClosed = false
    val raw =
      object : InputStream() {
        override fun read(): Int = 7

        override fun close() {
          rawClosed = true
        }
      }
    val stream = SftpChannelStream(raw, disconnect = { disconnects++ }, release = { releases++ })
    assertEquals(7, stream.read())
    stream.close()
    stream.close()
    assertEquals(1, disconnects)
    assertEquals(1, releases)
    assertEquals(false, rawClosed)
    assertEquals(-1, stream.read())
    assertEquals(0, stream.available())
  }

  @Test
  fun theSlotIsReleasedEvenWhenDisconnectFails() {
    var releases = 0
    val stream = SftpChannelStream(ByteArrayInputStream(ByteArray(3)), disconnect = { error("gone") }, release = { releases++ })
    stream.close()
    assertEquals(1, releases)
  }
}
