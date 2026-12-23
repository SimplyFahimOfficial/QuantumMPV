/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.download

import java.io.IOException
import java.security.MessageDigest

/** Identity of a remote resource that is safe to resume with byte ranges. */
internal data class HttpResumeMetadata(
  val strongEtag: String,
  val totalBytes: Long,
  val urlHash: String,
  val lastModified: String? = null,
) {
  fun matchesUrl(url: String): Boolean = urlHash == hashUrl(url)

  fun canResume(url: String, partialLength: Long): Boolean =
    partialLength > 0 && totalBytes > partialLength && matchesUrl(url)

  fun encode(): String =
    buildString {
      appendLine("etag=$strongEtag")
      appendLine("total=$totalBytes")
      appendLine("urlHash=$urlHash")
      lastModified?.takeIf { it.isNotBlank() }?.let { appendLine("lastModified=$it") }
    }

  companion object {
    fun hashUrl(url: String): String =
      MessageDigest
        .getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun parse(text: String): HttpResumeMetadata? {
      val values = mutableMapOf<String, String>()
      text.lineSequence().forEach { line ->
        val index = line.indexOf('=')
        if (index > 0) values[line.substring(0, index).trim()] = line.substring(index + 1).trim()
      }
      val etag = values["etag"] ?: return null
      if (HttpResumeValidation.strongEtag(etag) == null) return null
      val total = values["total"]?.toLongOrNull() ?: return null
      if (total <= 0) return null
      val urlHash = values["urlHash"]?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } } ?: return null
      return HttpResumeMetadata(etag, total, urlHash, values["lastModified"])
    }
  }
}

internal data class ContentRange(
  val start: Long,
  val end: Long,
  val total: Long?,
)

internal object HttpResumeValidation {
  private val CONTENT_RANGE = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)

  /** Only strong ETags identify a byte-for-byte resource identity; weak ETags do not. */
  fun strongEtag(header: String?): String? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (value.startsWith("W/", ignoreCase = true)) return null
    return value.takeIf { it.length >= 2 && it.startsWith("\"") && it.endsWith("\"") }
  }

  fun parseContentRange(header: String?): ContentRange? {
    val match = CONTENT_RANGE.matchEntire(header?.trim() ?: return null) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].let { if (it == "*") null else it.toLongOrNull() ?: return null }
    if (end < start) return null
    if (total != null && end >= total) return null
    return ContentRange(start, end, total)
  }

  /**
   * Validates a 206 response against the persisted identity and requested offset. Any missing
   * or mismatched field means the bytes cannot be appended safely.
   */
  fun validatePartial(
    saved: HttpResumeMetadata,
    partialLength: Long,
    responseEtag: String?,
    contentRangeHeader: String?,
    contentLength: Long,
  ): ContentRange? {
    val etag = strongEtag(responseEtag) ?: return null
    if (etag != saved.strongEtag) return null
    val range = parseContentRange(contentRangeHeader) ?: return null
    if (range.start != partialLength) return null
    if (range.total == null || range.total != saved.totalBytes) return null
    if (range.end + 1 != range.total) return null
    if (contentLength <= 0 || contentLength != range.end - range.start + 1) return null
    return range
  }
}

internal class PermanentDownloadException(
  message: String,
) : IOException(message)

internal class TransientDownloadException(
  message: String,
  cause: Throwable? = null,
) : IOException(message, cause)

internal class RestartRequiredDownloadException(
  message: String,
  cause: Throwable? = null,
) : IOException(message, cause)
