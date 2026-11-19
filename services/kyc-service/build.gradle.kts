plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // Timeout and retry around the Identity Registry.
    implementation(libs.resilience4j.retry)
    implementation(libs.resilience4j.timelimiter)

    // OutboxRelayTest and EventConsumerTest check trace propagation.
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // KycApplicationControllerTest drives the API through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
