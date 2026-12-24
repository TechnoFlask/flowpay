// A service that owns a database and exchanges events: spring-app plus jOOQ and Postgres.
plugins {
    id("spring-app")
    id("jooq-codegen")
}

dependencies {
    // Public event payloads (ADR-0011).
    implementation(project(":libs:contracts"))

    // ADR-0008: Flyway owns the schema, jOOQ reads and writes it as <svc>_app. Migrations run as
    // <svc>_migrator in a deploy step, never in the service (decision 0.7), so Flyway is not on its
    // classpath: compose's migrate-* jobs locally, ServicePostgres in tests.
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    runtimeOnly("org.postgresql:postgresql")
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
