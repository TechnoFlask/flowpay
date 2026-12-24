import org.springframework.boot.gradle.tasks.run.BootRun

// A runnable Spring Boot application on the platform starter, with or without a database.
// Services that own a database use spring-service, which adds it.
plugins {
    id("java-conventions")
    id("org.springframework.boot")
}

dependencies {
    // Web, security, validation, actuator, observability and the outbox all come through the
    // platform starter.
    implementation(project(":libs:platform"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Shared ArchUnit rules (ADR-0005); each application runs them from its own ArchitectureTest.
    testImplementation(project(":libs:architecture"))
    // TestTokens, RecordingSpanExporter, and ServicePostgres: the compose database layout, in
    // Testcontainers.
    testImplementation(testFixtures(project(":libs:platform")))
}

// Only the executable boot jar is built, so the Dockerfile has exactly one jar to pick up.
tasks.named<Jar>("jar") {
    enabled = false
}

// bootRun targets the local compose stack unless a profile is chosen explicitly.
tasks.named<BootRun>("bootRun") {
    if (System.getenv("SPRING_PROFILES_ACTIVE") == null) {
        systemProperty("spring.profiles.active", "local,dev")
    }
}
