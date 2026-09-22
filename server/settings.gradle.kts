pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }

    // One version catalog for the whole repo: the server and the app pin the same Kotlin,
    // coroutines and serialization versions, which is what lets them share core modules.
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "smartstudy-server"

// The pure-JVM core modules are shared with the Android app, not copied.
//
// This is the payoff of keeping :core:model, :core:common and :core:entitlement free of Android
// dependencies: the SAME ScanQuotaPolicy, AppError taxonomy and domain types run on the client and
// on the server. A quota rule changed in one place cannot drift from the other, and the server's
// unit tests exercise the identical code the client ships.
include(":core:common")
include(":core:model")
include(":core:entitlement")
// :core:ai is pulled in transitively by :core:network (ServerAiClient implements AiClient).
// The grounded-generation pipelines are pure JVM orchestrators over the AiClient port, so they
// belong in this build as well — server-side generation must run the identical validation code.
include(":core:ai")
// Wire DTOs are shared too, so the client and the server cannot drift apart on field names.
// Follow-up for M2: extract the DTOs into a dependency-light `:core:api` module — this module also
// drags Retrofit/OkHttp onto the server classpath, which is harmless but unnecessary.
include(":core:network")

project(":core:common").projectDir = file("../core/common")
project(":core:model").projectDir = file("../core/model")
project(":core:entitlement").projectDir = file("../core/entitlement")
project(":core:ai").projectDir = file("../core/ai")
project(":core:network").projectDir = file("../core/network")

// Guard rail: :core:entitlement must stay Android-free or the server cannot reuse it.
// If someone adds an androidx dependency to a shared core module, this build fails loudly here
// instead of failing at deploy time.
