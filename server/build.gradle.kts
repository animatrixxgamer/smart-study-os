plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

// The application plugin needs the shared catalog resolvable here too (see server/settings.gradle.kts).

kotlin {
    jvmToolchain(libs.versions.javaTarget.get().toInt())
}

application {
    // Secrets come from the environment, never from a committed file:
    //   ADMOB_SSV_KEYS_URL, DATABASE_URL, ADMOB_REWARDED_UNIT_IDS, JWT_PUBLIC_KEY, ...
    mainClass.set("com.smartstudy.server.ApplicationKt")
}

dependencies {
    // Shared with the Android app (pure JVM, no Android deps).
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:api"))
    implementation(project(":core:entitlement"))
    implementation(project(":core:network"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.logback.classic)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.server.test.host)
}

tasks.test {
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = false
    }
}
