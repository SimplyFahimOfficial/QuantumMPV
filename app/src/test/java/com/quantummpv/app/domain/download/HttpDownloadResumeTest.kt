package com.quantummpv.app.domain.download

import androidx.room.Room
import com.quantummpv.app.database.MpvRxDatabase
import com.quantummpv.app.database.dao.DownloadItemDao
import com.quantummpv.app.database.entities.DownloadItemEntity
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HttpDownloadResumeTest {
  @get:Rule val tmp = TemporaryFolder()

  @After
  fun tearDown() {
    runCatching { stopKoin() }
  }

  private data class RecordedRequest(
    val path: String,
    val headers: Map<String, String>,
  ) {
    fun header(name: String): String? = headers[name.lowercase()]
  }

  private class TestHttpServer(
    private val handler: (RecordedRequest, OutputStream) -> Unit,
  ) : Closeable {
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val executor = Executors.newCachedThreadPool()
    private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val url: String = "http://127.0.0.1:${serverSocket.localPort}/file.bin"

    private val acceptThread =
      Thread {
          while (!serverSocket.isClosed) {
            val socket =
              try {
                serverSocket.accept()
              } catch (_: Exception) {
                break
              }
            executor.execute {
              socket.use { client ->
                try {
                  val request = readRequest(client)
                  requests.add(request)
                  handler(request, client.getOutputStream())
                } catch (_: Exception) {
                  // Client disconnected or cancelled the call.
                }
              }
            }
          }
        }
        .apply {
          isDaemon = true
          start()
        }

    private fun readRequest(socket: Socket): RecordedRequest {
      val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
      val requestLine = reader.readLine() ?: error("empty request")
      val path = requestLine.split(' ').getOrNull(1).orEmpty()
      val headers = mutableMapOf<String, String>()
      while (true) {
        val line = reader.readLine() ?: break
        if (line.isEmpty()) break
        val index = line.indexOf(':')
        if (index > 0) headers[line.substring(0, index).trim().lowercase()] = line.substring(index + 1).trim()
      }
      return RecordedRequest(path, headers)
    }

    override fun close() {
      runCatching { serverSocket.close() }
      executor.shutdownNow()
    }
  }

  private fun respond(
    out: OutputStream,
    code: Int,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
    omitContentLength: Boolean = false,
  ) {
    val reason =
      when (code) {
        200 -> "OK"
        206 -> "Partial Content"
        416 -> "Range Not Satisfiable"
        503 -> "Service Unavailable"
        else -> "Status"
      }
    val head = buildString {
      append("HTTP/1.1 $code $reason\r\n")
      headers.forEach { (key, value) -> append("$key: $value\r\n") }
      if (!omitContentLength && headers.keys.none { it.equals("Content-Length", ignoreCase = true) }) {
        append("Content-Length: ${body.size}\r\n")
      }
      append("Connection: close\r\n\r\n")
    }
    out.write(head.toByteArray(Charsets.ISO_8859_1))
    out.write(body)
    out.flush()
  }

  private fun <T> withDb(block: suspend (AppDownloadManager, DownloadItemDao) -> T) =
    runBlocking {
      val db =
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
      try {
        val dao = db.downloadItemDao()
        block(AppDownloadManager(RuntimeEnvironment.getApplication(), dao, mockk(relaxed = true)), dao)
      } finally {
        db.close()
      }
    }

  private suspend fun insertQueued(
    dao: DownloadItemDao,
    url: String,
    dir: java.io.File,
    fileName: String = "file.bin",
  ): DownloadItemEntity {
    val id = dao.insert(DownloadItemEntity(url = url, dirPath = dir.absolutePath, fileName = fileName, status = AppDownloadStatus.QUEUED.name))
    return dao.findById(id)!!
  }

  private fun partialFile(entity: DownloadItemEntity) = AppDownloadManager.jobPartialFile(entity)

  private fun resumeFile(entity: DownloadItemEntity) =
    java.io.File(partialFile(entity).parentFile, partialFile(entity).name + ".resume")

  private fun seedResume(
    entity: DownloadItemEntity,
    content: String,
    etag: String = "\"v1\"",
    total: Long,
  ) {
    partialFile(entity).writeBytes(content.toByteArray())
    resumeFile(entity).writeText(HttpResumeMetadata(etag, total, HttpResumeMetadata.hashUrl(entity.url)).encode())
  }

  private suspend fun awaitCondition(timeoutMs: Long = 5_000, condition: suspend () -> Boolean) {
    withTimeout(timeoutMs) {
      while (!condition()) delay(10)
    }
  }

  @Test
  fun fresh200DownloadWritesFinalFileAndClearsResumeState() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("fresh")
      TestHttpServer { _, out ->
          respond(
            out,
            200,
            mapOf("ETag" to "\"v1\"", "Content-Length" to "11"),
            "hello world".toByteArray(),
          )
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(AppDownloadStatus.SUCCESS.name, dao.findById(entity.id)?.status)
          assertFalse(partialFile(entity).exists())
          assertFalse(resumeFile(entity).exists())
          assertEquals(1, server.requests.size)
          assertEquals(null, server.requests[0].header("Range"))
        }
    }

  @Test
  fun fresh200WithoutValidatedContentLengthIsRejectedBeforePublication() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("missing-length")
      TestHttpServer { _, out ->
          respond(
            out,
            200,
            mapOf("ETag" to "\"v1\""),
            "hello world".toByteArray(),
            omitContentLength = true,
          )
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          runCatching { manager.runDownload(entity) {} }
          assertFalse("unvalidated response must not be published", java.io.File(dir, "file.bin").exists())
          assertEquals(AppDownloadStatus.FAILED.name, dao.findById(entity.id)?.status)
          assertFalse(partialFile(entity).exists())
        }
    }

  @Test
  fun completeChunked200WithoutContentLengthIsPublishedWithItsCopiedSize() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("chunked")
      TestHttpServer { _, out ->
          out.write(
            ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
              "5\r\nhello\r\n6\r\n world\r\n0\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
          )
          out.flush()
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          val row = dao.findById(entity.id)!!
          assertEquals(AppDownloadStatus.SUCCESS.name, row.status)
          assertEquals(11L, row.totalBytes)
          assertFalse("unknown length has nothing safe to resume", resumeFile(entity).exists())
        }
    }

  @Test
  fun downloadsAskForIdentityEncodingSoLengthStaysVerifiable() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("identity")
      TestHttpServer { _, out ->
          respond(out, 200, mapOf("Content-Length" to "2"), "ok".toByteArray())
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          manager.runDownload(entity) {}
          assertEquals("identity", server.requests.single().header("Accept-Encoding"))
        }
    }

  @Test
  fun transferEncodingThatIsNotExactlyChunkedIsNotTreatedAsVerifiable() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("notchunked")
      TestHttpServer { _, out ->
          // OkHttp frames this by connection close, so an early close would look complete.
          out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: notchunked\r\nConnection: close\r\n\r\nhello".toByteArray(Charsets.ISO_8859_1))
          out.flush()
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          runCatching { manager.runDownload(entity) {} }
          assertFalse(java.io.File(dir, "file.bin").exists())
          assertEquals(AppDownloadStatus.FAILED.name, dao.findById(entity.id)?.status)
        }
    }

  @Test
  fun subtitleWithoutAnOwnershipRecordIsRolledBackInsteadOfLeftUntracked() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("sidecar-rollback")
      // A directory in place of the manifest makes recording ownership fail.
      AppDownloadManager.sidecarManifestFile(dir, "Film.mkv").mkdirs()
      TestHttpServer { _, out -> respond(out, 200, mapOf("Content-Length" to "5"), "1\nabc".toByteArray()) }
        .use { server ->
          manager.enqueueSubtitleSidecars(dir, "Film.mkv", listOf(com.quantummpv.app.utils.media.PlaybackSubtitleTrack(server.url + ".srt", "en", "en")))
          awaitCondition { server.requests.isNotEmpty() }
          kotlinx.coroutines.delay(500)
          assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith("Film.") && it.name.endsWith(".srt") })
        }
    }

  @Test
  fun truncatedChunked200IsNeverPublished() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("chunked-cut")
      TestHttpServer { _, out ->
          // Announces 10 bytes but the stream ends after 5 without the terminating chunk.
          out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\na\r\nhello".toByteArray(Charsets.ISO_8859_1))
          out.flush()
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          runCatching { manager.runDownload(entity) {} }
          assertFalse(java.io.File(dir, "file.bin").exists())
          assertEquals(AppDownloadStatus.FAILED.name, dao.findById(entity.id)?.status)
        }
    }

  @Test
  fun valid206AppendsAfterValidatingEtagRangeAndLength() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("resume")
      TestHttpServer { request, out ->
          assertEquals("bytes=6-", request.header("Range"))
          assertEquals("\"v1\"", request.header("If-Range"))
          respond(
            out,
            206,
            mapOf(
              "ETag" to "\"v1\"",
              "Content-Range" to "bytes 6-10/11",
              "Content-Length" to "5",
            ),
            "world".toByteArray(),
          )
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(AppDownloadStatus.SUCCESS.name, dao.findById(entity.id)?.status)
          assertFalse(resumeFile(entity).exists())
        }
    }

  @Test
  fun wrongValidatorOrContentRangeDiscardsPartialAndRestartsFresh() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("bad-etag")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          if (calls.incrementAndGet() == 1) {
            assertEquals("bytes=6-", request.header("Range"))
            respond(
              out,
              206,
              mapOf("ETag" to "\"other\"", "Content-Range" to "bytes 6-10/11", "Content-Length" to "5"),
              "world".toByteArray(),
            )
          } else {
            assertEquals(null, request.header("Range"))
            respond(out, 200, mapOf("ETag" to "\"other\"", "Content-Length" to "11"), "hello world".toByteArray())
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(2, calls.get())
          assertEquals(AppDownloadStatus.SUCCESS.name, dao.findById(entity.id)?.status)
        }
    }

  @Test
  fun mismatchedContentRangeAndLengthRestartFresh() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("bad-range")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          if (calls.incrementAndGet() == 1) {
            respond(
              out,
              206,
              mapOf("ETag" to "\"v1\"", "Content-Range" to "bytes 4-10/11", "Content-Length" to "7"),
              "o world".toByteArray(),
            )
          } else {
            assertEquals(null, request.header("Range"))
            respond(out, 200, mapOf("ETag" to "\"v1\"", "Content-Length" to "11"), "hello world".toByteArray())
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(2, calls.get())
        }
    }

  @Test
  fun http416DiscardsPartialAndRestartsOnce() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("416")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          if (calls.incrementAndGet() == 1) {
            respond(out, 416, mapOf("Content-Range" to "bytes */11"))
          } else {
            assertEquals(null, request.header("Range"))
            respond(out, 200, mapOf("ETag" to "\"v2\"", "Content-Length" to "11"), "hello world".toByteArray())
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(2, calls.get())
        }
    }

  @Test
  fun http503PreservesPartialAndMetadataAndRetryResumes() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("503")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          if (calls.incrementAndGet() == 1) {
            respond(out, 503)
          } else {
            assertEquals("bytes=6-", request.header("Range"))
            respond(
              out,
              206,
              mapOf("ETag" to "\"v1\"", "Content-Range" to "bytes 6-10/11", "Content-Length" to "5"),
              "world".toByteArray(),
            )
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          val failed = dao.findById(entity.id)!!
          assertEquals(AppDownloadStatus.FAILED.name, failed.status)
          assertTrue(failed.failureReason.orEmpty().startsWith("Temporary failure"))
          assertEquals("hello ", partialFile(entity).readText())
          assertTrue(resumeFile(entity).exists())

          dao.update(failed.copy(status = AppDownloadStatus.QUEUED.name))
          manager.runDownload(failed) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
          assertEquals(AppDownloadStatus.SUCCESS.name, dao.findById(entity.id)?.status)
        }
    }

  @Test
  fun weakEtagIsNeverUsedForResume() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("weak")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          calls.incrementAndGet()
          assertEquals(null, request.header("Range"))
          // A truncated body leaves a partial, but a weak ETag must not be persisted as identity.
          respond(out, 200, mapOf("ETag" to "W/\"weak\"", "Content-Length" to "11"), "hello ".toByteArray())
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          manager.runDownload(entity) {}
          assertFalse(resumeFile(entity).exists())
          assertEquals("hello ", partialFile(entity).readText())
          // A second attempt must start fresh rather than send a Range request.
          val failed = dao.findById(entity.id)!!
          dao.update(failed.copy(status = AppDownloadStatus.QUEUED.name))
          manager.runDownload(failed) {}
          assertEquals(2, calls.get())
          assertTrue(server.requests.all { it.header("Range") == null })
        }
    }

  @Test
  fun truncated206PreservesReceivedBytesAndResumesFromNewOffset() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("truncated")
      val calls = AtomicInteger(0)
      TestHttpServer { request, out ->
          when (calls.incrementAndGet()) {
            1 -> {
              respond(
                out,
                206,
                mapOf("ETag" to "\"v1\"", "Content-Range" to "bytes 6-10/11", "Content-Length" to "5"),
                "wo".toByteArray(),
              )
            }
            else -> {
              assertEquals("bytes=8-", request.header("Range"))
              respond(
                out,
                206,
                mapOf("ETag" to "\"v1\"", "Content-Range" to "bytes 8-10/11", "Content-Length" to "3"),
                "rld".toByteArray(),
              )
            }
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          seedResume(entity, "hello ", total = 11)
          manager.runDownload(entity) {}
          val failed = dao.findById(entity.id)!!
          assertEquals(AppDownloadStatus.FAILED.name, failed.status)
          assertTrue(failed.failureReason.orEmpty().contains("Truncated"))
          assertEquals("hello wo", partialFile(entity).readText())
          assertTrue(resumeFile(entity).exists())

          dao.update(failed.copy(status = AppDownloadStatus.QUEUED.name))
          manager.runDownload(failed) {}
          assertEquals("hello world", java.io.File(dir, "file.bin").readText())
        }
    }

  @Test
  fun cancelDuringSlowBodyStopsPromptlyAndDeletesOwnedArtifacts() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("cancel")
      TestHttpServer { _, out ->
          respond(out, 200, mapOf("ETag" to "\"slow\"", "Content-Length" to "100000"), ByteArray(0))
          try {
            val chunk = ByteArray(1024)
            repeat(1000) {
              out.write(chunk)
              out.flush()
              Thread.sleep(50)
            }
          } catch (_: Exception) {
            // Cancelled call closed the socket.
          }
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          coroutineScope {
            val job = launch(Dispatchers.IO) { manager.runDownload(entity) {} }
            awaitCondition { partialFile(entity).length() > 0 }
            val started = System.currentTimeMillis()
            manager.cancel(entity.id)
            withTimeout(3_000) { job.join() }
            assertTrue(System.currentTimeMillis() - started < 3_000)
          }
          awaitCondition { dao.findById(entity.id)?.status == AppDownloadStatus.CANCELLED.name }
          assertFalse(partialFile(entity).exists())
          assertFalse(resumeFile(entity).exists())
        }
    }

  @Test
  fun removingTheRunningRowClosesItsBlockedBodyRead() =
    withDb { manager, dao ->
      val dir = tmp.newFolder("remove-running")
      TestHttpServer { _, out ->
          respond(out, 200, mapOf("ETag" to "\"stall\"", "Content-Length" to "100000"), ByteArray(1024))
          Thread.sleep(30_000)
        }
        .use { server ->
          val entity = insertQueued(dao, server.url, dir)
          coroutineScope {
            val job = launch(Dispatchers.IO) { manager.runDownload(entity) {} }
            awaitCondition { partialFile(entity).length() > 0 }
            manager.remove(AppDownload(entity), deleteFile = true)
            withTimeout(3_000) { job.join() }
          }
          awaitCondition { dao.findById(entity.id) == null }
          assertFalse(java.io.File(dir, "file.bin").exists())
        }
    }

  @Test
  fun validationRejectsWeakOrMissingValidatorsAndUnverifiableLengths() {
    val saved = HttpResumeMetadata("\"v1\"", 100, HttpResumeMetadata.hashUrl("https://example.test/a"))
    assertEquals(null, HttpResumeValidation.strongEtag("W/\"v1\""))
    assertEquals(null, HttpResumeValidation.strongEtag(""))
    assertEquals("\"v1\"", HttpResumeValidation.strongEtag("\"v1\""))
    assertNotNull(HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 40-99/100", 60))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v2\"", "bytes 40-99/100", 60))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 39-99/100", 61))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 40-99/100", 59))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 40-99/101", 60))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 40-99/*", 60))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", "bytes 40-89/100", 50))
    assertEquals(null, HttpResumeValidation.validatePartial(saved, 40, "\"v1\"", null, 60))
    assertEquals(null, HttpResumeMetadata.parse("etag=W/\"weak\"\ntotal=100\nurlHash=${saved.urlHash}\n"))
  }

  @Test
  fun directServiceTimeoutStopsClaimingAndPreservesPartialForRecovery() {
    val dir = tmp.newFolder("service-timeout")
    val payload = "0123456789abcdefghij".toByteArray()
    val calls = AtomicInteger(0)
    val server =
      TestHttpServer { request, out ->
        if (calls.incrementAndGet() == 1) {
          respond(out, 200, mapOf("ETag" to "\"v1\"", "Content-Length" to payload.size.toString()), ByteArray(0))
          try {
            out.write(payload, 0, 5)
            out.flush()
            while (true) {
              Thread.sleep(50)
              out.write(ByteArray(0))
            }
          } catch (_: Exception) {
            // Timed out transfer was cancelled.
          }
        } else {
          assertEquals("bytes=5-", request.header("Range"))
          respond(
            out,
            206,
            mapOf(
              "ETag" to "\"v1\"",
              "Content-Range" to "bytes 5-19/20",
              "Content-Length" to "15",
            ),
            payload.copyOfRange(5, 20),
          )
        }
      }
    val db =
      Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), MpvRxDatabase::class.java).allowMainThreadQueries().build()
    val dao = db.downloadItemDao()
    val manager = AppDownloadManager(RuntimeEnvironment.getApplication(), dao, mockk(relaxed = true))
    try {
      runBlocking {
        val entity = insertQueued(dao, server.url, dir)
        startKoin { modules(module { single { manager } }) }
        val service =
          Robolectric.buildService(DirectDownloadService::class.java)
            .create()
            .get()
        val job = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { manager.runDownload(entity) {} }
        val drainField = DirectDownloadService::class.java.getDeclaredField("drainJob")
        drainField.isAccessible = true
        drainField.set(service, job)
        awaitCondition { partialFile(entity).length() >= 5 }
        service.onTimeout(1, 0)
        assertTrue(shadowOf(service).isStoppedBySelf)
        awaitCondition { dao.findById(entity.id)?.status == AppDownloadStatus.FAILED.name }
        assertEquals(5L, partialFile(entity).length())
        assertTrue(resumeFile(entity).exists())

        // Recovery: a later retry resumes the preserved partial instead of starting over.
        val failed = dao.findById(entity.id)!!
        dao.update(failed.copy(status = AppDownloadStatus.QUEUED.name))
        manager.runDownload(failed) {}
        assertEquals(payload.decodeToString(), java.io.File(dir, "file.bin").readText())
        assertEquals(AppDownloadStatus.SUCCESS.name, dao.findById(entity.id)?.status)
        assertEquals(2, calls.get())
      }
    } finally {
      server.close()
      db.close()
    }
  }

  @Test
  fun ytdlpServiceTimeoutCancelsEngineAndStopsService() {
    val engine = mockk<YtdlpDownloadEngine>(relaxed = true)
    startKoin { modules(module { single { engine } }) }
    val service =
      Robolectric.buildService(YtdlpDownloadService::class.java)
        .create()
        .get()
    service.onTimeout(1, 0)
    verify(exactly = 1) { engine.onTimeout() }
    assertTrue(shadowOf(service).isStoppedBySelf)
  }
}
