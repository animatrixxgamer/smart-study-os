plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(libs.versions.javaTarget.get().toInt())
}

// Deliberately minimal: kotlinx-serialization only. This module is shared with the Ktor server
// build, and its whole point is that the wire contract does NOT drag Retrofit/OkHttp (or anything
// else from :core:network) onto the server classpath. Keep it that way.
dependencies {
    api(libs.kotlinx.serialization.json)
}
