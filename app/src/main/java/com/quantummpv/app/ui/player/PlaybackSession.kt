/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.quantummpv.app.BuildConfig
import com.quantummpv.app.data.network.proxy.HlsStreamingProxy
import com.quantummpv.app.data.network.proxy.IcyCompatibilityProxy
import com.quantummpv.app.data.network.proxy.NetworkStreamingProxy
import com.quantummpv.app.data.network.proxy.XtreamStreamingProxy
import com.quantummpv.app.domain.network.NetworkPlaybackUri
import com.quantummpv.app.domain.network.XtreamPlaybackUri
import com.quantummpv.app.preferences.AdvancedPreferences
import com.quantummpv.app.preferences.AudioPreferences
import com.quantummpv.app.preferences.DecoderPreferences
import com.quantummpv.app.preferences.MpvConfigOverridePolicy
import com.quantummpv.app.ui.player.ytdlp.YtdlpCookies
import com.quantummpv.app.utils.media.HttpUtils
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.koin.core.context.GlobalContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class PlaybackSessionState(
  val phase: PlaybackPhase = PlaybackPhase.UNINITIALIZED,
  val generation: Long = 0L,
  val activeGeneration: Long = 0L,
  val surfaceAttached: Boolean = false,
  val paused: Boolean = true,
  val currentItem: PlaybackItem? = null,
  val error: String? = null,
  /** yt-dlp refused this YouTube load until the user signs in (mpvRx 0258efb7); the error card offers cookies. */
  val youtubeAuthenticationRequired: Boolean = false,
)

data class PlaybackPositionRestoreOverride(
  val positionSeconds: Double?,
  val paused: Boolean,
)

/** A native-backed property that remains safe to access before the libmpv core exists. */
class PlaybackProperty<T> internal constructor(
  internal val format: Int,
  private val reader: (String) -> T?,
) {
  private val states = ConcurrentHashMap<String, MutableStateFlow<T?>>()

  // Stable identity keeps Compose collectors alive across recomposition (mpvRx 00ef73c7).
  private val views = ConcurrentHashMap<String, StateFlow<T?>>()

  operator fun get(property: String): StateFlow<T?> {
    views[property]?.let { return it }
    val candidate = MutableStateFlow<T?>(null)
    val existing = states.putIfAbsent(property, candidate)
    val state = existing ?: candidate
    if (existing == null) {
      PlaybackSession.observeProperty(property, format)
      state.value = reader(property)
    }
    return views.getOrPut(property) { state.asStateFlow() }
  }

  internal fun emit(
    property: String,
    value: T?,
  ) {
    states[property]?.value = value
  }

  /** The value mpv last reported, or null when nobody observes [property] or mpv reported none. */
  internal fun cachedValue(property: String): T? = states[property]?.value

  internal fun reobserve() {
    states.forEach { (property, state) ->
      PlaybackSession.observeProperty(property, format)
      state.value = reader(property)
    }
  }
}

/**
 * The one process-wide owner of libmpv playback state.
 *
 * Android screens and the playback service may observe or control this object, but none of them
 * owns the native core. This makes rotation, PiP, background playback, and notification re-entry
 * attachment changes instead of competing create/destroy cycles.
 */
@Suppress("TooManyFunctions")
object PlaybackSession : MPVLib.EventObserver, MPVLib.LogObserver {
  private const val TAG = "PlaybackSession"
  private const val SEEK_AUDIO_RESTORE_DELAY_MS = 60L
  private const val SEEK_AUDIO_FALLBACK_RESTORE_MS = 750L
  private const val PLAYBACK_TRANSITION_AUDIO_RESTORE_DELAY_MS = 180L
  private const val PLAYBACK_TRANSITION_START_HOLD_FAILSAFE_MS = 1500L
  private const val DETACHED_DECODER_DELAY_MS = 1500L
  private const val PAUSED_RESIZE_REDRAW_DELAY_MS = 150L
  private const val WRITE_READBACK_WINDOW_MS = 500L
  private const val AMBIENT_SHADER_PREFIX = "ambient_"
  private const val AMBIENT_SHADER_SUFFIX = ".glsl"
  private const val AMBIENT_SCALE_EPSILON = 0.000001
  private val TIMELINE_PROPERTIES =
    setOf(
      "time-pos",
      "duration",
      "playback-time",
      "playtime-remaining",
      "time-remaining",
      "percent-pos",
    )

  private enum class EndFileReason {
    EOF,
    STOP,
    QUIT,
    ERROR,
    REDIRECT,
    UNKNOWN,
  }

  private data class NetworkStreamRegistration(
    val proxy: NetworkStreamingProxy? = null,
    val hlsProxy: HlsStreamingProxy? = null,
    val xtreamProxy: XtreamStreamingProxy? = null,
    val icyProxy: IcyCompatibilityProxy? = null,
    val streamId: String,
  )

  private data class ResolvedPlayable(
    val uri: String,
    val registration: NetworkStreamRegistration? = null,
  )

  /**
   * Video decoding is intentionally disabled while Android has no render surface. Keep the track
   * id process-wide so Activity recreation (for example notification re-entry) cannot lose it.
   */
  private data class SuspendedVideoTrack(
    val id: Int,
    val generation: Long,
  )

  private val nativeLock = ReentrantLock(true)
  private val nativeEvents = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
    Thread(work, "QuantumMPV-playback-events").apply { isDaemon = true }
  }

  // Observer callbacks queued while the event worker holds nativeLock; they run after it is released.
  private val deferredObserverCalls = ThreadLocal<ArrayList<() -> Unit>?>()
  private val eventQueue =
    PlaybackEventQueue { work ->
      nativeEvents.execute {
        val deferred = ArrayList<() -> Unit>()
        deferredObserverCalls.set(deferred)
        try {
          nativeLock.withLock { work.run() }
        } finally {
          deferredObserverCalls.set(null)
        }
        // Observers do binder calls (audio focus) and UI work; holding the lock for them blocks main-thread reads.
        deferred.forEach { call -> call() }
      }
    }

  private fun dispatchNativeEvent(block: () -> Unit) {
    if (BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) {
      eventQueue.submit { runCatching(block).onFailure { Log.e(TAG, "Playback event failed", it) } }
    } else {
      block()
    }
  }

  /** Delivers to every observer, in event order, without holding nativeLock on the FongMi event worker. */
  private fun notifyObservers(call: (MPVLib.EventObserver) -> Unit) {
    val snapshot = observerSnapshot()
    val deferred = deferredObserverCalls.get()
    if (deferred == null) {
      snapshot.forEach { observer -> runCatching { call(observer) } }
      return
    }
    // A core destroyed after this event's state change must not reach observers either.
    val core = eventQueue.revision
    deferred.add { if (core == eventQueue.revision) snapshot.forEach { observer -> runCatching { call(observer) } } }
  }

  private val observers = CopyOnWriteArraySet<MPVLib.EventObserver>()
  private val _state = MutableStateFlow(PlaybackSessionState())
  private val _queue = MutableStateFlow(PlaybackQueueState())
  private val _videoZoom = MutableStateFlow(0f)
  private val _videoPanX = MutableStateFlow(0f)
  private val _videoPanY = MutableStateFlow(0f)
  private val streamSequence = AtomicLong()
  private val observedProperties = mutableSetOf<Pair<String, Int>>()
  private val seekAudioGuardHandler = Handler(Looper.getMainLooper())
  private val playbackTransitionAudioGuardHandler = Handler(Looper.getMainLooper())

  val state: StateFlow<PlaybackSessionState> = _state.asStateFlow()
  val queue: StateFlow<PlaybackQueueState> = _queue.asStateFlow()
  val videoZoom: StateFlow<Float> = _videoZoom.asStateFlow()
  val videoPanX: StateFlow<Float> = _videoPanX.asStateFlow()
  val videoPanY: StateFlow<Float> = _videoPanY.asStateFlow()

  fun setVideoTransformZoom(zoom: Float) {
    _videoZoom.value = zoom
  }

  fun setVideoTransformPan(
    x: Float,
    y: Float,
  ) {
    _videoPanX.value = x
    _videoPanY.value = y
  }

  @Volatile
  private var initialized = false

  @Volatile
  private var nativeCoreReady = false
  private val pendingInitCalls = NativeInitCallBuffer()
  private var applicationContext: Context? = null
  @Volatile
  private var desiredVideoOutput = "gpu"
  private var activeCoreConfigurationKey: String? = null
  private var activeUserScriptsKey: String? = null
  private var attachedSurfaceOwner: Any? = null
  private var attachedSurface: Surface? = null
  private var attachedVideoOutput: String? = null
  private var attachedOsdOwner: Any? = null
  private var appliedDolbyVisionOutput: String? = null
  private var appliedDolbyVisionProfile7: String? = null
  private val decoderPreferences by lazy { GlobalContext.get().get<DecoderPreferences>() }
  private val audioPreferences by lazy { GlobalContext.get().get<AudioPreferences>() }
  private val advancedPreferences by lazy { GlobalContext.get().get<AdvancedPreferences>() }
  private var activeNetworkStream: NetworkStreamRegistration? = null
  private val auxiliaryNetworkStreams = linkedMapOf<String, NetworkStreamRegistration>()
  private var suspendedVideoTrack: SuspendedVideoTrack? = null

  /** The decoder settings to put back when a renderer returns; set while the kept track decodes lightly. */
  private var detachedDecoderRestore: DetachedVideoDecoder.Saved? = null
  private var surfaceAttachmentToken = 0L
  private var deferredVideoSelectionGeneration: Long? = null
  private var pendingStopClearQueue = false
  private var supersededStopGeneration = 0L
  private val startGate = PlaybackStartGate()
  private var desiredPaused: Boolean
    get() = startGate.desiredPaused
    set(value) { startGate.desiredPaused = value }
  @Volatile
  private var loadedGeneration = 0L
  private var loadedPlaybackItem: PlaybackItem? = null
  private var loadedAudiobookDurationMs = 0L
  private var loadedAudiobookEnded = false
  private var speedBeforeAudiobook: Float? = null
  private var defaultUserAgent: String? = null
  private var defaultHttpHeaderFields: List<String> = emptyList()
  private val json by lazy { GlobalContext.get().get<Json>() }
  private var pendingPositionRestoreGeneration = 0L
  private var pendingPositionRestoreOverride: Pair<Long, PlaybackPositionRestoreOverride>? = null
  private var initialPositionGeneration = 0L
  private var seekAudioGuardToken = 0L
  private var seekAudioGuardPreviousMute: Boolean? = null
  private var playbackTransitionAudioGuardToken = 0L
  private var playbackTransitionAudioGuardPreviousMute: Boolean? = null
  private var playbackTransitionAudioGuardCanRestore = false

  // A fresh load stays paused inside mpv from FILE_LOADED until PLAYBACK_RESTART, so the transition
  // mute is lifted while nothing is audible instead of 180 ms into the file (mpvRx 96be9000).
  // Callers keep seeing the pause state they asked for. Read by the mpv event thread without the lock.
  private val playbackTransitionStartHold: Boolean get() = startGate.held

  // `edition` is a global mpv option, so a quality picked for one stream must not choose the next file's.
  private var editionSelected = false
  private val activeAmbientShaderPaths = linkedSetOf<String>()
  private var desiredAmbientScaleX = 1.0
  private var desiredAmbientScaleY = 1.0

  val isInitialized: Boolean
    get() = initialized

  /** The video output the running core uses, including one mpv.conf chose; null without a core. */
  val configuredVideoOutput: String?
    get() = desiredVideoOutput.takeIf { initialized }

  fun invalidateCoreConfiguration() {
    nativeLock.withLock { activeCoreConfigurationKey = null }
  }

  internal fun userScriptsNeedReload(currentKey: String): Boolean = nativeLock.withLock {
    initialized && activeUserScriptsKey != currentKey
  }

  fun reloadMpvConfig(configPath: String): Boolean =
    nativeLock.withLock {
      activeCoreConfigurationKey = null
      if (!initialized) return@withLock false
      runCatching {
        MPVLib.command("load-config-file", configPath)
        true
      }.onFailure { error ->
        Log.e(TAG, "Failed to reload mpv.conf", error)
      }.getOrDefault(false)
    }

  // Seeding and re-observing read mpv itself; a cached value could belong to a destroyed core.
  val propInt = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_INT64, ::readPropertyInt)
  val propLong = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_INT64) { property -> readPropertyInt(property)?.toLong() }
  val propBoolean = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_FLAG, ::readPropertyBoolean)
  val propDouble = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_DOUBLE, ::readPropertyDouble)
  val propFloat = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_DOUBLE, ::readPropertyFloat)
  val propString = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_STRING, ::readPropertyString)

  /**
   * Main-thread reads of an observed property return the value mpv last reported instead of
   * waiting on nativeLock behind a native open, seek or stop (mpvRx a63ed8da). Other threads, and
   * properties nobody observes, still read mpv. A property the app just wrote is read from mpv for a moment.
   */
  private fun <T> cachedOnMain(
    cache: PlaybackProperty<T>,
    property: String,
  ): T? =
    // initialized is set only after the new core re-observed every property, so no value from a
    // previous core can be returned while postInitOptions runs.
    if (initialized && nativeCoreReady && Looper.myLooper() === Looper.getMainLooper() && !writtenRecently(property)) {
      cache.cachedValue(property)
    } else {
      null
    }

  // When the app last wrote each property. mpv reports only changed values and its report can race the
  // write, so for a short window after a write main-thread reads go to mpv: read-modify-write callers
  // (volume boost, speed, subtitle position) see their own write.
  private val recentWrites = ConcurrentHashMap<String, Long>()

  private fun writtenRecently(property: String): Boolean {
    val writtenAt = recentWrites[property] ?: return false
    if (SystemClock.elapsedRealtime() - writtenAt < WRITE_READBACK_WINDOW_MS) return true
    recentWrites.remove(property, writtenAt)
    return false
  }
  val propNode = PlaybackProperty(MPVLib.MpvFormat.MPV_FORMAT_NODE, ::getPropertyNode)

  /** Returns true when this call created the core, false when it was already alive. */
  fun initialize(
    context: Context,
    configDir: String,
    cacheDir: String,
    coreConfigurationKey: String,
    initOptions: () -> Unit,
    postInitOptions: () -> Unit,
    observeProperties: () -> Unit,
    userScriptsKey: String? = null,
  ): Result<Boolean> =
    runCatching {
      nativeLock.withLock {
        if (initialized && activeCoreConfigurationKey == coreConfigurationKey) {
          return@withLock false
        }
        if (initialized) {
          Log.i(TAG, "Playback core configuration changed; recreating the libmpv core")
          destroyLocked()
        }

        applicationContext = context.applicationContext
        nativeCoreReady = false
        pendingInitCalls.clear()
        observedProperties.clear()
        suspendedVideoTrack = null
        detachedDecoderRestore = null
        deferredVideoSelectionGeneration = null
        pendingStopClearQueue = false
        supersededStopGeneration = 0L
        desiredPaused = true
        loadedGeneration = 0L
        defaultUserAgent = null
        defaultHttpHeaderFields = emptyList()
        pendingPositionRestoreGeneration = 0L
        pendingPositionRestoreOverride = null
        initialPositionGeneration = 0L
        clearSeekAudioGuardLocked(restoreMute = false)
        clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
        resetAmbientShaderTrackingLocked()
        updateState { it.copy(phase = PlaybackPhase.INITIALIZING, error = null) }
        try {
          MPVLib.create(context.applicationContext)
          MPVLib.setOptionString("config", "yes")
          MPVLib.setOptionString("config-dir", configDir)
          MPVLib.setOptionString("gpu-shader-cache-dir", cacheDir)
          MPVLib.setOptionString("icc-cache-dir", cacheDir)
          // Keep app defaults before initialization. libmpv then parses the native mpv.conf once
          // during init, preserving its profiles, includes and quoting without runtime replay.
          initOptions()
          MPVLib.init()
          // Runtime properties do not exist between MPVLib.create() and MPVLib.init(). Option
          // writes stay available in that window; runtime writes and commands queued during
          // initOptions flush in order now, after init and before any media is loaded.
          nativeCoreReady = true
          if (pendingInitCalls.dropped > 0) {
            Log.w(TAG, "Dropped ${pendingInitCalls.dropped} deferred native calls from initialization")
          }
          pendingInitCalls.flush { call ->
            runCatching { applyNativeCall(call) }
              .onFailure { error -> Log.w(TAG, "Deferred native call failed after initialization", error) }
          }
          // Preserve the effective default after mpv.conf has been parsed. Per-media request
          // headers may temporarily override it, but must not leak into the next item.
          defaultUserAgent = MPVLib.getPropertyString("user-agent")
          defaultHttpHeaderFields =
            runCatching {
              MPVLib.getPropertyNode("http-header-fields")?.toObject<List<String>>(json).orEmpty()
            }.onFailure { error ->
              Log.w(TAG, "Failed to read default HTTP headers from native MPV property", error)
            }.getOrDefault(emptyList())
          postInitOptions()
          MPVLib.getPropertyString("vo")
            ?.takeIf { it.isNotBlank() && it != "null" }
            ?.let { desiredVideoOutput = it }
          MPVLib.setPropertyString("vo", "null")
          MPVLib.setOptionString("force-window", "no")
          MPVLib.setOptionString("idle", "yes")
          MPVLib.addObserver(this)
          MPVLib.addLogObserver(this)
          reobserveTrackedProperties()
          observeProperties()
          initialized = true
          activeCoreConfigurationKey = coreConfigurationKey
          activeUserScriptsKey = userScriptsKey
          updateState { it.copy(phase = PlaybackPhase.IDLE, paused = true, error = null) }
          true
        } catch (error: Throwable) {
          runCatching { MPVLib.removeObserver(this) }
    runCatching { MPVLib.removeLogObserver(this) }
          runCatching { MPVLib.destroy() }
          pendingInitCalls.clear()
          initialized = false
          nativeCoreReady = false
          activeCoreConfigurationKey = null
          activeUserScriptsKey = null
          suspendedVideoTrack = null
          detachedDecoderRestore = null
          deferredVideoSelectionGeneration = null
          pendingStopClearQueue = false
          supersededStopGeneration = 0L
          desiredPaused = true
          loadedGeneration = 0L
          defaultUserAgent = null
          defaultHttpHeaderFields = emptyList()
          pendingPositionRestoreGeneration = 0L
          pendingPositionRestoreOverride = null
          initialPositionGeneration = 0L
          clearSeekAudioGuardLocked(restoreMute = false)
          clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
          resetAmbientShaderTrackingLocked()
          updateState {
            it.copy(
              phase = PlaybackPhase.ERROR,
              error = error.message ?: error.javaClass.simpleName,
            )
          }
          throw error
        }
      }
    }

  fun bindSurface(
    surface: Surface,
    width: Int? = null,
    height: Int? = null,
    owner: Any,
    ownerIsActive: () -> Boolean = { true },
    /** Only the player's own SurfaceView can show MediaCodec's direct output. */
    hostsDirectOutput: Boolean = false,
  ): Boolean =
    withCore(default = false) {
      if (!ownerIsActive() || !surface.isValid) return@withCore false

      // Surface ownership is a renderer concern only. Full player, mini player, PiP and Activity
      // recreation all hand the same live media session between Android Surfaces. Never change
      // `vid` during that handoff or mpv can discard cached packets and refetch normal HTTP data.
      val videoOutput = MediaCodecEmbed.outputFor(desiredVideoOutput, hostsDirectOutput)
      val sameSurface = attachedSurface === surface && attachedVideoOutput == videoOutput
      val replaced =
        !sameSurface && SurfaceSwitch.canReplace(
          buildSupported = BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS,
          attached = _state.value.surfaceAttached,
          previousOutput = attachedVideoOutput,
          nextOutput = videoOutput,
        ) && SurfaceSwitch.replace(surface)
      ++surfaceAttachmentToken
      if (!sameSurface && !replaced) {
        if (_state.value.surfaceAttached) detachRendererSurfaceLocked()
        MPVLib.attachSurface(surface)
      }
      // Before vo: mediacodec_embed cannot start without its hardware decoder.
      restoreAttachedVideoDecoderLocked()
      width?.takeIf { it > 0 }?.let { resolvedWidth ->
        height?.takeIf { it > 0 }?.let { resolvedHeight ->
          MPVLib.setPropertyString("android-surface-size", "${resolvedWidth}x$resolvedHeight")
        }
      }
      if (!sameSurface && !replaced) {
        MPVLib.setOptionString("force-window", "yes")
        MPVLib.setPropertyString("vo", videoOutput)
      }
      attachedSurfaceOwner = owner
      attachedSurface = surface
      attachedVideoOutput = videoOutput
      updateState { it.copy(surfaceAttached = true) }
      restoreSuspendedVideoTrackLocked()
      if (deferredVideoSelectionGeneration == _state.value.generation) {
        MPVLib.setPropertyString("vid", "auto")
        deferredVideoSelectionGeneration = null
      }
      true
    }

  fun resizeSurface(
    width: Int,
    height: Int,
    owner: Any,
  ): Boolean =
    withCore(default = false) {
      if (width <= 0 || height <= 0 || attachedSurfaceOwner !== owner || !_state.value.surfaceAttached) {
        return@withCore false
      }
      MPVLib.setPropertyString("android-surface-size", "${width}x$height")
      if (_state.value.paused) schedulePausedRedrawLocked(owner)
      true
    }

  /**
   * EGL can finish a resize after the paused frame was already redrawn at the old size, leaving it
   * scaled or cropped (mini player, rotation, PiP). Redraw once the window settles (mpvRx 69dd8b7b).
   */
  private fun schedulePausedRedrawLocked(owner: Any) {
    val token = surfaceAttachmentToken
    teardownScope.launch {
      delay(PAUSED_RESIZE_REDRAW_DELAY_MS)
      nativeLock.withLock {
        if (initialized && nativeCoreReady && token == surfaceAttachmentToken && attachedSurfaceOwner === owner &&
          _state.value.surfaceAttached && _state.value.paused
        ) {
          // An empty OSD overlay change makes a paused VO redraw its frame without seeking.
          runCatching { MPVLib.command("osd-overlay", "2147483647", "ass-events", "") }
        }
      }
    }
  }

  /**
   * Attaches the transparent overlay that carries subtitles and OSD (FongMi build). Dolby Vision tracks then go
   * straight to MediaCodec on the video Surface; mpv keeps every other track on the GPU.
   */
  fun bindOsdSurface(
    surface: Surface,
    width: Int,
    height: Int,
    owner: Any,
  ): Boolean =
    withCore(default = false) {
      if (!DolbyVisionDirect.isBuildSupported || !surface.isValid || width <= 0 || height <= 0) {
        return@withCore false
      }
      if (attachedOsdOwner != null) detachOsdSurfaceLocked()
      runCatching {
        DolbyVisionDirect.attachOsdSurface(surface)
        MPVLib.setPropertyString("android-osd-surface-size", "${width}x$height")
        attachedOsdOwner = owner
        setDolbyVisionOutputLocked("direct")
      }.onFailure { error ->
        Log.e(TAG, "Could not attach the subtitle overlay Surface", error)
        detachOsdSurfaceLocked()
      }.isSuccess
    }

  fun resizeOsdSurface(
    width: Int,
    height: Int,
    owner: Any,
  ): Boolean =
    withCore(default = false) {
      if (attachedOsdOwner !== owner || width <= 0 || height <= 0) return@withCore false
      MPVLib.setPropertyString("android-osd-surface-size", "${width}x$height")
      true
    }

  fun isOsdSurfaceAttachedTo(owner: Any): Boolean = nativeLock.withLock { attachedOsdOwner === owner }

  fun unbindOsdSurface(owner: Any): Boolean =
    withCore(default = false) {
      if (attachedOsdOwner !== owner) return@withCore false
      detachOsdSurfaceLocked()
      true
    }

  private fun detachOsdSurfaceLocked() {
    // Move a direct Dolby Vision track back to the GPU output before its overlay disappears.
    runCatching { setDolbyVisionOutputLocked("configured") }
    runCatching { DolbyVisionDirect.detachOsdSurface() }
      .onFailure { error -> Log.w(TAG, "Could not detach the subtitle overlay Surface", error) }
    attachedOsdOwner = null
  }

  /** FongMi-only runtime options. The next decoder open picks up the changed import/P7 policy. */
  internal fun applyFongMiPlaybackOptions() {
    if (!BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) return
    withCore(Unit) {
      if (!MpvConfigOverridePolicy.isOwnedByMpvConf("android-vulkan-aimagereader-backend")) {
        MPVLib.setPropertyString("android-vulkan-aimagereader-backend", decoderPreferences.vulkanFrameImport.get().mpvValue)
      }
      setDolbyVisionOutputLocked(appliedDolbyVisionOutput ?: "configured")
    }
  }

  private fun setDolbyVisionOutputLocked(output: String) {
    val profile7 = decoderPreferences.doviProfile7.get().mpvValueFor(directOutput = output == "direct")
    if (appliedDolbyVisionOutput == output && appliedDolbyVisionProfile7 == profile7) return
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("android-dolby-vision-output")) {
      MPVLib.setPropertyString("android-dolby-vision-output", output)
    }
    // Automatic retains QuantumMPV's conversion to 8.1 for direct output; explicit choices win.
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("demuxer-dovi-profile7")) {
      MPVLib.setPropertyString("demuxer-dovi-profile7", profile7)
    }
    appliedDolbyVisionOutput = output
    appliedDolbyVisionProfile7 = profile7
  }

  fun unbindSurface(owner: Any, teardown: Boolean = false): Boolean =
    withCore(default = false) {
      if (attachedSurfaceOwner !== owner || !_state.value.surfaceAttached) return@withCore false
      // A Surface transition is a renderer event, not a media event. Deselecting `vid` here
      // makes mpv drop cached packets and can leave a loading video permanently at vid=no.
      detachRendererSurfaceLocked(teardown)
      if (!teardown) scheduleDetachedVideoDecoderLocked()
      true
    }

  /**
   * With no renderer the kept video track still decodes every frame for nothing. Once the Surface
   * has stayed gone for a moment (a mini player, PiP or rotation hands it over sooner), decode only
   * keyframes in software, so the cache and the track survive cheaply (mpvRx 0571a576).
   */
  private fun scheduleDetachedVideoDecoderLocked() {
    val token = surfaceAttachmentToken
    // Off the main thread: the visible screen must not wait here behind a network open.
    teardownScope.launch {
      delay(DETACHED_DECODER_DELAY_MS)
      nativeLock.withLock {
        if (!initialized || !nativeCoreReady || token != surfaceAttachmentToken || _state.value.surfaceAttached) {
          return@withLock
        }
        if (keepsVideoTrackDetachedLocked()) useDetachedVideoDecoderLocked()
      }
    }
  }

  private fun keepsVideoTrackDetachedLocked(): Boolean {
    val current = _state.value
    if (loadedGeneration != current.generation || current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
      return false
    }
    val selected = runCatching { MPVLib.getPropertyString("vid")?.toIntOrNull() }.getOrNull()
    return selected != null && selected > 0
  }

  private fun useDetachedVideoDecoderLocked() {
    if (detachedDecoderRestore != null) return
    detachedDecoderRestore =
      DetachedVideoDecoder.switch(
        owned = MpvConfigOverridePolicy::isOwnedByMpvConf,
        read = MPVLib::getPropertyString,
        write = MPVLib::setPropertyString,
      )
  }

  private fun restoreAttachedVideoDecoderLocked() {
    val saved = detachedDecoderRestore ?: return
    detachedDecoderRestore = null
    if (!DetachedVideoDecoder.restore(saved, MPVLib::setPropertyString)) {
      Log.w(TAG, "Could not restore every video decoder option after Surface reattachment")
    }
  }

  /**
   * Detaches only Android's renderer resources. Surface transitions are not media lifecycle events:
   * they must not change video-track selection or disturb the live demuxer/cache.
   */
  private fun detachRendererSurfaceLocked(teardown: Boolean = false) {
    // At terminal exit FongMi can drop just the swapchain with wid=0; vo=null would destroy
    // the entire GPU device on Android's Surface callback. Stop retires it on the worker instead.
    if (!teardown || !BuildConfig.MPV_SUPPORTS_FONGMI_EXTENSIONS) {
      runCatching { MPVLib.setPropertyString("vo", "null") }
      runCatching { MPVLib.setOptionString("force-window", "no") }
    }
    runCatching { MPVLib.detachSurface() }
    attachedSurfaceOwner = null
    attachedSurface = null
    attachedVideoOutput = null
    updateState { it.copy(surfaceAttached = false) }
  }

  fun setVideoOutput(videoOutput: String) {
    desiredVideoOutput = videoOutput
    withCore(Unit, allowInitializing = true) {
      MPVLib.setOptionString("vo", if (_state.value.surfaceAttached) videoOutput else "null")
    }
  }

  fun markBackground() {
    updateState { current ->
      if (current.phase == PlaybackPhase.READY) current.copy(phase = PlaybackPhase.BACKGROUND) else current
    }
  }

  fun markForeground() {
    withCore(Unit) {
      updateState { current ->
        if (current.phase == PlaybackPhase.BACKGROUND) current.copy(phase = PlaybackPhase.READY) else current
      }
      restoreSuspendedVideoTrackLocked()
    }
  }

  private val teardownScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
  @Volatile private var pendingAsyncStop: kotlinx.coroutines.Job? = null

  /**
   * Terminal Activity exit must not wait for MediaCodec/demuxer teardown. A later load joins this
   * request before proceeding, and a changed generation cannot be stopped by the old Activity.
   */
  @Synchronized
  fun stopAsync(clearQueue: Boolean = true) {
    val expectedGeneration = _state.value.generation
    val expectedCore = eventQueue.revision
    val expectedQueue = _queue.value
    if (!initialized) return
    val job = teardownScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
      nativeLock.withLock {
        if (initialized && eventQueue.revision == expectedCore && _state.value.generation == expectedGeneration) {
          // replaceQueue may have accepted a launch before this worker reached the lock.
          stop(clearQueue = clearQueue && _queue.value === expectedQueue)
        }
      }
    }
    pendingAsyncStop = job
    job.start()
  }

  /**
   * Stops [expectedGeneration] only if it is still current and no Surface took it back, checked
   * atomically, so a service torn down late cannot stop playback a screen just reattached.
   */
  internal fun stopIfDetached(
    expectedGeneration: Long,
    ownerIsActive: () -> Boolean,
    beforeStop: () -> Unit,
  ): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (!initialized || current.generation != expectedGeneration || current.surfaceAttached || !ownerIsActive()) {
        return@withLock false
      }
      beforeStop()
      stop(clearQueue = false)
      true
    }

  /** Stop playback while keeping the app-scoped core ready for a later screen attachment. */
  fun stop(clearQueue: Boolean = true) {
    withCore(Unit) {
      AudiobookPlayback.capture()
      loadedPlaybackItem = null
      AudiobookPlayback.clearTimer()
      val previousPhase = _state.value.phase
      if (previousPhase == PlaybackPhase.STOPPING) {
        pendingStopClearQueue = pendingStopClearQueue || clearQueue
        return@withCore
      }

      val nextGeneration = _state.value.generation + 1L
      supersededStopGeneration = 0L
      suspendedVideoTrack = null
      deferredVideoSelectionGeneration = null
      desiredPaused = true
      loadedGeneration = 0L
      pendingPositionRestoreGeneration = 0L
      pendingPositionRestoreOverride = null
      initialPositionGeneration = 0L

      // Ambient shaders contain dimensions and scale baked for one video. Never leave them attached
      // to the process-wide core after playback ends, even if the Activity/ViewModel that created
      // them has already gone away.
      clearAmbientShadersLocked(resetDesired = true)

      // Stop/quit must silence the native audio output before its decoder/output queues are torn
      // down. Restoring a seek guard's mute state before stop previously let a short buffered tail
      // escape after the Activity had already disappeared.
      beginPlaybackTransitionAudioGuardLocked(canRestore = false)
      clearSeekAudioGuardLocked(restoreMute = false)
      runCatching { MPVLib.setPropertyBoolean("pause", true) }
      pendingStopClearQueue = clearQueue
      updateState {
        it.copy(
          phase = PlaybackPhase.STOPPING,
          generation = nextGeneration,
          activeGeneration = nextGeneration,
          paused = true,
          error = null,
        )
      }
      propBoolean.emit("pause", true)
      clearTimelinePropertiesLocked()
      PlaybackPerformanceTrace.mark("MPV_STOP_SENT", "generation=$nextGeneration")

      if (previousPhase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
        finalizeStopLocked()
      } else {
        runCatching { MPVLib.command("stop") }
          .onFailure { error ->
            Log.e(TAG, "Failed to stop libmpv playback", error)
            finalizeStopLocked()
          }
      }
    }
  }

  /**
   * Resolves the stop/load race for an incoming media request.
   *
   * A genuine session stop still enters [PlaybackPhase.STOPPING] and waits for libmpv to finish.
   * When a newer direct/local request arrives before that END_FILE, however, there is no app-owned
   * proxy lifetime that requires the Activity to wait for the event round-trip. In that case the
   * new generation may supersede the stop and enqueue `loadfile replace` immediately. App-owned
   * network/HLS/sidecar registrations deliberately retain the conservative wait until their
   * lifetime can be transferred with equivalent guarantees.
   */
  suspend fun awaitStopCompletion(timeoutMillis: Long = 3_000L): Boolean {
    pendingAsyncStop?.let { pending ->
      if (withTimeoutOrNull(timeoutMillis) { pending.join(); true } != true) return false
    }
    if (_state.value.phase != PlaybackPhase.STOPPING) return true
    if (trySupersedeStopForReplacement()) return true

    val startedAt = android.os.SystemClock.elapsedRealtime()
    PlaybackPerformanceTrace.mark("WAIT_FOR_STOP_START")
    val completed =
      withTimeoutOrNull(timeoutMillis) {
        state.first { it.phase != PlaybackPhase.STOPPING }
      } != null
    PlaybackPerformanceTrace.mark(
      "WAIT_FOR_STOP_END",
      "durationMs=${android.os.SystemClock.elapsedRealtime() - startedAt},completed=$completed",
    )
    return completed
  }

  private fun trySupersedeStopForReplacement(): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (current.phase != PlaybackPhase.STOPPING) return@withLock true
      if (!initialized || activeNetworkStream != null || auxiliaryNetworkStreams.isNotEmpty()) {
        return@withLock false
      }

      pendingStopClearQueue = false
      supersededStopGeneration = current.generation
      updateState {
        it.copy(
          phase = PlaybackPhase.IDLE,
          activeGeneration = 0L,
          paused = true,
          error = null,
        )
      }
      PlaybackPerformanceTrace.mark("WAIT_FOR_STOP_SUPERSEDED", "generation=${current.generation}")
      true
    }

  private fun finalizeStopLocked() {
    if (pendingStopClearQueue) _queue.value = PlaybackQueueState()
    pendingStopClearQueue = false
    supersededStopGeneration = 0L
    releaseActiveNetworkStreamLocked()
    releaseAuxiliaryNetworkStreamsLocked()
    updateState {
      it.copy(
        phase = PlaybackPhase.IDLE,
        activeGeneration = 0L,
        paused = true,
        currentItem = _queue.value.currentItem,
        error = null,
      )
    }
    propBoolean.emit("pause", true)
    clearTimelinePropertiesLocked()
  }

  /**
    * Destroys a core that must not be reused, including process shutdown and an unrecoverable
    * initialization reset. Normal Activity launches reuse the process-wide core.
   */
  fun destroy() {
    nativeLock.withLock {
      if (!initialized) return
      destroyLocked()
    }
  }

  /**
   * Destroys the core only if it is still completely idle, checked under the same lock that every
   * load takes. A load that starts between the caller's own idleness check and this call wins.
   */
  fun destroyIfIdle(): Boolean =
    nativeLock.withLock {
      val state = _state.value
      val idle =
        initialized &&
          state.phase == PlaybackPhase.IDLE &&
          state.currentItem == null &&
          !state.surfaceAttached &&
          attachedSurfaceOwner == null
      if (idle) destroyLocked()
      idle
    }

  /**
   * Silence the audio output immediately without pausing/stopping playback or altering the
   * playback position.
   *
   * The deferred [onDestroy]/[cleanupMPV] teardown ([stop]) already mutes via the playback
   * transition audio guard, but it only runs after the Android Activity is actually destroyed —
   * leaving a window where the native audio buffer keeps playing after the user closes the player.
   * Calling this the instant the user initiates a close mutes the output synchronously so no
   * buffered tail escapes. It does not change `time-pos`, so the resume position captured in
   * `onDestroy` stays accurate. The guard armed here is never restored on this teardown path
   * ([stop] does not schedule a restore, and SHUTDOWN clears it with `restoreMute = false`),
   * so the output remains muted through destruction.
   */
  fun muteForTeardown() {
    PlaybackPerformanceTrace.mark("CLOSE_AUDIO_SILENCE")
    withCore(Unit) { beginPlaybackTransitionAudioGuardLocked(canRestore = false) }
  }

  private fun destroyLocked() {
    recentWrites.clear()
    eventQueue.invalidate()
    AudiobookPlayback.capture()
    loadedPlaybackItem = null
    speedBeforeAudiobook = null
    AudiobookPlayback.clearTimer()
    updateState { it.copy(phase = PlaybackPhase.STOPPING) }
    desiredPaused = true
    loadedGeneration = 0L
    defaultUserAgent = null
    defaultHttpHeaderFields = emptyList()
    pendingPositionRestoreGeneration = 0L
    pendingPositionRestoreOverride = null
    initialPositionGeneration = 0L
    suspendedVideoTrack = null
    detachedDecoderRestore = null
    deferredVideoSelectionGeneration = null
    pendingStopClearQueue = false
    supersededStopGeneration = 0L
    clearSeekAudioGuardLocked(restoreMute = false)
    clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
    runCatching { MPVLib.setPropertyBoolean("mute", true) }
    runCatching { MPVLib.setPropertyBoolean("pause", true) }
    runCatching { MPVLib.setPropertyString("vo", "null") }
    runCatching { MPVLib.detachSurface() }
    if (attachedOsdOwner != null) runCatching { DolbyVisionDirect.detachOsdSurface() }
    attachedSurfaceOwner = null
    attachedSurface = null
    attachedVideoOutput = null
    attachedOsdOwner = null
    appliedDolbyVisionOutput = null
    runCatching { MPVLib.removeObserver(this) }
    runCatching { MPVLib.removeLogObserver(this) }
    runCatching { MPVLib.destroy() }
      .onFailure { error -> Log.e(TAG, "Failed to destroy libmpv", error) }
    releaseActiveNetworkStreamLocked()
    releaseAuxiliaryNetworkStreamsLocked()
    observers.clear()
    observedProperties.clear()
    resetAmbientShaderTrackingLocked()
    _videoZoom.value = 0f
    _videoPanX.value = 0f
    _videoPanY.value = 0f
    initialized = false
    nativeCoreReady = false
    eventQueue.invalidate()
    activeCoreConfigurationKey = null
    activeUserScriptsKey = null
    clearTimelinePropertiesLocked()
    updateState { PlaybackSessionState(phase = PlaybackPhase.UNINITIALIZED) }
  }

  fun replaceQueue(
    items: List<PlaybackItem>,
    currentIndex: Int,
    isExplicitQueue: Boolean = false,
    isM3u: Boolean = false,
  ) {
    nativeLock.withLock {
      if (items.isNotEmpty() && _state.value.phase == PlaybackPhase.STOPPING) {
        // A newly accepted launch supersedes the old Activity's pending clear-queue request.
        pendingStopClearQueue = false
      }
      _queue.value = PlaybackQueueReducer.replace(_queue.value, items, currentIndex, isExplicitQueue, isM3u)
      if (_queue.value.currentItem?.audiobook != null) {
        _queue.value = PlaybackQueueReducer.setRepeatMode(PlaybackQueueReducer.setShuffleEnabled(_queue.value, false), RepeatMode.OFF)
      }
      updateState { it.copy(currentItem = _queue.value.currentItem) }
    }
  }

  fun clearQueue() {
    replaceQueue(emptyList(), -1)
  }

  fun moveQueueItem(
    from: Int,
    to: Int,
  ): Boolean =
    nativeLock.withLock {
      if (_queue.value.items.any { it.audiobook != null }) return@withLock false
      val next = PlaybackQueueReducer.move(_queue.value, from, to) ?: return@withLock false
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  /** Counts "Play next" and "Add to queue", so a folder scan started earlier does not replace what the user queued. */
  @Volatile var userQueueEdits = 0
    private set

  /** For next/previous controls. Autoplay uses [hasNext], which also follows a queue built only for it. */
  fun canSkipNext(): Boolean = !queue.value.isAutoplayOnly && hasNext()

  fun canSkipPrevious(): Boolean = !queue.value.isAutoplayOnly && hasPrevious()

  fun insertQueueItemsNext(items: List<PlaybackItem>): Boolean =
    nativeLock.withLock {
      if (_queue.value.items.any { it.audiobook != null } || items.any { it.audiobook != null }) return@withLock false
      val next = PlaybackQueueReducer.insertNext(_queue.value, items) ?: return@withLock false
      userQueueEdits++
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun appendQueueItems(items: List<PlaybackItem>): Boolean =
    nativeLock.withLock {
      if (_queue.value.items.any { it.audiobook != null } || items.any { it.audiobook != null }) return@withLock false
      val next = PlaybackQueueReducer.append(_queue.value, items) ?: return@withLock false
      userQueueEdits++
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      true
    }

  fun selectQueueItem(index: Int): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.select(_queue.value, index) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  fun setRepeatMode(repeatMode: RepeatMode) {
    nativeLock.withLock {
      _queue.value = PlaybackQueueReducer.setRepeatMode(_queue.value, if (_queue.value.currentItem?.audiobook != null) RepeatMode.OFF else repeatMode)
    }
  }

  fun setShuffleEnabled(enabled: Boolean) {
    nativeLock.withLock {
      _queue.value = PlaybackQueueReducer.setShuffleEnabled(_queue.value, enabled && _queue.value.currentItem?.audiobook == null)
    }
  }

  // The queue is an immutable StateFlow value; the main thread must not wait on a native open for it (mpvRx 24ff86b5).
  fun hasNext(): Boolean = PlaybackQueueReducer.hasNext(_queue.value)

  fun hasPrevious(): Boolean = PlaybackQueueReducer.hasPrevious(_queue.value)

  fun selectNext(): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.next(_queue.value) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  fun selectPrevious(): PlaybackItem? =
    nativeLock.withLock {
      val next = PlaybackQueueReducer.previous(_queue.value) ?: return@withLock null
      _queue.value = next
      updateState { it.copy(currentItem = next.currentItem) }
      next.currentItem
    }

  internal fun seekAudiobookTrack(bookId: Long, trackId: Long, positionMs: Long, expectedGeneration: Long, resumePlayback: Boolean = false): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (current.generation != expectedGeneration || current.currentItem?.audiobook?.bookId != bookId ||
        current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)
      ) return@withLock false
      val index = _queue.value.items.indexOfFirst { it.audiobook == AudiobookPlaybackInfo(bookId, trackId) }
      if (index < 0) return@withLock false
      val paused =
        !resumePlayback &&
          (if (playbackTransitionStartHold) desiredPaused else MPVLib.getPropertyBoolean("pause") ?: current.paused)
      val item = selectQueueItem(index) ?: return@withLock false
      if (load(item, initialPositionSeconds = positionMs.coerceAtLeast(0) / 1000.0) < 0) return@withLock false
      setPropertyBoolean("pause", paused)
      true
    }

  fun playQueueItem(index: Int): PlaybackItem? =
    nativeLock.withLock {
      // Unresolved torrent episodes need the player screen's streaming engine; loading the raw
      // magnet/torrent source into mpv would fail and desync the queue.
      if (_queue.value.items.getOrNull(index)?.requiresTorrentResolution() == true) return@withLock null
      val item = selectQueueItem(index) ?: return@withLock null
      load(item)
      item
    }

  fun playNext(): PlaybackItem? =
    nativeLock.withLock {
      if (PlaybackQueueReducer.peekNext(_queue.value)?.requiresTorrentResolution() == true) return@withLock null
      val item = selectNext() ?: return@withLock null
      load(item)
      item
    }

  fun playPrevious(): PlaybackItem? =
    nativeLock.withLock {
      if (PlaybackQueueReducer.peekPrevious(_queue.value)?.requiresTorrentResolution() == true) return@withLock null
      val item = selectPrevious() ?: return@withLock null
      load(item)
      item
    }

  fun load(
    item: PlaybackItem,
    restoreSavedPosition: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    initialPositionSeconds: Double? = null,
    flattenEditions: Boolean = false,
    commit: ((() -> Long) -> Long)? = null,
  ): Long {
    val preparationStartedAt = android.os.SystemClock.elapsedRealtime()
    PlaybackPerformanceTrace.mark("MEDIA_PREPARATION_START")
    val resolved =
      try {
        resolvePlayableUri(item)
      } finally {
        PlaybackPerformanceTrace.mark(
          "MEDIA_PREPARATION_END",
          "durationMs=${android.os.SystemClock.elapsedRealtime() - preparationStartedAt}",
        )
      }
    return try {
      var previous: NetworkStreamRegistration? = null
      var previousAuxiliary = emptyList<NetworkStreamRegistration>()
      val performCommit = {
        nativeLock.withLock {
          val generation =
            load(
              playableUri = resolved.uri,
              item = item,
              restoreSavedPosition = restoreSavedPosition,
              positionRestoreOverride = positionRestoreOverride,
              initialPositionSeconds = initialPositionSeconds,
              flattenEditions = flattenEditions,
            )
          if (generation >= 0L) {
            previous = activeNetworkStream
            activeNetworkStream = resolved.registration
            previousAuxiliary = auxiliaryNetworkStreams.values.toList()
            auxiliaryNetworkStreams.clear()
          }
          generation
        }
      }
      val generation = commit?.invoke(performCommit) ?: performCommit()
      if (generation < 0L) {
        resolved.registration?.let(::releaseNetworkStream)
        generation
      } else {
        val previousRegistration = previous
        if (previousRegistration != null && previousRegistration != resolved.registration) {
          releaseNetworkStream(previousRegistration)
        }
        previousAuxiliary.forEach(::releaseNetworkStream)
        generation
      }
    } catch (error: Throwable) {
      resolved.registration?.let(::releaseNetworkStream)
      throw error
    }
  }

  private fun load(
    playableUri: String,
    item: PlaybackItem? = null,
    restoreSavedPosition: Boolean = false,
    positionRestoreOverride: PlaybackPositionRestoreOverride? = null,
    initialPositionSeconds: Double? = null,
    flattenEditions: Boolean = false,
  ): Long =
    withCore(default = -1L) {
      if (_state.value.phase == PlaybackPhase.STOPPING) return@withCore -1L
      AudiobookPlayback.capture()
      loadedPlaybackItem = null
      val resolvedItem = item ?: PlaybackItem.fromUri(playableUri)
      if (resolvedItem.audiobook != null) AudiobookPlayback.ensureStarted()
      if (resolvedItem.audiobook == null && speedBeforeAudiobook != null) {
        if (!MpvConfigOverridePolicy.isOwnedByMpvConf("speed")) MPVLib.setPropertyDouble("speed", speedBeforeAudiobook!!.toDouble())
        speedBeforeAudiobook = null
      }
      val videoSelection = resolvedItem.videoSelection()
      // Select video during demuxer initialization even when the Surface is not attached yet.
      // `vo=null` keeps rendering safe while allowing mpv to probe and buffer the stream.
      val selectVideoForNewFile = videoSelection == PlaybackVideoSelection.IMMEDIATE

      // An OUTPUT Ambient shader bakes the previous video's aspect ratio into its GLSL. Because the
      // libmpv core outlives PlayerActivity, a late/cancelled Ambient job can otherwise poison the
      // next file even when the UI preference is OFF. Start every replacement load from a clean,
      // identity-scaled shader state; an enabled Ambient mode will re-append after FILE_LOADED.
      clearAmbientShadersLocked(resetDesired = true)

      // A saved video-track id belongs to the outgoing file only. Never carry it into a new load.
      suspendedVideoTrack = null
      desiredPaused = positionRestoreOverride?.paused ?: false
      clearSeekAudioGuardLocked(restoreMute = true)

      // Keep replacement/startup audio muted until mpv has restarted cleanly. FILE_LOADED can be
      // followed by saved-position and audio-track restoration; without this guard tiny fragments
      // from the pre-restore timeline can reach AudioTrack and sound like a glitch/warble.
      beginPlaybackTransitionAudioGuardLocked(canRestore = true)

      val generation = _state.value.generation + 1L
      val initialPosition = initialPositionSeconds?.takeIf { it.isFinite() && it > 0.0 }
      pendingPositionRestoreGeneration =
        generation.takeIf {
          positionRestoreOverride != null || (restoreSavedPosition && !resolvedItem.isDefinitelyAudioOnly())
        } ?: 0L
      pendingPositionRestoreOverride = positionRestoreOverride?.let { generation to it }
      initialPositionGeneration = generation.takeIf { initialPosition != null } ?: 0L
      val holdForPositionRestore = pendingPositionRestoreGeneration == generation
      deferredVideoSelectionGeneration = null
      updateState {
        it.copy(
          phase = PlaybackPhase.LOADING,
          generation = generation,
          paused = holdForPositionRestore || desiredPaused,
          currentItem = resolvedItem,
          error = null,
          youtubeAuthenticationRequired = false,
        )
      }
      clearTimelinePropertiesLocked()
      val userAgent = effectiveRequestUserAgent(resolvedItem)
      val headerFields = PlaybackHttpHeaders.toMpvHeaderFields(effectiveRequestHeaders(resolvedItem))
      // Generated request fallbacks (such as Referer/User-Agent) must not make an otherwise
      // headerless item discard the post-mpv.conf defaults. Explicit item headers retain their
      // existing override behavior; defaults are restored/merged for generated-only or local items.
      MPVLib.setPropertyString("user-agent", userAgent.orEmpty())
      MPVLib.setPropertyString("http-header-fields", headerFields)
      MPVLib.setPropertyString("force-media-title", "")
      if (editionSelected) {
        editionSelected = false
        if (!MpvConfigOverridePolicy.isOwnedByMpvConf("edition")) MPVLib.setPropertyString("edition", "auto")
      }

      if (!_state.value.surfaceAttached) {
        MPVLib.setPropertyString("vo", "null")
        MPVLib.setOptionString("force-window", "no")
      }

      // Disable the outgoing track only once this replacement request owns the native lock. Doing
      // it during asynchronous URI preparation can blank playback even when that work is cancelled.
      MPVLib.setPropertyString("vid", "no")

      val loadOptions =
        buildList {
          add("pause=yes")
          add(if (selectVideoForNewFile) "vid=auto" else "vid=no")
          initialPosition?.let { add("start=$it") }
          if (flattenEditions && !MpvConfigOverridePolicy.isOwnedByMpvConf("flatten-editions")) {
            add("flatten-editions=yes")
          }
        }.joinToString(",")
      PlaybackPerformanceTrace.mark("LOADFILE_SENT", "generation=$generation")
      MPVLib.command("loadfile", playableUri, "replace", "-1", loadOptions)
      propBoolean.emit("pause", holdForPositionRestore || desiredPaused)
      generation
    }

  /** Publishes a terminal UI state when a load never produces a native completion event. */
  fun reportLoadTimeout(
    expectedGeneration: Long,
    message: String,
  ): Boolean =
    nativeLock.withLock {
      val current = _state.value
      if (!initialized || current.generation != expectedGeneration ||
        current.phase !in setOf(PlaybackPhase.LOADING, PlaybackPhase.ERROR)
      ) {
        return@withLock false
      }
      desiredPaused = true
      updateState { it.copy(phase = PlaybackPhase.ERROR, paused = true, error = message) }
      propBoolean.emit("pause", true)
      clearTimelinePropertiesLocked()
      true
    }

  fun isCurrentGeneration(generation: Long): Boolean = generation > 0L && _state.value.generation == generation

  /** True once mpv reported FILE_LOADED for [generation] (it may still be restoring its position). */
  fun isLoadedGeneration(generation: Long): Boolean = generation > 0L && loadedGeneration == generation

  fun isPositionRestorePending(generation: Long): Boolean =
    nativeLock.withLock {
      generation > 0L && pendingPositionRestoreGeneration == generation
    }

  fun positionRestoreOverride(generation: Long): PlaybackPositionRestoreOverride? =
    nativeLock.withLock {
      pendingPositionRestoreOverride?.takeIf { it.first == generation }?.second
    }

  fun wasInitialPositionApplied(generation: Long): Boolean =
    nativeLock.withLock {
      generation > 0L && initialPositionGeneration == generation
    }

  fun completePositionRestore(generation: Long) {
    nativeLock.withLock {
      if (pendingPositionRestoreGeneration != generation) return@withLock
      pendingPositionRestoreGeneration = 0L
      if (pendingPositionRestoreOverride?.first == generation) pendingPositionRestoreOverride = null
      if (initialPositionGeneration == generation) initialPositionGeneration = 0L
      val current = _state.value
      if (current.generation != generation || loadedGeneration != generation || current.phase != PlaybackPhase.LOADING) {
        return@withLock
      }

      applyStartPauseLocked(desiredPaused)
      updateState {
        it.copy(
          phase = if (it.phase == PlaybackPhase.BACKGROUND) PlaybackPhase.BACKGROUND else PlaybackPhase.READY,
          paused = desiredPaused,
          error = null,
        )
      }
      // A Surface can come back while the saved position is still restoring. Its ready callback
      // cannot restore a suspended video track during LOADING; retry now (mpvRx ef3f8f9e).
      restoreSuspendedVideoTrackLocked()
      publishTimelinePropertiesLocked()
      propBoolean.emit("pause", desiredPaused)
    }
  }

  fun addObserver(observer: MPVLib.EventObserver) {
    observers += observer
  }

  fun removeObserver(observer: MPVLib.EventObserver) {
    observers -= observer
  }

  fun command(vararg command: String) {
    if (MpvConfigOverridePolicy.shouldSuppress(command)) return
    withCore(Unit) {
      if (command.firstOrNull() == "seek") {
        loadedAudiobookEnded = false
        beginSeekAudioGuardLocked()
      }
      if (handleAmbientShaderCommandLocked(command)) return@withCore
      runtimeWriteLocked(NativeInitCallBuffer.Call.Command(command.toList())) { MPVLib.command(*command) }
    }
  }

  /** Executes a media-specific command only while its load generation is still current. */
  fun commandForGeneration(
    expectedGeneration: Long,
    vararg command: String,
  ): Boolean = commandForGenerationIf(expectedGeneration, { true }, *command)

  /** [commandForGeneration] that also drops the command when [isCurrent], checked under the native lock, is false. */
  fun commandForGenerationIf(
    expectedGeneration: Long,
    isCurrent: () -> Boolean,
    vararg command: String,
  ): Boolean =
    nativeLock.withLock {
      if (!initialized || _state.value.generation != expectedGeneration || !isCurrent()) return@withLock false
      if (MpvConfigOverridePolicy.shouldSuppress(command)) return@withLock true
      if (command.firstOrNull() == "seek") {
        loadedAudiobookEnded = false
        beginSeekAudioGuardLocked()
      }
      if (!handleAmbientShaderCommandLocked(command)) {
        runtimeWriteLocked(NativeInitCallBuffer.Call.Command(command.toList())) { MPVLib.command(*command) }
      }
      true
    }

  /**
   * Adds [path] to load [expectedGeneration] as an audio track that is present but not selected,
   * unless [isSameFile] recognises one of the external audio tracks mpv already has. Returns false
   * when that load is no longer the current one.
   */
  internal fun addExternalAudioForGeneration(
    expectedGeneration: Long,
    path: String,
    title: String?,
    isSameFile: (String) -> Boolean,
  ): Boolean =
    withReadyCore(false) {
      val current = _state.value
      if (expectedGeneration <= 0L || current.generation != expectedGeneration ||
        loadedGeneration != expectedGeneration || current.phase == PlaybackPhase.STOPPING
      ) {
        return@withReadyCore false
      }
      for (index in 0 until (MPVLib.getPropertyInt("track-list/count") ?: 0)) {
        if (MPVLib.getPropertyString("track-list/$index/type") != "audio") continue
        val existing = MPVLib.getPropertyString("track-list/$index/external-filename") ?: continue
        if (isSameFile(existing)) return@withReadyCore true
      }
      if (title == null) MPVLib.command("audio-add", path, "auto") else MPVLib.command("audio-add", path, "auto", title)
      true
    }

  fun commandNode(vararg command: String): MPVNode? =
    withCore(null) {
      // Keep command callers on the same pause-intent path as media buttons, including audiobook
      // callbacks, loading, and the start hold. Unknown mpv expressions still go to mpv unchanged.
      if (command.size == 3 && command[0] == "set" && command[1] == "pause" && command[2] in setOf("yes", "no")) {
        setPropertyBoolean("pause", command[2] == "yes")
        return@withCore null
      }
      MPVLib.commandNode(*command)
    }

  fun observeProperty(
    property: String,
    format: Int,
  ) {
    withCore(Unit, allowInitializing = true) {
      if (observedProperties.add(property to format)) MPVLib.observeProperty(property, format)
    }
  }

  fun setOptionString(
    name: String,
    value: String,
  ): Int {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(name)) return 0
    return withCore(-1, allowInitializing = true) {
      // mpv_set_option_string is a pre-init API and is not reliable for runtime updates.
      // After MPVLib.init(), write the corresponding runtime property instead.
      if (nativeCoreReady) {
        MPVLib.setPropertyString(name, value)
        0
      } else {
        MPVLib.setOptionString(name, value)
      }
    }
  }

  /**
   * Applies an app-owned integration prerequisite even when a broad mpv.conf ownership group is
   * selected. Use this only for infrastructure required to connect a bundled component to libmpv,
   * never for a user-facing playback preference.
   */
  fun setIntegrationOptionString(
    name: String,
    value: String,
  ): Int = withCore(-1, allowInitializing = true) { MPVLib.setOptionString(name, value) }

  fun getPropertyInt(property: String): Int? = cachedOnMain(propInt, property) ?: readPropertyInt(property)

  private fun readPropertyInt(property: String): Int? = withReadyCore(null) { MPVLib.getPropertyInt(property) }

  fun setPropertyInt(
    property: String,
    value: Int,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    recentWrites[property] = SystemClock.elapsedRealtime()
    withCore(Unit) {
      runtimeWriteLocked(NativeInitCallBuffer.Call.IntProperty(property, value)) { MPVLib.setPropertyInt(property, value) }
      if (property == "vid" && value > 0) {
        suspendedVideoTrack = null
        deferredVideoSelectionGeneration = null
      }
    }
  }

  /** Switches the HLS variant or MPEG-TS program of the loaded stream; see [editionQualityTracks]. */
  internal fun selectEdition(expectedGeneration: Long, editionIndex: Int) {
    nativeLock.withLock {
      val current = _state.value
      if (!initialized || current.generation != expectedGeneration || loadedGeneration != expectedGeneration ||
        current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) ||
        MpvConfigOverridePolicy.isOwnedByMpvConf("edition")
      ) return@withLock
      // For variants and programs mpv switches the tracks in place; it does not reload the file.
      MPVLib.setPropertyInt("edition", editionIndex)
      editionSelected = true
    }
  }

  fun getPropertyDouble(property: String): Double? = cachedOnMain(propDouble, property) ?: readPropertyDouble(property)

  private fun readPropertyDouble(property: String): Double? = withReadyCore(null) { MPVLib.getPropertyDouble(property) }

  fun setPropertyDouble(
    property: String,
    value: Double,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    recentWrites[property] = SystemClock.elapsedRealtime()
    withCore(Unit) {
      val write: () -> Unit = { MPVLib.setPropertyDouble(property, value) }
      when (property) {
        "video-scale-x" -> {
          desiredAmbientScaleX = value
          runtimeWriteLocked(NativeInitCallBuffer.Call.DoubleProperty(property, value), write)
        }
        "video-scale-y" -> {
          desiredAmbientScaleY = value
          runtimeWriteLocked(NativeInitCallBuffer.Call.DoubleProperty(property, value), write)
        }
        else -> runtimeWriteLocked(NativeInitCallBuffer.Call.DoubleProperty(property, value), write)
      }
    }
  }

  fun getPropertyFloat(property: String): Float? = cachedOnMain(propFloat, property) ?: readPropertyFloat(property)

  private fun readPropertyFloat(property: String): Float? = withReadyCore(null) { MPVLib.getPropertyFloat(property) }

  fun setPropertyFloat(
    property: String,
    value: Float,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    recentWrites[property] = SystemClock.elapsedRealtime()
    withCore(Unit) {
      runtimeWriteLocked(NativeInitCallBuffer.Call.FloatProperty(property, value)) { MPVLib.setPropertyFloat(property, value) }
    }
  }

  fun getPropertyBoolean(property: String): Boolean? {
    // During the start hold mpv is paused on purpose; callers must see the requested state.
    if (property == "pause" && playbackTransitionStartHold) return desiredPaused.takeIf { nativeCoreReady }
    return cachedOnMain(propBoolean, property) ?: readPropertyBoolean(property)
  }

  private fun readPropertyBoolean(property: String): Boolean? =
    withReadyCore(null) {
      if (property == "pause" && playbackTransitionStartHold) desiredPaused else MPVLib.getPropertyBoolean(property)
    }

  internal fun audiobookProgress(reachedEnd: Boolean = false): AudiobookProgress? = withCore(null) {
    val book = loadedPlaybackItem?.audiobook ?: return@withCore null
    val current = _state.value
    if (loadedGeneration != current.generation || current.phase == PlaybackPhase.STOPPING) return@withCore null
    if (!reachedEnd && current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return@withCore null
    if (reachedEnd) loadedAudiobookEnded = true
    val position = if (reachedEnd) loadedAudiobookDurationMs else {
      val seconds = MPVLib.getPropertyDouble("time-pos")?.takeIf { it.isFinite() } ?: return@withCore null
      (seconds * 1000).toLong().coerceAtLeast(0)
    }
    AudiobookProgress(book, position, loadedAudiobookEnded || MPVLib.getPropertyBoolean("eof-reached") == true,
      android.os.SystemClock.elapsedRealtimeNanos())
  }

  internal fun bookmarkSnapshot(): Pair<PlaybackItem, Long>? = withReadyCore(null) {
    val state = _state.value
    val item = loadedPlaybackItem ?: return@withReadyCore null
    if (state.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND) || loadedGeneration != state.generation ||
      state.currentItem?.stableId != item.stableId || state.currentItem?.audiobook != item.audiobook ||
      MPVLib.getPropertyBoolean("seekable") == false
    ) return@withReadyCore null
    val position = MPVLib.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0 } ?: return@withReadyCore null
    item to (position * 1000).toLong()
  }

  internal fun applyAudiobookSpeed(generation: Long, speed: Float) = withCore(Unit) {
    if (_state.value.generation != generation || _state.value.currentItem?.audiobook == null || MpvConfigOverridePolicy.isOwnedByMpvConf("speed")) {
      return@withCore
    }
    if (speedBeforeAudiobook == null) speedBeforeAudiobook = MPVLib.getPropertyDouble("speed")?.toFloat() ?: 1f
    MPVLib.setPropertyDouble("speed", speed.coerceIn(0.1f, 4f).toDouble())
  }

  fun setPropertyBoolean(
    property: String,
    value: Boolean,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    recentWrites[property] = SystemClock.elapsedRealtime()
    withCore(Unit) {
      if (property == "pause") {
        AudiobookPlayback.onPauseRequested(value)
        // Loading may include an asynchronous saved-position restore. Record intent before writing.
        startGate.request(value, loading = _state.value.phase == PlaybackPhase.LOADING)?.let { paused ->
          runtimeWriteLocked(NativeInitCallBuffer.Call.BooleanProperty(property, paused)) {
            MPVLib.setPropertyBoolean(property, paused)
          }
        }
        updateState { it.copy(paused = value) }
        propBoolean.emit(property, value)
      } else if (
        property == "mute" &&
        (playbackTransitionAudioGuardPreviousMute != null || seekAudioGuardPreviousMute != null)
      ) {
        // A user mute/unmute action while either audio guard is active should update the value that
        // will be restored, but must not open a guard and leak seek/transition audio immediately.
        if (playbackTransitionAudioGuardPreviousMute != null) {
          playbackTransitionAudioGuardPreviousMute = value
        }
        if (seekAudioGuardPreviousMute != null) {
          seekAudioGuardPreviousMute = value
        }
        runtimeWriteLocked(NativeInitCallBuffer.Call.BooleanProperty("mute", true)) {
          MPVLib.setPropertyBoolean("mute", true)
        }
      } else {
        runtimeWriteLocked(NativeInitCallBuffer.Call.BooleanProperty(property, value)) {
          MPVLib.setPropertyBoolean(property, value)
        }
      }
    }
  }

  /** Atomically toggles pause so rapid UI/media-button taps cannot race separate reads and writes. */
  fun togglePause(): Boolean? =
    withCore(default = null) {
      val intentOnly = _state.value.phase == PlaybackPhase.LOADING || playbackTransitionStartHold
      val currentPaused = if (intentOnly) desiredPaused else MPVLib.getPropertyBoolean("pause") ?: desiredPaused
      val nextPaused = !currentPaused
      AudiobookPlayback.onPauseRequested(nextPaused)
      startGate.request(nextPaused, loading = _state.value.phase == PlaybackPhase.LOADING)?.let { paused ->
        MPVLib.setPropertyBoolean("pause", paused)
      }
      updateState { it.copy(paused = nextPaused) }
      propBoolean.emit("pause", nextPaused)
      nextPaused
    }

  fun getPropertyString(property: String): String? = cachedOnMain(propString, property) ?: readPropertyString(property)

  private fun readPropertyString(property: String): String? = withReadyCore(null) { MPVLib.getPropertyString(property) }

  fun getPropertyNode(property: String): MPVNode? = withReadyCore(null) { MPVLib.getPropertyNode(property) }

  fun setPropertyString(
    property: String,
    value: String,
  ) {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf(property)) return
    recentWrites[property] = SystemClock.elapsedRealtime()
    withCore(Unit) {
      val detachedDecoder = detachedDecoderRestore
      if (property == DetachedVideoDecoder.HWDEC && detachedDecoder?.hwdec != null) {
        // The light decoder stays until a renderer returns; the choice applies then.
        detachedDecoderRestore = detachedDecoder.copy(hwdec = value)
        return@withCore
      }
      if (property == "vid") {
        if (value == "no" && _state.value.phase in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) {
          val activeVid = MPVLib.getPropertyString("vid")?.toIntOrNull() ?: -1
          if (activeVid > 0) {
            suspendedVideoTrack = SuspendedVideoTrack(activeVid, _state.value.generation)
          }
        } else if (value != "no") {
          suspendedVideoTrack = null
          deferredVideoSelectionGeneration = null
        }
      }

      // Some shader-stack managers replace the whole list instead of using change-list/remove.
      // If that replacement drops Ambient, restore the base video scale before the next frame.
      if (property == "glsl-shaders" && activeAmbientShaderPaths.isNotEmpty() && !value.contains(AMBIENT_SHADER_PREFIX)) {
        resetActiveAmbientScaleLocked()
        activeAmbientShaderPaths.clear()
      }
      // The player rewrites the whole audio filter chain; the session's widening filter rides along.
      val effectiveValue = if (property == "af") SpatialAudio.withFilter(value, spatialAudioAppliesLocked()) else value
      runtimeWriteLocked(NativeInitCallBuffer.Call.StringProperty(property, effectiveValue)) {
        MPVLib.setPropertyString(property, effectiveValue)
      }
    }
  }

  /**
   * Selects a statistics page (see [StatisticsPages]) and saves it. Safe to repeat: the overlay is
   * only toggled when this core's record says it is in the other state.
   */
  fun setStatisticsPage(page: Int) {
    advancedPreferences.enabledStatisticsPage.set(page)
    withReadyCore(Unit) {
      runCatching {
        StatisticsPages
          .commands(
            overlayPage = MPVLib.getPropertyString(StatisticsPages.OVERLAY_PAGE_PROPERTY)?.toIntOrNull() ?: 0,
            consoleOpen = MPVLib.getPropertyBoolean(StatisticsPages.CONSOLE_OPEN_PROPERTY) == true,
            page = page,
          ).forEach { command -> MPVLib.command(*command) }
        MPVLib.setPropertyString(StatisticsPages.OVERLAY_PAGE_PROPERTY, StatisticsPages.overlayPage(page).toString())
      }.onFailure { error -> Log.w(TAG, "Unable to select statistics page $page", error) }
    }
  }

  /** Puts a saved stats page back up on a core that does not show it yet. */
  fun restoreStatisticsPage() {
    advancedPreferences.enabledStatisticsPage.get().takeIf { it in StatisticsPages.overlayPages }?.let(::setStatisticsPage)
  }

  private fun spatialAudioAppliesLocked(): Boolean =
    nativeCoreReady &&
      SpatialAudio.applies(
        enabled = audioPreferences.spatialAudio.get(),
        channels = audioPreferences.audioChannels.get(),
        sourceChannelCount = MPVLib.getPropertyInt(SpatialAudio.CHANNEL_COUNT_PROPERTY),
        audioChannelsOption = MPVLib.getPropertyString("audio-channels"),
        audioFormats = listOf("audio-params/format", "audio-out-params/format").map(MPVLib::getPropertyString),
      )

  /** Adds or removes the stereo widening filter after the setting, the track or the file changed. */
  fun refreshSpatialAudio() {
    if (MpvConfigOverridePolicy.isOwnedByMpvConf("af")) return
    withReadyCore(Unit) {
      runCatching {
        val present = SpatialAudio.isIn(MPVLib.getPropertyString("af"))
        val wanted = spatialAudioAppliesLocked()
        if (wanted && !present) MPVLib.command("af", "add", SpatialAudio.FILTER)
        if (!wanted && present) MPVLib.command("af", "remove", "@${SpatialAudio.LABEL}")
      }.onFailure { error -> Log.w(TAG, "Unable to update spatial audio", error) }
    }
  }

  fun grabThumbnail(dimension: Int): Bitmap? = withCore(null) { MPVLib.grabThumbnail(dimension) }

  fun grabThumbnailFast(
    path: String,
    position: Double = 0.0,
    dimension: Int,
    useHwDec: Boolean = true,
  ): Bitmap? {
    // Fast thumbnails use their own native player. Holding nativeLock while they decode a
    // network/keyframe-heavy source blocks every command sent to the active player, including
    // seek, pause and surface updates. Only snapshot core availability under the lock.
    if (!nativeLock.withLock { initialized }) return null
    return MPVLib.grabThumbnailFast(path, position, dimension, useHwDec)
  }

  fun setThumbnailJavaVM(context: Context) {
    withCore(Unit) { MPVLib.setThumbnailJavaVM(context.applicationContext) }
  }

  /**
   * Registers a network sidecar (for example an external subtitle) under this media generation.
   * Sidecars are released automatically on the next load, stop, shutdown, or core destruction.
   */
  fun registerAuxiliaryNetworkStream(
    connectionId: Long,
    filePath: String,
    fileSize: Long = -1L,
    mimeType: String = "application/octet-stream",
    expectedGeneration: Long? = null,
  ): String? =
    nativeLock.withLock {
      if (!initialized || (expectedGeneration != null && _state.value.generation != expectedGeneration)) {
        return@withLock null
      }

      val proxy = NetworkStreamingProxy.getInstance()
      val streamId = "sidecar-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          connectionId = connectionId,
          filePath = filePath,
          fileSize = fileSize,
          mimeType = mimeType,
        )
      auxiliaryNetworkStreams[uri] = NetworkStreamRegistration(proxy = proxy, streamId = streamId)
      uri
    }

  fun unregisterAuxiliaryNetworkStream(uri: String) {
    val registration = nativeLock.withLock { auxiliaryNetworkStreams.remove(uri) }
    registration?.let(::releaseNetworkStream)
  }

  override fun eventProperty(property: String) = dispatchNativeEvent { handleProperty(property) }

  private fun handleProperty(property: String) {
    propBoolean.emit(property, null)
    propString.emit(property, null)
    propDouble.emit(property, null)
    propFloat.emit(property, null)
    propLong.emit(property, null)
    propInt.emit(property, null)
    propNode.emit(property, null)
    notifyObservers { it.eventProperty(property) }
  }

  override fun eventProperty(property: String, value: Long) = dispatchNativeEvent { handleProperty(property, value) }

  private fun handleProperty(
    property: String,
    value: Long,
  ) {
    if (shouldSuppressTimelineUpdate(property)) {
      propLong.emit(property, null)
      propInt.emit(property, null)
      return
    }
    propLong.emit(property, value)
    propInt.emit(property, value.toInt())
    if (property == SpatialAudio.CHANNEL_COUNT_PROPERTY) refreshSpatialAudio()
    notifyObservers { it.eventProperty(property, value) }
  }

  override fun eventProperty(property: String, value: Boolean) = dispatchNativeEvent { handleProperty(property, value) }

  private fun handleProperty(
    property: String,
    value: Boolean,
  ) {
    val effectiveValue =
      if (property == "pause" && (_state.value.phase == PlaybackPhase.LOADING || playbackTransitionStartHold)) {
        _state.value.paused
      } else {
        value
      }
    if (property == "pause") updateState { it.copy(paused = effectiveValue) }
    propBoolean.emit(property, effectiveValue)
    notifyObservers { it.eventProperty(property, effectiveValue) }
  }

  override fun eventProperty(property: String, value: String) = dispatchNativeEvent { handleProperty(property, value) }

  private fun handleProperty(
    property: String,
    value: String,
  ) {
    propString.emit(property, value)
    notifyObservers { it.eventProperty(property, value) }
  }

  override fun eventProperty(property: String, value: Double) = dispatchNativeEvent { handleProperty(property, value) }

  private fun handleProperty(
    property: String,
    value: Double,
  ) {
    if (shouldSuppressTimelineUpdate(property)) {
      propDouble.emit(property, null)
      propFloat.emit(property, null)
      return
    }
    propDouble.emit(property, value)
    propFloat.emit(property, value.toFloat())
    notifyObservers { it.eventProperty(property, value) }
  }

  override fun eventProperty(property: String, value: MPVNode) = dispatchNativeEvent { handleProperty(property, value) }

  private fun handleProperty(
    property: String,
    value: MPVNode,
  ) {
    propNode.emit(property, value)
    notifyObservers { it.eventProperty(property, value) }
  }

  override fun event(eventId: Int, data: MPVNode) = dispatchNativeEvent { handleEvent(eventId, data) }

  /** yt-dlp's sign-in refusal reaches mpv only as a log line; it marks the current YouTube load (mpvRx 0258efb7). */
  override fun logMessage(
    prefix: String,
    level: Int,
    text: String,
  ) {
    // Warn too: the wording, not the level, identifies the refusal, and a yt-dlp update may lower it.
    if (prefix != "ytdl_hook" || level > MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN || !YtdlpCookies.isAuthenticationError(text)) return
    val generation = _state.value.generation
    dispatchNativeEvent {
      updateState {
        val youtube = it.currentItem?.let { item -> sequenceOf(item.originalUri, item.playableUri).any(YtdlpCookies::isYouTubeSource) } == true
        if (it.generation == generation && youtube && it.phase in setOf(PlaybackPhase.LOADING, PlaybackPhase.ERROR)) {
          it.copy(youtubeAuthenticationRequired = true)
        } else {
          it
        }
      }
    }
  }

  private fun handleEvent(
    eventId: Int,
    data: MPVNode,
  ) {
    val shouldForward =
      nativeLock.withLock {
        when (eventId) {
          MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
            // loadfile 'replace' commands can coalesce inside one mpv dispatch batch, in which case
            // mpv only ever starts the newest target and emits a single START_FILE for it. Any
            // per-load FIFO desyncs permanently on that skip, so the started file is always
            // attributed to the latest requested generation.
            if (_state.value.phase != PlaybackPhase.STOPPING) {
              updateState { it.copy(phase = PlaybackPhase.LOADING, activeGeneration = it.generation) }
            }
            if (supersededStopGeneration != 0L && _state.value.generation > supersededStopGeneration) {
              // libmpv normally delivers the old STOP END_FILE before START_FILE for the replacement.
              // Once the new file has started, do not let this marker affect a later genuine stop.
              supersededStopGeneration = 0L
            }
            // The next file may not be stereo; its channel count puts the widening filter back.
            refreshSpatialAudio()
            true
          }
          MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
            val current = _state.value
            if (current.phase == PlaybackPhase.STOPPING) {
              runCatching { MPVLib.command("stop") }
              return@withLock true
            }
            supersededStopGeneration = 0L
            loadedGeneration = current.generation
            loadedPlaybackItem = current.currentItem
            loadedAudiobookEnded = false
            loadedAudiobookDurationMs = ((MPVLib.getPropertyDouble("duration") ?: 0.0) * 1000).toLong().coerceAtLeast(0)
            current.currentItem?.let { AudiobookPlayback.onFileLoaded(it, current.generation) }
            val restoringPosition = pendingPositionRestoreGeneration == current.generation
            val appliedPaused = restoringPosition || desiredPaused
            // Track/decoder replacement is now complete. Apply the latest user/service intent
            // once instead of allowing pause writes to race the load operation. Saved-position
            // loads stay paused until PlayerActivity finishes the database lookup and seek.
            applyStartPauseLocked(appliedPaused)
            // Surface ownership is the source of truth at this boundary. Activity observers can
            // detach during recreation, and deferred-generation bookkeeping only covers loads that
            // started without video. Repair a disabled selection before exposing READY so an
            // attached player cannot remain on a black frame with audio.
            if (current.surfaceAttached && current.currentItem?.isDefinitelyAudioOnly() != true) {
              val selectedVideoTrack = MPVLib.getPropertyString("vid")?.toIntOrNull()
              if (selectedVideoTrack == null || selectedVideoTrack <= 0) {
                MPVLib.setPropertyString("vid", "auto")
              }
              if (deferredVideoSelectionGeneration == current.generation) {
                deferredVideoSelectionGeneration = null
              }
            }
            updateState {
              it.copy(
                phase =
                  if (restoringPosition) {
                    PlaybackPhase.LOADING
                  } else if (it.phase == PlaybackPhase.BACKGROUND) {
                    PlaybackPhase.BACKGROUND
                  } else {
                    PlaybackPhase.READY
                  },
                activeGeneration = it.generation,
                paused = appliedPaused,
                error = null,
                youtubeAuthenticationRequired = false,
              )
            }
            propBoolean.emit("pause", appliedPaused)
            restoreSuspendedVideoTrackLocked()
            true
          }
          MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
            scheduleSeekAudioGuardRestoreLocked(SEEK_AUDIO_RESTORE_DELAY_MS)
            if (_state.value.phase != PlaybackPhase.STOPPING) {
              val pauseAfterHold = startGate.release(
                canStart = _state.value.phase == PlaybackPhase.READY || _state.value.phase == PlaybackPhase.BACKGROUND,
              )
              if (pauseAfterHold != null ||
                (playbackTransitionAudioGuardCanRestore && MPVLib.getPropertyBoolean("pause") == true)
              ) {
                // mpv is paused here, so no audio is flowing: unmute now, then start.
                clearPlaybackTransitionAudioGuardLocked(restoreMute = true)
                pauseAfterHold?.let { paused -> runCatching { MPVLib.setPropertyBoolean("pause", paused) } }
              } else {
                schedulePlaybackTransitionAudioGuardRestoreLocked(PLAYBACK_TRANSITION_AUDIO_RESTORE_DELAY_MS)
              }
            }
            true
          }
          MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
            val current = _state.value
            val reason = parseEndFileReason(data)
            if (
              supersededStopGeneration != 0L &&
              current.activeGeneration == 0L &&
              reason in setOf(EndFileReason.STOP, EndFileReason.QUIT)
            ) {
              PlaybackPerformanceTrace.mark(
                "SUPERSEDED_STOP_END_FILE",
                "generation=$supersededStopGeneration,reason=${reason.name}",
              )
              supersededStopGeneration = 0L
              return@withLock false
            }
            if (current.phase == PlaybackPhase.STOPPING) {
              if (reason == EndFileReason.REDIRECT) {
                runCatching { MPVLib.command("stop") }
              } else {
                finalizeStopLocked()
              }
              return@withLock true
            }
            if (current.activeGeneration == current.generation) {
              if (reason == EndFileReason.EOF) AudiobookPlayback.capture(reachedEnd = true)
              if (reason == EndFileReason.REDIRECT && loadedGeneration != current.generation) {
                // Redirects emit END_FILE before mpv starts the resolved target. Preserve LOADING;
                // the following START_FILE belongs to the same app-level generation.
                updateState { it.copy(activeGeneration = 0L) }
              } else {
                val failedBeforeReady = loadedGeneration != current.generation
                val isFailure =
                  reason == EndFileReason.ERROR ||
                    (failedBeforeReady && reason !in setOf(EndFileReason.STOP, EndFileReason.QUIT))
                val error =
                  if (isFailure) {
                    parseEndFileError(data)
                      ?: "Playback ended before the media became ready (${reason.name.lowercase()})"
                  } else {
                    null
                  }
                if (isFailure) {
                  Log.w(
                    TAG,
                    "Load generation ${current.generation} failed before FILE_LOADED: $error; " +
                      "event=${runCatching { data.toJson() }.getOrDefault("unavailable")}",
                  )
                }
                // The file is gone, so nothing is left to start.
                startGate.cancel()
                updateState {
                  it.copy(
                    phase = if (isFailure) PlaybackPhase.ERROR else PlaybackPhase.IDLE,
                    activeGeneration = 0L,
                    paused = true,
                    error = error,
                  )
                }
                propBoolean.emit("pause", true)
                clearTimelinePropertiesLocked()
              }
            }
            true
          }
          MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN -> {
            activeUserScriptsKey = null
            loadedPlaybackItem = null
            releaseActiveNetworkStream()
            releaseAuxiliaryNetworkStreams()
            suspendedVideoTrack = null
            detachedDecoderRestore = null
            deferredVideoSelectionGeneration = null
            desiredPaused = true
            loadedGeneration = 0L
            defaultUserAgent = null
            defaultHttpHeaderFields = emptyList()
            pendingPositionRestoreGeneration = 0L
            pendingPositionRestoreOverride = null
            initialPositionGeneration = 0L
            pendingStopClearQueue = false
            supersededStopGeneration = 0L
            clearSeekAudioGuardLocked(restoreMute = false)
            clearPlaybackTransitionAudioGuardLocked(restoreMute = false)
            resetAmbientShaderTrackingLocked()
            initialized = false
            nativeCoreReady = false
            clearTimelinePropertiesLocked()
            updateState { it.copy(phase = PlaybackPhase.UNINITIALIZED, surfaceAttached = false, paused = true) }
            true
          }
          else -> true
        }
      }

    if (shouldForward) {
      notifyObservers { it.event(eventId, data) }
    }
  }

  private fun shouldSuppressTimelineUpdate(property: String): Boolean =
    property in TIMELINE_PROPERTIES && _state.value.phase == PlaybackPhase.LOADING

  private fun clearTimelinePropertiesLocked() {
    TIMELINE_PROPERTIES.forEach { property ->
      propInt.emit(property, null)
      propLong.emit(property, null)
      propDouble.emit(property, null)
      propFloat.emit(property, null)
    }
  }

  private fun publishTimelinePropertiesLocked() {
    TIMELINE_PROPERTIES.forEach { property ->
      val value = MPVLib.getPropertyDouble(property)
      propInt.emit(property, value?.toInt())
      propLong.emit(property, value?.toLong())
      propDouble.emit(property, value)
      propFloat.emit(property, value?.toFloat())
      notifyObservers { observer ->
        if (value == null) observer.eventProperty(property) else observer.eventProperty(property, value)
      }
    }
  }

  private fun parseEndFileReason(data: MPVNode): EndFileReason {
    val reasonNode = data["reason"]
    return reasonNode?.asString()?.lowercase()?.let { reason ->
      when (reason) {
        "eof" -> EndFileReason.EOF
        "stop" -> EndFileReason.STOP
        "quit" -> EndFileReason.QUIT
        "error" -> EndFileReason.ERROR
        "redirect" -> EndFileReason.REDIRECT
        else -> EndFileReason.UNKNOWN
      }
    } ?: when (reasonNode?.asInt()?.toInt()) {
      0 -> EndFileReason.EOF
      2 -> EndFileReason.STOP
      3 -> EndFileReason.QUIT
      4 -> EndFileReason.ERROR
      5 -> EndFileReason.REDIRECT
      else -> EndFileReason.UNKNOWN
    }
  }

  /** Only a matching END_FILE reason=eof may drive repeat, queue advance, or close-after-end. */
  internal fun isNaturalEndFile(data: MPVNode): Boolean = parseEndFileReason(data) == EndFileReason.EOF

  private fun parseEndFileError(data: MPVNode): String? =
    sequenceOf(data["error"], data["file_error"])
      .mapNotNull { node -> node?.asString() ?: node?.asInt()?.toString() }
      .firstOrNull { value -> value.isNotBlank() && value != "0" }

  /**
   * Rapid keyframe/exact seeks can expose tiny decoded audio fragments between decoder flushes,
   * which sounds like echo/warble while scrubbing. Temporarily mute only the active seek window;
   * the user's original mute state is restored after mpv reports playback restart.
   */
  private fun beginSeekAudioGuardLocked() {
    if (_state.value.paused || _state.value.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return

    if (seekAudioGuardPreviousMute == null) {
      // While the transition guard is muting, mpv's mute is the guard, not the user's choice.
      val wasMuted = playbackTransitionAudioGuardPreviousMute ?: (MPVLib.getPropertyBoolean("mute") ?: false)
      seekAudioGuardPreviousMute = wasMuted
      if (!wasMuted) runCatching { MPVLib.setPropertyBoolean("mute", true) }
    }

    seekAudioGuardToken++
    scheduleSeekAudioGuardRestoreLocked(SEEK_AUDIO_FALLBACK_RESTORE_MS)
  }

  private fun scheduleSeekAudioGuardRestoreLocked(delayMs: Long) {
    if (seekAudioGuardPreviousMute == null) return
    val token = seekAudioGuardToken
    seekAudioGuardHandler.postDelayed(
      {
        nativeLock.withLock {
          if (!initialized || token != seekAudioGuardToken) return@withLock
          clearSeekAudioGuardLocked(restoreMute = true)
        }
      },
      delayMs,
    )
  }

  private fun clearSeekAudioGuardLocked(restoreMute: Boolean) {
    val previousMute = seekAudioGuardPreviousMute
    seekAudioGuardPreviousMute = null
    seekAudioGuardToken++
    if (restoreMute && initialized && previousMute != null) {
      runCatching { MPVLib.setPropertyBoolean("mute", previousMute) }
    }
  }

  /**
   * Mutes only decoder/output transitions. Unlike the seek guard this can span stop -> next load,
   * which guarantees that an Android AudioTrack cannot drain a stale tail after quit and that the
   * first audible samples of a new file are from its settled timeline/track state.
   */
  private fun beginPlaybackTransitionAudioGuardLocked(canRestore: Boolean) {
    if (playbackTransitionAudioGuardPreviousMute == null) {
      // Closing or replacing media can overlap the short seek guard. In that window mpv reports
      // mute=true even when the user was unmuted. Preserve the pre-seek value so a later load does
      // not restore the temporary guard mute and remain permanently silent.
      playbackTransitionAudioGuardPreviousMute =
        seekAudioGuardPreviousMute ?: (MPVLib.getPropertyBoolean("mute") ?: false)
    }
    runCatching { MPVLib.setPropertyBoolean("mute", true) }
    playbackTransitionAudioGuardCanRestore = canRestore
    startGate.cancel()
    playbackTransitionAudioGuardToken++
  }

  private fun schedulePlaybackTransitionAudioGuardRestoreLocked(delayMs: Long) {
    if (playbackTransitionAudioGuardPreviousMute == null || !playbackTransitionAudioGuardCanRestore) return
    val token = ++playbackTransitionAudioGuardToken
    playbackTransitionAudioGuardHandler.postDelayed(
      {
        nativeLock.withLock {
          if (!initialized || token != playbackTransitionAudioGuardToken) return@withLock
          clearPlaybackTransitionAudioGuardLocked(restoreMute = true)
        }
      },
      delayMs,
    )
  }

  private fun clearPlaybackTransitionAudioGuardLocked(restoreMute: Boolean) {
    val previousMute = playbackTransitionAudioGuardPreviousMute
    playbackTransitionAudioGuardPreviousMute = null
    playbackTransitionAudioGuardCanRestore = false
    startGate.cancel()
    playbackTransitionAudioGuardToken++
    if (restoreMute && initialized && previousMute != null) {
      runCatching { MPVLib.setPropertyBoolean("mute", previousMute) }
    }
  }

  /**
   * Starts a loaded file, or keeps mpv paused until PLAYBACK_RESTART when it would start under the
   * transition mute and lose its first moments. If that restart already happened the mute is gone
   * and playback starts at once.
   */
  private fun applyStartPauseLocked(paused: Boolean) {
    val nativePaused = startGate.start(paused, playbackTransitionAudioGuardCanRestore && playbackTransitionAudioGuardPreviousMute != null)
    MPVLib.setPropertyBoolean("pause", nativePaused)
    if (startGate.held) scheduleTransitionStartHoldFailsafeLocked()
  }

  /** PLAYBACK_RESTART normally ends the start hold within a frame or two; never wait on it forever. */
  private fun scheduleTransitionStartHoldFailsafeLocked() {
    val token = ++playbackTransitionAudioGuardToken
    playbackTransitionAudioGuardHandler.postDelayed(
      {
        nativeLock.withLock {
          if (!initialized || !playbackTransitionStartHold || token != playbackTransitionAudioGuardToken) {
            return@withLock
          }
          val pauseAfterHold = startGate.release(
            canStart = _state.value.phase == PlaybackPhase.READY || _state.value.phase == PlaybackPhase.BACKGROUND,
          )
          clearPlaybackTransitionAudioGuardLocked(restoreMute = true)
          pauseAfterHold?.let { paused -> runCatching { MPVLib.setPropertyBoolean("pause", paused) } }
        }
      },
      PLAYBACK_TRANSITION_START_HOLD_FAILSAFE_MS,
    )
  }

  private fun handleAmbientShaderCommandLocked(command: Array<out String>): Boolean {
    if (command.size < 3 || command[0] != "change-list" || command[1] != "glsl-shaders") return false

    val action = command[2]
    if (action == "clr") {
      if (activeAmbientShaderPaths.isNotEmpty()) resetActiveAmbientScaleLocked()
      activeAmbientShaderPaths.clear()
      MPVLib.command(*command)
      return true
    }

    val path = command.getOrNull(3) ?: return false
    val isAmbient = isAmbientShaderPath(path)

    if (action == "set" && !isAmbient && activeAmbientShaderPaths.isNotEmpty()) {
      resetActiveAmbientScaleLocked()
      activeAmbientShaderPaths.clear()
      MPVLib.command(*command)
      return true
    }
    if (!isAmbient) return false

    when (action) {
      "remove" -> {
        // Reset first so there is never a rendered frame with Ambient's expanded source quad but
        // without the remapping shader that restores the original picture in the centre.
        resetActiveAmbientScaleLocked()
        activeAmbientShaderPaths.remove(path)
        MPVLib.command(*command)
      }
      "append", "add", "pre", "set" -> {
        // A cancelled/debounced Ambient coroutine may finish its file write after Ambient was turned
        // off. Identity scale is the process-wide teardown state, so never let that late shader
        // resurrect itself. This is especially important for Flow because SCALE_X/Y are baked into
        // the GLSL and can crop the centre picture even after the real video scale was reset.
        if (ambientScaleIsIdentityLocked()) {
          activeAmbientShaderPaths.remove(path)
          resetActiveAmbientScaleLocked()
          Log.w(TAG, "Ignored stale Ambient shader install while scale is identity: $path")
          return true
        }

        // Install the shader first. Only then expose the staged scale values to the renderer.
        MPVLib.command(*command)
        if (action == "set") activeAmbientShaderPaths.clear()
        activeAmbientShaderPaths += path
        applyDesiredAmbientScaleLocked()
      }
      else -> return false
    }
    return true
  }

  private fun isAmbientShaderPath(path: String): Boolean {
    val fileName = path.substringAfterLast('/').substringAfterLast('\\')
    return fileName.startsWith(AMBIENT_SHADER_PREFIX) && fileName.endsWith(AMBIENT_SHADER_SUFFIX)
  }

  private fun ambientScaleIsIdentityLocked(): Boolean =
    kotlin.math.abs(desiredAmbientScaleX - 1.0) <= AMBIENT_SCALE_EPSILON &&
      kotlin.math.abs(desiredAmbientScaleY - 1.0) <= AMBIENT_SCALE_EPSILON

  private fun clearAmbientShadersLocked(resetDesired: Boolean) {
    // Reset the real video quad before removing OUTPUT remappers. This avoids exposing a single
    // expanded/cropped frame during teardown.
    resetActiveAmbientScaleLocked()

    val stalePaths = activeAmbientShaderPaths.toList()
    activeAmbientShaderPaths.clear()
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("glsl-shaders")) {
      stalePaths.forEach { path ->
        runCatching { MPVLib.command("change-list", "glsl-shaders", "remove", path) }
          .onFailure { error -> Log.w(TAG, "Failed to remove stale Ambient shader $path", error) }
      }
    }

    if (resetDesired) {
      desiredAmbientScaleX = 1.0
      desiredAmbientScaleY = 1.0
    }
  }

  private fun applyDesiredAmbientScaleLocked() {
    // Bypass the interceptor — we already hold the staged values and need them applied
    // to the renderer immediately after the ambient shader has been installed.
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-x")) {
      MPVLib.setPropertyDouble("video-scale-x", desiredAmbientScaleX)
    }
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-y")) {
      MPVLib.setPropertyDouble("video-scale-y", desiredAmbientScaleY)
    }
  }

  private fun resetActiveAmbientScaleLocked() {
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-x")) {
      runCatching { MPVLib.setPropertyDouble("video-scale-x", 1.0) }
    }
    if (!MpvConfigOverridePolicy.isOwnedByMpvConf("video-scale-y")) {
      runCatching { MPVLib.setPropertyDouble("video-scale-y", 1.0) }
    }
  }

  private fun resetAmbientShaderTrackingLocked() {
    activeAmbientShaderPaths.clear()
    desiredAmbientScaleX = 1.0
    desiredAmbientScaleY = 1.0
  }

  private fun restoreSuspendedVideoTrackLocked() {
    val suspended = suspendedVideoTrack ?: return
    val current = _state.value
    if (suspended.generation != current.generation) {
      suspendedVideoTrack = null
      return
    }
    if (!current.surfaceAttached || current.phase !in setOf(PlaybackPhase.READY, PlaybackPhase.BACKGROUND)) return

    runCatching { MPVLib.setPropertyInt("vid", suspended.id) }
      .onSuccess {
        suspendedVideoTrack = null
        Log.d(TAG, "Restored video track ${suspended.id} after Surface reattachment")
      }.onFailure { error ->
        Log.w(TAG, "Failed to restore video track ${suspended.id} after Surface reattachment", error)
      }
  }

  private fun effectiveRequestHeaders(item: PlaybackItem): Map<String, String> =
    PlaybackHttpHeaders.forPlaybackItem(
      itemHeaders = item.headers,
      callerSuppliedHeaders =
        if (hasCallerSuppliedNetworkHeaders(item)) item.callerSuppliedHeaders else emptyMap(),
      defaultHeaders = PlaybackHttpHeaders.fromMpvHeaderFields(defaultHttpHeaderFields),
    )

  private fun effectiveRequestUserAgent(item: PlaybackItem): String? =
    PlaybackHttpHeaders.effectiveUserAgent(
      itemHeaders = item.headers,
      // SHOUTcast serves its HTML page to a browser UA ("Mozilla"); a UA set in mpv.conf is kept (mpvRx 29a078f0).
      defaultUserAgent =
        Uri.parse(item.playableUri).let { uri ->
          val browserLike = defaultUserAgent.isNullOrBlank() || defaultUserAgent!!.contains("Mozilla", ignoreCase = true)
          if (browserLike && (HttpUtils.isDirectRadioUrl(uri) || HttpUtils.requiresIcyRelay(uri))) {
            HttpUtils.DIRECT_RADIO_USER_AGENT
          } else {
            defaultUserAgent
          }
        },
      defaultHeaders = PlaybackHttpHeaders.fromMpvHeaderFields(defaultHttpHeaderFields),
      hasCallerSuppliedHeaders = hasCallerSuppliedNetworkHeaders(item),
    )

  private fun hasCallerSuppliedNetworkHeaders(item: PlaybackItem): Boolean =
    item.callerSuppliedHeaders.isNotEmpty() &&
      sequenceOf(item.originalUri, item.playableUri)
        .any { value -> HttpUtils.isNetworkStream(Uri.parse(value)) }

  private fun resolvePlayableUri(item: PlaybackItem): ResolvedPlayable {
    val xtreamReference = XtreamPlaybackUri.parse(item.playableUri)
    if (xtreamReference != null) {
      val proxy = XtreamStreamingProxy.getInstance()
      val streamId = "xtream-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          reference = xtreamReference,
          headers = item.headers,
          mimeType = item.mimeType ?: "application/octet-stream",
        )
      return ResolvedPlayable(uri, NetworkStreamRegistration(xtreamProxy = proxy, streamId = streamId))
    }

    val reference =
      NetworkPlaybackUri.parse(item.playableUri)
        ?: item.networkSource?.let { source ->
          NetworkPlaybackUri.parse(NetworkPlaybackUri.create(source.connectionId, source.relativePath))
        }
    if (reference != null) {
      val proxy = NetworkStreamingProxy.getInstance()
      val streamId = "playback-${streamSequence.incrementAndGet()}"
      val uri =
        proxy.registerStream(
          streamId = streamId,
          connectionId = reference.connectionId,
          filePath = reference.path.value,
          mimeType = item.mimeType ?: "application/octet-stream",
        )
      return ResolvedPlayable(uri, NetworkStreamRegistration(proxy = proxy, streamId = streamId))
    }

    if (M3uPlaybackPolicy.shouldProxyHls(item.playableUri, item.mimeType)) {
      val hlsProxy = HlsStreamingProxy.getInstance()
      val streamId = "hls-${streamSequence.incrementAndGet()}"
      val headers = effectiveRequestHeaders(item)
      val userAgent = effectiveRequestUserAgent(item)
      val uri =
        hlsProxy.registerStream(
          streamId = streamId,
          sourceUrl = item.playableUri,
          headers = headers,
          userAgent = userAgent,
        )
      Log.d(TAG, "Routing HLS stream through HlsStreamingProxy: $uri")
      return ResolvedPlayable(uri, NetworkStreamRegistration(hlsProxy = hlsProxy, streamId = streamId))
    }

    // FFmpeg 9 refuses SHOUTcast v1's "ICY 200 OK" status line, so such radio mounts play through a
    // loopback relay that presents it as HTTP/1.0 (mpvRx 89bc3c59). The relay URL holds a token: never log it.
    if (HttpUtils.requiresIcyRelay(Uri.parse(item.playableUri))) {
      val streamId = "icy-${streamSequence.incrementAndGet()}"
      IcyCompatibilityProxy.register(streamId, item.playableUri)?.let { uri ->
        return ResolvedPlayable(uri, NetworkStreamRegistration(icyProxy = IcyCompatibilityProxy, streamId = streamId))
      }
    }

    // fd:// descriptors are single-use: mpv consumes and closes them on their first load. Replays
    // of queue items or persisted sessions must re-open a fresh descriptor from the content URI.
    if (item.playableUri.startsWith("fd://") && item.originalUri.startsWith("content://")) {
      val context = applicationContext ?: error("Application context is unavailable for content URI playback")
      val refreshedUri =
        Uri.parse(item.originalUri).openContentFd(context)
          ?: error("Unable to reopen content URI for playback")
      return ResolvedPlayable(refreshedUri)
    }

    if (!item.playableUri.startsWith("content://")) return ResolvedPlayable(item.playableUri)
    val context = applicationContext ?: return ResolvedPlayable(item.playableUri)
    return ResolvedPlayable(Uri.parse(item.playableUri).openContentFd(context) ?: item.playableUri)
  }

  private fun releaseActiveNetworkStream() {
    val registration = nativeLock.withLock { activeNetworkStream.also { activeNetworkStream = null } }
    registration?.let(::releaseNetworkStream)
  }

  private fun releaseActiveNetworkStreamLocked() {
    val registration = activeNetworkStream
    activeNetworkStream = null
    registration?.let(::releaseNetworkStream)
  }

  private fun releaseAuxiliaryNetworkStreams() {
    val registrations =
      nativeLock.withLock {
        auxiliaryNetworkStreams.values.toList().also { auxiliaryNetworkStreams.clear() }
      }
    registrations.forEach(::releaseNetworkStream)
  }

  private fun releaseAuxiliaryNetworkStreamsLocked() {
    val registrations = auxiliaryNetworkStreams.values.toList()
    auxiliaryNetworkStreams.clear()
    registrations.forEach(::releaseNetworkStream)
  }

  private fun releaseNetworkStream(registration: NetworkStreamRegistration) {
    runCatching {
      registration.proxy?.unregisterStream(registration.streamId)
      registration.hlsProxy?.unregisterStream(registration.streamId)
      registration.xtreamProxy?.unregisterStream(registration.streamId)
      registration.icyProxy?.unregister(registration.streamId)
    }.onFailure { error -> Log.w(TAG, "Failed to release network stream", error) }
  }

  private fun observerSnapshot(): List<MPVLib.EventObserver> = observers.toList()

  /** Re-register property flows when a previously destroyed native core is recreated. */
  private fun reobserveTrackedProperties() {
    propBoolean.reobserve()
    propString.reobserve()
    propDouble.reobserve()
    propFloat.reobserve()
    propLong.reobserve()
    propInt.reobserve()
    propNode.reobserve()
  }

  private fun applyNativeCall(call: NativeInitCallBuffer.Call) {
    when (call) {
      is NativeInitCallBuffer.Call.Command -> MPVLib.command(*call.args.toTypedArray())
      is NativeInitCallBuffer.Call.StringProperty -> MPVLib.setPropertyString(call.name, call.value)
      is NativeInitCallBuffer.Call.IntProperty -> MPVLib.setPropertyInt(call.name, call.value)
      is NativeInitCallBuffer.Call.DoubleProperty -> MPVLib.setPropertyDouble(call.name, call.value)
      is NativeInitCallBuffer.Call.FloatProperty -> MPVLib.setPropertyFloat(call.name, call.value)
      is NativeInitCallBuffer.Call.BooleanProperty -> MPVLib.setPropertyBoolean(call.name, call.value)
    }
  }

  /** Runtime writes wait until MPVLib.init() completes; pre-init options still go out directly. */
  private inline fun runtimeWriteLocked(call: NativeInitCallBuffer.Call, write: () -> Unit) {
    if (nativeCoreReady) write() else pendingInitCalls.enqueue(call)
  }

  private inline fun <T> withCore(
    default: T,
    allowInitializing: Boolean = false,
    block: () -> T,
  ): T =
    nativeLock.withLock {
      if (!initialized && !(allowInitializing && _state.value.phase == PlaybackPhase.INITIALIZING)) {
        return@withLock default
      }
      block()
    }

  private inline fun <T> withReadyCore(
    default: T,
    block: () -> T,
  ): T =
    nativeLock.withLock {
      if (!nativeCoreReady) return@withLock default
      block()
    }

  private inline fun updateState(transform: (PlaybackSessionState) -> PlaybackSessionState) {
    _state.update(transform)
  }
}
