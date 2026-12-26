/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player.visualizer

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Trackball rotation for 3D visualizers. Drags produce angular velocity, release leaves inertia
 * that decays frame-rate independently, hover adds a small tilt, and reduced motion suppresses
 * automatic/inertial spin while keeping explicit drags responsive.
 */
internal class VisualizerTrackball {
  data class Orientation(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f) {
    fun angleRadians(): Float {
      val clampedW = w.coerceIn(-1f, 1f)
      return (2.0 * kotlin.math.acos(clampedW)).toFloat()
    }

    fun normalized(): Orientation {
      val length = sqrt(x * x + y * y + z * z + w * w)
      return if (length <= 1e-6f) Orientation() else Orientation(x / length, y / length, z / length, w / length)
    }
  }

  var orientation: Orientation = Orientation()
    private set

  private var velocityYaw = 0f
  private var velocityPitch = 0f
  private var hoverX = 0f
  private var hoverY = 0f
  private var hoverAppliedX = 0f
  private var hoverAppliedY = 0f
  private var held = false

  /** Drag in normalized viewport coordinates (positive x right, positive y down). */
  fun drag(dxNormalized: Float, dyNormalized: Float, dtSeconds: Float, reducedMotion: Boolean) {
    if (!dxNormalized.isFinite() || !dyNormalized.isFinite() || dxNormalized == 0f && dyNormalized == 0f) return
    val dt = dtSeconds.coerceIn(1f / 240f, 0.1f)
    val yaw = dxNormalized * DRAG_GAIN / dt
    val pitch = dyNormalized * DRAG_GAIN / dt
    velocityYaw = yaw.coerceIn(-MAX_VELOCITY, MAX_VELOCITY)
    velocityPitch = pitch.coerceIn(-MAX_VELOCITY, MAX_VELOCITY)
    held = true
    applyRotation(dxNormalized * DRAG_GAIN, dyNormalized * DRAG_GAIN)
  }

  /** Normalized hover position in -1..1; zero keeps no hover tilt. */
  fun hover(xNormalized: Float, yNormalized: Float) {
    hoverX = if (xNormalized.isFinite()) xNormalized.coerceIn(-1f, 1f) else 0f
    hoverY = if (yNormalized.isFinite()) yNormalized.coerceIn(-1f, 1f) else 0f
  }

  /** Lets the velocity left from the drag carry on as inertia. */
  fun release() {
    held = false
  }

  fun reset() {
    orientation = Orientation()
    velocityYaw = 0f
    velocityPitch = 0f
    hoverX = 0f
    hoverY = 0f
    hoverAppliedX = 0f
    hoverAppliedY = 0f
    held = false
  }

  fun advance(dtSeconds: Float, reducedMotion: Boolean = false) {
    val dt = dtSeconds.coerceIn(0f, 0.1f)
    if (dt <= 0f) return
    val decay = exp(-dt * if (held) HELD_DECAY_PER_SECOND else VELOCITY_DECAY_PER_SECOND)
    if (reducedMotion) {
      velocityYaw = 0f
      velocityPitch = 0f
      hoverAppliedX = 0f
      hoverAppliedY = 0f
      return
    }
    if (!held && (abs(velocityYaw) > 1e-3f || abs(velocityPitch) > 1e-3f)) {
      applyRotation(velocityYaw * dt, velocityPitch * dt)
    }
    velocityYaw *= decay
    velocityPitch *= decay
    if (abs(velocityYaw) <= 1e-3f) velocityYaw = 0f
    if (abs(velocityPitch) <= 1e-3f) velocityPitch = 0f
    // Hover is a bounded tilt that eases toward its target, not accumulated into inertia.
    val targetHoverX = hoverX * HOVER_TILT
    val targetHoverY = hoverY * HOVER_TILT
    if (targetHoverX != hoverAppliedX || targetHoverY != hoverAppliedY) {
      val follow = 1f - exp(-dt * HOVER_FOLLOW_PER_SECOND)
      val nextX = hoverAppliedX + (targetHoverX - hoverAppliedX) * follow
      val nextY = hoverAppliedY + (targetHoverY - hoverAppliedY) * follow
      applyRotation(nextX - hoverAppliedX, nextY - hoverAppliedY)
      hoverAppliedX = nextX
      hoverAppliedY = nextY
    }
  }

  fun velocityMagnitude(): Float = sqrt(velocityYaw * velocityYaw + velocityPitch * velocityPitch)

  /** Writes the orientation as a column-major 4x4 rotation matrix (OpenGL layout). */
  fun writeRotationMatrix(out: FloatArray) {
    require(out.size >= 16) { "rotation matrix needs 16 elements" }
    val q = orientation.normalized()
    val xx = q.x * q.x
    val yy = q.y * q.y
    val zz = q.z * q.z
    val xy = q.x * q.y
    val xz = q.x * q.z
    val yz = q.y * q.z
    val wx = q.w * q.x
    val wy = q.w * q.y
    val wz = q.w * q.z
    out[0] = 1f - 2f * (yy + zz)
    out[1] = 2f * (xy + wz)
    out[2] = 2f * (xz - wy)
    out[3] = 0f
    out[4] = 2f * (xy - wz)
    out[5] = 1f - 2f * (xx + zz)
    out[6] = 2f * (yz + wx)
    out[7] = 0f
    out[8] = 2f * (xz + wy)
    out[9] = 2f * (yz - wx)
    out[10] = 1f - 2f * (xx + yy)
    out[11] = 0f
    out[12] = 0f
    out[13] = 0f
    out[14] = 0f
    out[15] = 1f
  }

  private fun applyRotation(yaw: Float, pitch: Float) {
    if (!yaw.isFinite() || !pitch.isFinite()) return
    if (yaw == 0f && pitch == 0f) return
    val halfYaw = yaw * 0.5f
    val halfPitch = pitch * 0.5f
    val qYaw = Orientation(x = 0f, y = sin(halfYaw), z = 0f, w = cos(halfYaw))
    val qPitch = Orientation(x = sin(halfPitch), y = 0f, z = 0f, w = cos(halfPitch))
    orientation = multiply(qPitch, multiply(qYaw, orientation)).normalized()
  }

  private fun multiply(a: Orientation, b: Orientation): Orientation =
    Orientation(
      x = a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
      y = a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
      z = a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
      w = a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
    )

  companion object {
    const val DRAG_GAIN = 2.4f
    const val MAX_VELOCITY = 12f
    const val VELOCITY_DECAY_PER_SECOND = 3.2f
    const val HELD_DECAY_PER_SECOND = 12f
    const val HOVER_TILT = 0.08f
    const val HOVER_FOLLOW_PER_SECOND = 8f
  }
}
