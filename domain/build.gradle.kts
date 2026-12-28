// Pure Kotlin/JVM module: receipt parsing, coupon OCR parsing, date rules and the
// matching engine. No Android dependencies, so everything here is unit-tested on the JVM.
plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ktlint)
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  api(libs.kotlinx.serialization.json)
  implementation(libs.jsoup)
  implementation(libs.zxing.core)
  testImplementation(libs.junit)
}

// Plain JVM tests: light enough for four forks (half the cores).
tasks.withType<Test>().configureEach {
  maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
}
