/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.browser.medialibrary

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.quantummpv.app.database.entities.PlaybackStateEntity
import com.quantummpv.app.domain.media.model.Video
import com.quantummpv.app.domain.playbackstate.repository.PlaybackStateRepository
import com.quantummpv.app.preferences.AppearancePreferences
import com.quantummpv.app.preferences.BrowserPreferences
import com.quantummpv.app.repository.MediaFileRepository
import com.quantummpv.app.ui.browser.base.BaseBrowserViewModel
import com.quantummpv.app.ui.browser.videolist.VideoWithPlaybackInfo
import com.quantummpv.app.ui.browser.videolist.buildVideoWithPlaybackInfo
import com.quantummpv.app.ui.browser.videolist.videoPlaybackIdentifiers
import com.quantummpv.app.ui.player.PlaybackIdentity
import com.quantummpv.app.utils.media.MediaLibraryEvents
import com.quantummpv.app.utils.media.MetadataRetrieval
import com.quantummpv.app.utils.media.PlaybackStateEvents
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class MediaLibraryViewModel(
  application: Application,
) : BaseBrowserViewModel(application),
  KoinComponent {
  private val appearancePreferences: AppearancePreferences by inject()
  private val browserPreferences: BrowserPreferences by inject()
  private val playbackStateRepository: PlaybackStateRepository by inject()

  private val _videos = MutableStateFlow<List<Video>>(emptyList())
  val videos: StateFlow<List<Video>> = _videos.asStateFlow()

  private val _videosWithPlaybackInfo = MutableStateFlow<List<VideoWithPlaybackInfo>>(emptyList())
  val videosWithPlaybackInfo: StateFlow<List<VideoWithPlaybackInfo>> = _videosWithPlaybackInfo.asStateFlow()

  private val _isLoading = MutableStateFlow(false)
  val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
  private var playbackIndexByIdentifier: Map<String, Int> = emptyMap()

  private val tag = "MediaLibraryViewModel"

  private var loadJob: Job? = null
  private val scanGeneration = ScanGenerationTracker()

  init {
    // Subscribed before the first load so a change during that scan is not missed. A file found
    // missing when opening it (MediaUtils.startPlayer) refreshes the list too.
    viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
      MediaLibraryEvents.changes.collect {
        // New folders are invisible to a warm folder cache.
        MediaFileRepository.invalidateFolderCache()
        loadData()
      }
    }
    loadData()
    viewModelScope.launch(Dispatchers.IO) {
      PlaybackStateEvents.changes.collectLatest { mediaIdentifier ->
        if (_videos.value.isNotEmpty()) updatePlaybackInfo(mediaIdentifier)
      }
    }
  }

  /** One scan at a time: a newer request cancels the one still running. */
  @Synchronized
  private fun loadData() {
    loadJob?.cancel()
    val generation = scanGeneration.begin()
    // Set here, under the lock, so only the current scan can clear it.
    _isLoading.value = true
    // Stored before it starts, so a scan that finishes at once still sees itself as current.
    val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
      val selfJob = coroutineContext[Job]
      try {
        val baseList =
          MediaFileRepository.getAllVideos(
            context = getApplication(),
            includeAudioOverride = true,
          )
        if (!isCurrentScan(generation, selfJob)) return@launch

        // Publish scan rows first; expensive metadata probes stream in bounded batches below.
        _videos.value = baseList
        loadPlaybackInfo(baseList)
        synchronized(this@MediaLibraryViewModel) {
          if (loadJob === selfJob) _isLoading.value = false
        }

        if (MetadataRetrieval.isVideoMetadataNeeded(browserPreferences)) {
          for (batch in LibraryEnrichmentPlanner.batches(baseList)) {
            if (!isCurrentScan(generation, selfJob)) return@launch
            val enriched =
              MetadataRetrieval.enrichVideosIfNeeded(
                context = getApplication(),
                videos = batch,
                browserPreferences = browserPreferences,
                metadataCache = metadataCache,
              )
            val current = _videos.value
            val merged =
              LibraryEnrichmentPlanner.mergeBatch(
                existing = current,
                enriched = enriched,
                key = Video::path,
                scanGeneration = generation,
                activeGeneration = scanGeneration.current(),
              ) ?: return@launch
            if (merged != current) {
              _videos.value = merged
              loadPlaybackInfo(merged)
            }
          }
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(tag, "Error loading media library videos", e)
      } finally {
        // A superseded scan must not clear the spinner of the scan that replaced it; the lock waits until loadData()
        // has stored the newer job.
        synchronized(this@MediaLibraryViewModel) { if (loadJob === selfJob) _isLoading.value = false }
      }
    }
    loadJob = job
    job.start()
  }

  private fun isCurrentScan(
    generation: Long,
    job: Job?,
  ): Boolean =
    scanGeneration.isCurrent(generation) &&
      synchronized(this) { loadJob === job }

  override fun refresh() {
    loadData()
  }

  private suspend fun loadPlaybackInfo(videos: List<Video>) {
    val playbackStates = playbackStateRepository.getAllPlaybackStates()
    val currentTime = System.currentTimeMillis()
    val thresholdDays = appearancePreferences.unplayedOldVideoDays.get()
    val watchedThreshold = browserPreferences.watchedThreshold.get()
    val playbackByTitle = playbackStates.associateBy { it.mediaTitle }
    playbackIndexByIdentifier =
      buildMap(videos.size * 4) {
        videos.forEachIndexed { index, video ->
          videoPlaybackIdentifiers(video).forEach { identifier -> put(identifier, index) }
        }
      }

    val videosWithInfo =
      videos.map { video ->
        buildVideoWithPlaybackInfo(
          video = video,
          playbackState = videoPlaybackIdentifiers(video).firstNotNullOfOrNull(playbackByTitle::get),
          currentTimeMillis = currentTime,
          newLabelDays = thresholdDays,
          watchedThreshold = watchedThreshold,
        )
      }
    _videosWithPlaybackInfo.value = videosWithInfo
  }

  private suspend fun updatePlaybackInfo(mediaIdentifier: String) {
    if (mediaIdentifier.isBlank()) {
      loadPlaybackInfo(_videos.value)
      return
    }

    val index = playbackIndexByIdentifier[mediaIdentifier] ?: return
    val videos = _videos.value
    val video = videos.getOrNull(index) ?: return
    val currentItems = _videosWithPlaybackInfo.value
    if (currentItems.size != videos.size || currentItems.getOrNull(index)?.video?.path != video.path) {
      loadPlaybackInfo(videos)
      return
    }

    val updatedItem =
      buildVideoWithPlaybackInfo(
        video = video,
        playbackState = playbackStateRepository.getVideoDataByTitle(mediaIdentifier),
        currentTimeMillis = System.currentTimeMillis(),
        newLabelDays = appearancePreferences.unplayedOldVideoDays.get(),
        watchedThreshold = browserPreferences.watchedThreshold.get(),
      )
    if (currentItems[index] == updatedItem) return

    _videosWithPlaybackInfo.value =
      currentItems.toMutableList().apply {
        this[index] = updatedItem
      }
  }

  fun setWatched(video: Video, watched: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
      val durationSeconds = (video.duration / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
      val identifiers = videoPlaybackIdentifiers(video)
      val existing = playbackStateRepository.getAllPlaybackStates().firstNotNullOfOrNull { state ->
        if (state.mediaTitle in identifiers) state else null
      }
      playbackStateRepository.upsert(
        (existing ?: PlaybackStateEntity(
          mediaTitle = PlaybackIdentity.forLocalPath(video.path),
          lastPosition = 0,
          playbackSpeed = 1.0,
          sid = -1,
          secondarySid = -1,
          subDelay = 0,
          subSpeed = 1.0,
          aid = -1,
          audioDelay = 0,
          timeRemaining = durationSeconds,
          hasBeenWatched = false,
        )).copy(
          mediaTitle = PlaybackIdentity.forLocalPath(video.path),
          lastPosition = 0,
          timeRemaining = if (watched) 0 else durationSeconds,
          hasBeenWatched = watched,
        ),
      )
      PlaybackStateEvents.notifyChanged(PlaybackIdentity.forLocalPath(video.path))
    }
  }

  companion object {
    fun factory(application: Application): ViewModelProvider.Factory =
      object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = MediaLibraryViewModel(application) as T
      }
  }
}
