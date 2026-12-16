plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
}

val tokenizer = providers.gradleProperty("parse.tokenizer")
android {
  namespace = "io.github.johnrocky.hfmodels.samples.nemotronparse"
  compileSdk = 35
  buildToolsVersion = "35.0.0"
  defaultConfig {
    applicationId = "io.github.johnrocky.hfmodels.samples.nemotronparse"
    minSdk = 26
    targetSdk = 35
    versionCode = 2
    versionName = "0.2"
    ndk { abiFilters += "arm64-v8a" }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions.unitTests.isIncludeAndroidResources = true
  testOptions.unitTests.all {
    it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
    it.systemProperty("parse.examples", file("src/main/assets/examples").absolutePath)
    it.systemProperty("parse.tokenizer", tokenizer.orNull ?: file("build/test-model/tokenizer.json").absolutePath)
    it.maxHeapSize = "1200m"
    it.testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
  }
}
kotlin.compilerOptions {
  jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  freeCompilerArgs.add("-Xskip-metadata-version-check")
}
dependencies {
  implementation("com.google.ai.edge.litert:litert:2.3.0")
  implementation("androidx.activity:activity-ktx:1.10.1")
  implementation("androidx.exifinterface:exifinterface:1.4.1")
  implementation("androidx.lifecycle:lifecycle-livedata:2.8.7")
  implementation("ar.com.hjg:pngj:2.1.0")
  // A dependency brings an old Fragment in; the photo picker and camera results need 1.3.0 or newer.
  constraints { implementation("androidx.fragment:fragment:1.8.6") }
  testImplementation("org.json:json:20240303")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.robolectric:robolectric:4.14.1")
}
