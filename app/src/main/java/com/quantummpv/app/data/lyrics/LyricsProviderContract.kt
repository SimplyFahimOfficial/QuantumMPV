/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.quantummpv.app.data.lyrics

import java.util.Locale

/** Result a single lyrics provider can report to the picker. */
sealed interface ProviderOutcome {
  data class LyricsFound(val providerId: String, val synced: Boolean) : ProviderOutcome

  data object Empty : ProviderOutcome

  data class Error(val retryable: Boolean, val message: String) : ProviderOutcome
}

enum class ProviderAvailability {
  /** Permitted public interface already used by the app. */
  Available,

  /** Named in the audit; requires credentials or an authorized interface not available here. */
  NamedBlocker,
}

/**
 * Explicit opt-in catalog for lyrics providers. Only providers whose interface is permitted and
 * implemented in this build default to enabled; the rest remain visible as named blockers.
 */
object LyricsProviderCatalog {
  data class Provider(
    val id: String,
    val displayName: String,
    val availability: ProviderAvailability,
    val requiresOptIn: Boolean = true,
    val blocker: String? = null,
  )

  val providers: List<Provider> = listOf(
    Provider("lrclib", "LRCLIB", ProviderAvailability.Available),
    Provider("better_lyrics", "Better Lyrics (lrc.red)", ProviderAvailability.Available),
    Provider("better_portato", "Better Portato", ProviderAvailability.NamedBlocker, blocker = "No permitted public lyrics API documented"),
    Provider("bini", "Bini", ProviderAvailability.NamedBlocker, blocker = "No permitted public lyrics API documented"),
    Provider("lyrics_plus", "LyricsPlus", ProviderAvailability.NamedBlocker, blocker = "Requires user-authorized endpoint not available in this build"),
    Provider("simpmusic", "SimpMusic", ProviderAvailability.NamedBlocker, blocker = "Requires user-authorized endpoint not available in this build"),
    Provider("unison", "Unison", ProviderAvailability.NamedBlocker, blocker = "No permitted public lyrics API documented"),
    Provider("kugou", "KuGou", ProviderAvailability.NamedBlocker, blocker = "No permitted public lyrics API documented"),
    Provider("genius", "Genius", ProviderAvailability.NamedBlocker, blocker = "Requires Genius API token (not configured)"),
    Provider("megalobiz", "Megalobiz", ProviderAvailability.NamedBlocker, blocker = "Permitted interface not verified"),
    Provider("youtube_transcript", "YouTube transcript/Music", ProviderAvailability.NamedBlocker, blocker = "Permitted transcript interface not available"),
    Provider("musixmatch", "Musixmatch", ProviderAvailability.NamedBlocker, blocker = "Requires authorized developer access"),
  )

  fun byId(id: String): Provider? = providers.firstOrNull { it.id == id }

  fun defaultEnabledIds(): Set<String> = providers.filter { it.availability == ProviderAvailability.Available }.map { it.id }.toSet()

  /** Returns providers that are both opted in by the user and usable in this build. */
  fun activeProviders(optedInIds: Set<String>): List<Provider> {
    val active = providers.filter { it.availability == ProviderAvailability.Available && (!it.requiresOptIn || it.id in optedInIds) }
    return if (active.isEmpty()) providers.filter { it.id in optedInIds && it.availability == ProviderAvailability.Available } else active
  }
}

/** Per-provider cache identity and request budgets for one track fetch. */
object LyricsProviderBudget {
  data class Limits(
    val maxProviderAttempts: Int = 4,
    val maxRetriesPerProvider: Int = 1,
    val maxResponseBytes: Int = 2 * 1024 * 1024,
    val perProviderTimeoutMs: Long = 8_000L,
  )

  fun cacheKey(
    providerId: String,
    ref: TrackRef,
    durationSeconds: Int? = null,
    bucketSizeSeconds: Int = 5,
  ): String {
    val title = normalize(ref.title)
    val artist = normalize(ref.artist)
    val bucket = if (durationSeconds == null || durationSeconds < 0 || bucketSizeSeconds <= 0) 0 else durationSeconds / bucketSizeSeconds
    return "$providerId|$title|$artist|$bucket"
  }

  fun shouldRetry(attemptsForProvider: Int, outcome: ProviderOutcome, limits: Limits = Limits()): Boolean =
    outcome is ProviderOutcome.Error && outcome.retryable && attemptsForProvider <= limits.maxRetriesPerProvider

  fun withinLimits(bytes: Int, elapsedMs: Long, limits: Limits = Limits()): Boolean =
    bytes in 0..limits.maxResponseBytes && elapsedMs in 0..limits.perProviderTimeoutMs

  fun nextProvider(activeIds: List<String>, attempts: Map<String, Int>, limits: Limits = Limits()): String? =
    activeIds.firstOrNull { (attempts[it] ?: 0) < limits.maxProviderAttempts }

  fun nextProviderAfter(
    activeIds: List<String>,
    currentProviderId: String,
    attempts: Map<String, Int>,
    limits: Limits = Limits(),
  ): String? {
    val index = activeIds.indexOf(currentProviderId)
    val remaining = if (index >= 0) activeIds.drop(index + 1) else activeIds
    return remaining.firstOrNull { (attempts[it] ?: 0) < limits.maxProviderAttempts }
  }

  private fun normalize(value: String): String =
    value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}

/** Picker state machine driven by provider outcomes; deterministic and UI-agnostic. */
data class ProviderSelectionState(
  val currentProviderId: String? = null,
  val attempts: Map<String, Int> = emptyMap(),
  val loading: Boolean = false,
  val outcome: ProviderOutcome? = null,
  val message: String? = null,
) {
  fun start(providerId: String): ProviderSelectionState =
    copy(currentProviderId = providerId, loading = true, outcome = null, message = null)

  fun finish(
    providerId: String,
    outcome: ProviderOutcome,
    activeIds: List<String>,
    limits: LyricsProviderBudget.Limits = LyricsProviderBudget.Limits(),
  ): ProviderSelectionState {
    val newAttempts = attempts + (providerId to ((attempts[providerId] ?: 0) + 1))
    if (outcome is ProviderOutcome.LyricsFound) {
      return copy(attempts = newAttempts, loading = false, outcome = outcome, message = null)
    }
    val retry = LyricsProviderBudget.shouldRetry(newAttempts[providerId] ?: 0, outcome, limits)
    val nextId =
      when (outcome) {
        is ProviderOutcome.Error ->
          if (retry) providerId else LyricsProviderBudget.nextProviderAfter(activeIds, providerId, newAttempts, limits)
        else -> LyricsProviderBudget.nextProviderAfter(activeIds, providerId, newAttempts, limits)
      }
    return copy(
      currentProviderId = nextId,
      attempts = newAttempts,
      loading = nextId != null,
      outcome = outcome,
      message = when {
        nextId != null -> "Trying next provider"
        outcome is ProviderOutcome.Error -> outcome.message
        else -> "No lyrics found"
      },
    )
  }
}
