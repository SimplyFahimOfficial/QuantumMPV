package com.quantummpv.app.di

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.annotation.KoinInternalApi
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Koin resolves lazily, so a broken definition compiles and only crashes on the screen that first asks for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KoinStartupTest {
  @After
  fun tearDown() = stopKoin()

  @OptIn(KoinInternalApi::class)
  @Test
  fun everyDefinitionResolves() {
    val koin =
      startKoin {
        androidContext(RuntimeEnvironment.getApplication())
        modules(PreferencesModule, DatabaseModule, FileManagerModule, domainModule, DownloadModule)
      }.koin

    val failures =
      koin.instanceRegistry.instances.values
        .map { it.beanDefinition }
        .distinct()
        .mapNotNull { definition ->
          runCatching { koin.get<Any>(definition.primaryType, definition.qualifier) }
            .exceptionOrNull()
            ?.let { error -> "${definition.primaryType.qualifiedName}: ${generateSequence(error) { it.cause }.last()}" }
        }

    assertEquals(emptyList<String>(), failures)
  }
}
