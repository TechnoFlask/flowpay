plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    implementation(project(":libs:money"))

    // ADR-0013: wallet-service runs its own Temporal worker for the activities payment-service's
    // top-up workflow calls (contracts.activities.wallet).
    implementation(libs.temporal.spring.boot.starter)
    implementation(libs.temporal.opentracing)
    implementation(libs.opentelemetry.opentracing.shim)

    // WalletAcceptanceTest drives GET /v1/wallets/me through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // Temporal's in-process test server (src/test/resources/config/application.yml).
    testImplementation(libs.temporal.testing)
}
