package com.quantummpv.app.ui.browser.folderlist

import com.quantummpv.app.domain.media.model.VideoFolder
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderCacheFormatTest {
  private val parse = FolderListViewModel::parseFoldersFromJson

  @Test
  fun foldersRoundTripWithTheirHiddenFlag() {
    val folders =
      listOf(
        VideoFolder("1", "Movies", "/sdcard/Movies", 3, 10, 20, 30),
        VideoFolder("2", "Secret", "/sdcard/.x/Secret", 1, 1, 1, 1, isHidden = true),
      )
    assertEquals(folders, parse(FolderListViewModel.serializeFoldersToJson(folders)))
  }

  @Test
  fun oldEntriesLoadAndAmbiguousOnesAreDropped() {
    assertEquals(listOf(VideoFolder("1", "A", "/a", 2, 3, 4, 5)), parse("1::A::/a::2::3::4::5"))
    // An old entry whose name holds "::" splits into 8 parts; it must not become another folder.
    assertEquals(emptyList<VideoFolder>(), parse("1::Show::S1::/a::2::3::4::5"))
    // A current entry whose flag slot holds something else is not trusted either.
    assertEquals(emptyList<VideoFolder>(), parse("1::A::/a::2::3::4::5::maybe"))
  }
}
