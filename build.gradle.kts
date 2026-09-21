// Root build file: declares plugin versions once; modules apply them.
// NOTE (Verify): plugin versions in gradle/libs.versions.toml were pinned from training
// knowledge, not from a live Maven lookup. Run `./gradlew dependencyUpdates` or check
// https://developer.android.com/build/releases/gradle-plugin before first CI build.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
