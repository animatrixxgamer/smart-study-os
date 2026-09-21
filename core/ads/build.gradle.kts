plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.smartstudy.core.ads"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        // AdMob reads the app id from the merged manifest; see the manifest snippet in
        // docs/ADS.md (or the <application> block of :app) — a missing app id crashes on init.
        manifestPlaceholders["admobAppId"] = (project.findProperty("ADMOB_APP_ID") as String?)
            ?: "ca-app-pub-3940256099942544~3347511713" // Google's official test app id
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = libs.versions.javaTarget.get() }

    buildFeatures { compose = true }
}

dependencies {
    api(project(":core:model"))
    api(project(":core:entitlement"))
    api(project(":core:common"))

    // Google Mobile Ads SDK + the consent (UMP) SDK that GDPR/DMA require in the EEA/UK.
    // Verify the current version before every release: https://developers.google.com/admob/android/rel-notes
    api(libs.play.services.ads)
    api(libs.user.messaging.platform)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.turbine)
}
