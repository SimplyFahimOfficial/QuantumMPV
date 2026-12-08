package com.quantummpv.app.presentation.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerSheetSizeTest {
  private fun size(
    landscape: Boolean,
    tablet: Boolean = false,
    tv: Boolean = false,
    ime: Boolean = false,
  ) = playerSheetMaxSize(landscape, tablet, tv, ime, 400.dp)

  @Test
  fun phonesKeepTheirWidthsAndLandscapeLeavesPartOfThePicture() {
    assertEquals(420.dp to 360.dp, size(landscape = false))
    assertEquals(640.dp to 340.dp, size(landscape = true))
  }

  @Test
  fun tabletsAreWiderAndKeyboardOrTvUseTheFullHeight() {
    assertEquals(720.dp, size(landscape = true, tablet = true).first)
    assertEquals(560.dp, size(landscape = false, tablet = true).first)
    assertEquals(400.dp, size(landscape = true, ime = true).second)
    assertEquals(400.dp, size(landscape = true, tv = true).second)
  }

  @Test
  fun aSheetIsOffscreenOnlyOnceItTravelledItsHeight() {
    assertEquals(false, sheetOffscreen(300f, 400))
    assertEquals(true, sheetOffscreen(399.5f, 400))
    assertEquals(false, sheetOffscreen(Float.NaN, 400))
    assertEquals(false, sheetOffscreen(900f, 0))
  }
}
