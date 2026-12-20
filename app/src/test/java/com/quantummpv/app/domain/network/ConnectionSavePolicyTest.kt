/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.domain.network

import com.quantummpv.app.data.network.BoundedLanProbe
import com.quantummpv.app.data.network.LanDiscoveryPolicy
import com.quantummpv.app.data.network.client.ConnectionAttemptPolicy
import com.quantummpv.app.data.network.client.NetworkAttemptError
import com.quantummpv.app.data.network.client.ReadAheadPolicy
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

class XtreamCatalogStreamTest {
  private fun obj(id: Int, name: String = "Item $id") = """{"stream_id":$id,"name":"$name","category_id":"1"}"""

  @Test
  fun streamsChunkedCatalogWithPagingAndDedup() {
    val body = "[" + (1..7).joinToString(",") { obj(it) } + "," + obj(3, "Duplicate") + "]"
    val pages = mutableListOf<List<XtreamCatalog.Item>>()
    val result = XtreamCatalogStream(
      XtreamCatalog.Kind.LIVE,
      XtreamCatalogStream.Limits(pageSize = 3),
    ).parseChunks(body.chunked(11).asSequence()) { pages += it }
    assertEquals(XtreamCatalogStream.Result.Completed(itemCount = 7, pageCount = 3), result)
    assertEquals(listOf(3, 3, 1), pages.map { it.size })
    assertEquals((1..7).toList(), pages.flatten().map { it.id.toInt() })
  }

  @Test
  fun enforcesItemAndByteLimitsAndCancellation() {
    val items = (1..20).joinToString(",", "[", "]") { obj(it) }
    val limited = XtreamCatalogStream(
      XtreamCatalog.Kind.LIVE,
      XtreamCatalogStream.Limits(maxItems = 5, pageSize = 2),
    ).parseChunks(sequenceOf(items))
    assertTrue(limited is XtreamCatalogStream.Result.LimitExceeded)
    val tooBig = XtreamCatalogStream(
      XtreamCatalog.Kind.LIVE,
      XtreamCatalogStream.Limits(maxBytes = 20),
    ).parseChunks(sequenceOf(items))
    assertTrue(tooBig is XtreamCatalogStream.Result.LimitExceeded)
    var checks = 0
    val cancelled = XtreamCatalogStream(XtreamCatalog.Kind.LIVE).parseChunks(
      sequenceOf(items),
      isCancelled = { ++checks > 1 },
    )
    assertEquals(XtreamCatalogStream.Result.Cancelled, cancelled)
  }

  @Test
  fun malformedElementsSkippedAndBrokenBodiesRejected() {
    val body = """[{"stream_id":"x","name":"Bad"},{"stream_id":1,"name":""},${obj(2)},{"stream_id":3,"name":"Ok 3"}]"""
    val seen = mutableListOf<XtreamCatalog.Item>()
    val result = XtreamCatalogStream(XtreamCatalog.Kind.VOD).parseChunks(sequenceOf(body)) { seen += it }
    assertEquals(XtreamCatalogStream.Result.Completed(itemCount = 2, pageCount = 1), result)
    assertEquals(listOf("2", "3"), seen.map { it.id })
    assertTrue(XtreamCatalogStream(XtreamCatalog.Kind.VOD).parseChunks(sequenceOf("not json")) is XtreamCatalogStream.Result.Malformed)
    assertEquals(XtreamCatalogStream.Result.Completed(itemCount = 0, pageCount = 0), XtreamCatalogStream(XtreamCatalog.Kind.VOD).parseChunks(sequenceOf("[]")))
    assertTrue(XtreamCatalogStream(XtreamCatalog.Kind.VOD).parseChunks(sequenceOf("[{\"stream_id\":1")) is XtreamCatalogStream.Result.Malformed)
  }
}

class SmbReadAheadPolicyTest {
  @Test
  fun connectPolicyBacksOffAndStopsOnAuthOrExhaustion() {
    val policy = ConnectionAttemptPolicy(ConnectionAttemptPolicy.Limits(maxAttempts = 3, baseDelayMs = 250, maxDelayMs = 600))
    val first = policy.decide(0, NetworkAttemptError.Transient) as ConnectionAttemptPolicy.Decision.Retry
    assertEquals(1, first.attempt)
    assertEquals(250L, first.delayMs)
    val second = policy.decide(1, NetworkAttemptError.Transient) as ConnectionAttemptPolicy.Decision.Retry
    assertEquals(500L, second.delayMs)
    assertTrue(policy.decide(2, NetworkAttemptError.Other) is ConnectionAttemptPolicy.Decision.Retry)
    assertTrue(policy.decide(3, NetworkAttemptError.Other) is ConnectionAttemptPolicy.Decision.Stop)
    assertTrue(policy.decide(0, NetworkAttemptError.Auth) is ConnectionAttemptPolicy.Decision.Stop)
    assertTrue(policy.decide(0, NetworkAttemptError.Cancelled) is ConnectionAttemptPolicy.Decision.Stop)
    assertEquals(600L, policy.delayFor(5))
  }

  @Test
  fun readAheadRampsOnSequentialReadsAndResetsOnSeek() {
    val policy = ReadAheadPolicy(maxBytes = 512 * 1024, startBytes = 64 * 1024, maxInFlight = 3, memoryBudgetBytes = 1024 * 1024)
    assertEquals(64 * 1024, policy.nextReadLength(10_000_000, 10_000_000))
    policy.onReadCompleted(0, 64 * 1024)
    assertEquals(64 * 1024, policy.windowSize())
    policy.onReadCompleted(64 * 1024, 64 * 1024)
    assertEquals(128 * 1024, policy.windowSize())
    policy.onReadCompleted(128 * 1024, 128 * 1024)
    assertEquals(256 * 1024, policy.windowSize())
    policy.onReadCompleted(0, 1024) // seek backwards
    assertEquals(64 * 1024, policy.windowSize())
    assertEquals(64 * 1024, policy.windowSize())
    policy.onReadCompleted(1024, 64 * 1024)
    assertEquals(128 * 1024, policy.windowSize())
    policy.onReadCompleted(1024 + 64 * 1024, 64 * 1024)
    assertEquals(256 * 1024, policy.windowSize())
    assertEquals(1000, policy.nextReadLength(1000, 10_000))
  }

  @Test
  fun readAheadEnforcesSlotAndMemoryBudgets() {
    val policy = ReadAheadPolicy(maxBytes = 512 * 1024, startBytes = 128 * 1024, maxInFlight = 2, memoryBudgetBytes = 300 * 1024)
    assertTrue(policy.acquireSlot(128 * 1024))
    assertTrue(policy.acquireSlot(128 * 1024))
    assertTrue(!policy.acquireSlot(128 * 1024))
    policy.releaseSlot(128 * 1024)
    assertTrue(!policy.acquireSlot(200 * 1024))
    assertTrue(policy.acquireSlot(44 * 1024))
    policy.releaseSlot(44 * 1024)
    policy.releaseSlot(128 * 1024)
    policy.onMemoryPressure(100 * 1024)
    assertEquals(128 * 1024, policy.windowSize())
    policy.onSeek()
    assertEquals(128 * 1024, policy.windowSize())
  }
}

class LanDiscoveryPolicyTest {
  private val scope = LanDiscoveryPolicy.Scope(
    interfaceName = "wlan0",
    interfaceAddresses = setOf("192.168.1.10"),
    subnetPrefixBits = 24,
  )

  @Test
  fun scopeFiltersAddressesAndServiceTypes() {
    assertTrue(LanDiscoveryPolicy.isInSelectedLan("192.168.1.42", scope))
    assertTrue(!LanDiscoveryPolicy.isInSelectedLan("10.0.0.5", scope))
    assertTrue(!LanDiscoveryPolicy.isInSelectedLan("127.0.0.1", scope))
    assertTrue(LanDiscoveryPolicy.isInSelectedLan("127.0.0.1", scope.copy(allowLoopback = true)))
    assertEquals("_smb._tcp", LanDiscoveryPolicy.normalizeServiceType(" _SMB._TCP. "))
    assertEquals(null, LanDiscoveryPolicy.normalizeServiceType("_printer._tcp"))
    assertEquals(null, LanDiscoveryPolicy.normalizeServiceType(""))
  }

  @Test
  fun mergeDedupesAndKeepsExistingDlnaInsideScope() {
    val dlna = LanDiscoveryPolicy.Candidate(LanDiscoveryPolicy.Kind.DLNA, "192.168.1.5", 80, "Living Room", "dlna")
    val smb = LanDiscoveryPolicy.Candidate(LanDiscoveryPolicy.Kind.SMB, "192.168.1.5", 445, null, "probe")
    val smbNamed = smb.copy(name = "NAS")
    val outside = LanDiscoveryPolicy.Candidate(LanDiscoveryPolicy.Kind.SMB, "10.1.1.9", 445, "Outside")
    val merged = LanDiscoveryPolicy.merge(listOf(dlna), listOf(smb, smbNamed, outside), scope)
    assertEquals(2, merged.size)
    assertTrue(merged.any { it.kind == LanDiscoveryPolicy.Kind.DLNA && it.name == "Living Room" })
    val smbResult = merged.single { it.kind == LanDiscoveryPolicy.Kind.SMB }
    assertEquals("NAS", smbResult.name)
    assertEquals(null, merged.firstOrNull { it.host == "10.1.1.9" })
  }

  @Test
  fun redirectsStayOnSameHostAndUnsafeXmlIsRejected() {
    assertTrue(LanDiscoveryPolicy.isAllowedDlnaRedirect("192.168.1.5", "192.168.1.5"))
    assertTrue(!LanDiscoveryPolicy.isAllowedDlnaRedirect("192.168.1.5", "192.168.1.6"))
    assertTrue(LanDiscoveryPolicy.isSafeXmlDocument("<?xml version=\"1.0\"?><root/>"))
    assertTrue(!LanDiscoveryPolicy.isSafeXmlDocument("<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/passwd\">]><root/>"))
  }

  @Test
  fun boundedProbeCapsConcurrencyAndHonorsCancellation() {
    val probe = BoundedLanProbe(maxConcurrent = 2)
    var inFlight = 0
    var maxSeen = 0
    var calls = 0
    val targets = (1..6).map { "192.168.1.$it" }
    val results = probe.run(targets, isCancelled = { false }) { target ->
      calls++
      inFlight++
      maxSeen = maxOf(maxSeen, inFlight)
      inFlight--
      LanDiscoveryPolicy.Candidate(LanDiscoveryPolicy.Kind.WEBDAV, target, 80)
    }
    assertEquals(6, calls)
    assertEquals(6, results.size)
    assertTrue(maxSeen <= 2)
    var checked = 0
    val cancelled = probe.run(targets, isCancelled = { ++checked > 2 }) { target ->
      LanDiscoveryPolicy.Candidate(LanDiscoveryPolicy.Kind.WEBDAV, target, 80)
    }
    assertTrue(cancelled.size < targets.size)
  }
}
