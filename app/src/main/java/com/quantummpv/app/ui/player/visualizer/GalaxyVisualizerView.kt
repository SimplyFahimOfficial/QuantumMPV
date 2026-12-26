/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.visualizer

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.view.MotionEvent

internal class GalaxyVisualizerView(
  context: Context,
  features: AudioFeatures,
  palette: VisualizerPalette,
  reducedMotion: Boolean = false,
) : GLSurfaceView(context),
  PaletteConsumer {
  private val galaxyRenderer =
    GalaxyRenderer(
      context.applicationContext,
      features,
      palette,
      reducedMotion,
    )

  private var previousX = 0f
  private var previousY = 0f
  private var previousEventTimeMillis = 0L

  init {
    setEGLContextClientVersion(3)
    setEGLConfigChooser(8, 8, 8, 8, 16, 0)
    holder.setFormat(PixelFormat.TRANSLUCENT)
    setBackgroundColor(Color.TRANSPARENT)
    setZOrderOnTop(true)
    preserveEGLContextOnPause = true
    setRenderer(galaxyRenderer)
    renderMode = RENDERMODE_WHEN_DIRTY
    isClickable = true
  }

  override fun updatePalette(value: VisualizerPalette) {
    galaxyRenderer.updatePalette(value)
  }

  override fun setReducedMotion(reducedMotion: Boolean) {
    galaxyRenderer.setReducedMotion(reducedMotion)
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        galaxyRenderer.grabTouch()
        previousX = event.x
        previousY = event.y
        previousEventTimeMillis = event.eventTime
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
      }

      MotionEvent.ACTION_MOVE -> {
        if (event.pointerCount == 1) {
          val dx = event.x - previousX
          val dy = event.y - previousY
          val dtSeconds =
            if (previousEventTimeMillis > 0L) {
              (event.eventTime - previousEventTimeMillis) / 1_000f
            } else {
              1f / 60f
            }
          previousX = event.x
          previousY = event.y
          previousEventTimeMillis = event.eventTime
          galaxyRenderer.addTouchRotation(
            normalizedDx = dx / width.coerceAtLeast(1),
            normalizedDy = dy / height.coerceAtLeast(1),
            dtSeconds = dtSeconds,
          )
        }
        return true
      }

      MotionEvent.ACTION_POINTER_UP -> {
        val stays = if (event.actionIndex == 0) 1 else 0
        previousX = event.getX(stays)
        previousY = event.getY(stays)
        previousEventTimeMillis = event.eventTime
        return true
      }

      MotionEvent.ACTION_UP -> {
        previousEventTimeMillis = 0L
        galaxyRenderer.releaseTouch()
        parent?.requestDisallowInterceptTouchEvent(false)
        performClick()
        return true
      }

      MotionEvent.ACTION_CANCEL -> {
        previousEventTimeMillis = 0L
        galaxyRenderer.releaseTouch()
        galaxyRenderer.hover(0f, 0f)
        parent?.requestDisallowInterceptTouchEvent(false)
        return true
      }
    }
    return super.onTouchEvent(event)
  }

  override fun onHoverEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE ->
        galaxyRenderer.hover(
          event.x / width.coerceAtLeast(1) * 2f - 1f,
          event.y / height.coerceAtLeast(1) * 2f - 1f,
        )
      MotionEvent.ACTION_HOVER_EXIT -> galaxyRenderer.hover(0f, 0f)
      else -> return super.onHoverEvent(event)
    }
    return true
  }

  override fun performClick(): Boolean {
    super.performClick()
    return true
  }
}
