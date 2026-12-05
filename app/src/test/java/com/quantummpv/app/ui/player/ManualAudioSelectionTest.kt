package com.quantummpv.app.ui.player

import com.quantummpv.app.database.entities.PlaybackStateEntity
import com.quantummpv.app.ui.player.TrackKeys.Descriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Manual audio-track memory (mpvRx 1ec7b08b, 134b8e4d) and companion audio discovery (45832909). */
class ManualAudioSelectionTest {
  @Before
  fun reset() {
    ManualAudioSelectionTracker.clearForTest()
    ExternalAudioSources.clearForTest()
  }

  private fun audio(
    id: Int,
    srcId: Long,
    lang: String,
  ) = Descriptor(id, "audio", external = false, externalFilename = null, srcId = srcId, codec = "aac", lang = lang, title = null)

  private fun saved(
    aid: Int = -1,
    aidKey: String? = null,
    aidManual: Boolean = false,
    externalAudio: String = "",
  ) = PlaybackStateEntity(
    mediaTitle = "id",
    lastPosition = 0,
    playbackSpeed = 1.0,
    sid = -1,
    subDelay = 0,
    subSpeed = 1.0,
    aid = aid,
    audioDelay = 0,
    aidKey = aidKey,
    aidManual = aidManual,
    externalAudio = externalAudio,
  )

  private fun snapshot(
    aid: Int,
    aidKey: String? = null,
    manualAid: Int? = null,
    externalAudio: String? = null,
  ) = PlaybackStateSnapshot(
    mediaIdentifier = "id",
    mediaTitle = "t",
    currentPosition = 5,
    duration = 100,
    playbackSpeed = 1.0,
    videoZoom = 0f,
    sid = -1,
    secondarySid = -1,
    subDelayMs = 0,
    subSpeed = 1.0,
    aid = aid,
    audioDelayMs = 0,
    externalSubtitles = null,
    aidKey = aidKey,
    manualAid = manualAid,
    externalAudio = externalAudio,
  )

  private fun build(
    old: PlaybackStateEntity?,
    snapshot: PlaybackStateSnapshot,
  ) = PlaybackStatePersistence.buildEntity(old, snapshot, savePositionOnQuit = true, watchedThreshold = 90)

  @Test
  fun onlyAnExplicitPickIsSavedAsManual() {
    val automatic = build(null, snapshot(aid = 2, aidKey = "int:jpn"))
    assertFalse(automatic.aidManual)

    val picked = build(automatic, snapshot(aid = 3, aidKey = "int:eng", manualAid = 3))
    assertTrue(picked.aidManual)
    assertEquals(3, picked.aid)
    assertEquals("int:eng", picked.aidKey)
  }

  @Test
  fun aLaterAutomaticTrackNeverReplacesOrErasesTheSavedPick() {
    val picked = saved(aid = 3, aidKey = "int:eng", aidManual = true, externalAudio = "file:///a.mka")
    // Next session: the pick could not be applied, mpv chose track 1, and nothing was picked.
    val next = build(picked, snapshot(aid = 1, aidKey = "int:jpn"))
    assertTrue(next.aidManual)
    assertEquals(3, next.aid)
    assertEquals("int:eng", next.aidKey)
    // The background service does not know the external audio list and must keep it.
    assertEquals("file:///a.mka", next.externalAudio)
    assertEquals("", build(picked, snapshot(aid = 1, externalAudio = "")).externalAudio)
  }

  @Test
  fun audioTurnedOffByHandIsAManualRecordAndIsRestoredAsOff() {
    val off = build(saved(aid = 2, aidKey = "int:jpn", aidManual = true), snapshot(aid = -1, manualAid = 0))
    assertTrue(off.aidManual)
    assertEquals(0, off.aid)
    assertNull(off.aidKey)
    assertEquals(0, ManualAudioRestore.targetAid(off, listOf(audio(1, 1, "jpn"))))
  }

  @Test
  fun restoreAppliesOnlyManualRecordsAndFollowsTheTrackWhenIdsShift() {
    val jpn = audio(2, 7, "jpn")
    val key = TrackKeys.keyOf(jpn)
    val shifted = listOf(audio(1, 3, "eng"), audio(2, 5, "fra"), audio(3, 7, "jpn"))

    assertEquals(3, ManualAudioRestore.targetAid(saved(aid = 2, aidKey = key, aidManual = true), shifted))
    // An automatic choice from last time is not restored: the preferred language decides again.
    assertNull(ManualAudioRestore.targetAid(saved(aid = 2, aidKey = key, aidManual = false), shifted))
    // Rows from before track keys restore by raw id, checked against audio tracks only
    // (mpvRx 38263c7a: audio id 1 must not be rejected because video id 1 comes first).
    assertEquals(1, ManualAudioRestore.targetAid(saved(aid = 1, aidManual = true), shifted))
    // A pick whose track is gone is not applicable to this load.
    assertNull(ManualAudioRestore.targetAid(saved(aid = 9, aidKey = "int:9\u001fdts\u001fdeu\u001f", aidManual = true), shifted))
  }

  @Test
  fun aMarkIsSavedOnlyWhileItsTrackIsStillTheCurrentOne() {
    ManualAudioSelectionTracker.mark("id", 3, generation = 10)
    assertEquals(3, ManualAudioSelectionTracker.manualAidToSave("id", 3, generation = 10))
    // The audio paired with a quality change replaced the pick: not the user's choice.
    assertNull(ManualAudioSelectionTracker.manualAidToSave("id", 4, generation = 10))
    assertNull(ManualAudioSelectionTracker.manualAidToSave("id", null, generation = 10))
    assertNull(ManualAudioSelectionTracker.manualAidToSave("other", 3, generation = 10))
    // A mark from an earlier load of the same file is already in the saved record.
    assertNull(ManualAudioSelectionTracker.manualAidToSave("id", 3, generation = 11))

    ManualAudioSelectionTracker.mark("id", 0, generation = 10)
    assertEquals(0, ManualAudioSelectionTracker.manualAidToSave("id", -1, generation = 10))
  }

  @Test
  fun aPickOnlyStopsTheAutomaticCorrectionForItsOwnLoad() {
    ManualAudioSelectionTracker.mark("id", 3, generation = 10)
    assertTrue(ManualAudioSelectionTracker.hasMarkForGeneration("id", 10))
    assertFalse(ManualAudioSelectionTracker.hasMarkForGeneration("id", 11))
  }

  @Test
  fun aYtdlPickIsResolvedToTheTrackItsReloadSelected() {
    assertFalse(ManualAudioSelectionTracker.resolveReloadPending("id", 2, generation = 11))
    ManualAudioSelectionTracker.markReloadPending("id")
    assertNull(ManualAudioSelectionTracker.manualAidToSave("id", 2, generation = 11))
    assertTrue(ManualAudioSelectionTracker.resolveReloadPending("id", 2, generation = 11))
    assertEquals(2, ManualAudioSelectionTracker.manualAidToSave("id", 2, generation = 11))
    assertTrue(ManualAudioSelectionTracker.hasMarkForGeneration("id", 11))
  }

  @Test
  fun companionAudioIsFoundByExactNameOnly() {
    val dir = Files.createTempDirectory("companion").toFile()
    try {
      val video = File(dir, "Movie.2024.mkv").apply { writeText("v") }
      File(dir, "Movie.2024.mka").writeText("a")
      File(dir, "Movie.2024.AC3").writeText("a")
      File(dir, "Movie.2024.commentary.mka").writeText("a")
      File(dir, "Movie.mka").writeText("a")
      File(dir, "Movie.2024.srt").writeText("s")

      assertEquals(
        setOf("Movie.2024.mka", "Movie.2024.AC3"),
        ExternalAudioDiscovery.companionCandidates(video).map { it.name }.toSet(),
      )
      // An audio file is never its own companion.
      assertEquals(emptyList<File>(), ExternalAudioDiscovery.companionCandidates(File(dir, "Movie.mka")))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun onlyAnExternalKeyNamesAFile() {
    val external =
      Descriptor(4, "audio", external = true, externalFilename = "file:///sdcard/Movie.mka", srcId = 1, codec = "aac", lang = null, title = null)
    assertEquals("/sdcard/Movie.mka", TrackKeys.externalPath(TrackKeys.keyOf(external)))
    assertNull(TrackKeys.externalPath(TrackKeys.keyOf(audio(1, 1, "eng"))))
    assertNull(TrackKeys.externalPath("ext:https://example.com/a.mka"))
  }

  @Test
  fun marksAreBoundedAndTheMostRecentlyUsedSurvive() {
    ManualAudioSelectionTracker.mark("first", 2, generation = 1)
    for (index in 0 until ManualAudioSelectionTracker.MAX_MARKS * 3) {
      ManualAudioSelectionTracker.mark("file-$index", 1, generation = 1)
      ManualAudioSelectionTracker.markReloadPending("pending-$index")
      // Saving the file being watched keeps its mark the most recently used.
      ManualAudioSelectionTracker.manualAidToSave("first", 2, generation = 1)
    }
    assertTrue(ManualAudioSelectionTracker.sizeForTest() <= ManualAudioSelectionTracker.MAX_MARKS * 2)
    assertEquals(2, ManualAudioSelectionTracker.manualAidToSave("first", 2, generation = 1))
    assertNull(ManualAudioSelectionTracker.manualAidToSave("file-0", 1, generation = 1))
  }

  @Test
  fun externalAudioBelongsToTheLoadItWasAddedTo() {
    val list = ExternalAudioList()
    list.record(loadGeneration = 4, currentGeneration = 4, uri = "a")
    // An add for the previous load that finishes after the next one started is dropped.
    list.record(loadGeneration = 4, currentGeneration = 5, uri = "late")
    assertEquals(listOf("a"), list.tracksFor(4))
    // Saving the next load before anything was added to it keeps its saved list.
    assertNull(list.tracksFor(5))

    list.record(loadGeneration = 5, currentGeneration = 5, uri = "b")
    list.record(loadGeneration = 5, currentGeneration = 5, uri = "b")
    assertEquals(listOf("b"), list.tracksFor(5))
    // The outgoing load's list is gone, so a transition save keeps that file's record.
    assertNull(list.tracksFor(4))
  }

  private fun externalAudio(
    id: Int,
    filename: String,
  ) = Descriptor(id, "audio", external = true, externalFilename = filename, srcId = 1, codec = "aac", lang = null, title = null)

  @Test
  fun aContentUriTrackKeepsItsIdentityAcrossOneShotDescriptors() {
    val uri = "content://media/external/audio/media/42"
    val sources = mapOf("fd://31" to uri, "fd://57" to uri)
    // Saved while mpv had the file as fd://31: the key names the content URI.
    val key = TrackKeys.keyOf(externalAudio(3, sources.getValue("fd://31")))
    assertEquals("ext:$uri", key)
    val pick = saved(aid = 3, aidKey = key, aidManual = true)
    // Next open: another external track took id 3, and the picked one came back as fd://57 with id 4.
    val reopened = listOf(audio(1, 1, "eng"), externalAudio(3, "/sdcard/Other.mka"), externalAudio(4, sources.getValue("fd://57")))
    assertEquals(4, ManualAudioRestore.targetAid(pick, reopened))
    // The picked file is missing this time: nothing is restored, not whatever now has id 3.
    assertNull(ManualAudioRestore.targetAid(pick, reopened.filterNot { it.id == 4 }))
  }

  @Test
  fun aKeylessPickNeverLandsOnAnExternalTrack() {
    val keyless = saved(aid = 3, aidKey = null, aidManual = true)
    assertNull(ManualAudioRestore.targetAid(keyless, listOf(audio(1, 1, "eng"), audio(2, 2, "jpn"), externalAudio(3, "/sdcard/Other.mka"))))
    // The container's own track numbers are stable, so an old keyless record still works for them.
    assertEquals(2, ManualAudioRestore.targetAid(saved(aid = 2, aidManual = true), listOf(audio(1, 1, "eng"), audio(2, 2, "jpn"))))
  }

  @Test
  fun aScreenAttachingToRunningPlaybackSavesOnlyTheLoadedFile() {
    for (phase in listOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
      assertEquals(PlaybackSaveTarget("b", 7), attachedSaveTarget(phase, generation = 7, loaded = true, identifier = "b"))
    }
    // Loaded and still restoring its position: the incoming file is the one on screen.
    assertEquals(PlaybackSaveTarget("b", 7), attachedSaveTarget(PlaybackPhase.LOADING, generation = 7, loaded = true, identifier = "b"))
    // Still opening: mpv may report the outgoing file, so nothing is saved yet.
    assertNull(attachedSaveTarget(PlaybackPhase.LOADING, generation = 7, loaded = false, identifier = "b"))
    assertNull(attachedSaveTarget(PlaybackPhase.STOPPING, generation = 7, loaded = true, identifier = "b"))
    assertNull(attachedSaveTarget(PlaybackPhase.READY, generation = 7, loaded = true, identifier = ""))
  }

  @Test
  fun oneShotDescriptorsMapToTheirUriPerLoadOnly() {
    ExternalAudioSources.record(5, "fd://31", "content://a")
    // A filesystem path is a stable key already; mapping it would break keys saved under it.
    ExternalAudioSources.record(5, "/storage/emulated/0/Dub.mka", "content://b")
    assertEquals("content://a", ExternalAudioSources.uriFor(5, "fd://31"))
    assertNull(ExternalAudioSources.uriFor(5, "/storage/emulated/0/Dub.mka"))
    // The same fd number in another load is another file.
    assertNull(ExternalAudioSources.uriFor(6, "fd://31"))
    ExternalAudioSources.record(6, "fd://31", "content://c")
    ExternalAudioSources.record(7, "fd://31", "content://d")
    // Only the last two loads are kept.
    assertNull(ExternalAudioSources.uriFor(5, "fd://31"))
    assertEquals("content://c", ExternalAudioSources.uriFor(6, "fd://31"))
    assertEquals("content://d", ExternalAudioSources.uriFor(7, "fd://31"))
  }

  @Test
  fun theExternalAudioListIsSharedAcrossScreensAndTheService() {
    val shared = ExternalAudioSources.list
    shared.record(loadGeneration = 9, currentGeneration = 9, uri = "content://a")
    // The service restored a second track; a recreated screen adds a third to the same list.
    shared.record(loadGeneration = 9, currentGeneration = 9, uri = "content://b")
    shared.record(loadGeneration = 9, currentGeneration = 9, uri = "content://c")
    assertEquals(listOf("content://a", "content://b", "content://c"), ExternalAudioSources.list.tracksFor(9))
    // The service keys the playing track by its URI for the same generation.
    ExternalAudioSources.record(9, "fd://12", "content://b")
    val key = TrackKeys.keyOf(externalAudio(4, ExternalAudioSources.uriFor(9, "fd://12")!!))
    assertEquals("ext:content://b", key)
  }
}
