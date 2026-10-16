import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("java-conventions")
    id("org.springframework.boot")
}

dependencies {
    // Web, security, validation, actuator and observability all come through the platform starter.
    implementation(project(":libs:platform"))

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

// Only the executable boot jar is built, so the Dockerfile has exactly one jar to pick up.
tasks.named<Jar>("jar") {
    enabled = false
}

// bootRun targets the local compose stack unless a profile is chosen explicitly.
tasks.named<BootRun>("bootRun") {
    if (System.getenv("SPRING_PROFILES_ACTIVE") == null) {
        systemProperty("spring.profiles.active", "local")
    }
}
