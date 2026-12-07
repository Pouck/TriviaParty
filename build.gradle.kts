// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Two sessions building in this folder collide on the build output. Setting TRIVIA_BUILD_ROOT sends
// every module's build output to that folder instead (scripts/android-common.ps1 explains how to use it).
providers.environmentVariable("TRIVIA_BUILD_ROOT").orNull?.takeIf { it.isNotBlank() }?.let { root ->
    subprojects { layout.buildDirectory.set(file("$root/$name")) }
}