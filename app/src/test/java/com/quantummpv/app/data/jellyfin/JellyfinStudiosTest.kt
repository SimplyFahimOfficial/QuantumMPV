package com.quantummpv.app.data.jellyfin

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class JellyfinStudiosTest {
  private fun serve(
    body: String,
    block: (port: Int, paths: List<String>) -> Unit,
  ) {
    val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val paths = CopyOnWriteArrayList<String>()
    val worker =
      thread {
        while (!socket.isClosed) {
          val client = runCatching { socket.accept() }.getOrNull() ?: break
          client.use {
            paths += it.getInputStream().bufferedReader().readLine().orEmpty().split(' ').getOrElse(1) { "" }
            it.getOutputStream().write(
              "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray(),
            )
          }
        }
      }
    try {
      block(socket.localPort, paths)
    } finally {
      socket.close()
      worker.join(2000)
    }
  }

  private fun client(): JellyfinClient {
    val store =
      com.quantummpv.app.preferences.preference.AndroidPreferenceStore(
        RuntimeEnvironment.getApplication(),
        RuntimeEnvironment.getApplication().getSharedPreferences("jf", 0),
      )
    return JellyfinClient(OkHttpClient(), Json { ignoreUnknownKeys = true }, store.getBoolean("cleartext", true))
  }

  @Test
  fun studiosAreReadAndAStudioFiltersItemsAcrossLibraries() {
    serve("""{"Items":[{"Id":"s1","Name":"Ghibli","ImageTags":{"Primary":"t"}}]}""") { port, paths ->
      val studios = runBlocking { client().getStudios("http://127.0.0.1:$port", "u1", "tok") }.getOrThrow()
      assertEquals(listOf("Ghibli"), studios.map { it.name })
      assertTrue(paths.single().startsWith("/Studios?UserId=u1&IncludeItemTypes=Movie,Series"))

      runBlocking { client().getItems("http://127.0.0.1:$port", "u1", includeItemTypes = "Movie,Series", token = "tok", studioIds = "s1") }
      assertTrue(paths.last().contains("&StudioIds=s1&Recursive=true"))
      assertTrue(!paths.last().contains("ParentId"))
    }
  }

  @Test
  fun castAndCrewAreReadAndAPersonFiltersItemsAcrossLibraries() {
    val body = """{"Id":"m1","Name":"Film","Type":"Movie","People":[{"Id":"p1","Name":"Ann","Role":"Lead","Type":"Actor"},{"Name":"No id"},{"Id":"p2","Name":"Bo","Type":"Director","Role":null}]}"""
    serve(body) { port, paths ->
      val item = runBlocking { client().getItem("http://127.0.0.1:$port", "u1", "m1", "tok") }.getOrThrow()
      assertEquals(listOf("p1" to "Lead", "p2" to null), item.people.map { it.id to it.role })
      assertEquals(listOf("Bo"), item.directors.map { it.name })

      runBlocking { client().getItems("http://127.0.0.1:$port", "u1", includeItemTypes = "Movie,Series", token = "tok", personIds = "p1") }
      assertTrue(paths.last().contains("&PersonIds=p1&Recursive=true"))
      assertTrue(!paths.last().contains("ParentId"))
    }
  }
}
