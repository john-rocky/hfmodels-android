// AGP 9 has Kotlin built in; do not add org.jetbrains.kotlin.android (hard error on AGP >= 9).
// LiteRT-LM 0.20.1 ships Kotlin 2.4 metadata, which needs a newer compiler than AGP 9.3.1's bundled Kotlin 2.2.10.
buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21") }
}
plugins {
    id("com.android.application") version "9.3.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
    id("com.android.library") version "9.3.1" apply false
}
