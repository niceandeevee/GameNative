// Top-level build file where you can add configuration options common to all sub-projects/modules.

// R8 from AGP 8.13 can't read Kotlin 2.3 class metadata ("An error occurred when parsing kotlin metadata"), so it
// skipped its Kotlin-aware optimizations and metadata rewriting. Use the R8 that ships with the newest stable AGP,
// which reads it; AGP 8.13 runs it from this classpath (https://developer.android.com/build/kotlin-d8-r8-versions).
buildscript {
    repositories {
        google()
    }
    dependencies {
        classpath("com.android.tools:r8:9.5.39")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.dagger.hilt) apply false
    alias(libs.plugins.jetbrains.jvm) apply false
    alias(libs.plugins.jetbrains.kotlin.android) apply false
    alias(libs.plugins.jetbrains.serialization) apply false
    alias(libs.plugins.kotlinter) apply false
    alias(libs.plugins.ksp) apply false
}

configurations.configureEach {
    resolutionStrategy.cacheChangingModulesFor(0, TimeUnit.SECONDS)
    resolutionStrategy.cacheDynamicVersionsFor(0, TimeUnit.SECONDS)
}
