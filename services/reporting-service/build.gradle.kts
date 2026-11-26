plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event consumers
    // switch on with it. No outbox: reporting-service publishes nothing.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // The admin gate tests call it through MockMvc with signed test tokens.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
