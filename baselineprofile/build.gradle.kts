import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.test)
  alias(libs.plugins.androidx.baselineprofile)
}

android {
  namespace = "com.quantummpv.baselineprofile"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }

  defaultConfig {
    minSdk = 28
    targetSdk = 36
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Profiles and benchmarks target the main distribution only.
  flavorDimensions += "distribution"
  productFlavors {
    create("standard") { dimension = "distribution" }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  targetProjectPath = ":app"
}

kotlin {
  compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

baselineProfile {
  // A connected device (API 28+, ideally a mid-range phone with videos on it) runs the journeys.
  useConnectedDevices = true
}

dependencies {
  constraints {
    add("implementation", "com.squareup.wire:wire-runtime:7.2.2") {
      because("AndroidX Benchmark 1.5.0 pulls in Wire 6.4.0, which is affected by GHSA-9rm7-3qhh-h2mc.")
    }
  }

  implementation(libs.androidx.test.ext.junit)
  implementation(libs.androidx.uiautomator)
  implementation(libs.androidx.benchmark.macro.junit4)
}
