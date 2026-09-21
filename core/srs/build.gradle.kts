plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(libs.versions.javaTarget.get().toInt())
}

dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    testImplementation(libs.junit4)
    testImplementation(libs.truth)
}
