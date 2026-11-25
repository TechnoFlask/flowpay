plugins {
    id("java-conventions")
    `java-library`
}

dependencies {
    // contracts.activities needs Temporal's annotations to compile. Only compileOnly: event-only
    // consumers (notification-service) must not get the SDK. The JVM ignores annotations whose
    // classes are missing at runtime, and the services that run Temporal bring their own SDK.
    compileOnly(libs.temporal.sdk)
}
