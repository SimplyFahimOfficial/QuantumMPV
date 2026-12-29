pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Resolve plugin classpaths through the Maven Central mirror to avoid CI rate limits.
    maven("https://maven-central.storage-download.googleapis.com/maven2")
    mavenCentral()
    val pluginPortal = gradlePluginPortal()
    exclusiveContent {
      forRepositories(pluginPortal)
      filter {
        // Foojay and the KtLint Gradle plugin are published only on the Plugin Portal.
        includeGroup("org.gradle.toolchains.foojay-resolver-convention")
        includeGroup("org.gradle.toolchains")
        includeGroup("org.jlleitschuh.gradle.ktlint")
        includeGroup("org.jlleitschuh.gradle")
      }
    }
  }
}
plugins {
  id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    // Resolve dependencies through the Maven Central mirror to avoid CI rate limits.
    maven("https://maven-central.storage-download.googleapis.com/maven2")
    mavenCentral()
    maven(url = "https://www.jitpack.io") {
      content {
        // Only use JitPack for specific dependencies to avoid unnecessary checks
        includeGroup("io.github.abdallahmehiz")
        includeGroup("com.github.abdallahmehiz")
        includeGroup("com.github.K1rakishou")
        includeGroup("com.github.marlboro-advance")
        includeGroup("com.github.thegrizzlylabs")
        includeGroup("com.github.nanihadesuka")
        includeGroup("com.github.nanihadesuka.LazyColumnScrollbar")
      }
    }
  }
}

rootProject.name = "QuantumMPV"
include(":app")
include(":baselineprofile")
