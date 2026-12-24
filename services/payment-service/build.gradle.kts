plugins {
    id("spring-service")
}

dependencies {
    // ADR-0013: the top-up workflows run on this service's own Temporal worker. No Kafka client: it
    // publishes through the outbox (Debezium relays it) and consumes no events.
    implementation(libs.temporal.spring.boot.starter)
    implementation(libs.temporal.opentracing)
    implementation(libs.opentelemetry.opentracing.shim)

    implementation(project(":libs:money"))

    // The Stripe adapter behind the PaymentGateway port (S-19.9).
    implementation(libs.stripe.java)

    // @AutoConfigureTracing, for the top-up trace test (S-25.1).
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // Temporal's in-process test server, and the time-skipping it gives workflow tests.
    testImplementation(libs.temporal.testing)
    // The Stripe adapter's test: the real SDK against a recording HTTP stub (S-19.9).
    testImplementation(libs.wiremock.standalone)
    // OutboxRelayTest reads the relayed dispute events back from Kafka.
    testImplementation("org.apache.kafka:kafka-clients")
}

// jOOQ maps the enum columns and the times itself.
tasks.named<JooqCodegen>("jooqCodegen") {
    val payment = "io.github.technoflask.flowpay.payment"
    // Not reconciliation_fee's: that is Stripe's balance currency, which FlowPay may not hold.
    enumColumns.put("(top_up|dispute)\\.currency", "io.github.technoflask.flowpay.money.Currency")
    enumColumns.put("top_up\\.state", "$payment.topup.domain.TopUpState")
    enumColumns.put("dispute\\.status", "$payment.dispute.domain.DisputeStatus")
    enumColumns.put("reconciliation_run\\.look", "$payment.reconciliation.domain.Look")
    enumColumns.put("reconciliation_finding\\.kind", "$payment.reconciliation.domain.FindingKind")
    enumColumns.put("reconciliation_finding\\.status", "$payment.reconciliation.domain.FindingStatus")
    instantTimestamps = true
}
