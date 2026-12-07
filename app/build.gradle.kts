import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Applied only when the Firebase config file exists, so clones and CI without
// google-services.json build exactly as before (sign-in surfaces as unavailable).
val googleServicesConfigFile = rootProject.file("app/google-services.json")
if (googleServicesConfigFile.exists()) {
    apply(plugin = "com.google.gms.google-services")
    logger.lifecycle("Firebase: google-services.json found, applying google-services plugin")
} else {
    logger.lifecycle("Firebase: no google-services.json — building WITHOUT Firebase config (sign-in will be unavailable)")
}

/**
 * Secrets are **never** committed and never hard-coded.
 *
 * `secrets.properties` (gitignored) supplies the API base URL and any public client id. Provider
 * API keys do not appear here at all: they live only on the backend, because a key shipped in an
 * APK is a key that has been published. See `docs/ENVIRONMENT.md`.
 *
 * Local dev:  cp secrets.properties.example secrets.properties && edit
 * CI:         write secrets.properties from the pipeline's secret store before building
 */
val secrets = Properties().apply {
    val file = rootProject.file("secrets.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun secret(name: String, fallback: String): String =
    (secrets.getProperty(name) ?: System.getenv(name) ?: fallback)

/**
 * Release signing comes from `keystore.properties` (gitignored; never commit it):
 *
 * ```properties
 * storeFile=/absolute/path/to/release.keystore
 * storePassword=...
 * keyAlias=...
 * keyPassword=...
 * ```
 *
 * CI materialises the keystore itself: it decodes the `ANDROID_SIGNING_KEY_B64` repo secret
 * (a base64 `.keystore` file) and writes this properties file before `:app:bundleRelease`.
 * Without the file, release builds silently fall back to the debug key so `bundleRelease`
 * still completes for CI verification — but that artifact is NOT uploadable to Play.
 */
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.smartstudy.app"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.smartstudy.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true

        // AdMob app id. Required: a missing/incorrect value makes MobileAds.initialize() crash.
        // Defaults to Google's official TEST app id so a fresh clone runs without an AdMob account.
        manifestPlaceholders["admobAppId"] = secret("ADMOB_APP_ID", "ca-app-pub-3940256099942544~3347511713")

        // Locale config for per-app language selection (Android 13+) and translation readiness.
        resourceConfigurations += listOf("en", "de", "es", "fr", "hi", "pt", "ja")

        buildConfigField("String", "API_BASE_URL", "\"${secret("API_BASE_URL", "https://api.smartstudy.example/v1/")}\"")
        buildConfigField("String", "ENVIRONMENT", "\"${secret("ENVIRONMENT", "development")}\"")
        // Play product ids come from the server catalog; these are only a cold-start fallback.
        buildConfigField("String", "FALLBACK_PRODUCT_IDS", "\"${secret("FALLBACK_PRODUCT_IDS", "smartstudy_premium_monthly,smartstudy_premium_annual,smartstudy_lifetime_unlock")}\"") 

        // AdMob ad UNIT ids. Leaving these unset keeps the mock/test units, which is what you want
        // in every build that is not a deliberate production release: clicking your own live ads
        // is a policy violation that can get the AdMob account disabled.
        buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"${secret("ADMOB_BANNER_UNIT_ID", "ca-app-pub-3940256099942544/6300978111")}\"")
        buildConfigField("String", "ADMOB_REWARDED_UNIT_ID", "\"${secret("ADMOB_REWARDED_UNIT_ID", "ca-app-pub-3940256099942544/5224354917")}\"")
    }

    signingConfigs {
        // Shared, committed debug keystore (NOT a secret — debug keys never are): every build,
        // local and CI, signs with the same key so the SHA-1 registered in the Firebase console
        // (Google sign-in, App Check) stays valid forever. Generate/reset with scripts/
        // make-debug-keystore.py; fingerprint via `./gradlew :app:printDebugSha1`.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // No applicationIdSuffix: the Firebase project registers `com.smartstudy.app`
            // with the committed debug keystore's SHA-1, so debug and release share one
            // identity and Google sign-in works in both.
            isMinifyEnabled = false
            buildConfigField("boolean", "ALLOW_DIRECT_AI_CALLS", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "ALLOW_DIRECT_AI_CALLS", "false")
            if (keystoreProperties.isNotEmpty()) signingConfig = signingConfigs.getByName("release")

            // Guard rail: warn when a release build still points at Google's TEST ad units —
            // test ads earn nothing and a shipped test unit id looks broken to users. Reads the
            // same secrets source that feeds ADMOB_BANNER_UNIT_ID above.
            if (secret("ADMOB_BANNER_UNIT_ID", "ca-app-pub-3940256099942544/6300978111").contains("ca-app-pub-3940256099942544")) {
                logger.warn(
                    "WARNING: release build is using Google's TEST banner unit id — check ADMOB_BANNER_UNIT_ID in secrets.properties before uploading to Play.",
                )
            }
        }
    }

    // Never ship a build without Play's required signing. Verify the current Billing Library
    // version requirement and Play Console deadlines before each release.
    bundle {
        language { enableSplit = false }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = libs.versions.javaTarget.get() }

    lint {
        // Locales fill in progressively (de/es/fr/hi/pt/ja cover the new screens first);
        // missing translations must not wall a release build. Lint still reports them.
        warning.add("MissingTranslation")
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }
}

/**
 * Prints the debug certificate's SHA-1 the way the Firebase console wants it
 * (colon-separated hex, e.g. `AA:BB:…`). Copy the output into Firebase → Project
 * settings → Your apps → Android app → SHA certificate fingerprints.
 */
tasks.register("printDebugSha1") {
    group = "help"
    description = "Prints the debug keystore's SHA-1 fingerprint (Firebase console format)."
    doLast {
        val keystoreFile = rootProject.file("keystore/debug.keystore")
        require(keystoreFile.exists()) { "Missing keystore/debug.keystore — see scripts/make-debug-keystore.py" }
        val keyStore = KeyStore.getInstance("PKCS12")
        keystoreFile.inputStream().use { keyStore.load(it, "android".toCharArray()) }
        val cert = keyStore.getCertificate("androiddebugkey")
        requireNotNull(cert) { "Alias 'androiddebugkey' not found in keystore/debug.keystore" }
        val sha1 = MessageDigest.getInstance("SHA-1")
            .digest(cert.encoded)
            .joinToString(":") { "%02X".format(it) }
        println("DEBUG_SHA1=$sha1")
        println("Copy into Firebase console → Project settings → Your apps → Android → SHA-1:")
        println(sha1)
    }
}

// Guard rail removed from androidComponents: AGP does not allow querying
// buildConfigFields at configuration time. The check lives in the release build
// type below, where the value is read from the same secrets source.
dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(project(":core:ai"))
    implementation(project(":core:srs"))
    implementation(project(":core:progress"))
    implementation(project(":core:entitlement"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:ads"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.billing.ktx)

    // Firebase Google sign-in. The google-services plugin is applied conditionally (see below):
    // without google-services.json the build still succeeds and sign-in degrades to a clear
    // "not set up on this build" notice instead of failing configuration.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    // App Check (Play Integrity): the committed google-services.json is public by design —
    // attestation is what stops someone extracting it and burning the project's free Gemini
    // quota from outside the real app. Enforced in the Google AI console + (server-side, later)
    // via the X-Firebase-AppCheck header on our own backend. Verify enforcement on release.
    implementation(libs.firebase.appcheck.playintegrity)
    // Task.await() bridge for Firebase futures (AuthViewModel email/password flows).
    implementation(libs.kotlinx.coroutines.play.services)
    // Client-side Gemini (Firebase AI Logic). Used by FirebaseAiClient in debug builds when the
    // google-services.json is present; CI builds without the config and keep the server proxy.
    implementation(libs.firebase.ai)
    // In-app browser tabs for privacy policy / terms (About screen).
    implementation(libs.androidx.browser)
    implementation(libs.credentials.auth)
    implementation(libs.credentials.play.services)
    implementation(libs.googleid)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    // On-device OCR for camera/PDF past-paper import (text never leaves the device).
    implementation(libs.mlkit.text.recognition)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit4)
    testImplementation(libs.truth)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}
