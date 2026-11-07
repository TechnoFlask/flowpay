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
    implementation(libs.opentelemetry.logback.appender)

    // The outbox (ADR-0002) runs on the service's jOOQ DSLContext and transaction. Services bring
    // the database stack (spring-service convention); the outbox auto-configuration backs off
    // without it, so the platform's own tests need no database.
    compileOnly("org.springframework.boot:spring-boot-starter-jooq")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // Keeps the authz policies pure (ADR-0010).
    testImplementation(libs.archunit.junit5)

    // A Postgres laid out like infra/compose.yaml's, shared by every service's tests.
    // java-conventions applies Boot's BOM to main and test only.
    testFixturesImplementation(platform(libs.spring.boot.bom))
    testFixturesApi("org.springframework.boot:spring-boot-test")
    testFixturesApi("org.springframework:spring-test")
    testFixturesApi("org.testcontainers:testcontainers-postgresql")
}
