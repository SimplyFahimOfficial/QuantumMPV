/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package com.quantummpv.app.ui.player

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.annotation.StringRes
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.R
import com.quantummpv.app.preferences.DecoderPreferences
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import com.quantummpv.app.utils.device.VulkanCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Why motion interpolation is not running, checked in this order. [blocksEnabling] keeps the switch off. */
enum class MotionAvailability(
  @StringRes val messageRes: Int?,
  val blocksEnabling: Boolean = false,
) {
  READY(null),

  /** Only FongMi's mpv has the GPU motion core. */
  UNSUPPORTED_BUILD(R.string.motion_status_unsupported_build, true),
  UNSUPPORTED_DEVICE(R.string.motion_status_unsupported_device, true),

  /** GPU Next and Vulkan must both be selected in the Decoder settings. */
  NEEDS_RENDERER(R.string.motion_status_needs_renderer, true),
  CONFIG_OWNED(R.string.motion_status_config_owned),

  /** GPU Next + Vulkan is selected, but this player started on another renderer or fell back to OpenGL. */
  RENDERER_RESTART(R.string.motion_status_renderer_restart),

  /** mpv.conf sets video-sync to a mode that is not display-synced. */
  NEEDS_DISPLAY_SYNC(R.string.motion_status_needs_display_sync),

  /** mpv reports that this GPU lacks the compute features the motion core needs. */
  UNSUPPORTED_GPU(R.string.motion_status_unsupported_gpu),

  /** The device is close to thermal throttling; the motion core is paused until it cools. */
  TOO_HOT(R.string.motion_status_too_hot),
}

/**
 * GPU motion interpolation from FongMi's mpv (`vo=gpu-next`, `--motion-interpolation=<fps>`),
 * adapted from mpvRx 76fe0bce, 1da59efd and eb50303b. The motion core synthesizes frames between
 * real ones up to a target rate; it needs Vulkan and display-synced playback. It is GPU-heavy, so
 * here it is off by default, FongMi-only, and paused by [ThermalMonitor] before the device throttles.
 */
object MotionInterpolation {
  const val OPTION = "motion-interpolation"
  const val INFO_PROPERTY = "motion-interpolation-info"
  private const val MIN_TARGET_FPS = 15
  private const val MAX_TARGET_FPS = 240
  private const val DEFAULT_TARGET_FPS = 60

  /** Stored target: [AUTO_TARGET] follows the display's highest refresh rate, the others are fixed. */
  const val AUTO_TARGET = 0
  val TARGET_CHOICES = listOf(AUTO_TARGET, 60, 30, 24)

  val isBuildSupported: Boolean
    get() = BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS

  /** Whether the app switched the motion core on in the current mpv core, as opposed to mpv.conf. */
  @Volatile var appApplied: Boolean = false

  /** The first unmet hard requirement, or [MotionAvailability.READY]. */
  fun barrier(
    context: Context,
    preferences: DecoderPreferences,
  ): MotionAvailability =
    when {
      !isBuildSupported -> MotionAvailability.UNSUPPORTED_BUILD
      !VulkanCapabilities.isAvailable(context) -> MotionAvailability.UNSUPPORTED_DEVICE
      !(preferences.gpuNext.get() && preferences.useVulkan.get()) -> MotionAvailability.NEEDS_RENDERER
      else -> MotionAvailability.READY
    }

  /** A stored target the choices no longer offer reads as Auto. */
  fun targetChoice(storedTarget: Int): Int = storedTarget.takeIf { it in TARGET_CHOICES } ?: AUTO_TARGET

  private fun display(context: Context): Display? =
    context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

  private fun currentDisplayRefreshRate(context: Context): Float? =
    display(context)?.refreshRate?.takeIf { it.isFinite() && it > 0f }

  /** The highest refresh rate the display offers at its current resolution. */
  private fun maxDisplayRefreshRate(context: Context): Float? {
    val display = display(context) ?: return null
    val current = display.mode
    return display.supportedModes
      .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
      .maxOfOrNull { it.refreshRate }
      ?.takeIf { it.isFinite() && it > 0f }
      ?: currentDisplayRefreshRate(context)
  }

  /** The value for `--motion-interpolation`. */
  fun mpvTargetFps(
    storedTarget: Int,
    maxDisplayRefreshRate: Float?,
  ): Int =
    when (val choice = targetChoice(storedTarget)) {
      AUTO_TARGET -> maxDisplayRefreshRate?.roundToInt() ?: DEFAULT_TARGET_FPS
      else -> choice
    }.coerceIn(MIN_TARGET_FPS, MAX_TARGET_FPS)

  fun mpvTargetFps(
    storedTarget: Int,
    context: Context,
  ): Int = mpvTargetFps(storedTarget, maxDisplayRefreshRate(context))

  /**
   * The rate to request for the playback Surface: the video's own rate when the target would not add
   * frames to it, else the target so the display can show every synthesized frame.
   */
  fun surfaceFrameRate(
    targetFps: Int,
    contentFps: Double?,
  ): Float = if (contentFps != null && targetFps <= contentFps * 1.01) contentFps.toFloat() else targetFps.toFloat()

  /** Android's mpv contexts cannot report the refresh rate, which display sync needs. */
  fun displayFpsOverride(context: Context): String? =
    currentDisplayRefreshRate(context)?.let { String.format(Locale.US, "%.3f", it) }

  /** Options for a core that starts with the motion core on; empty when it must stay off. */
  fun startupOptions(
    context: Context,
    preferences: DecoderPreferences,
    vo: String,
    gpuApi: String,
  ): List<Pair<String, String>> {
    val starts =
      preferences.motionInterpolation.get() &&
        barrier(context, preferences) == MotionAvailability.READY &&
        vo == "gpu-next" &&
        gpuApi == "vulkan" &&
        !ThermalMonitor.shouldPauseMotionInterpolation(paused = false, ThermalMonitor.getHeadroom(context))
    // A new core starts without the app's motion settings; mpv.conf may still enable it.
    appApplied = starts && !MpvConfigOverridePolicy.isOwnedByMpvConf(OPTION)
    if (!starts) return emptyList()
    return listOfNotNull(
      displayFpsOverride(context)?.let { "display-fps-override" to it },
      "video-sync" to "display-resample",
      OPTION to mpvTargetFps(preferences.motionInterpolationTargetFps.get(), context).toString(),
    )
  }
}

data class MotionUiState(
  val enabled: Boolean,
  val availability: MotionAvailability,
  /** Enabled and every requirement met, so mpv has the motion core switched on. */
  val running: Boolean,
)

/**
 * Applies the motion interpolation preferences to the live mpv core. Preferences are the single
 * source of truth: settings only write them and every change is picked up here.
 */
class MotionInterpolationController(
  private val context: Context,
  private val preferences: DecoderPreferences,
  private val scope: CoroutineScope,
  private val showText: (String) -> Unit,
) {
  private val _state =
    MutableStateFlow(MotionUiState(preferences.motionInterpolation.get(), MotionInterpolation.barrier(context, preferences), false))
  val state: StateFlow<MotionUiState> = _state.asStateFlow()

  // The video-sync mode that was active before motion interpolation needed display sync.
  private var savedVideoSync: String? = null
  private var applyJob: Job? = null

  @Volatile private var thermallyPaused = false

  init {
    if (MotionInterpolation.isBuildSupported) {
      scope.launch {
        // The first combination is the stored state, which MPVView applied before the core started.
        combine(
          preferences.motionInterpolation.changes(),
          preferences.motionInterpolationTargetFps.changes(),
          // Leaving GPU Next + Vulkan switches motion interpolation off.
          preferences.gpuNext.changes(),
          preferences.useVulkan.changes(),
        ) { _, _, _, _ -> }.drop(1).collect { refresh() }
      }
      scope.launch(Dispatchers.Default) {
        while (isActive) {
          delay(THERMAL_SAMPLE_MS)
          if (!_state.value.running && !thermallyPaused) continue
          val paused = ThermalMonitor.shouldPauseMotionInterpolation(thermallyPaused, ThermalMonitor.getHeadroom(context))
          if (paused != thermallyPaused) {
            thermallyPaused = paused
            if (paused) showText(context.getString(R.string.motion_status_too_hot))
            refresh()
          }
        }
      }
    }
  }

  /** Switching on is refused, with the reason shown, while a hard requirement is unmet. */
  fun toggle() {
    val enable = !preferences.motionInterpolation.get()
    val barrier = MotionInterpolation.barrier(context, preferences)
    if (enable && barrier.blocksEnabling) {
      barrier.messageRes?.let { showText(context.getString(it)) }
    } else {
      preferences.motionInterpolation.set(enable)
    }
  }

  /** Re-checks every requirement, e.g. after the core starts or a file loads. */
  fun refresh() {
    if (!MotionInterpolation.isBuildSupported) return
    applyJob?.cancel()
    applyJob = scope.launch(Dispatchers.Default) { apply() }
  }

  private fun apply() {
    val barrier = MotionInterpolation.barrier(context, preferences)
    if (barrier.blocksEnabling && preferences.motionInterpolation.get()) {
      // Turning off GPU Next or Vulkan also turns motion interpolation off.
      preferences.motionInterpolation.set(false)
      barrier.messageRes?.let { showText(context.getString(it)) }
    }
    val enabled = preferences.motionInterpolation.get()
    val coreReady = PlaybackSession.getPropertyString("mpv-version") != null
    val running = coreReady && currentTargetFps() > 0
    // The sampling loop only watches a running core; a hot device must not start it (startupOptions agrees).
    if (enabled && !running && !thermallyPaused) {
      thermallyPaused = ThermalMonitor.shouldPauseMotionInterpolation(paused = false, ThermalMonitor.getHeadroom(context))
    }
    // mpv.conf may switch the core on without claiming the option; leave that alone.
    val configOwned =
      MpvConfigOverridePolicy.isOwnedByMpvConf(MotionInterpolation.OPTION) ||
        (running && !MotionInterpolation.appApplied && !enabled)
    val availability =
      when {
        barrier.blocksEnabling -> barrier
        !coreReady -> MotionAvailability.READY
        configOwned -> MotionAvailability.CONFIG_OWNED
        PlaybackSession.getPropertyString("current-vo") != "gpu-next" ||
          PlaybackSession.getPropertyString("gpu-api") != "vulkan" -> MotionAvailability.RENDERER_RESTART
        MpvConfigOverridePolicy.isOwnedByMpvConf("video-sync") &&
          PlaybackSession.getPropertyString("video-sync")?.startsWith("display-") != true ->
          MotionAvailability.NEEDS_DISPLAY_SYNC
        PlaybackSession.getPropertyBoolean("${MotionInterpolation.INFO_PROPERTY}/supported") == false ->
          MotionAvailability.UNSUPPORTED_GPU
        thermallyPaused -> MotionAvailability.TOO_HOT
        else -> MotionAvailability.READY
      }

    val shouldRun = enabled && coreReady && availability == MotionAvailability.READY
    if (coreReady && !configOwned) {
      if (shouldRun) {
        if (!running) savedVideoSync = PlaybackSession.getPropertyString("video-sync")
        start()
      } else if (running && MotionInterpolation.appApplied) {
        stop()
      }
    }
    _state.value = MotionUiState(enabled, availability, shouldRun)
  }

  private fun start() {
    MotionInterpolation.displayFpsOverride(context)?.let { fps ->
      val current = PlaybackSession.getPropertyDouble("display-fps-override")
      if (current == null || abs(current - fps.toDouble()) > 0.001) PlaybackSession.setOptionString("display-fps-override", fps)
    }
    if (PlaybackSession.getPropertyString("video-sync")?.startsWith("display-") != true) {
      PlaybackSession.setOptionString("video-sync", "display-resample")
    }
    // Changing the target restarts the motion core, so only write it when it differs.
    val target = MotionInterpolation.mpvTargetFps(preferences.motionInterpolationTargetFps.get(), context)
    if (currentTargetFps() != target) PlaybackSession.setOptionString(MotionInterpolation.OPTION, target.toString())
    MotionInterpolation.appApplied = true
  }

  /** Undoes only what the app applied, restoring the sync mode that was active before it. */
  private fun stop() {
    PlaybackSession.setOptionString(MotionInterpolation.OPTION, "0")
    // Null when startup applied it before this controller existed; then the app default applies.
    PlaybackSession.setOptionString("video-sync", savedVideoSync ?: "audio")
    PlaybackSession.setOptionString("display-fps-override", "0")
    MotionInterpolation.appApplied = false
    savedVideoSync = null
  }

  private fun currentTargetFps(): Int = PlaybackSession.getPropertyInt(MotionInterpolation.OPTION) ?: 0

  private companion object {
    const val THERMAL_SAMPLE_MS = 10_000L
  }
}
