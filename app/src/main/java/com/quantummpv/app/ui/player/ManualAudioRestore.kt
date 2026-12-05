/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import android.net.Uri
import android.util.Log
import com.quantummpv.app.database.entities.PlaybackStateEntity
import com.quantummpv.app.preferences.MpvConfigControlledFeatures
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import java.io.File

/**
 * Applies the audio track the user picked by hand for a file (mpvRx 1ec7b08b, adapted to
 * QuantumMPV's stable track keys). Shared by the player and the background service so a queue that
 * advances off screen gets the same audio as one that advances on screen.
 *
 * Order: mpv.conf owning audio selection wins and nothing is touched; then the user's external
 * audio is added back; then a saved manual pick (a track, or audio turned off) is applied, on every
 * load including one that carries a start position. What mpv or the automatic correction chose last
 * time is not restored, so the preferred language decides again. A pick that does not exist in this
 * load stays saved and this open is decided automatically.
 */
internal object ManualAudioRestore {
  private const val TAG = "ManualAudioRestore"

  /**
   * True when the saved pick decided load [generation]. [addExternalAudio] gets that same
   * generation and must add only to it: it can run after the next file has started loading. It
   * returns the path it handed to mpv, if it knows it, so a one-shot `fd://` track still matches its
   * saved URI key; [sourceOf] maps paths the caller added earlier.
   */
  suspend fun apply(
    state: PlaybackStateEntity,
    generation: Long,
    sourceOf: (String) -> String? = { null },
    addExternalAudio: suspend (Uri, Long) -> String?,
  ): Boolean {
    if (MpvConfigOverridePolicy.ownsAny(MpvConfigControlledFeatures.AUDIO_TRACK_SELECTION)) return false
    val added = mutableMapOf<String, String>()
    for (audioUri in state.externalAudio.split("|").filter { it.isNotBlank() }) {
      if (!PlaybackSession.isCurrentGeneration(generation)) return false
      addExternalAudio(Uri.parse(audioUri), generation)?.let { path -> added[path] = audioUri }
    }
    if (!state.aidManual) return false
    // A companion file found next to the video is not in the user's list; a pick of it names it.
    TrackKeys.externalPath(state.aidKey)?.takeIf { File(it).isFile }?.let {
      ExternalAudioDiscovery.addIfAbsent(it, generation, File(it).nameWithoutExtension)
    }
    val aid = targetAid(state, TrackKeys.tracks("audio") { path -> added[path] ?: sourceOf(path) }) ?: return false
    if (!PlaybackSession.commandForGeneration(generation, "set", "aid", if (aid > 0) aid.toString() else "no")) return false
    Log.d(TAG, "Restored manual audio track: $aid (keyed=${state.aidKey != null})")
    return true
  }

  /**
   * The mpv `aid` a manual record asks for: 0 for audio off, null when its track is not in
   * [audioTracks]. A record without a key names its track by number only, which is stable for the
   * container's own tracks but not for external ones: when an external file is missing, the next
   * one takes its number. So a keyless pick never lands on an external track.
   */
  internal fun targetAid(
    state: PlaybackStateEntity,
    audioTracks: List<TrackKeys.Descriptor>,
  ): Int? =
    when {
      !state.aidManual -> null
      state.aid <= 0 -> 0
      state.aidKey == null -> TrackKeys.restoredId(null, state.aid, audioTracks.filterNot { it.external })
      else -> TrackKeys.restoredId(state.aidKey, state.aid, audioTracks)
    }
}

/**
 * External audio the user added to one load, for saving with that file. A list belongs to one load
 * generation; an add for a load that is no longer current is dropped instead of clearing or joining
 * the current file's list, and a save for another load gets null, which keeps its saved list.
 */
internal class ExternalAudioList {
  private val uris = mutableListOf<String>()
  private var generation = -1L

  @Synchronized
  fun record(
    loadGeneration: Long,
    currentGeneration: Long,
    uri: String,
  ) {
    if (loadGeneration != currentGeneration) return
    if (loadGeneration != generation) {
      generation = loadGeneration
      uris.clear()
    }
    if (uri !in uris) uris += uri
  }

  @Synchronized
  fun tracksFor(loadGeneration: Long): List<String>? = uris.toList().takeIf { loadGeneration == generation }
}
