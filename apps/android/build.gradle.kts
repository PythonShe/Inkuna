plugins {
    // AGP 9+ ships built-in Kotlin; no standalone kotlin.android plugin.
    id("com.android.application") version "9.5.3" apply false
    id("com.android.test") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
