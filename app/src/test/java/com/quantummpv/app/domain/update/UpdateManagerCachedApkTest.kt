package com.quantummpv.app.domain.update

import android.content.Context
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UpdateManagerCachedApkTest {
  private lateinit var context: Context
  private lateinit var cached: File
  private val name = "QuantumMPV-universal-v9.9.9.apk"
  private val payload = "verified apk bytes".toByteArray()

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    cached = File(File(context.externalCacheDir, "updates").apply { mkdirs() }, name)
    cached.writeBytes(payload)
  }

  private fun release(sha256: String?) =
    Release(
      tagName = "v9.9.9",
      name = "v9.9.9",
      body = "",
      publishedAt = "",
      assets = listOf(Asset("https://example.com/$name", name, payload.size.toLong(), "apk", sha256 = sha256)),
    )

  @Test
  fun returnsCachedApkOnlyWhenItsHashStillMatches() {
    val manager = UpdateManager(context)
    val hash = UpdateIntegrity.sha256Of(cached)

    assertEquals(cached, runBlocking { manager.getApkFile(release(hash)) })

    cached.writeBytes("tampered!!!!!!!!!!".toByteArray()) // same size, different bytes
    assertNull(runBlocking { manager.getApkFile(release(hash)) })
    assertFalse("a mismatching cache file is discarded", cached.exists())
  }

  @Test
  fun rejectsCachedApkWhenNoHashIsPublished() {
    assertNull(runBlocking { UpdateManager(context).getApkFile(release(sha256 = null)) })
    assertFalse("an unverifiable cache file is discarded", cached.exists())
  }

  @Test
  fun resumesPartialDownloadWithRangeRequestAndVerifiesHash() =
    runBlocking {
      val payload = ByteArray(200_000) { (it % 251).toByte() }
      val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
      val rangeHeader = AtomicReference<String?>(null)
      val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
      server.createContext("/apk") { exchange ->
        val range = exchange.requestHeaders.getFirst("Range")
        rangeHeader.set(range)
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
        if (range != null && start > 0) {
          exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
          exchange.sendResponseHeaders(206, (payload.size - start).toLong())
        } else {
          exchange.sendResponseHeaders(200, payload.size.toLong())
        }
        exchange.responseBody.use { it.write(payload, start, payload.size - start) }
      }
      server.start()
      try {
        val partial = File(cached.parentFile, name + ".part")
        partial.writeBytes(payload.copyOfRange(0, 100_000))
        val url = "http://127.0.0.1:${server.address.port}/apk"
        val release =
          Release(
            tagName = "v9.9.9",
            name = "v9.9.9",
            body = "",
            publishedAt = "",
            assets = listOf(Asset(url, name, payload.size.toLong(), "apk", sha256 = hash)),
          )
        val progress = mutableListOf<Float>()
        UpdateManager(context).downloadUpdate(release).collect { progress += it }
        assertEquals("a resumed download reports progress against the whole file", 50f, progress.first())
        assertEquals(progress.sorted(), progress)
        assertEquals(100f, progress.last())
        assertEquals("bytes=100000-", rangeHeader.get())
        assertEquals(cached, runBlocking { UpdateManager(context).getApkFile(release) })
        assertFalse(partial.exists())
      } finally {
        server.stop(0)
      }
    }

  @Test
  fun downloadStorePersistsStateAndMarksInterruptedTransferPaused() {
    val store = UpdateDownloadStore(context)
    val release =
      Release(tagName = "preview-r150", name = "preview-r150", body = "", publishedAt = "", assets = emptyList(), channel = "preview", commitCount = 150)
    store.setPendingRelease(release)
    store.update { it.copy(tagName = release.tagName, status = DownloadStatus.DOWNLOADING, bytesDownloaded = 4096, totalBytes = 8192) }
    val raw = context.getSharedPreferences("update_download_state", Context.MODE_PRIVATE)
    raw.edit().putString("status", DownloadStatus.DOWNLOADING.name).apply()
    // A fresh store (simulating process death) reads persisted fields and treats an active transfer as paused.
    val fresh = UpdateDownloadStore(context)
    assertEquals(release.tagName, fresh.pendingRelease()?.tagName)
    assertEquals(UpdateDownloadSnapshot(release.tagName, DownloadStatus.PAUSED, 4096, 8192, null), fresh.snapshot())
  }
}
