import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
  alias(libs.plugins.hilt)
  alias(libs.plugins.room)
  alias(libs.plugins.ktlint)
}

// Release signing is read from a properties file that lives OUTSIDE the repository:
// $PRICE_TRACK_KEYSTORE_PROPERTIES, else ~/.android/price-track-release.properties, else the older
// file name kept on existing machines. If none exists (for example on CI), release builds fall back
// to the debug key so the build still succeeds.
val keystorePropsFile =
  listOfNotNull(
    System.getenv("PRICE_TRACK_KEYSTORE_PROPERTIES"),
    System.getenv("COSTCO_ADJUST_KEYSTORE_PROPERTIES"),
    "${System.getProperty("user.home")}/.android/price-track-release.properties",
    "${System.getProperty("user.home")}/.android/costco-adjust-keystore.properties",
  ).map(::File).firstOrNull { it.isFile } ?: File("${System.getProperty("user.home")}/.android/price-track-release.properties")
val keystoreProps =
  Properties().apply {
    if (keystorePropsFile.isFile) keystorePropsFile.inputStream().use { load(it) }
  }
val hasReleaseKeystore =
  keystoreProps.getProperty("storeFile")?.let { File(it).isFile } == true

// End-to-end test hooks for the in-app updater (never set for published releases): point the update
// check at a local fixture server, allow cleartext to 127.0.0.1 only, and fake an older version.
val updateUrl =
  (findProperty("pt.updateUrl") as String?) ?: "https://api.github.com/repos/revumukka/price-track/releases/latest"
val e2eLocalCleartext = (findProperty("pt.e2eLocalCleartext") as String?) == "true"
val versionCodeOverride = (findProperty("pt.versionCode") as String?)?.toInt()
val versionNameOverride = findProperty("pt.versionName") as String?

android {
  namespace = "com.revanthmukka.pricetrack"
  compileSdk {
    version = release(37) { minorApiLevel = 2 }
  }

  defaultConfig {
    applicationId = "com.revanthmukka.pricetrack"
    minSdk = 29
    targetSdk = 37
    versionCode = versionCodeOverride ?: 28
    versionName = versionNameOverride ?: "2.6.10"
    buildConfigField("String", "UPDATE_LATEST_URL", "\"$updateUrl\"")
    manifestPlaceholders["networkSecurityConfig"] =
      if (e2eLocalCleartext) "@xml/network_security_config_e2e" else "@xml/network_security_config"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    // Galaxy Z Fold devices are arm64; x86_64 keeps the APK usable on emulators.
    ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
  }

  signingConfigs {
    if (hasReleaseKeystore) {
      create("release") {
        storeFile = File(keystoreProps.getProperty("storeFile"))
        storePassword = keystoreProps.getProperty("storePassword")
        keyAlias = keystoreProps.getProperty("keyAlias")
        keyPassword = keystoreProps.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig =
        if (hasReleaseKeystore) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
    }
    debug {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-debug"
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  if (e2eLocalCleartext) sourceSets.getByName("main").res.directories.add("$projectDir/src/e2e/res")

  buildFeatures {
    compose = true
    buildConfig = true
  }

  lint {
    abortOnError = true
    checkDependencies = true
    warningsAsErrors = true
    // Important correctness/security checks are promoted to errors.
    error +=
      listOf(
        "JavascriptInterface",
        "SetJavaScriptEnabled",
        "UnsafeIntentLaunch",
        "MissingPermission",
        "NewApi",
        "InlinedApi",
        "WrongConstant",
        "HardcodedDebugMode",
        "ExportedReceiver",
        "ExportedService",
      )
    // SetJavaScriptEnabled is required for the user-driven costco.com sign-in WebView and
    // is mitigated by host allow-listing; it is suppressed at the call site.
    disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  // Room's MigrationTestHelper reads the exported schemas as assets. Robolectric tests only see the
  // variant's merged assets, so the schemas ride along in debug builds (never in release).
  sourceSets.getByName("debug").assets.directories.add("$projectDir/schemas")

  testOptions {
    unitTests.isReturnDefaultValues = true
    unitTests.isIncludeAndroidResources = true
  }
}

kotlin {
  jvmToolchain(17)
}

// `./gradlew :app:testDebugUnitTest -Proborazzi.record=true` regenerates docs/screenshots/.
val recordScreenshots = providers.gradleProperty("roborazzi.record").orElse("false")
tasks.withType<Test>().configureEach {
  systemProperty("roborazzi.test.record", recordScreenshots.get())
  // Two Robolectric JVMs side by side, recycled every 40 classes so native graphics memory doesn't pile up.
  maxHeapSize = "1536m"
  maxParallelForks = 2
  forkEvery = 40
}

room {
  schemaDirectory("$projectDir/schemas")
}

dependencies {
  implementation(project(":domain"))

  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material3.navigation.suite)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.adaptive)
  implementation(libs.androidx.adaptive.layout)
  implementation(libs.androidx.adaptive.navigation)
  implementation(libs.androidx.navigation.compose)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)

  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.webkit)
  implementation(libs.glance.appwidget)
  implementation(libs.glance.material3)

  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
  implementation(libs.androidx.hilt.work)
  ksp(libs.androidx.hilt.compiler)
  implementation(libs.androidx.hilt.navigation.compose)

  implementation(libs.mlkit.text.recognition)
  // On-device Gemini Nano (AICore, ML Kit Prompt API): reads receipt items into names and categories, on the phone only.
  implementation(libs.mlkit.genai.prompt)
  implementation(libs.play.services.code.scanner)
  implementation(libs.okhttp)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.android)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.room.testing)
  testImplementation(libs.androidx.test.core)

  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.room.testing)
}
