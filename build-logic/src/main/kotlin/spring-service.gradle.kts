import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    id("java-conventions")
    id("jooq-codegen")
    id("org.springframework.boot")
}

dependencies {
    // Web, security, validation, actuator, observability and the outbox all come through the
    // platform starter.
    implementation(project(":libs:platform"))
    // Public event payloads (ADR-0011).
    implementation(project(":libs:contracts"))

    // ADR-0008: Flyway owns the schema, jOOQ reads and writes it as <svc>_app. Migrations run as
    // <svc>_migrator in a deploy step, never in the service (decision 0.7), so Flyway is not on its
    // classpath: compose's migrate-* jobs locally, ServicePostgres in tests.
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Shared ArchUnit rules (ADR-0005); each service runs them from its own ArchitectureTest.
    testImplementation(project(":libs:architecture"))
    // ServicePostgres: the compose database layout, in Testcontainers.
    testImplementation(testFixtures(project(":libs:platform")))
}

// ServicePostgres and the Debezium tests read the init scripts and connector configs from infra/.
val infraDir = isolated.rootProject.projectDirectory.dir("infra").asFile.absolutePath

// Every service's tests start containers; one service's tests run at a time (TestcontainersSlot).
val testcontainersSlot =
    gradle.sharedServices.registerIfAbsent("testcontainersSlot", TestcontainersSlot::class) {
        maxParallelUsages = 1
    }

tasks.withType<Test>().configureEach {
    systemProperty("flowpay.infra-dir", infraDir)
    usesService(testcontainersSlot)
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
