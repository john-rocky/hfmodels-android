plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
}

android {
  namespace = "io.github.johnrocky.hfmodels.samples.dexter"
  compileSdk = 35
  buildToolsVersion = "35.0.0"
  ndkVersion = "28.2.13676358"
  defaultConfig {
    applicationId = "io.github.johnrocky.hfmodels.samples.dexter"
    minSdk = 28
    targetSdk = 35
    versionCode = 1
    versionName = "0.1"
    ndk { abiFilters += "arm64-v8a" }
    externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
  }
  externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
  packaging { jniLibs.useLegacyPackaging = true }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions.unitTests.all {
    it.systemProperty("dexter.fixtures", file("src/test/resources").absolutePath)
    providers.gradleProperty("dexter.tokenizer").orNull?.let { t -> it.systemProperty("dexter.tokenizer", t) }
    it.maxHeapSize = "2g"
    it.testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
  }
}
kotlin.compilerOptions {
  jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}
dependencies {
  // The runtime and GPU accelerator versions the model page's phone runner was checked with.
  implementation("com.google.ai.edge.litert:litert:2.4.2")
  implementation("com.google.ai.edge.litert:litert-gpu:2.4.2")
  testImplementation("org.json:json:20240303")
  testImplementation("junit:junit:4.13.2")
}
