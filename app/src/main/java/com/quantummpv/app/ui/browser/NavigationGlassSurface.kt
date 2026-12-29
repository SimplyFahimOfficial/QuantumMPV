package com.quantummpv.app.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.quantummpv.app.ui.liquidglass.connectedGlassRim

/** The solid dock used while Liquid Glass is off. */
@Composable
internal fun NavigationGlassSurface(
  surfaceColor: Color,
  glowStrength: Float,
  modifier: Modifier = Modifier,
  shape: Shape = CircleShape,
  connectionProgress: Float = 0f,
) {
  Box(
    modifier
      .clip(shape)
      .background(surfaceColor.copy(alpha = 1f))
      .navigationGlassRim(glowStrength, shape, connectionProgress),
  )
}

internal fun Modifier.navigationGlassRim(
  strength: Float = 1f,
  shape: Shape = CircleShape,
  connectionProgress: Float = 0f,
): Modifier = connectedGlassRim(shape, joinedAtTop = true, strength = strength, connectionProgress = connectionProgress)
