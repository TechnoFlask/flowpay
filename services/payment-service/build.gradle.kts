plugins {
    id("spring-service")
}

dependencies {
    // ADR-0013: the top-up workflows run on this service's own Temporal worker. No Kafka: nothing
    // consumes payment-service's facts yet, so it has no outbox and consumes no events.
    implementation(libs.temporal.spring.boot.starter)

    implementation(project(":libs:money"))

    // The Stripe adapter behind the PaymentGateway port (S-19.9).
    implementation(libs.stripe.java)

    // Temporal's in-process test server, and the time-skipping it gives workflow tests.
    testImplementation(libs.temporal.testing)
    // The Stripe adapter's test: the real SDK against a recording HTTP stub (S-19.9).
    testImplementation(libs.wiremock.standalone)
}
