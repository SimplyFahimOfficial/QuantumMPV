/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.quantummpv.app.ui.theme.ConnectedLayout
import com.quantummpv.app.ui.theme.ConnectedShapeTokens
import com.quantummpv.app.ui.theme.rememberConnectedShape

/**
 * The app's dropdown menu (mpvRx 1d9053bc, on Quiet Geometry): one 20 dp menu panel on `surfaceContainerHigh`, at
 * most 300 dp tall so a long list scrolls inside the panel instead of covering the screen. Material's default 4 dp
 * panel is the chip radius, off the shape scale for a menu.
 */
@Composable
fun AppDropdownMenu(
  expanded: Boolean,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  offset: DpOffset = DpOffset(0.dp, 0.dp),
  shape: Shape = com.quantummpv.app.ui.theme.AppShapeScale.largeIncreased,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
  border: BorderStroke? = null,
  content: @Composable ColumnScope.() -> Unit,
) {
  androidx.compose.material3.DropdownMenu(
    expanded = expanded,
    onDismissRequest = onDismissRequest,
    modifier = modifier.heightIn(max = 300.dp).widthIn(min = 160.dp),
    offset = offset,
    shape = shape,
    containerColor = containerColor,
    border = border,
    content = content,
  )
}

/** Menu rows: the 12 dp menu tile outside, the 4 dp chip radius between rows, a 4 dp gap (concentric in the 20 dp panel). */
private val MenuRowShapeTokens =
  ConnectedShapeTokens(outerCorner = 12.dp, innerCorner = 4.dp, spacing = 4.dp)

/**
 * One row of a connected menu (mpvRx 1d9053bc, connected items on Quiet Geometry): row [index] of [itemCount] keeps the
 * group's outer corners at the menu tile radius and joins its neighbours with small corners, on a tonal row inset
 * 8 dp from the panel so the radii stay concentric. Pressing morphs the corners, honouring reduced motion.
 */
@Composable
fun AppDropdownMenuItem(
  text: @Composable () -> Unit,
  onClick: () -> Unit,
  index: Int,
  itemCount: Int,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  leadingIcon: (@Composable () -> Unit)? = null,
  trailingIcon: (@Composable () -> Unit)? = null,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val shape =
    rememberConnectedShape(
      index = index,
      itemCount = itemCount,
      layout = ConnectedLayout.Vertical,
      tokens = MenuRowShapeTokens,
      pressed = pressed && enabled,
    )
  DropdownMenuItem(
    text = text,
    onClick = onClick,
    enabled = enabled,
    leadingIcon = leadingIcon,
    trailingIcon = trailingIcon,
    interactionSource = interactionSource,
    modifier =
      modifier
        .padding(horizontal = 8.dp, vertical = MenuRowShapeTokens.spacing / 2)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest, shape),
  )
}
