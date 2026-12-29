import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.FilterConfiguration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.ClassRemapper
import org.objectweb.asm.commons.Remapper
import java.util.Properties

// SMBJ-RPC uses a desktop-only exception for malformed replies. Remap the dependency's
// references before D8/R8 so decoding failures stay catchable IOExceptions on Android.
// This fixes the missing runtime type instead of suppressing R8's missing-class diagnostic.
abstract class SmbRpcExceptionCompatibility : AsmClassVisitorFactory<InstrumentationParameters.None> {
  override fun isInstrumentable(classData: ClassData): Boolean =
    classData.className.startsWith("com.rapid7.client.dcerpc.")

  override fun createClassVisitor(
    classContext: ClassContext,
    nextClassVisitor: ClassVisitor,
  ): ClassVisitor =
    ClassRemapper(
      nextClassVisitor,
      object : Remapper(Opcodes.ASM9) {
        override fun map(internalName: String): String =
          if (internalName == "java/rmi/UnmarshalException") {
            "com/quantummpv/app/data/network/client/SmbRpcDecodeException"
          } else {
            internalName
          }
      },
    )
}

val localProperties =
  Properties().apply {
    val localFile = rootProject.file("local.properties")
    if (localFile.exists()) {
      localFile.inputStream().use { load(it) }
    }
  }

val targetAbiProp = project.findProperty("targetAbi")?.toString() ?: localProperties.getProperty("targetAbi")
val enableX86 = project.findProperty("enableX86") != "false"
val x86Abis = if (enableX86) listOf("x86", "x86_64") else emptyList()
val activeAbis =
  if (!targetAbiProp.isNullOrBlank()) {
    targetAbiProp.split(",").map { it.trim() }
  } else {
    listOf("arm64-v8a", "armeabi-v7a") + x86Abis
  }
val nativeMetadata = Properties().apply {
  rootProject.file("native-artifacts.properties").inputStream().use { load(it) }
}
fun nativeProperty(flavor: String, key: String): String =
  nativeMetadata.getProperty("$flavor.$key") ?: error("Missing native artifact metadata: $flavor.$key")
// Require an explicit =true; an empty or malformed value keeps the normal split build and fails closed.
val bundleWithoutAbiSplits = project.findProperty("bundleWithoutAbiSplits") == "true"
val universalOnlyDistributions = setOf("noVulkan", "fongmi", "playstore", "fdroid")
val fongMiDistributions = setOf("fongmi", "playstore")
// Google Cast needs Play Services, which F-Droid builds must not link.
val castDistributions = setOf("standard", "noVulkan", "fongmi", "playstore")
// Google Play and F-Droid forbid downloaded executable code (yt-dlp) and bundled torrent binaries.
val sideloadDistributions = setOf("standard", "noVulkan", "fongmi")
// AGP cannot build an app bundle while ABI splits produce multiple APKs (issuetracker 402800800).
val isBundleBuild =
  bundleWithoutAbiSplits || gradle.startParameter.taskNames.any { it.substringAfterLast(':').startsWith("bundle") }
// Above the 3.4.0 preview builds already published, so those installs keep receiving updates.
val releaseVersionCode = 20340
val versionCodeBandSize = 10_000
val stableVersionCode = releaseVersionCode * versionCodeBandSize + (versionCodeBandSize - 1)
val stableBundleVersionCode = stableVersionCode * 10 + 9
val previewVersionCode =
  (releaseVersionCode + 1) * versionCodeBandSize +
    (getCommitCount().toIntOrNull() ?: 1).coerceIn(1, versionCodeBandSize - 2)

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose.compiler)
  alias(libs.plugins.kotlinx.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.room)
  alias(libs.plugins.ktlint)
  alias(libs.plugins.androidx.baselineprofile)
}

androidComponents {
  onVariants(selector().all()) { variant ->
    variant.instrumentation.transformClassesWith(
      SmbRpcExceptionCompatibility::class.java,
      InstrumentationScope.ALL,
    ) {}
  }
}

android {
  testOptions {
    // LaunchSmokeTest inflates the real Activity.
    unitTests.isIncludeAndroidResources = true
  }
  namespace = "com.quantummpv.app"
  compileSdk {
    version =
      release(37) {
        minorApiLevel = 2
      }
  }
  ndkVersion = "27.3.13750724"

  defaultConfig {
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    applicationId = "com.quantummpv.app"
    minSdk = 26
    targetSdk = 36
    // Stable occupies the top of its version band.
    versionCode = if (bundleWithoutAbiSplits) stableBundleVersionCode else stableVersionCode
    versionName = "2.0.0"

    vectorDrawables {
      useSupportLibrary = true
    }

    buildConfigField("String", "GIT_SHA", "\"${getCommitSha()}\"")
    buildConfigField("int", "GIT_COUNT", getCommitCount())
    buildConfigField("String", "NATIVE_MANIFEST_SCHEMA", "\"1\"")
    buildConfigField("String", "CI_STABLE_VERSION", "\"\"")

    externalNativeBuild {
      cmake {
        abiFilters += activeAbis
      }
    }
  }

  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }

  flavorDimensions += "distribution"

  productFlavors {
    create("standard") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "false")
      buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "true")
      buildConfigField("String", "UPDATE_APK_VARIANT", "\"standard\"")
      buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "false")
      buildConfigField("boolean", "MPV_SUPPORTS_VULKAN", "true")
    }

    create("playstore") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "true")
      buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "false")
      buildConfigField("String", "UPDATE_APK_VARIANT", "\"standard\"")
      buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "true")
      buildConfigField("boolean", "MPV_SUPPORTS_VULKAN", "true")
    }

    create("noVulkan") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "false")
      buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "true")
      buildConfigField("String", "UPDATE_APK_VARIANT", "\"no-vulkan\"")
      buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "false")
      buildConfigField("boolean", "MPV_SUPPORTS_VULKAN", "false")
    }

    create("fongmi") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "false")
      buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "true")
      buildConfigField("String", "UPDATE_APK_VARIANT", "\"fongmi\"")
      buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "false")
      buildConfigField("boolean", "MPV_SUPPORTS_VULKAN", "true")
    }

    create("fdroid") {
      dimension = "distribution"
      buildConfigField("boolean", "IS_PLAY_STORE_BUILD", "false")
      buildConfigField("boolean", "ENABLE_UPDATE_FEATURE", "false")
      buildConfigField("String", "UPDATE_APK_VARIANT", "\"standard\"")
      buildConfigField("boolean", "SCOPED_STORAGE_ONLY", "false")
      buildConfigField("boolean", "MPV_SUPPORTS_VULKAN", "true")
    }

    configureEach {
      // fdroid and playstore reuse an artifact family's native metadata.
      val native = when (name) { "playstore" -> "fongmi"; "fdroid" -> "standard"; else -> name }
      buildConfigField("String", "NATIVE_ARTIFACT_REVISION", "\"${nativeProperty(native, "artifact_revision")}\"")
      buildConfigField("String", "MPV_REVISION", "\"${nativeProperty(native, "mpv_revision")}\"")
      buildConfigField("String", "FFMPEG_REVISION", "\"${nativeProperty(native, "ffmpeg_revision")}\"")
      buildConfigField("String", "YTDLP_REVISION", "\"${nativeProperty(native, "yt_dlp_revision")}\"")
      buildConfigField("String", "MEDIA_SERVER_REVISION", "\"${nativeProperty(native, "media_server_revision")}\"")

      val usesFongMi = (name in fongMiDistributions).toString()
      buildConfigField("boolean", "MPV_SUPPORTS_MEDIACODEC_VULKAN", usesFongMi)
      // FongMi's mpv ships the GPU motion interpolation core.
      buildConfigField("boolean", "MPV_SUPPORTS_MOTION_INTERPOLATION", usesFongMi)
      // FongMi's mpv can send Dolby Vision straight to MediaCodec with a separate subtitle Surface.
      buildConfigField("boolean", "MPV_SUPPORTS_DOLBY_VISION_DIRECT", usesFongMi)
      // FongMi's mpv swaps the Android Surface inside the running video output.
      buildConfigField("boolean", "MPV_SUPPORTS_IN_PLACE_SURFACE", usesFongMi)
      // FongMi's mpv adds subtitle offset, image subtitle, live, passthrough, disc image,
      // renderer switch and Android Surface layout options, properties and commands.
      buildConfigField("boolean", "MPV_SUPPORTS_FONGMI_EXTENSIONS", usesFongMi)

      buildConfigField("boolean", "ENABLE_CAST", (name in castDistributions).toString())
      val enableYtdlp = name in sideloadDistributions
      buildConfigField("boolean", "ENABLE_YTDLP", enableYtdlp.toString())
      buildConfigField("boolean", "ENABLE_TORRENT", enableYtdlp.toString())
      if (enableYtdlp) proguardFile("src/sideload/proguard-rules.pro")
      externalNativeBuild {
        cmake {
          arguments += "-DMPVRX_ENABLE_YTDLP=${if (enableYtdlp) "ON" else "OFF"}"
        }
      }
    }
  }

  sourceSets {
    sideloadDistributions.forEach { flavor ->
      getByName(flavor).apply {
        // AGP's built-in Kotlin requires custom Kotlin directories on this source set.
        kotlin.directories.add("src/sideload/java")
        manifest.srcFile("src/sideload/AndroidManifest.xml")
        assets.directories.add("src/ytdlp/assets")
        jniLibs.directories.add("src/ytdlp/jniLibs")
      }
    }
    castDistributions.forEach { flavor ->
      getByName(flavor).apply {
        kotlin.directories.add("src/cast/java")
        res.directories.add("src/cast/res")
      }
    }
    // F-Droid shares the Play Store's yt-dlp and torrent stubs; its Cast stubs are in src/fdroid.
    getByName("fdroid").apply {
      kotlin.directories.add("src/playstore/java")
      res.directories.add("src/playstore/res")
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  splits {
    abi {
      // TODO: Remove this AAB workaround when AGP fixes https://issuetracker.google.com/402800800.
      isEnable = !isBundleBuild
      reset()
      include(*activeAbis.toTypedArray())
      isUniversalApk = activeAbis.size > 1
    }
  }

  buildTypes {
    named("release") {
      buildConfigField("boolean", "IS_PREVIEW_BUILD", "false")
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
      ndk {
        // Include native symbol tables in Play Store app bundles for crash/ANR diagnosis.
        // Keep the smaller symbol-table level instead of bundling full DWARF info.
        debugSymbolLevel = "SYMBOL_TABLE"
      }
    }

    create("preview") {
      initWith(getByName("release"))
      signingConfig = null
      buildConfigField("boolean", "IS_PREVIEW_BUILD", "true")
      versionNameSuffix = "-beta.r${getCommitCount()}"
    }

    named("debug") {
      buildConfigField("boolean", "IS_PREVIEW_BUILD", "false")
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-${getCommitCount()}"
      resValue("string", "app_name", "QuantumMPV-Debug")
    }
  }

  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    viewBinding = true
    buildConfig = true
    resValues = true
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
      excludes += "META-INF/DEPENDENCIES"
      excludes += "META-INF/LICENSE*"
      excludes += "META-INF/NOTICE*"
      excludes += "META-INF/*.kotlin_module"
      excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
    jniLibs {
      useLegacyPackaging = true
      pickFirsts += "**/libc++_shared.so"
    }
  }

  @Suppress("UnstableApiUsage")
  androidResources {
    // Android 11+ requires resources.arsc to be uncompressed and 4-byte aligned.
    // AGP's APK packaging/zipalign pipeline aligns the stored entry automatically.
    noCompress += "arsc"
    generateLocaleConfig = true
  }

  lint {
    checkReleaseBuilds = true
    abortOnError = true
    disable += "MissingTranslation"
    // Findings that came with mpvRx. New errors still fail the build.
    baseline = file("lint-baseline.xml")
  }
}

androidComponents {
  val abiCodes =
    mutableMapOf(
      "armeabi-v7a" to 1,
      "arm64-v8a" to 2,
    )
  if (enableX86) {
    abiCodes["x86"] = 3
    abiCodes["x86_64"] = 4
  }

  onVariants { variant ->
    val isUniversalOnly =
      variant.productFlavors.any { (dimension, flavor) ->
        dimension == "distribution" && flavor in universalOnlyDistributions
      }

    variant.outputs.forEach { output ->
      val abi =
        output.filters
          .find { it.filterType == FilterConfiguration.FilterType.ABI }
          ?.identifier

      if (isUniversalOnly && abi != null) {
        output.enabled.set(false)
      }

      val channelVersionCode =
        when {
          bundleWithoutAbiSplits -> output.versionCode.orNull ?: stableBundleVersionCode
          variant.buildType == "preview" -> previewVersionCode
          else -> output.versionCode.orNull ?: stableVersionCode
        }
      if (bundleWithoutAbiSplits) {
        output.versionCode.set(channelVersionCode)
      } else {
        output.versionCode.set(channelVersionCode * 10 + (abiCodes[abi] ?: 0))
      }
    }
  }
}

kotlin {
  compilerOptions {
    freeCompilerArgs.addAll(
      // mpvRx discards results with `val _`, stable only from Kotlin 2.5, which CodeQL cannot analyse yet.
      "-XXLanguage:+UnnamedLocalVariables",
      "-opt-in=com.google.accompanist.permissions.ExperimentalPermissionsApi",
      "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
      "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
    )
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

composeCompiler {
  includeSourceInformation = false
}

room {
  schemaDirectory("$projectDir/schemas")
}

ktlint {
  // 1.8 is the first release that accepts Kotlin's unnamed `val _` for deliberately ignored results.
  version.set(libs.versions.ktlintCli.get())
}

tasks.withType<Test>().configureEach {
  // Robolectric downloads SDK jars outside Gradle's repositories. Use the Google-hosted
  // Maven Central mirror to avoid the rate limit on Robolectric's default repo1 endpoint.
  val repositoryUrl = "robolectric.dependency.repo.url"
  systemProperty(repositoryUrl, providers.systemProperty(repositoryUrl).getOrElse("https://maven-central.storage-download.googleapis.com/maven2"))
}

dependencies {
  constraints {
    // Keep security-patched transitive libraries visible to Dependabot's Gradle snapshot.
    add("implementation", "io.netty:netty-codec:4.2.19.Final")
    add("implementation", "org.bouncycastle:bcprov-jdk18on:1.86")
    add("implementation", "org.bouncycastle:bcpkix-jdk18on:1.86")
    add("implementation", "org.bouncycastle:bcutil-jdk18on:1.87")
    add("implementation", "org.apache.commons:commons-lang3:3.18.0")
    add("implementation", "org.apache.httpcomponents:httpclient:4.5.14")
    add("implementation", "org.bitbucket.b_c:jose4j:0.9.6")
    add("implementation", "org.jdom:jdom2:2.0.6.1")
    add("implementation", "ch.qos.logback:logback-core:1.6.6")
    add("implementation", "ch.qos.logback:logback-classic:1.6.6")
  }

  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidsvg)
  implementation(libs.androidx.material3.android)
  implementation(libs.google.material)
  debugImplementation(libs.androidx.ui.tooling)
  implementation(libs.bundles.compose.navigation3)
  implementation(libs.androidx.appcompat)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.work.runtime)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.kmp.vibrate)
  implementation(libs.androidx.compose.constraintlayout)
  implementation(libs.androidx.constraintlayout)
  implementation(libs.composables.material.symbols.rounded.filled.android)
  implementation(libs.composables.material.symbols.rounded.filled.cmp)
  implementation(libs.mediasession)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.palette)

  implementation(platform(libs.koin.bom))
  implementation(libs.bundles.koin)

  implementation(libs.seeker)
  implementation(libs.compose.prefs)
  implementation(libs.markdown.renderer.m3)

  implementation(libs.accompanist.permissions)

  implementation(libs.room.runtime)
  ksp(libs.room.compiler)

  implementation(libs.kotlinx.immutable.collections)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.timber)
  implementation(libs.okhttp)
  implementation(libs.jsoup)
  implementation(libs.androidx.media3.common)
  implementation(libs.androidx.media3.exoplayer.core)
  implementation(libs.androidx.media3.exoplayer.hls)
  implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.transformer)
  implementation(libs.androidx.media3.ui)
  implementation(platform(libs.sora.editor.bom))
  implementation(libs.sora.editor)
  implementation(libs.sora.language.textmate)

  coreLibraryDesugaring(libs.desugar.jdk.libs)

  implementation(libs.truetype.parser)
  implementation(libs.fsaf)
  implementation(libs.mediainfo.lib)
  castDistributions.forEach { "${it}Implementation"(libs.google.cast.framework) }
  implementation(libs.kyant.backdrop)
  implementation(libs.kyant.shapes)
  implementation(libs.androidx.compose.material)
  implementation(libs.androidx.ui.tooling.preview)
  debugImplementation(libs.leakcanary.android)
  implementation(libs.crashx)
  implementation(libs.androidx.preference.ktx)
  implementation(libs.androidx.compose.animation.graphics)
  implementation(libs.room.ktx)
  implementation(libs.zxing.core)
  implementation(libs.androidx.media3.session)
  implementation(libs.androidx.profileinstaller)
  // Generated by :baselineprofile (./gradlew :app:generateStandardReleaseBaselineProfile on a device).
  "baselineProfile"(project(":baselineprofile"))

  testImplementation(libs.kotlin.test)
  testImplementation(libs.junit)
  testImplementation(libs.mockk)
  testImplementation(libs.robolectric)
  testImplementation("androidx.compose.ui:ui-test-junit4")
  androidTestImplementation("androidx.test.ext:junit:1.2.1")
  androidTestImplementation("androidx.test:runner:1.6.2")
  androidTestImplementation("androidx.room:room-testing:2.8.5")

  "standardImplementation"(files("libs/mpvlib.aar"))
  "noVulkanImplementation"(files("libs/mpvlib-no-vulkan.aar"))
  "fongmiImplementation"(files("libs/mpvlib-fongmi.aar"))
  "playstoreImplementation"(files("libs/mpvlib-fongmi.aar"))
  "fdroidImplementation"(files("libs/mpvlib.aar"))

  // Network protocol libraries
  implementation(libs.smbj)
  implementation(libs.dcerpc) {
    // Reuse the existing SMBJ/crypto stack and use Android's Guava flavor.
    exclude(group = "com.hierynomus", module = "smbj")
    exclude(group = "org.bouncycastle", module = "bcprov-jdk18on")
    exclude(group = "com.google.guava", module = "guava")
  }
  implementation(libs.guava)
  implementation(libs.commons.net)
  implementation(libs.jsch)
  implementation(libs.sardine.android) {
    exclude(group = "xpp3", module = "xpp3")
  }
  implementation(libs.libarchive.android)
  implementation(libs.nanohttpd)
  implementation(libs.reorderable)
  implementation(libs.lazycolumnscrollbar)
  implementation(libs.androidx.biometric)
  implementation(libs.telephoto.zoomable)
  implementation(libs.kyant.backdrop)
  implementation(libs.kyant.shapes)

  // Keep both the Java API and native payloads out of the Play Store compilation classpath.
  sideloadDistributions.forEach { flavor ->
    "${flavor}Implementation"(libs.libtorrent4j)
    "${flavor}Implementation"(libs.libtorrent4j.android.arm64)
    "${flavor}Implementation"(libs.libtorrent4j.android.arm)
    if (enableX86) {
      "${flavor}Implementation"(libs.libtorrent4j.android.x86)
      "${flavor}Implementation"(libs.libtorrent4j.android.x8664)
    }
  }
}

// ---------------- Git helpers ----------------

fun getCommitCount(): String = runCommand("git rev-list --count HEAD") ?: "0"

fun getCommitSha(): String = runCommand("git rev-parse --short HEAD") ?: "unknown"

// Run through providers.exec: Gradle rejects processes started directly during configuration.
fun runCommand(command: String): String? =
  try {
    val execution =
      providers.exec {
        commandLine(command.split(' '))
        isIgnoreExitValue = true
      }
    if (execution.result.get().exitValue == 0) {
      execution.standardOutput.asText
        .get()
        .trim()
        .ifEmpty { null }
    } else {
      null
    }
  } catch (e: Exception) {
    null
  }
