package com.quantummpv.app.domain.fonts

import android.content.Context
import com.quantummpv.app.ui.player.MpvOsdFont
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GoogleFontsRepositoryTest {
  @get:Rule val tmp = TemporaryFolder()

  @Test
  fun clearingImportedFontsKeepsTheBundledOsdFontAndManagedGoogleFonts() {
    val context = mockk<Context>()
    every { context.applicationContext } returns context
    every { context.filesDir } returns tmp.root
    val fonts = File(tmp.root, "fonts").apply { mkdirs() }
    val keep = listOf(MpvOsdFont.FONT_FILE_NAME, "quantummpv-google-font-Zm9v.ttf")
    (keep + "user-import.ttf").forEach { File(fonts, it).writeText("x") }

    GoogleFontsRepository(context, OkHttpClient()).clearImportedMpvFonts()

    assertEquals(keep.sorted(), fonts.list()!!.sorted())
  }
}
