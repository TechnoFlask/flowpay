plugins {
    id("spring-service")
}

dependencies {
    // ADR-0013: the top-up workflows run on this service's own Temporal worker. No Kafka: nothing
    // consumes payment-service's facts yet, so it has no outbox and consumes no events.
    implementation(libs.temporal.spring.boot.starter)

    // Temporal's in-process test server, and the time-skipping it gives workflow tests.
    testImplementation(libs.temporal.testing)
}
