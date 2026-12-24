pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "flowpay"

include(
    "libs:architecture",
    "libs:contracts",
    "libs:money",
    "libs:platform",
    "services:kyc-service",
    "services:wallet-service",
    "services:notification-service",
    "services:payment-service",
    "services:reporting-service",
    "services:gateway-service",
    // The end-to-end test (#56): its own task, :e2e:e2eTest, not part of build.
    "e2e",
)
