/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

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
