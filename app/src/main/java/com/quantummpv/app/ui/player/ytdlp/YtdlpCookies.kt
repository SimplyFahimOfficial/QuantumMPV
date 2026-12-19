/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player.ytdlp

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.util.Locale

internal class InvalidYtdlpCookiesException : IOException()

/**
 * A user-imported YouTube cookie file for yt-dlp (mpvRx 0258efb7). The import keeps only youtube.com cookies from a
 * Netscape export, so the other account sessions in a whole-browser export are never stored; drops expired ones; and
 * writes to no-backup storage, so the session is excluded from cloud and device-transfer backups.
 */
internal object YtdlpCookies {
  private const val MAX_COOKIE_BYTES = 1_048_576L
  private const val COOKIE_FILE = "youtube-cookies.txt"

  fun managedFile(context: Context): File = File(context.noBackupFilesDir, COOKIE_FILE)

  /** The imported file while it still holds an unexpired cookie; an expired jar is neither shown as imported nor used. */
  fun imported(context: Context): File? =
    managedFile(context).takeIf { file ->
      file.isFile &&
        file.length() in 1..MAX_COOKIE_BYTES &&
        runCatching { youTubeCookies(file.readText(), System.currentTimeMillis() / 1000).isNotEmpty() }.getOrDefault(false)
    }

  /** Validates and stores the cookies at [uri]; returns how many were kept. */
  fun import(
    context: Context,
    uri: Uri,
  ): Int {
    val text =
      context.contentResolver.openInputStream(uri)?.source()?.buffer()?.use { input ->
        if (input.request(MAX_COOKIE_BYTES + 1)) throw InvalidYtdlpCookiesException()
        input.readUtf8()
      } ?: throw IOException("Cookie document could not be opened")
    val cookies = youTubeCookies(text, System.currentTimeMillis() / 1000)
    val atomic = AtomicFile(managedFile(context))
    val stream = atomic.startWrite()
    try {
      stream.write(("# Netscape HTTP Cookie File\n" + cookies.joinToString("\n", postfix = "\n")).toByteArray())
      atomic.finishWrite(stream)
    } catch (error: Throwable) {
      atomic.failWrite(stream)
      throw error
    }
    return cookies.size
  }

  private fun jarFiles(context: Context): List<File> = managedFile(context).let { listOf(it, File("${it.path}.bak"), File("${it.path}.new")) }

  /** Whether any part of the jar is on disk, including an AtomicFile backup left by an interrupted write. */
  fun present(context: Context): Boolean = jarFiles(context).any { it.exists() }

  /** Removes the jar and its AtomicFile siblings; tries all of them before reporting one that could not be deleted. */
  fun clear(context: Context) {
    val left = jarFiles(context).filter { it.exists() && !it.delete() }
    if (left.isNotEmpty()) throw IOException("${left.size} cookie file(s) could not be deleted")
  }

  /** An http(s) YouTube address, the only kind the imported cookies can help. */
  fun isYouTubeSource(source: String): Boolean {
    val uri = runCatching { java.net.URI(source.trim()) }.getOrNull() ?: return false
    if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) return false
    val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return false
    return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
      host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
  }

  /** yt-dlp's wording when YouTube wants a signed-in session, or the given cookies failed (mpvRx 0258efb7). */
  fun isAuthenticationError(message: String): Boolean {
    val text = message.lowercase(Locale.ROOT)
    val signIn = "sign in" in text && listOf("not a bot", "confirm your age", "verify your age", "private video").any { it in text }
    return signIn ||
      listOf("login required", "cookies are no longer valid", "cookies have expired", "failed to load cookies", "could not load cookies")
        .any { it in text }
  }

  /** The valid, unexpired youtube.com cookie lines of a Netscape export; throws when there are none or a line is malformed. */
  internal fun youTubeCookies(
    content: String,
    nowSeconds: Long,
  ): List<String> {
    val lines = content.removePrefix("\uFEFF").lines()
    val header = lines.firstOrNull()?.trim().orEmpty()
    if (header != "# Netscape HTTP Cookie File" && header != "# HTTP Cookie File") throw InvalidYtdlpCookiesException()
    val cookies =
      lines.drop(1).mapNotNull { raw ->
        val line = raw.trimEnd('\r')
        if (line.isBlank() || (line.startsWith("#") && !line.startsWith("#HttpOnly_"))) return@mapNotNull null
        val fields = line.split('\t')
        if (fields.size != 7) throw InvalidYtdlpCookiesException()
        val cookieDomain = fields[0].removePrefix("#HttpOnly_")
        val domain = cookieDomain.removePrefix(".").lowercase(Locale.ROOT)
        // Never keep the unrelated account sessions a whole-browser export carries.
        if (domain != "youtube.com" && !domain.endsWith(".youtube.com")) return@mapNotNull null
        val expires = fields[4].toLongOrNull() ?: throw InvalidYtdlpCookiesException()
        if (fields[1] !in setOf("TRUE", "FALSE") || fields[3] !in setOf("TRUE", "FALSE") ||
          (fields[1] == "TRUE") != cookieDomain.startsWith(".") ||
          !fields[2].startsWith("/") || fields[5].isBlank() || expires < 0L ||
          fields.any { field -> field.any { it.isISOControl() } }
        ) {
          throw InvalidYtdlpCookiesException()
        }
        line.takeIf { expires == 0L || expires > nowSeconds }
      }
    if (cookies.isEmpty()) throw InvalidYtdlpCookiesException()
    return cookies
  }
}
