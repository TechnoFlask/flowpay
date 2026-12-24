plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    // Timeout and retry around the Identity Registry, configured under resilience4j.*.
    implementation(libs.resilience4j.spring.boot)

    // Evidence encryption (Aead) and the PAN fingerprint (Mac), from keysets.
    implementation(libs.tink)

    // OutboxRelayTest and EventConsumerTest check trace propagation.
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // KycApplicationControllerTest drives the API through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}

// jOOQ maps the enum columns and the times itself.
tasks.named<JooqCodegen>("jooqCodegen") {
    val domain = "io.github.technoflask.flowpay.kyc.application.domain"
    enumColumns.put("kyc_application\\.status", "$domain.KycStatus")
    enumColumns.put("kyc_application\\.rejection_reason", "$domain.RejectionReason")
    instantTimestamps = true
}
