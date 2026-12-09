package com.quantummpv.app.data.network.client

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import com.quantummpv.app.domain.network.NetworkConnection
import com.quantummpv.app.domain.network.NetworkProtocol
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

  @Test
  fun aZeroLengthReadReturnsZeroEvenAfterClose() {
    val stream = SftpChannelStream(ByteArrayInputStream(ByteArray(3)), disconnect = {}, release = {})
    stream.close()
    assertEquals(0, stream.read(ByteArray(1), 0, 0))
    assertEquals(-1, stream.read(ByteArray(1), 0, 1))
  }

  private fun clientWith(session: Session): SftpClient {
    val client = SftpClient(NetworkConnection(name = "t", protocol = NetworkProtocol.SFTP, host = "h", port = 22), mockk())
    client.live = SftpClient.Live(session)
    return client
  }

  @Test
  fun anOpenCancelledAfterItBuiltTheStreamStillFreesItsChannelAndSlot() =
    runBlocking {
      val channel = mockk<ChannelSftp>(relaxed = true)
      val session = mockk<Session>()
      every { session.isConnected } returns true
      every { session.openChannel("sftp") } returns channel
      val client = clientWith(session)
      lateinit var job: kotlinx.coroutines.Deferred<Result<java.io.InputStream>>
      every { channel.get(any<String>(), any(), any<Long>()) } answers {
        job.cancel()
        ByteArrayInputStream(ByteArray(1))
      }
      job = async(Dispatchers.IO, start = CoroutineStart.LAZY) { client.getFileStream("/a.mkv", 0) }
      job.start()
      assertTrue(runCatching { job.await() }.exceptionOrNull() is CancellationException)
      verify(exactly = 1) { channel.disconnect() }
      assertEquals(8, client.live!!.slots.availablePermits())
    }

  @Test
  fun failedOpensReturnTheirPermitsEvenWhenManyRunAtOnce() =
    runBlocking {
      val session = mockk<Session>()
      every { session.isConnected } returns true
      // Half the opens fail before a channel exists, half after one does: every permit must come back.
      val channel = mockk<ChannelSftp>(relaxed = true)
      every { channel.get(any<String>(), any(), any<Long>()) } throws java.io.IOException("read refused")
      var calls = 0
      every { session.openChannel("sftp") } answers { if (synchronized(this) { calls++ } % 2 == 0) throw com.jcraft.jsch.JSchException("no channel") else channel }
      val client = clientWith(session)
      val results = (1..32).map { async(Dispatchers.IO) { client.getFileStream("/a.mkv", 0) } }.map { it.await() }
      assertTrue(results.all { it.isFailure })
      assertEquals(8, client.live!!.slots.availablePermits())
    }

  @Test
  fun eachSessionOwnsItsOwnChannelPool() {
    val old = SftpClient.Live(mockk())
    val fresh = SftpClient.Live(mockk())
    repeat(8) { old.slots.tryAcquire() }
    assertEquals(0, old.slots.availablePermits())
    assertEquals(8, fresh.slots.availablePermits())
  }
}
