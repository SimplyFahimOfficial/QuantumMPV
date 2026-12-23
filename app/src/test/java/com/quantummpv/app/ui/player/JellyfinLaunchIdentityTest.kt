package com.quantummpv.app.ui.player

import android.content.Intent
import android.net.Uri
import com.quantummpv.app.domain.jellyfin.JellyfinResourceIdentity
import com.quantummpv.app.utils.media.MediaUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JellyfinLaunchIdentityTest {
  private fun launch() =
    Intent()
      .putExtra(PlayerActivity.EXTRA_JELLYFIN_SERVER_ID, 7L)
      .putExtra(PlayerActivity.EXTRA_JELLYFIN_ACCOUNT_ID, "acct")
      .putExtra(PlayerActivity.EXTRA_JELLYFIN_ITEM_ID, "item")
      .putExtra(PlayerActivity.EXTRA_JELLYFIN_EDITION_ID, "ed")

  @Test
  fun inProcessLaunchYieldsTheBoundIdentityForTheStandaloneItem() {
    val identity = jellyfinIdentityFromLaunch(InternalPlayerLaunch.mark(launch()))!!

    assertEquals(7L, identity.serverId)
    assertEquals("acct", identity.accountId)
    assertEquals("item", identity.itemId)
    assertEquals("ed", identity.editionId)
  }

  @Test
  fun foreignIntentCannotChooseTheReportedItem() {
    assertNull(jellyfinIdentityFromLaunch(launch()))
  }

  @Test
  fun incompleteIdentityIsRejected() {
    val partial = InternalPlayerLaunch.mark(Intent().putExtra(PlayerActivity.EXTRA_JELLYFIN_SERVER_ID, 7L))
    assertNull(jellyfinIdentityFromLaunch(partial))
  }

  @Test
  fun generatedPlaylistGivesEveryEntryItsOwnIdentityForAutoAdvance() {
    val ids = listOf("ep1", "ep2", "ep3").map { JellyfinResourceIdentity(7, "acct", it, null) }
    val intent = Intent()

    MediaUtils.applyPlaybackExtras(
      intent = intent,
      launchSource = "jellyfin_stream",
      title = "ep2",
      headers = null,
      subtitles = emptyList(),
      enabledSubtitles = emptyList(),
      subtitleTracks = emptyList(),
      lookupHints = PlayerLookupHints(),
      torrentFileIndex = null,
      torrentPreparationId = null,
      torrentSource = null,
      mediaDescription = null,
      posterUrl = null,
      backdropUrl = null,
      playlist = ids.map { Uri.parse("https://jf.example/Videos/${it.itemId}/stream") },
      playlistIndex = 1,
      jellyfinIdentity = ids[1],
      playlistJellyfinIdentities = ids,
    )

    val token = intent.getLongExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, -1L)
    val accepted = PreparedPlaybackLaunchStore.consume(token) as PreparedPlaybackLaunchResult.Accepted
    assertEquals(ids, accepted.launch.items.map { it.jellyfinIdentity })
    assertEquals(
      "saved state must be bound to server, account and item, not to the token-free URL",
      ids.map { PlaybackIdentity.forJellyfin(it.serverId, it.accountId, it.itemId, it.editionId) },
      accepted.launch.items.map { it.stableId },
    )
    assertEquals(1, accepted.launch.currentIndex)
  }

  @Test
  fun entriesWithoutAnIdentityStayUnreportedAndNeverInheritTheLaunchIdentity() {
    val launch = JellyfinResourceIdentity(7, "acct", "b", null)
    val intent = Intent()

    MediaUtils.applyPlaybackExtras(
      intent = intent,
      launchSource = null,
      title = null,
      headers = null,
      subtitles = emptyList(),
      enabledSubtitles = emptyList(),
      subtitleTracks = emptyList(),
      lookupHints = PlayerLookupHints(),
      torrentFileIndex = null,
      torrentPreparationId = null,
      torrentSource = null,
      mediaDescription = null,
      posterUrl = null,
      backdropUrl = null,
      playlist = listOf(Uri.parse("https://x/a"), Uri.parse("https://x/b"), Uri.parse("https://x/c")),
      playlistIndex = 1,
      jellyfinIdentity = launch,
    )

    val token = intent.getLongExtra(PlayerActivity.EXTRA_PREPARED_PLAYBACK_TOKEN, -1L)
    val accepted = PreparedPlaybackLaunchStore.consume(token) as PreparedPlaybackLaunchResult.Accepted
    assertEquals(listOf(null, launch, null), accepted.launch.items.map { it.jellyfinIdentity })
  }
}
