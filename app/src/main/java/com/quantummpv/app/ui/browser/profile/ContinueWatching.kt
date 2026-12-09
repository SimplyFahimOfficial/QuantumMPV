/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.browser.profile

import com.quantummpv.app.domain.media.model.Video
import com.quantummpv.app.ui.browser.videolist.VideoWithPlaybackInfo

/**
 * Videos from history that were started and not finished, newest first (mpvRx e8b3d579, as a profile shelf). "Finished"
 * is the user's own watched threshold, already applied in [VideoWithPlaybackInfo.isWatched].
 */
internal fun continueWatching(
  history: List<Video>,
  playbackInfo: Map<String, VideoWithPlaybackInfo>,
  limit: Int,
): List<Video> =
  history
    .asSequence()
    .filter { video -> playbackInfo[video.path]?.let { !it.isWatched && (it.progressPercentage ?: 0f) > 0f } == true }
    .distinctBy { it.path }
    .take(limit)
    .toList()
