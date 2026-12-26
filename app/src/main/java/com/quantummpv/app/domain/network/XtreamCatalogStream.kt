/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

/**
 * Incremental, bounded Xtream catalog reader. Accepts arbitrary text chunks in the shape of a JSON
 * array of stream/series objects, emits fixed-size pages, deduplicates by kind+id across pages and
 * stops on cancellation or byte/item limits instead of buffering the whole response.
 */
class XtreamCatalogStream(
  private val kind: XtreamCatalog.Kind,
  private val limits: Limits = Limits(),
) {
  data class Limits(
    val maxBytes: Int = 32 * 1024 * 1024,
    val maxItems: Int = 100_000,
    val pageSize: Int = 500,
    val maxElementChars: Int = 256 * 1024,
  )

  sealed interface Result {
    data class Completed(val itemCount: Int, val pageCount: Int) : Result

    data object Cancelled : Result

    data class LimitExceeded(val reason: String) : Result

    data class Malformed(val reason: String) : Result
  }

  private var emit: (List<XtreamCatalog.Item>) -> Unit = {}
  private val seen = linkedSetOf<String>()
  private val page = ArrayList<XtreamCatalog.Item>()
  private var pageCount = 0
  private var itemCount = 0
  private var bytesSeen = 0
  private var started = false
  private var finished = false
  private val token = StringBuilder()
  private var depth = 0
  private var inString = false
  private var escaped = false

  fun parseChunks(
    chunks: Sequence<String>,
    isCancelled: () -> Boolean = { false },
    onPage: (List<XtreamCatalog.Item>) -> Unit = {},
  ): Result {
    emit = onPage
    for (chunk in chunks) {
      if (isCancelled()) return Result.Cancelled
      bytesSeen += chunk.encodeToByteArray().size
      if (bytesSeen > limits.maxBytes) {
        return Result.LimitExceeded("Catalog exceeded ${limits.maxBytes} bytes")
      }
      for (ch in chunk) {
        if (isCancelled()) return Result.Cancelled
        when (val outcome = consume(ch)) {
          null -> Unit
          is Result.Cancelled,
          is Result.LimitExceeded,
          is Result.Malformed,
          -> return outcome
          is Result.Completed -> return outcome
        }
      }
    }
    if (!started) return Result.Malformed("Empty response")
    if (!finished) return Result.Malformed("Truncated catalog")
    return Result.Completed(itemCount, pageCount)
  }

  private fun consume(ch: Char): Result? {
    if (!started) {
      if (ch.isWhitespace()) return null
      if (ch == '[') {
        started = true
        return null
      }
      return Result.Malformed("Response is not a JSON catalog")
    }
    if (finished) {
      if (ch.isWhitespace()) return null
      return Result.Malformed("Trailing content after catalog")
    }
    if (depth == 0) {
      return when {
        ch.isWhitespace() || ch == ',' -> null
        ch == ']' -> {
          finished = true
          flushPage()
          Result.Completed(itemCount, pageCount)
        }
        ch == '{' -> {
          token.setLength(0)
          token.append(ch)
          depth = 1
          inString = false
          escaped = false
          null
        }
        else -> Result.Malformed("Unexpected character in catalog")
      }
    }
    if (token.length >= limits.maxElementChars) {
      return Result.LimitExceeded("Catalog element exceeded ${limits.maxElementChars} characters")
    }
    token.append(ch)
    if (inString) {
      when {
        escaped -> escaped = false
        ch == '\\' -> escaped = true
        ch == '"' -> inString = false
      }
      return null
    }
    when (ch) {
      '"' -> inString = true
      '{' -> depth++
      '}' -> {
        depth--
        if (depth == 0) return acceptToken()
      }
    }
    return null
  }

  private fun acceptToken(): Result? {
    val parsed = runCatching { XtreamCatalog.parseObject(kind, token.toString()) }.getOrNull()
    token.setLength(0)
    if (parsed == null) return null
    if (!seen.add("$kind:${parsed.id}")) return null
    if (itemCount >= limits.maxItems) {
      return Result.LimitExceeded("Catalog exceeded ${limits.maxItems} items")
    }
    itemCount++
    page += parsed
    if (page.size >= limits.pageSize.coerceAtLeast(1)) {
      flushPage()
    }
    return null
  }

  private fun flushPage() {
    if (page.isEmpty()) return
    val emitted = page.toList()
    page.clear()
    pageCount++
    emit(emitted)
  }

  companion object {
    fun isPlaylistStart(firstChunks: Sequence<String>): Boolean =
      firstChunks.asSequence().flatMap { it.asSequence() }.dropWhile { it.isWhitespace() }.firstOrNull() == '#'
  }
}
