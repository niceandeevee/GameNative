// Top-level build file where you can add configuration options common to all sub-projects/modules.

// Pin R8 to the newest stable release, newer than the one AGP bundles, so it reads Kotlin 2.5 class metadata
// and gets the latest optimizations (https://developer.android.com/build/kotlin-d8-r8-versions).
buildscript {
    repositories {
        google()
    }
    dependencies {
        classpath("com.android.tools:r8:9.6.3")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.dagger.hilt) apply false
    alias(libs.plugins.jetbrains.jvm) apply false
    // AGP 9 compiles Kotlin itself; declaring the Kotlin Android plugin here only puts Kotlin 2.5 on the build classpath.
    alias(libs.plugins.jetbrains.kotlin.android) apply false
    alias(libs.plugins.jetbrains.serialization) apply false
    alias(libs.plugins.kotlinter) apply false
    alias(libs.plugins.ksp) apply false
}

configurations.configureEach {
    resolutionStrategy.cacheChangingModulesFor(0, TimeUnit.SECONDS)
    resolutionStrategy.cacheDynamicVersionsFor(0, TimeUnit.SECONDS)
}
