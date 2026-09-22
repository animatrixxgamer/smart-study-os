pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "SmartStudyOS"

// ---- Milestone 1 modules (this repo) ----
include(":app")
include(":core:common")
include(":core:model")
include(":core:srs")
include(":core:ai")
include(":core:progress")
include(":core:entitlement")
include(":core:api")
include(":core:network")
include(":core:database")
include(":core:ads")

// ---- Post-MVP modules (added as milestones land; see blueprint section 12) ----
// include(":core:designsystem")
// include(":core:datastore")
// include(":core:analytics")
// include(":feature:dashboard")
// include(":feature:capture")
// include(":feature:flashcards")
// include(":feature:quiz")
// include(":feature:review")
// include(":feature:planner")
// include(":feature:tutor")
// include(":feature:paywall")
// include(":feature:gamification")
