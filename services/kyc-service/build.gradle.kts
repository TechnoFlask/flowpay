plugins {
    id("spring-service")
}

dependencies {
    // OutboxRelayTest and EventConsumerTest check trace propagation.
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
