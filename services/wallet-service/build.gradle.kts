plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    implementation(project(":libs:money"))

    // WalletAcceptanceTest drives GET /v1/wallets/me through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
