package com.quantummpv.app.ui.player.ytdlp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class YtdlpCookiesTest {
  private val now = 1_800_000_000L

  @Test
  fun onlyUnexpiredYouTubeCookiesAreKeptFromAWholeBrowserExport() {
    val export =
      listOf(
        "# Netscape HTTP Cookie File",
        "# comment",
        ".youtube.com\tTRUE\t/\tTRUE\t${now + 100}\tSID\tabc",
        "#HttpOnly_.youtube.com\tTRUE\t/\tTRUE\t0\tHSID\tdef",
        "www.youtube.com\tFALSE\t/\tTRUE\t${now - 1}\tOLD\tx",
        ".google.com\tTRUE\t/\tTRUE\t${now + 100}\tSID\tbank",
        ".notyoutube.com\tTRUE\t/\tTRUE\t${now + 100}\tSID\tx",
        "",
      ).joinToString("\r\n")
    assertEquals(listOf("SID", "HSID"), YtdlpCookies.youTubeCookies(export, now).map { it.split('\t')[5] })
  }

  @Test
  fun malformedFilesAreRefused() {
    assertThrows(InvalidYtdlpCookiesException::class.java) { YtdlpCookies.youTubeCookies("not cookies", now) }
    assertThrows(InvalidYtdlpCookiesException::class.java) {
      YtdlpCookies.youTubeCookies("# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\n", now)
    }
    assertThrows(InvalidYtdlpCookiesException::class.java) {
      // The domain flag must match the leading dot.
      YtdlpCookies.youTubeCookies("# Netscape HTTP Cookie File\nyoutube.com\tTRUE\t/\tTRUE\t0\tA\tb\n", now)
    }
    assertThrows(InvalidYtdlpCookiesException::class.java) {
      YtdlpCookies.youTubeCookies("# Netscape HTTP Cookie File\n.google.com\tTRUE\t/\tTRUE\t0\tA\tb\n", now)
    }
  }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest = org.robolectric.annotation.Config.NONE, sdk = [34])
class YtdlpCookiesImportedTest {
  @Test
  fun anImportedJarWhoseCookiesHaveAllExpiredIsNotUsed() {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val file = YtdlpCookies.managedFile(context)
    file.writeText("# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t1000\tSID\tabc\n")
    org.junit.Assert.assertNull(YtdlpCookies.imported(context))
    file.writeText("# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t0\tSID\tabc\n")
    org.junit.Assert.assertEquals(file, YtdlpCookies.imported(context))
    YtdlpCookies.clear(context)
    org.junit.Assert.assertNull(YtdlpCookies.imported(context))
  }
}
