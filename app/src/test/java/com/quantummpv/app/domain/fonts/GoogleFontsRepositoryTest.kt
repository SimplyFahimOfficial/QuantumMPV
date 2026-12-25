package com.quantummpv.app.domain.fonts

import com.quantummpv.app.ui.player.MpvOsdFont
import com.quantummpv.app.ui.player.SubtitleFontInstaller
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class GoogleFontsRepositoryTest {
  private val app get() = RuntimeEnvironment.getApplication()
  private val fonts get() = File(app.filesDir, "fonts")
  private val catalogFile get() = File(app.filesDir, "app-fonts/catalog.json")
  private val legacyFile get() = File(app.filesDir, "app-fonts/active.ttf")

  @Before
  fun clean() {
    fonts.deleteRecursively()
    File(app.filesDir, "app-fonts").deleteRecursively()
  }

  private fun repo(handler: () -> String?) =
    GoogleFontsRepository(
      app,
      OkHttpClient
        .Builder()
        .addInterceptor { chain ->
          val body = handler() ?: throw IOException("offline")
          Response
            .Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
        }.build(),
    )

  private val catalogJson =
    """{"familyMetadataList":[
      {"family":"Zed","popularity":2},
      {"family":"Closed","popularity":1,"isOpenSource":false},
      {"family":"","popularity":1},
      {"family":"Beta","popularity":5},
      {"family":"Alpha","popularity":5},
      {"family":"Alpha","popularity":9},
      {"family":"Top","popularity":1}]}"""

  @Test
  fun catalogDropsClosedBlankAndDuplicateFamiliesAndSortsByPopularityThenName() {
    val catalog = runBlocking { repo { catalogJson }.loadCatalog() }.getOrThrow()
    assertEquals(listOf("Top", "Zed", "Alpha", "Beta"), catalog.map { it.family })
  }

  @Test
  fun anEmptyCatalogIsAFailure() {
    assertTrue(runBlocking { repo { """{"familyMetadataList":[]}""" }.loadCatalog() }.isFailure)
  }

  @Test
  fun aStaleCacheStillServesWhenTheNetworkFails() {
    runBlocking { repo { catalogJson }.loadCatalog() }.getOrThrow()
    assertTrue(catalogFile.setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)))

    val offline = runBlocking { repo { null }.loadCatalog() }
    assertEquals(listOf("Top", "Zed", "Alpha", "Beta"), offline.getOrThrow().map { it.family })
  }

  @Test
  fun noCacheAndNoNetworkIsAFailure() {
    assertTrue(runBlocking { repo { null }.loadCatalog() }.isFailure)
  }

  @Test
  fun overlappingRefreshesNeverWriteTheCatalogTogether() {
    val inFlight = AtomicInteger()
    val peak = AtomicInteger()
    val repository =
      repo {
        peak.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
        Thread.sleep(80)
        inFlight.decrementAndGet()
        catalogJson
      }
    runBlocking { (1..4).map { async { repository.loadCatalog(forceRefresh = true) } }.awaitAll() }
    assertEquals(1, peak.get())
    assertEquals(4, runBlocking { repository.loadCatalog() }.getOrThrow().size)
  }

  @Test
  fun clearingImportedFontsKeepsBundledOsdAndSubtitleFacesAndManagedGoogleFonts() {
    fonts.mkdirs()
    val keep = listOf(MpvOsdFont.FONT_FILE_NAME, SubtitleFontInstaller.FONT_FILE_NAME, "quantummpv-google-font-Zm9v.ttf")
    (keep + "user-import.ttf").forEach { File(fonts, it).writeText("x") }

    repo { null }.clearImportedMpvFonts()

    assertEquals(keep.sorted(), fonts.list()!!.sorted())
  }

  @Test
  fun theLegacyFontMigratesToItsFamilyAndTheFamilyNameSurvivesTheFileName() {
    legacyFile.parentFile!!.mkdirs()
    legacyFile.writeText("x")
    val repository = repo { null }

    val installed = repository.installedFonts(legacySelectedFamily = "Noto Sans JP/+")

    assertEquals(listOf("Noto Sans JP/+"), installed.map { it.appFamily })
    assertFalse(legacyFile.exists())
    assertEquals(installed.single().file, repository.fontFile("Noto Sans JP/+"))
  }

  @Test
  fun aMissingFamilyIsNeverAnsweredWithAnotherFamilysFont() {
    legacyFile.parentFile!!.mkdirs()
    legacyFile.writeText("x")
    val repository = repo { null }

    assertNull(repository.fontFile("Roboto"))
    repository.installedFonts("Lato")
    assertNull(repository.fontFile("Roboto"))
  }
  private fun response(
    chain: okhttp3.Interceptor.Chain,
    body: ResponseBody,
  ) = Response
    .Builder()
    .request(chain.request())
    .protocol(Protocol.HTTP_1_1)
    .code(200)
    .message("OK")
    .body(body)
    .build()

  /** Answers the stylesheet request with a gstatic font URL and the font request with [font]. */
  private fun fontRepo(
    font: ResponseBody,
    loadable: Boolean = true,
  ) = GoogleFontsRepository(
      app,
      OkHttpClient
        .Builder()
        .addInterceptor { chain ->
          if (chain.request().url.host == "fonts.googleapis.com") {
            response(chain, "url(https://fonts.gstatic.com/s/x/y.ttf)".toResponseBody("text/css".toMediaType()))
          } else {
            response(chain, font)
          }
        }.build(),
      isLoadableFont = { loadable },
    )

  @Test
  fun googleFontsNeverUseTheAppCookieJar() {
    val shared = OkHttpClient.Builder().cookieJar(object : CookieJar {
      override fun loadForRequest(url: okhttp3.HttpUrl) = emptyList<okhttp3.Cookie>()

      override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) = Unit
    }).build()
    assertSame(CookieJar.NO_COOKIES, GoogleFontsRepository(app, shared).httpClient.cookieJar)
  }

  @Test
  fun aFontBodyWithoutALengthIsRejectedOnceItPassesTheLimit() {
    val oversized =
      object : ResponseBody() {
        override fun contentType() = null

        override fun contentLength() = -1L

        override fun source(): BufferedSource = Buffer().write(ByteArray(10 * 1024 * 1024 + 1))
      }
    val result = runBlocking { fontRepo(oversized).install("Big") }
    assertTrue(result.exceptionOrNull()!!.message!!.contains("too large"))
    assertNull(fontRepo(oversized).fontFile("Big"))
  }

  @Test
  fun aSmallFontIsInstalledUnderItsFamily() {
    val repository = fontRepo("font-bytes".toResponseBody("font/ttf".toMediaType()))
    runBlocking { repository.install("Small One") }.getOrThrow()
    assertTrue(repository.fontFile("Small One")!!.isFile)
  }

  @Test
  fun aFontThePlatformCannotLoadIsRejectedAndTheInstalledOneKept() {
    val good = fontRepo("good".toResponseBody("font/ttf".toMediaType()))
    runBlocking { good.install("Keep Me") }.getOrThrow()
    val before = good.fontFile("Keep Me")!!.readText()

    val bad = fontRepo("bad".toResponseBody("font/ttf".toMediaType()), loadable = false)
    assertTrue(runBlocking { bad.install("Keep Me") }.isFailure)

    assertEquals(before, bad.fontFile("Keep Me")!!.readText())
    assertEquals(listOf(good.fontFile("Keep Me")!!.name), fonts.list()!!.toList())
  }

  @Test
  fun reinstallingReplacesTheFontWithoutLeavingTemporaryOrBackupFiles() {
    runBlocking { fontRepo("one".toResponseBody("font/ttf".toMediaType())).install("Swap") }.getOrThrow()
    val repository = fontRepo("two".toResponseBody("font/ttf".toMediaType()))
    runBlocking { repository.install("Swap") }.getOrThrow()

    assertEquals("two", repository.fontFile("Swap")!!.readText())
    assertEquals(1, fonts.list()!!.size)
  }

  @Test
  fun aCatalogThatCannotBeCachedIsStillReturned() {
    File(app.filesDir, "app-fonts").writeText("a file where the cache directory should be")

    val catalog = runBlocking { repo { catalogJson }.loadCatalog() }

    assertEquals(4, catalog.getOrThrow().size)
  }
}
