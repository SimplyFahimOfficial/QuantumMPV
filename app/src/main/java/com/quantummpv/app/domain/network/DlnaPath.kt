/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.domain.network

import java.util.Base64

/**
 * A DLNA object is addressed by its server-assigned ID, not by a name. Each path segment is
 * "<kind>-<base64url id>", kind being d (folder), a (audio), v (video) or i (image); "~n" separates
 * a server that lists the same object twice (mpvRx DlnaPath).
 */
object DlnaPath {
  private const val ROOT_ID = "0"
  private const val KINDS = "davi"

  fun child(
    parent: NetworkPath,
    id: String,
    kind: Char,
    duplicate: Int = 0,
  ): NetworkPath {
    require(kind in KINDS && id.isNotEmpty()) { "Invalid DLNA object" }
    val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(id.toByteArray(Charsets.UTF_8))
    return parent.child("$kind-$encoded" + if (duplicate > 0) "~$duplicate" else "")
  }

  fun objectId(path: NetworkPath): String {
    if (path.isRoot) return ROOT_ID
    val segment = path.segments.last()
    require(segment.length > 2 && segment[0] in KINDS && segment[1] == '-') { "Invalid DLNA path" }
    return String(Base64.getUrlDecoder().decode(segment.substring(2).substringBefore('~')), Charsets.UTF_8)
      .also { require(it.isNotEmpty()) { "Invalid DLNA object ID" } }
  }
}
