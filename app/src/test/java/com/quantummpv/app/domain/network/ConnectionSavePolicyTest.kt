/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ConnectionSavePolicyTest {
  private fun connection(
    id: Long = 0L,
    host: String = "example.com",
    port: Int = 445,
    username: String = "user",
    password: String = "s3cret",
    path: String = "/share",
    protocol: NetworkProtocol = NetworkProtocol.SMB,
    anonymous: Boolean = false,
  ) = NetworkConnection(
    id = id,
    name = "n",
    protocol = protocol,
    host = host,
    port = port,
    username = username,
    password = password,
    path = path,
    useHttps = false,
    isAnonymous = anonymous,
  )

  @Test
  fun duplicateDetectionIgnoresNameCaseTrailingSlashesAndSlashes() {
    val existing = connection(id = 4L, host = "EXAMPLE.com", path = "/share/")
    val candidate = connection(host = "example.com", path = "//share")

    val duplicate = ConnectionSavePolicy.findDuplicate(listOf(existing), candidate)

    assertEquals(4L, duplicate?.id)
  }

  @Test
  fun editedConnectionDoesNotDuplicateItself() {
    val existing = connection(id = 4L)
    assertNull(ConnectionSavePolicy.findDuplicate(listOf(existing), existing.copy(name = "renamed")))
  }

  @Test
  fun anonymousKeyIgnoresUsername() {
    val a = connection(anonymous = true, username = "one")
    val b = connection(anonymous = true, username = "two")
    assertEquals(ConnectionSavePolicy.targetKey(a), ConnectionSavePolicy.targetKey(b))
    assertFalse(ConnectionSavePolicy.targetKey(a) == ConnectionSavePolicy.targetKey(connection(anonymous = false)))
  }

  @Test
  fun failureMessagesRedactPasswordAndUrlCredentials() {
    val error = IllegalArgumentException("login failed for smb://alice:hunter2@nas/share password=s3cret")
    val message = ConnectionSavePolicy.failureMessage(error, connection(password = "s3cret"))

    assertFalse(message.contains("s3cret"))
    assertFalse(message.contains("hunter2"))
    assertEquals(ConnectionFailureKind.AUTHENTICATION, ConnectionSavePolicy.classify(error))
  }

  @Test
  fun classifiesNetworkFailures() {
    assertEquals(ConnectionFailureKind.UNREACHABLE, ConnectionSavePolicy.classify(UnknownHostException("nas")))
    assertEquals(ConnectionFailureKind.UNREACHABLE, ConnectionSavePolicy.classify(ConnectException("refused")))
    assertEquals(ConnectionFailureKind.TIMEOUT, ConnectionSavePolicy.classify(SocketTimeoutException()))
    assertEquals(ConnectionFailureKind.CANCELLED, ConnectionSavePolicy.classify(CancellationException()))
    assertEquals(
      ConnectionFailureKind.DUPLICATE,
      ConnectionSavePolicy.classify(DuplicateNetworkConnectionException(7L)),
    )
  }

  @Test
  fun duplicateAndCancelledFailuresUsePlainMessages() {
    val duplicate = ConnectionSavePolicy.failureMessage(DuplicateNetworkConnectionException(1L), connection())
    val cancelled = ConnectionSavePolicy.failureMessage(CancellationException("probe cancelled"), connection())

    assertEquals("A connection with the same target already exists", duplicate)
    assertEquals("Connection probe cancelled", cancelled)
  }
}

class ConnectionTombstonePolicyTest {
  private fun connection(
    id: Long = 3,
    host: String = "files.example.com",
    username: String = "alice",
    password: String = "secret",
    autoConnect: Boolean = true,
  ) = NetworkConnection(
    id = id,
    name = "Files",
    protocol = NetworkProtocol.SMB,
    host = host,
    port = 445,
    username = username,
    password = password,
    autoConnect = autoConnect,
  )

  @Test
  fun tombstoneKeepsIdentityAndTargetWithoutCredentials() {
    val tombstone = ConnectionTombstonePolicy.tombstone(connection())
    assertTrue(ConnectionTombstonePolicy.isTombstone(tombstone))
    assertEquals(3L, tombstone.id)
    assertEquals("files.example.com", tombstone.host)
    assertEquals(445, tombstone.port)
    assertEquals("", tombstone.username)
    assertEquals("", tombstone.password)
    assertTrue(!tombstone.autoConnect)
    assertTrue(!ConnectionTombstonePolicy.isTombstone(connection()))
  }

  @Test
  fun relinkReusesTombstoneIdOnlyForMatchingTarget() {
    val tombstone = ConnectionTombstonePolicy.tombstone(connection())
    val relinked = ConnectionTombstonePolicy.relink(tombstone, connection(id = 0, password = "new"))
    assertEquals(3L, relinked?.id)
    assertEquals("new", relinked?.password)
    assertTrue(!ConnectionTombstonePolicy.isTombstone(relinked!!))
    assertEquals(null, ConnectionTombstonePolicy.relink(tombstone, connection(id = 0, host = "other.example.com")))
    assertEquals(null, ConnectionTombstonePolicy.relink(connection(), connection(id = 0)))
    assertEquals(null, ConnectionTombstonePolicy.relink(null, connection(id = 0)))
  }
}

class XtreamCatalogTest {
  @Test
  fun normalizesServerUrlAndBuildsCredentialScopedEndpoints() {
    assertEquals("http://example.com:8080", XtreamCatalog.normalizeServerUrl("example.com:8080/"))
    assertEquals("https://host.tld/sub", XtreamCatalog.normalizeServerUrl(" https://host.tld/sub/ "))
    assertEquals(null, XtreamCatalog.normalizeServerUrl("http://user:pass@host.tld"))
    assertEquals(null, XtreamCatalog.normalizeServerUrl("http://host.tld/?x=1"))
    val api = XtreamCatalog.apiUrl("http://host.tld", "alice", "secret", "get_live_categories")
    assertTrue(api!!.startsWith("http://host.tld/player_api.php?"))
    assertTrue(api.contains("action=get_live_categories"))
    val vod = XtreamCatalog.streamUrl(XtreamCatalog.Kind.VOD, "http://host.tld", "alice", "secret", "42", "mkv")
    assertTrue(vod!!.endsWith("/movie/alice/secret/42.mkv"))
    val live = XtreamCatalog.streamUrl(XtreamCatalog.Kind.LIVE, "http://host.tld", "a", "b", "7")
    assertTrue(live!!.endsWith("/live/a/b/7.ts"))
    assertEquals(null, XtreamCatalog.streamUrl(XtreamCatalog.Kind.LIVE, "http://host.tld", "a", "b", "7;rm"))
  }

  @Test
  fun parsesCategoriesAndStreamsSkippingMalformedRowsAndDuplicates() {
    val categories = XtreamCatalog.parseCategories(
      """[{"category_id":"1","category_name":"News"},{"category_id":1,"category_name":"News"},{"category_id":"2","category_name":""}]""",
    )
    assertEquals(1, categories.size)
    assertEquals("News", categories.single().name)
    val outcome = XtreamCatalog.parse(
      XtreamCatalog.Kind.VOD,
      """[{"stream_id":10,"name":"Film A","category_id":"1","container_extension":"mp4","stream_icon":"https://img/a.png"},
          {"stream_id":"10","name":"Duplicate"},{"stream_id":"x","name":"Bad"},{"stream_id":11,"name":""}]""",
      categoriesBody = """[{"category_id":"1","category_name":"Movies"}]""",
    ) as XtreamCatalog.Outcome.Catalog
    assertEquals(1, outcome.items.size)
    assertEquals("Film A", outcome.items.single().name)
    assertEquals("mp4", outcome.items.single().containerExtension)
    assertEquals("Movies", outcome.categories.single().name)
  }

  @Test
  fun playlistBodyFallsBackAndBrokenJsonReportsMalformed() {
    val playlist = "#EXTM3U\n#EXTINF:-1,Live\nhttp://host/live/u/p/1.ts\n"
    val fallback = XtreamCatalog.parse(XtreamCatalog.Kind.LIVE, playlist)
    assertTrue(fallback is XtreamCatalog.Outcome.PlaylistFallback)
    assertTrue(XtreamCatalog.parse(XtreamCatalog.Kind.LIVE, "{\"oops\":") is XtreamCatalog.Outcome.Malformed)
    assertTrue(XtreamCatalog.parse(XtreamCatalog.Kind.LIVE, "   ") is XtreamCatalog.Outcome.Malformed)
  }
}

class SmbSharePolicyTest {
  @Test
  fun enumeratedSharesSkipAdminSharesAndHandleUnicode() {
    val roots = SmbSharePolicy.selectableRoots(listOf("Media", "IPC$", "C$", "media", "フィルム", "Share Name", "", "..", "a/b"))
    assertEquals(listOf("Media", "Share Name", "フィルム"), roots)
    assertTrue(SmbSharePolicy.isAdminShare("ADMIN$"))
    assertTrue(!SmbSharePolicy.isAdminShare("$"))
  }

  @Test
  fun manualRootAcceptsSingleSegmentAndExplainsFailures() {
    assertEquals("Media", SmbSharePolicy.manualRoot(" Media ").getOrNull())
    assertTrue(SmbSharePolicy.manualRoot("").isFailure)
    assertTrue(SmbSharePolicy.manualRoot("a/b").isFailure)
    assertTrue(SmbSharePolicy.manualRoot("a\\b").isFailure)
    assertTrue(SmbSharePolicy.manualRoot("..").isFailure)
  }
}
