plugins {
    id("spring-service")
}

dependencies {
    // OutboxRelayTest and EventConsumerTest check trace propagation.
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // KycApplicationControllerTest drives the API through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
