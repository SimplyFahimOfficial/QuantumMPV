// SPDX-License-Identifier: AGPL-3.0-or-later
package com.quantummpv.app.ui.browser.components

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.quantummpv.app.ui.theme.AppMotion

/**
 * The one motion for keyed media lists: added rows fade in, removed rows fade out while their
 * neighbours glide into the gap, and re-sorted rows travel to their new slot. Scrolling never
 * replays it. Reduced motion changes the list instantly.
 */
@Composable
internal fun LazyItemScope.mediaItemMotion(): Modifier =
  if (AppMotion.shouldReduceMotion()) {
    Modifier
  } else {
    Modifier.animateItem(
      fadeInSpec = AppMotion.Effect.Alpha,
      placementSpec = AppMotion.Spatial.StandardOffset,
      fadeOutSpec = AppMotion.Effect.Alpha,
    )
  }

/** Grid counterpart of [mediaItemMotion]. */
@Composable
internal fun LazyGridItemScope.mediaItemMotion(): Modifier =
  if (AppMotion.shouldReduceMotion()) {
    Modifier
  } else {
    Modifier.animateItem(
      fadeInSpec = AppMotion.Effect.Alpha,
      placementSpec = AppMotion.Spatial.StandardOffset,
      fadeOutSpec = AppMotion.Effect.Alpha,
    )
  }
