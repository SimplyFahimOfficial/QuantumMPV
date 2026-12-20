/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Xtream Codes API catalog parsing and endpoint normalization. */
object XtreamCatalog {
  enum class Kind(val action: String) {
    LIVE("get_live_streams"),
    VOD("get_vod_streams"),
    SERIES("get_series"),
  }

  enum class CategoryAction(val action: String) {
    LIVE("get_live_categories"),
    VOD("get_vod_categories"),
    SERIES("get_series_categories"),
  }

  data class Category(val id: String, val name: String, val parentId: String? = null)

  data class Item(
    val kind: Kind,
    val id: String,
    val name: String,
    val categoryId: String? = null,
    val iconUrl: String? = null,
    val containerExtension: String? = null,
  )

  sealed interface Outcome {
    data class Catalog(val items: List<Item>, val categories: List<Category>) : Outcome

    data class PlaylistFallback(val playlistBody: String) : Outcome

    data class Malformed(val reason: String) : Outcome
  }

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  /** Normalizes a user-entered server address to a credential-free base URL. */
  fun normalizeServerUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
    val url = withScheme.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    if (url.query != null || url.fragment != null) return null
    val path = url.encodedPath.trimEnd('/')
    return url.newBuilder().encodedPath(if (path.isEmpty()) "/" else path).query(null).fragment(null).build().toString().trimEnd('/')
  }

  fun apiUrl(serverUrl: String, username: String, password: String, action: String): String? {
    if (username.isBlank() || password.isBlank()) return null
    val base = normalizeServerUrl(serverUrl)?.toHttpUrlOrNull() ?: return null
    return base.newBuilder()
      .addPathSegment("player_api.php")
      .addQueryParameter("username", username)
      .addQueryParameter("password", password)
      .addQueryParameter("action", action)
      .build()
      .toString()
  }

  fun streamUrl(
    kind: Kind,
    serverUrl: String,
    username: String,
    password: String,
    streamId: String,
    extension: String? = null,
  ): String? {
    if (username.isBlank() || password.isBlank()) return null
    if (streamId.isEmpty() || streamId.length > 20 || !streamId.all(Char::isDigit)) return null
    val base = normalizeServerUrl(serverUrl)?.toHttpUrlOrNull() ?: return null
    val builder = base.newBuilder()
    when (kind) {
      Kind.LIVE -> builder.addPathSegment("live")
      Kind.VOD -> builder.addPathSegment("movie")
      Kind.SERIES -> builder.addPathSegment("series")
    }
    builder.addPathSegment(username).addPathSegment(password)
    val safeExtension = extension?.takeIf { it.length in 1..12 && it.all(Char::isLetterOrDigit) }
    val file = when {
      kind == Kind.LIVE -> "$streamId.${safeExtension ?: "ts"}"
      safeExtension != null -> "$streamId.$safeExtension"
      else -> streamId
    }
    builder.addPathSegment(file)
    return builder.build().toString()
  }

  fun parseCategories(body: String): List<Category> {
    val array = parseArray(body) ?: return emptyList()
    val seen = linkedSetOf<String>()
    return array.mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val id = obj.string("category_id")?.trim().orEmpty()
      val name = obj.string("category_name")?.trim().orEmpty()
      if (id.isEmpty() || name.isEmpty() || !seen.add(id)) return@mapNotNull null
      Category(id = id, name = name, parentId = obj.string("parent_id")?.takeIf { it.isNotBlank() })
    }
  }

  fun parse(kind: Kind, body: String, categoriesBody: String? = null): Outcome {
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return Outcome.Malformed("Empty response")
    if (trimmed.startsWith("#EXTM3U")) return Outcome.PlaylistFallback(body)
    val array = parseArray(trimmed) ?: return Outcome.Malformed("Response is not a JSON catalog")
    val seen = linkedSetOf<String>()
    val items = array.mapNotNull { element ->
      val obj = element as? JsonObject ?: return@mapNotNull null
      val item = decodeItem(kind, obj) ?: return@mapNotNull null
      if (!seen.add("$kind:${item.id}")) return@mapNotNull null
      item
    }
    val categories = categoriesBody?.let(::parseCategories).orEmpty()
    return Outcome.Catalog(items = items, categories = categories)
  }

  internal fun parseObject(kind: Kind, elementText: String): Item? {
    val obj = runCatching { json.parseToJsonElement(elementText.trim()) as? JsonObject }.getOrNull() ?: return null
    return decodeItem(kind, obj)
  }

  private fun decodeItem(kind: Kind, obj: JsonObject): Item? {
    val numericId =
      when (kind) {
        Kind.SERIES -> obj.string("series_id")
        else -> obj.string("stream_id")
      }?.takeIf { it.isNotBlank() } ?: return null
    if (!isValidId(numericId)) return null
    val name = obj.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return Item(
      kind = kind,
      id = numericId,
      name = name,
      categoryId = obj.string("category_id")?.takeIf { it.isNotBlank() },
      iconUrl = (obj.string("stream_icon") ?: obj.string("cover"))?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
      containerExtension = obj.string("container_extension")?.takeIf { it.isNotBlank() },
    )
  }

  private fun isValidId(id: String): Boolean = id.length in 1..20 && id.all(Char::isDigit)

  private fun parseArray(body: String): JsonArray? =
    runCatching { json.parseToJsonElement(body.trim()) as? JsonArray }.getOrNull()

  private fun JsonObject.string(key: String): String? {
    val element: JsonElement = this[key] ?: return null
    val primitive = element as? JsonPrimitive ?: return null
    if (primitive.isString) return primitive.contentOrNull
    primitive.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
    return primitive.booleanOrNull?.toString()
  }
}
