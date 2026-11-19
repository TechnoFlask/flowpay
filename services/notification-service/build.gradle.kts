plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // The Inbox API tests call it through MockMvc with jwt() tokens.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
