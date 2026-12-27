/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.data.network.client

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Follows a redirect only to the same scheme, host and port, so a DLNA device can move a document
 * on itself but never send the app to another machine. Use with OkHttp's own redirects turned off.
 */
internal object DlnaRedirects : Interceptor {
  private const val MAX_REDIRECTS = 5

  override fun intercept(chain: Interceptor.Chain): Response {
    var request = chain.request()
    var response = chain.proceed(request)
    repeat(MAX_REDIRECTS) {
      if (!response.isRedirect) return response
      // A 301-303 would turn a SOAP POST into a GET; only GET, HEAD, 307 and 308 keep their meaning.
      val keepsMethod = request.method == "GET" || request.method == "HEAD" || response.code == 307 || response.code == 308
      val from = request.url
      val target = response.header("Location")?.let(from::resolve) ?: return response
      if (!keepsMethod ||
        target.scheme != from.scheme ||
        !target.host.equals(from.host, ignoreCase = true) ||
        target.port != from.port ||
        target.username.isNotEmpty() ||
        target.password.isNotEmpty()
      ) {
        return response
      }
      response.close()
      request = request.newBuilder().url(target).build()
      response = chain.proceed(request)
    }
    return response
  }
}
