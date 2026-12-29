plugins {
    id("java-conventions")
    `java-library`
    `java-test-fixtures`
}

dependencies {
    api("org.springframework.boot:spring-boot-starter-webmvc")
    api("org.springframework.boot:spring-boot-starter-validation")
    api("org.springframework.boot:spring-boot-starter-actuator")
    api("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    api("org.springframework.boot:spring-boot-starter-opentelemetry")
    // The starter brings it at runtime; TraceContexts needs OtelSpan to link an already-started span.
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    // Event consumers: blocking retries, the DLT, and the inbox (ADR-0002, ADR-0011). Only for the
    // services that consume events, which bring the Kafka starter themselves; the event-consumer
    // auto-configuration backs off without it.
    compileOnly("org.springframework.boot:spring-boot-starter-kafka")
    testImplementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation(libs.opentelemetry.logback.appender)

    // The outbox (ADR-0002) runs on the service's jOOQ DSLContext and transaction. Services bring
    // the database stack (spring-service convention); the outbox auto-configuration backs off
    // without it, so the platform's own application tests need no database.
    compileOnly("org.springframework.boot:spring-boot-starter-jooq")

    // Alerts for workflow steps whose retries never pass (ADR-0013). Only for the services with a
    // Temporal worker, which bring the SDK themselves; its auto-configuration backs off without it.
    compileOnly(libs.temporal.sdk)
    testImplementation(libs.temporal.testing)

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // ConstraintViolation reads SQLSTATE, constraint and table from the driver's exception. Every
    // service brings the driver (spring-service convention); without it, nothing is a violation.
    compileOnly("org.postgresql:postgresql")

    // RetentionPurgeScheduleTest stubs a RetentionPurge, whose constructor takes a DSLContext.
    testImplementation("org.jooq:jooq")
    // PostgresErrors builds driver exceptions without a database.
    testImplementation("org.postgresql:postgresql")
    // Keeps the authz policies pure (ADR-0010).
    testImplementation(libs.archunit.junit5)

    // A Postgres laid out like infra/compose.yaml's, shared by every service's tests.
    // java-conventions applies Boot's BOM to main and test only.
    testFixturesImplementation(platform(libs.spring.boot.bom))
    testFixturesApi("org.springframework.boot:spring-boot-test")
    testFixturesApi("org.springframework:spring-test")
    testFixturesApi("org.testcontainers:testcontainers-postgresql")
    // It applies each service's migrations itself, as compose's migrate-* jobs do: the services
    // have no Flyway (decision 0.7).
    testFixturesImplementation("org.flywaydb:flyway-core")
    testFixturesRuntimeOnly("org.flywaydb:flyway-database-postgresql")
    // And a Kafka like compose's, with the topics of infra/kafka/topics.txt.
    testFixturesApi("org.testcontainers:testcontainers-kafka")
    testFixturesImplementation("org.apache.kafka:kafka-clients")
    // RecordingSpanExporter, for tests that check what a trace contains.
    testFixturesImplementation("io.opentelemetry:opentelemetry-sdk")
}
