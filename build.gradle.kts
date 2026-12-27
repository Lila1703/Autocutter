buildscript {
    dependencies {
        // AGP 9 kompiliert Kotlin selbst; hiermit wird dessen Kotlin-Version festgelegt.
        classpath(libs.kotlin.gradle.plugin)
    }
}
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
