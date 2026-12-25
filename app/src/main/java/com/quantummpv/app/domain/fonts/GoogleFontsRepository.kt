/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.fonts

import android.content.Context
import android.graphics.Typeface
import android.util.AtomicFile
import android.util.Base64
import com.quantummpv.app.network.awaitResponse
import com.quantummpv.app.ui.player.MpvOsdFont
import com.quantummpv.app.ui.player.SubtitleFontInstaller
import com.yubyf.truetypeparser.TTFFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

@Serializable
data class GoogleFontFamily(
  val family: String,
  val category: String = "",
  val subsets: List<String> = emptyList(),
  val popularity: Int = Int.MAX_VALUE,
  val isOpenSource: Boolean = true,
)

@Serializable
private data class GoogleFontsCatalog(
  val familyMetadataList: List<GoogleFontFamily> = emptyList(),
)

data class InstalledGoogleFont(
  val family: String,
  val appFamily: String,
  val file: File,
)

/** [Typeface.Builder] returns null for a file it cannot load; [Typeface.createFromFile] can fall back to a default face. */
private fun platformLoadsFont(file: File): Boolean = Typeface.Builder(file).build() != null

class GoogleFontsRepository internal constructor(
  context: Context,
  client: OkHttpClient,
  private val isLoadableFont: (File) -> Boolean,
) {
  constructor(context: Context, client: OkHttpClient) : this(context, client, ::platformLoadsFont)

  // The shared client's cookie jar reads and writes the WebView cookie store; Google Fonts must neither
  // receive a signed-in session nor leave its own cookies there.
  internal val httpClient: OkHttpClient = client.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
  private val appContext = context.applicationContext
  private val directory = File(appContext.filesDir, DIRECTORY_NAME)
  private val catalogFile = File(directory, CATALOG_FILE_NAME)
  private val legacyActiveFontFile = File(directory, LEGACY_ACTIVE_FONT_FILE_NAME)
  private val mpvFontsDirectory = File(appContext.filesDir, MPV_FONTS_DIRECTORY_NAME)
  private val installedFontsLock = Any()
  private val catalogLock = Mutex()
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun loadCatalog(forceRefresh: Boolean = false): Result<List<GoogleFontFamily>> =
    withContext(Dispatchers.IO) {
      // One fetch-and-write at a time: AtomicFile shares a single temp file, so overlapping writes would corrupt the cache.
      catalogLock.withLock {
        val cached = readCatalog()
        if (!forceRefresh && cached != null && catalogFile.isFresh()) {
          return@withLock Result.success(cached)
        }

        try {
          val request =
            Request
              .Builder()
              .url(CATALOG_URL)
              .header("User-Agent", USER_AGENT)
              .get()
              .build()
          val payload =
            httpClient.newCall(request).awaitResponse().use { response ->
              if (!response.isSuccessful) throw IOException("Google Fonts catalog returned HTTP ${response.code}")
              response.body.string()
            }
          val catalog = parseCatalog(payload)
          // A cache that cannot be written must not discard the catalog just fetched.
          runCatching { writeCatalog(payload.toByteArray(Charsets.UTF_8)) }
          Result.success(catalog)
        } catch (cancellation: CancellationException) {
          throw cancellation
        } catch (error: Exception) {
          cached?.let(Result.Companion::success) ?: Result.failure(error)
        }
      }
    }

  suspend fun install(family: String): Result<Unit> =
    withContext(Dispatchers.IO) {
      try {
        val fontUrl = resolveTtfUrl(family)
        val request =
          Request
            .Builder()
            .url(fontUrl)
            .header("User-Agent", LEGACY_ANDROID_USER_AGENT)
            .get()
            .build()
        val fontBytes =
          httpClient.newCall(request).awaitResponse().use { response ->
            if (!response.isSuccessful) throw IOException("Font download returned HTTP ${response.code}")
            val contentLength = response.body.contentLength()
            if (contentLength > MAX_FONT_BYTES) throw IOException("Font file is too large")
            // Without a Content-Length the body is only buffered up to the limit, never in full.
            val source = response.body.source()
            if (source.request(MAX_FONT_BYTES + 1L)) throw IOException("Font file is too large")
            source.readByteArray().also { bytes ->
              if (bytes.isEmpty()) throw IOException("Invalid font file size")
            }
          }

        directory.mkdirs()
        val validationFile = File.createTempFile("font-", ".ttf", directory)
        try {
          validationFile.writeBytes(fontBytes)
          if (!isLoadableFont(validationFile)) throw IOException("Downloaded font for $family could not be loaded")
        } finally {
          validationFile.delete()
        }
        synchronized(installedFontsLock) {
          replaceFile(fontFileForFamily(family), fontBytes)
        }
        Result.success(Unit)
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (error: Exception) {
        Result.failure(error)
      }
    }

  /** The installed file for [family], or null. The legacy single-font file records no family, so it is only used by migration. */
  fun fontFile(family: String): File? =
    synchronized(installedFontsLock) {
      fontFileForFamily(family).takeIf(File::isFile)
    }

  /** Removes a downloaded font from the shared app and mpv font directory. */
  fun uninstall(appFamily: String): Boolean =
    synchronized(installedFontsLock) {
      val file = fontFileForFamily(appFamily)
      File(file.path + ".bak").delete()
      !file.exists() || file.delete()
    }

  fun installedFonts(legacySelectedFamily: String? = null): List<InstalledGoogleFont> =
    synchronized(installedFontsLock) {
      migrateLegacyActiveFont(legacySelectedFamily)
      managedGoogleFontFiles()
        .mapNotNull { file ->
          val appFamily = appFamilyFromFileName(file.name) ?: return@mapNotNull null
          val family = readFamilyName(file) ?: appFamily
          InstalledGoogleFont(family = family, appFamily = appFamily, file = file)
        }.distinctBy { it.appFamily }
        .sortedBy { it.family }
    }

  /** One-time cleanup: moves the legacy active font to [legacySelectedFamily]'s own file and deletes the old mpvRx font names. */
  fun syncMpvFonts(legacySelectedFamily: String? = null) {
    synchronized(installedFontsLock) {
      migrateLegacyActiveFont(legacySelectedFamily)
      mpvFontsDirectory.mkdirs()
      File(mpvFontsDirectory, LEGACY_BUNDLED_MPV_FONT_FILE_NAME).delete()
      File(mpvFontsDirectory, LEGACY_ACTIVE_MPV_FONT_FILE_NAME).delete()
    }
  }

  fun clearImportedMpvFonts() {
    synchronized(installedFontsLock) {
      mpvFontsDirectory.listFiles()?.forEach { file ->
        // The bundled OSD and subtitle fallback faces are installed into this same directory; keep them.
        val keep = file.isFile && (file.name.startsWith(MPV_GOOGLE_FONT_PREFIX) || file.name in BUNDLED_FONT_FILE_NAMES)
        if (!keep) {
          file.deleteRecursively()
        }
      }
    }
  }

  fun isManagedMpvFont(file: File): Boolean =
    file.parentFile == mpvFontsDirectory &&
      file.isFile &&
      file.name.startsWith(MPV_GOOGLE_FONT_PREFIX)

  private suspend fun resolveTtfUrl(family: String): String {
    val cssUrl =
      CSS_URL
        .toHttpUrl()
        .newBuilder()
        .addQueryParameter("family", "$family:400")
        .build()
    val request =
      Request
        .Builder()
        .url(cssUrl)
        .header("User-Agent", LEGACY_ANDROID_USER_AGENT)
        .get()
        .build()
    val css =
      httpClient.newCall(request).awaitResponse().use { response ->
        if (!response.isSuccessful) throw IOException("Font stylesheet returned HTTP ${response.code}")
        response.body.string()
      }
    return TTF_URL_REGEX.find(css)?.groupValues?.get(1)
      ?: throw IOException("Google Fonts did not provide a compatible TTF")
  }

  private fun readCatalog(): List<GoogleFontFamily>? =
    runCatching { parseCatalog(AtomicFile(catalogFile).openRead().bufferedReader().use { it.readText() }) }.getOrNull()

  private fun migrateLegacyActiveFont(selectedFamily: String?) {
    val family = selectedFamily?.takeIf(String::isNotBlank) ?: return
    if (!legacyActiveFontFile.isFile || fontFileForFamily(family).isFile) return
    val bytes = legacyActiveFontFile.readBytes()
    replaceFile(fontFileForFamily(family), bytes)
    legacyActiveFontFile.delete()
    File(legacyActiveFontFile.path + ".bak").delete()
  }

  private fun managedGoogleFontFiles(): List<File> =
    mpvFontsDirectory
      .listFiles()
      ?.filter { it.isFile && it.name.startsWith(MPV_GOOGLE_FONT_PREFIX) && it.extension.equals("ttf", true) }
      .orEmpty()

  private fun readFamilyName(file: File): String? =
    runCatching {
      file.inputStream().use { input ->
        TTFFile
          .open(input)
          .families.values
          .firstOrNull()
      }
    }.getOrNull()?.takeIf(String::isNotBlank)

  private fun fontFileForFamily(family: String): File = File(mpvFontsDirectory, fileNameForFamily(family))

  private fun fileNameForFamily(family: String): String {
    val encoded =
      Base64.encodeToString(
        family.toByteArray(Charsets.UTF_8),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
      )
    return "$MPV_GOOGLE_FONT_PREFIX$encoded.ttf"
  }

  private fun appFamilyFromFileName(fileName: String): String? {
    if (!fileName.startsWith(MPV_GOOGLE_FONT_PREFIX) || !fileName.endsWith(".ttf", true)) return null
    val encoded = fileName.removePrefix(MPV_GOOGLE_FONT_PREFIX).dropLast(4)
    return runCatching {
      Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP).toString(Charsets.UTF_8)
    }.getOrNull()?.takeIf(String::isNotBlank)
  }

  private fun parseCatalog(payload: String): List<GoogleFontFamily> =
    json
      .decodeFromString<GoogleFontsCatalog>(payload)
      .familyMetadataList
      .asSequence()
      .filter { it.family.isNotBlank() && it.isOpenSource }
      .distinctBy { it.family }
      .sortedWith(compareBy<GoogleFontFamily> { it.popularity }.thenBy { it.family })
      .toList()
      .also { if (it.isEmpty()) throw IOException("Google Fonts catalog is empty") }

  private fun File.isFresh(): Boolean =
    isFile && System.currentTimeMillis() - lastModified() < TimeUnit.DAYS.toMillis(CATALOG_MAX_AGE_DAYS)

  private fun writeCatalog(bytes: ByteArray) {
    catalogFile.parentFile?.mkdirs()
    val atomicFile = AtomicFile(catalogFile)
    val output = atomicFile.startWrite()
    try {
      output.write(bytes)
      atomicFile.finishWrite(output)
    } catch (error: Throwable) {
      atomicFile.failWrite(output)
      throw error
    }
  }

  /**
   * Installed fonts are read as plain files. On Android 8 AtomicFile writes into the target after moving the old
   * one to a backup, so a process death would leave a half-written font that looks installed. Writing a sibling
   * file and renaming it never exposes one.
   */
  private fun replaceFile(
    target: File,
    bytes: ByteArray,
  ) {
    target.parentFile?.mkdirs()
    val temp = File(target.path + ".tmp")
    try {
      temp.writeBytes(bytes)
      Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    } finally {
      temp.delete()
    }
  }

  private companion object {
    const val CATALOG_URL = "https://fonts.google.com/metadata/fonts"
    const val CSS_URL = "https://fonts.googleapis.com/css"
    const val USER_AGENT = "QuantumMPV Google Fonts"
    const val LEGACY_ANDROID_USER_AGENT =
      "Mozilla/5.0 (Linux; U; Android 4.4; en-us) AppleWebKit/534.30 Version/4.0 Mobile Safari/534.30"
    const val DIRECTORY_NAME = "app-fonts"
    const val CATALOG_FILE_NAME = "catalog.json"
    const val LEGACY_ACTIVE_FONT_FILE_NAME = "active.ttf"
    const val MPV_FONTS_DIRECTORY_NAME = "fonts"
    const val MPV_GOOGLE_FONT_PREFIX = "quantummpv-google-font-"
    const val LEGACY_BUNDLED_MPV_FONT_FILE_NAME = "mpvrx-google-sans-flex.ttf"
    const val LEGACY_ACTIVE_MPV_FONT_FILE_NAME = "mpvrx-app-font.ttf"
    val BUNDLED_FONT_FILE_NAMES = setOf(MpvOsdFont.FONT_FILE_NAME, SubtitleFontInstaller.FONT_FILE_NAME)
    const val CATALOG_MAX_AGE_DAYS = 7L
    const val MAX_FONT_BYTES = 10 * 1024 * 1024
    val TTF_URL_REGEX = Regex("url\\((https://fonts\\.gstatic\\.com/[^)]+\\.ttf)\\)")
  }
}
