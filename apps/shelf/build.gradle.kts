plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.johnrocky.modelshelf"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.johnrocky.modelshelf"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs.getByName("debug") {
        providers.gradleProperty("shelfKeystore").orNull?.let { storeFile = file(it) }
    }
    buildTypes {
        debug { applicationIdSuffix = ".s1" }
        release {
            // A test build beside an installed release: -PshelfIdSuffix=.s1
            applicationIdSuffix = providers.gradleProperty("shelfIdSuffix").orNull
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    // LiteRT-LM 0.20.1 contains Java 25 class files. D8 handles them for Android, but JVM fakes load them directly.
    val testJava = project.extensions.getByType<JavaToolchainService>().launcherFor {
        languageVersion = JavaLanguageVersion.of(25)
    }
    testOptions.unitTests.all {
        it.javaLauncher.set(testJava)
        it.maxHeapSize = "3g"
        it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
        it.systemProperty("roborazzi.test.record", "true")
        it.systemProperty("shelf.shots", providers.gradleProperty("shelfShots").orNull ?: layout.buildDirectory.dir("shots").get().asFile.path)
    }
}

dependencies {
    implementation(project(":litertlm"))
    implementation(project(":mediapipe"))
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.1")
    implementation("androidx.core:core:1.18.0")

    testImplementation(libs.junit)
    testImplementation("org.json:json:20250517")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${providers.gradleProperty("coroutinesVersion").get()}")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

abstract class ShelfSnippets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun extract() {
        val snippets = sources.files.associate { source ->
            val lines = source.readLines()
            val starts = lines.indices.filter { lines[it].trim() == "// snippet:start" }
            val ends = lines.indices.filter { lines[it].trim() == "// snippet:end" }
            check(starts.size == 1 && ends.size == 1 && ends.single() - starts.single() in 2..26) {
                "${source.name} needs one snippet region with 1 to 25 lines"
            }
            val function = lines.subList(starts.single() + 1, ends.single())
            check(function.all { it.length <= 60 }) {
                "${source.name} snippet exceeds 60 columns"
            }
            val imports = lines.take(starts.single()).filter { it.startsWith("import ") }
            source.nameWithoutExtension to (imports.joinToString("\n") + "\n\n" +
                function.joinToString("\n"))
        }
        val dir = assets.dir("snippets").get().asFile.apply { mkdirs() }
        snippets.forEach { (name, kotlin) -> dir.resolve("$name.kt.txt").writeText("$kotlin\n") }
    }
}

val shelfSnippets = tasks.register<ShelfSnippets>("shelfSnippets") {
    val source = layout.projectDirectory.dir("src/main/kotlin/io/github/johnrocky/modelshelf/snippets")
    sources.from(source.file("TalkSnippet.kt"), source.file("LookSnippet.kt"),
        source.file("ListenSnippet.kt"), source.file("SpeakSnippet.kt"))
    assets.set(layout.buildDirectory.dir("generated/shelf/snippetAssets"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(shelfSnippets, ShelfSnippets::assets)
}
