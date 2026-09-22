plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(libs.versions.javaTarget.get().toInt())
}

// Pure domain: no dependencies at all. XP rules must be identical on client and server
// (the server recomputes levels for leaderboards), so this module stays dependency-light.
dependencies {
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
