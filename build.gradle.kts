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
    // On the classpath (apply false) so :app can conditionally apply it when
    // app/google-services.json exists. Without this, the conditional apply fails with
    // "Plugin with id 'com.google.gms.google-services' not found".
    alias(libs.plugins.google.services) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}
