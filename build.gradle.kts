// AGP 9 compiles Kotlin with whichever Kotlin Gradle plugin is on the build
// classpath, so the catalog's version here keeps it in step with the Compose
// and serialization compiler plugins.
buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
