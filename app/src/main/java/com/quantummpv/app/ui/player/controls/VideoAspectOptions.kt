// SPDX-License-Identifier: AGPL-3.0-or-later

package com.quantummpv.app.ui.player.controls

import com.quantummpv.app.ui.icons.Icons
import com.quantummpv.app.ui.player.VideoAspect

internal fun VideoAspect.icon() =
  when (this) {
    VideoAspect.Fit -> Icons.RoundedFilled.AspectRatio
    VideoAspect.Crop -> Icons.RoundedFilled.FitScreen
    VideoAspect.Stretch -> Icons.RoundedFilled.ZoomOutMap
  }
