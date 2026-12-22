package com.quantummpv.app.ui.player

import android.content.Intent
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
}
