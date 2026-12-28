/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.utils

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** The shared-transition host around MainScreen. Null elsewhere, where Search just swaps in. */
internal val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** Morph modifier the InlineSearchBar of a main tab picks up while it replaces the top bar. */
internal val LocalInlineSearchMorphModifier = staticCompositionLocalOf<Modifier> { Modifier }

/** Scoped per tab: the pager keeps other tabs composed, and their bars must not match. */
internal fun inlineSearchMorphKey(tab: String): String = "search_morph:$tab"

// No overshoot, so the bar never dips past its final edge.
private val SearchMorphBoundsTransform =
  BoundsTransform { _, _ ->
    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
  }

/** Tags a layout as one end of the dock button to search bar morph. */
@Composable
internal fun SharedTransitionScope.rememberSearchMorphModifier(
  visibilityScope: AnimatedVisibilityScope,
  key: String,
): Modifier =
  Modifier.sharedElement(
    sharedContentState = rememberSharedContentState(key = key),
    animatedVisibilityScope = visibilityScope,
    boundsTransform = SearchMorphBoundsTransform,
  )
