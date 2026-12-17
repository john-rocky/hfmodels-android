plugins {
    id("com.android.library")
    id("com.vanniktech.maven.publish") version "0.33.0"
}

val mediapipeVersion: String = providers.gradleProperty("mediapipeVersion").get()
val coroutinesVersion: String = providers.gradleProperty("coroutinesVersion").get()

android {
    namespace = "io.github.johnrocky.hfmodels.mediapipe"
    compileSdk = 36
    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The exact runtime this handler was compiled against; compared with the descriptor's runtime_range.
        buildConfigField("String", "MEDIAPIPE_VERSION", "\"$mediapipeVersion\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isReturnDefaultValues = true
    signingConfigs.getByName("debug") {
        providers.gradleProperty("shelfKeystore").orNull?.let { storeFile = file(it) }
    }
}

dependencies {
    api(project(":core"))
    implementation("com.google.mediapipe:tasks-audio:$mediapipeVersion")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
    testImplementation("org.json:json:20250517")
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.junit)
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()
    coordinates("io.github.john-rocky.hfmodels", "hfmodels-mediapipe", project.findProperty("hfmodelsVersion") as String? ?: "0.3.1")
    pom {
        name.set("hfmodels-mediapipe")
        description.set("Live and whole-recording speech recognition with MediaPipe Audio Transcriber")
        url.set("https://github.com/john-rocky/hfmodels-android")
        licenses { license { name.set("Apache-2.0"); url.set("https://www.apache.org/licenses/LICENSE-2.0.txt") } }
        developers { developer { id.set("john-rocky"); name.set("john-rocky"); url.set("https://github.com/john-rocky") } }
        scm {
            url.set("https://github.com/john-rocky/hfmodels-android")
            connection.set("scm:git:https://github.com/john-rocky/hfmodels-android.git")
            developerConnection.set("scm:git:git@github.com:john-rocky/hfmodels-android.git")
        }
    }
}

publishing {
    repositories { maven { name = "local"; url = uri(rootProject.layout.projectDirectory.dir("local-maven")) } }
}
