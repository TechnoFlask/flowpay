plugins {
    id("spring-service")
}

dependencies {
    // OutboxRelayTest: the real Debezium connector (infra/debezium/kyc.json) relaying to Kafka.
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("org.apache.kafka:kafka-clients")
}
